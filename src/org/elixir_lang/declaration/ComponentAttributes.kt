package org.elixir_lang.declaration

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parentsOfType
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code.InspectTerm
import org.elixir_lang.code_insight.RecordedSignature
import org.elixir_lang.documentation.documentationMarkdownText
import org.elixir_lang.expander.HeldAnswer
import org.elixir_lang.expander.Summary
import org.elixir_lang.expander.decodeUtf8
import org.elixir_lang.expander.isVariableNamed
import org.elixir_lang.expander.literalTerm
import org.elixir_lang.expander.wordsOf
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.injection.sigilLanguage
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.DotCall
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.Use as UseMacro
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.name.Module.KERNEL_SPECIAL_FORMS
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.finalArity
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.completeElements
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.reference.resolver.Callable
import org.elixir_lang.structure_view.element.CallDefinitionHead

/** What an `attr` or a `slot` [call] declares, and the [nameElement] that writes its [name]. */
sealed class ComponentPart(val call: Call, val name: String, val nameElement: PsiElement) {
    @get:RequiresReadLock
    val required: Boolean get() = call.keywordArgument("required")?.let(::quotedName) == "true"

    /** The text of its `doc:`; `null` where it gives none that is written out. */
    @get:RequiresReadLock
    val doc: String? get() = call.keywordArgument("doc")?.documentationMarkdownText()

    /** Whether its `doc:` is `false`, which leaves it out of the component's docs. */
    @get:RequiresReadLock
    val hidesDoc: Boolean get() = call.keywordArgument("doc")?.let(::quotedName) == "false"
}

/** An `attr` [call], the attribute's [name], and the [nameElement] that writes it. */
class ComponentAttribute(call: Call, name: String, nameElement: PsiElement) : ComponentPart(call, name, nameElement) {
    private val typeElement: PsiElement?
        get() = call.finalArguments()?.getOrNull(1)?.stripAccessExpressionAndParentheses()?.takeUnless { it is QuotableKeywordList }

    /** Its type as `inspect/1` prints it, or as it is written where it is no literal. */
    val type: String? get() = typeElement?.let { OptionValue.of(it).shown }

    /** The atom its type is; `null` for a struct's module or a function's type. */
    val typeName: String? get() = typeElement?.let(::quotedName)

    /** Whether it takes the attributes of its tag that no other `attr` declares. */
    val isGlobal: Boolean get() = typeName == "global"

    /** What its `default:` gives, `nil` too; `null` where it has none. */
    @get:RequiresReadLock
    val default: OptionValue? get() = call.keywordArgument("default")?.let { OptionValue.of(it) }

    @get:RequiresReadLock
    val values: OptionList? get() = call.list("values")

    @get:RequiresReadLock
    val examples: OptionList? get() = call.list("examples")

    /** The names a `:global` attribute takes beside HTML's. */
    @get:RequiresReadLock
    val include: OptionList? get() = call.list("include")

    private fun Call.list(option: String): OptionList? = keywordArgument(option)?.let(OptionList::of)
}

/** What an option's list, [written] so, holds, [values] being `null` where it isn't written out. */
class OptionList private constructor(val written: String, val values: List<OptionValue>?) {
    val strings: List<String> get() = values.orEmpty().mapNotNull(OptionValue::string)

    internal companion object {
        fun of(element: PsiElement): OptionList =
            OptionList(
                element.text,
                when (element) {
                    is ElixirList -> written(element)
                    is Sigil -> words(element)
                    else -> null
                }
            )

        private fun written(list: ElixirList): List<OptionValue>? =
            list.completeElements()?.map { element ->
                ProgressManager.checkCanceled()

                OptionValue.of(element)
            }

        private fun words(sigil: Sigil): List<OptionValue>? {
            val unescaped = when (sigil.sigilName()) {
                "w" -> true
                "W" -> false
                else -> return null
            }
            val level = languageLevelFor(sigil)
            val output = (ElementLowering.lower(sigil) as? ElixirAst.Call)?.let { wordsOf(it, unescaped, level) }

            return ((output as? Summary.Output.Built)?.ast as? ElixirAst.ListNode)?.elements?.mapNotNull { OptionValue.of(it, level) }
        }
    }
}

/** A value as it is [shown], and the [string] it is, where it is one. */
class OptionValue(val shown: String, val string: String?) {
    internal companion object {
        /** [element] as Phoenix's docs print it, or as it is written where it is no literal. */
        fun of(element: PsiElement): OptionValue =
            of(ElementLowering.lower(element), languageLevelFor(element)) ?: OptionValue(element.text, null)

        /** [node] as Phoenix's docs print it, with `inspect/1` and no charlists; `null` where it is no literal. */
        fun of(node: ElixirAst, level: ElixirLanguageLevel): OptionValue? =
            literalTerm(node)?.let { InspectTerm.inspect(it, level, Int.MAX_VALUE, charlistsAsLists = true) }
                ?.let { OptionValue(it, (node as? ElixirAst.Literal.Binary)?.bytes?.let(::decodeUtf8)) }
    }
}

/** A `slot` [call], the [nameElement] that writes the slot's [name], and what its block declares for the slot's own tag. */
class ComponentSlot(call: Call, name: String, nameElement: PsiElement, val declared: ComponentAttributes) : ComponentPart(call, name, nameElement)

private fun quotedName(element: PsiElement): String? = (element as? Quotable)?.let(::quotedAtomValue)

/** What is declared of a name looked up in a [ComponentAttributes]. */
sealed interface DeclaredName<out T> {
    /** The declaration [feature] takes: one that may not be one only where its rule takes what is uncertain. */
    fun takenBy(feature: Feature): T?

    data class Declared<T>(private val declaration: T) : DeclaredName<T> {
        override fun takenBy(feature: Feature): T = declaration
    }

    data object NotDeclared : DeclaredName<Nothing> {
        override fun takenBy(feature: Feature): Nothing? = null
    }

    /** Something that can't be read may declare it, or what looks like its [declaration] may not be one. */
    data class NotKnown<T>(private val declaration: T?) : DeclaredName<T> {
        override fun takenBy(feature: Feature): T? = declaration?.takeIf { feature.takesUncertain }
    }
}

/**
 * The [attributes] and [slots] the `attr`s and `slot`s of [statements], those pending above a function component's first
 * clause or in a `slot`'s block, declare, in source order; `null` where the statements can't be read. [clause] is that
 * first clause; a slot's have none.
 */
class ComponentAttributes private constructor(private val statements: List<Call>?, private val clause: Call? = null) {
    private val declarations = statements.orEmpty().mapNotNull(::declaration)

    val attributes: List<ComponentAttribute> =
        declarations.filter { it.macro == ATTR }.mapNotNull { declared(it) { name, element -> ComponentAttribute(it.call, name, element) } }

    val slots: List<ComponentSlot> =
        declarations.filter { it.macro == SLOT }
            .mapNotNull { declared(it) { name, element -> ComponentSlot(it.call, name, element, inBlock(it.call)) } }

    @RequiresReadLock
    fun attribute(name: String): DeclaredName<ComponentAttribute> = named(name, attributes)

    @RequiresReadLock
    fun slot(name: String): DeclaredName<ComponentSlot> = named(name, slots)

    /** Whether the docs of [call] list what is declared: those of the component's first clause do, where anything is. */
    fun isDocumentedAt(call: Call): Boolean = clause == call && (attributes.isNotEmpty() || slots.isNotEmpty())

    private fun <T : ComponentPart> named(name: String, all: List<T>): DeclaredName<T> {
        ThreadingAssertions.assertReadAccess()

        val found = all.firstOrNull { it.name == name }

        return when {
            found != null && declarations.single { it.call === found.call }.resolved -> DeclaredName.Declared(found)
            found != null || mayDeclareMore -> DeclaredName.NotKnown(found)
            else -> DeclaredName.NotDeclared
        }
    }

    /** Whether a statement may declare a name [attributes] and [slots] lack. */
    private val mayDeclareMore: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        statements == null ||
            declarations.any { !it.resolved || nameElement(it.call)?.let(::quotedName) == null } ||
            (statements - declarations.map(Declaring::call).toSet()).any(::mayDeclare)
    }

    /** An `attr` or `slot` [call], by its [macro], and whether it [resolved] to `Phoenix.Component`'s and no other macro. */
    private class Declaring(val call: Call, val macro: String, val resolved: Boolean)

    companion object {
        private const val ATTR = "attr"
        private const val SLOT = "slot"
        private const val ASSIGNS = "assigns"

        /** What a parameter that binds a variable writes it in: a match, a default and `var!`. */
        private val BINDING = setOf("=", "\\\\", "var!")
        private const val PHOENIX_COMPONENT = "Phoenix.Component"

        /** The modules whose macros are known to declare nothing, but for `Phoenix.Component`'s `attr` and `slot`. */
        private val DECLARING_NOTHING = setOf(KERNEL, KERNEL_SPECIAL_FORMS, PHOENIX_COMPONENT, "$PHOENIX_COMPONENT.Declarative")

        private val UNREAD = ComponentAttributes(null)

        private val DECLARED = HeldAnswer<ComponentAttributes>("org.elixir_lang.declaration.ComponentAttributes.of")

        /** What is declared for the function component [clause] is a clause of, whichever clause it is. */
        @RequiresReadLock
        fun of(clause: Call): ComponentAttributes {
            ThreadingAssertions.assertReadAccess()

            val name = componentName(clause) ?: return UNREAD
            val modular = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return UNREAD
            val pending = pendingByComponent(modular)[name]

            return DECLARED.of(pending?.clause ?: clause) { ComponentAttributes(pending?.statements.orEmpty(), pending?.clause) } ?: UNREAD
        }

        /**
         * Whether [clause] is a function component's: a runtime function of one argument, where one of its clauses binds
         * the argument to `assigns` or writes a `~H`, or an `attr` or `slot` is declared for it.
         */
        @RequiresReadLock
        fun isComponent(clause: Call): Boolean {
            ThreadingAssertions.assertReadAccess()

            val name = componentName(clause) ?: return false

            return isWrittenAsComponent(clause) ||
                CallDefinitionClause.enclosingModularMacroCall(clause)?.let { name in writtenAsComponents(it) } == true ||
                of(clause).let { it.attributes.isNotEmpty() || it.slots.isNotEmpty() }
        }

        private fun isWrittenAsComponent(clause: Call): Boolean =
            namesAssigns(CallDefinitionClause.head(clause)) || writesTemplate(clause)

        /** The names of the functions of one argument of [modular] with a clause that [isWrittenAsComponent]. */
        private fun writtenAsComponents(modular: Call): Set<String> =
            CachedValuesManager.getCachedValue(modular) {
                val names = CallDefinitionClause.modularChildCalls(modular).mapNotNullTo(HashSet()) { clause ->
                    ProgressManager.checkCanceled()

                    componentName(clause)?.takeIf { isWrittenAsComponent(clause) }
                }

                CachedValueProvider.Result.create(names.toSet(), modular.containingFile)
            }

        /**
         * Whether [declaration], which [element] makes, is a runtime function that takes one argument and is
         * written as a component ([isComponent]), or, where a macro's output [stored] its heads or no clause writes it, one
         * whose parameter is bound to `assigns`.
         */
        @RequiresReadLock
        fun isComponent(element: PsiElement, declaration: Declaration, stored: List<StoredHead>): Boolean {
            ThreadingAssertions.assertReadAccess()
            ProgressManager.checkCanceled()

            if (declaration.capabilities.compileTime || declaration.arity.arityInterval()?.contains(1) != true) return false
            if (stored.any { it.head.arguments?.singleOrNull()?.let(::bindsAssigns) == true }) return true

            return when (val declared = declaration.declared) {
                is Declared.Source -> when (declared.form) {
                    Form.CLAUSE -> element is Call && isComponent(element)
                    Form.DELEGATION -> namesAssigns(DeclaringForm.written(element, declaration))
                    Form.GENERATOR_EMBED, Form.EEX_FUNCTION_FROM ->
                        RecordedSignature.parameters(declaration.name, RecordedSignature.Clause(declared.form, element))?.singleOrNull() == ASSIGNS
                    Form.EXCEPTION, Form.CALLBACK -> false
                }
                // Not `Signature.of`, which reads the `.beam` for the arities of a head with defaults.
                is Declared.Compiled -> element is BeamCallDefinition &&
                    element.head.ifEmpty { element.parameters }.singleOrNull()
                        ?.split(" = ")?.any { it.substringBefore(" ") == ASSIGNS } == true
            }
        }

        private fun namesAssigns(head: PsiElement?): Boolean =
            head?.let(CallDefinitionHead::writtenParameters)?.singleOrNull()?.let(ElementLowering::lower)?.let(::bindsAssigns) == true

        private fun bindsAssigns(parameter: ElixirAst): Boolean =
            isVariableNamed(parameter, ASSIGNS) ||
                parameter is ElixirAst.Call && (parameter.callee as? ElixirAst.Literal.Atom)?.name in BINDING && parameter.arguments.orEmpty().any(::bindsAssigns)

        private fun writesTemplate(clause: Call): Boolean =
            PsiTreeUtil.findChildrenOfType(clause, Sigil::class.java).any { sigilLanguage(it) == HeexLanguage.INSTANCE }

        /** The name of the function [clause] is of, where it is a runtime function of one parameter. */
        private fun componentName(clause: Call): String? =
            clause.takeIf(::takesOneArgument)?.let { CallDefinitionClause.nameArityInterval(it, ResolveState.initial()) }?.name

        private fun takesOneArgument(clause: Call): Boolean =
            CallDefinitionClause.capabilities(clause)?.runtimeFunction == true && CallDefinitionClause.head(clause)?.let(::fullArity) == 1

        /** The attribute or slot [call] declares for [feature], where it is an `attr` or a `slot` and [feature] takes the `slot` whose block it is in. */
        @RequiresReadLock
        fun declaredBy(call: Call, feature: Feature): ComponentPart? {
            ThreadingAssertions.assertReadAccess()
            val alone = ComponentAttributes(listOf(call))
            val declared = alone.attributes.singleOrNull()?.let { alone.attribute(it.name) } ?: alone.slots.singleOrNull()?.let { alone.slot(it.name) }

            val part = declared?.takenBy(feature) ?: return null
            val slot = slotAround(call) ?: return part

            return part.takeIf { declaredBy(slot, feature) != null }
        }

        /**
         * The statements pending above the first clause of each function component of [modular], by its name. As
         * `Phoenix.Component.Declarative.__on_definition__/6` does, any definition ends what is pending, but for one with
         * a name that starts `__`, unless it is a component with a body.
         */
        private fun pendingByComponent(modular: Call): Map<String, Pending> =
            CachedValuesManager.getCachedValue(modular) {
                val byComponent = mutableMapOf<String, Pending>()
                var pending = mutableListOf<Call>()
                var end = -1

                for (statement in CallDefinitionClause.modularChildCalls(modular)) {
                    ProgressManager.checkCanceled()
                    // What a `slot`'s block writes is the slot's.
                    if (statement.textRange.startOffset < end) continue

                    if (CallDefinitionClause.`is`(statement)) {
                        val isComponent = takesOneArgument(statement)
                        val name = CallDefinitionClause.nameArityInterval(statement, ResolveState.initial())?.name
                        if (name?.startsWith("__") == true && !(isComponent && statement.body() != null)) continue
                        if (isComponent && name != null) byComponent.putIfAbsent(name, Pending(statement, pending))
                        pending = mutableListOf()
                    } else {
                        pending += statement
                        if (macroName(statement) == SLOT) end = statement.textRange.endOffset
                    }
                }

                CachedValueProvider.Result.create(byComponent.toMap(), modular.containingFile)
            }

        /** The [statements] pending above [clause]. */
        private class Pending(val clause: Call, val statements: List<Call>)

        private fun slotAround(call: Call): Call? = call.parentsOfType<Call>(withSelf = false).firstOrNull { macroName(it) == SLOT }

        private fun inBlock(slot: Call): ComponentAttributes = ComponentAttributes(CallDefinitionClause.blockChildCalls(slot))

        /** `attr` or `slot`, where [call] calls something of the name: `Phoenix.Component` itself writes `attr.(...)`, a function's call. */
        private fun macroName(call: Call): String? =
            (if (call is DotCall<*>) call.firstChild.firstChild?.text?.takeIf { isPhoenixComponents(call) } else call.functionName())
                ?.takeIf { it == ATTR || it == SLOT }

        /** Whether [call] is written in `Phoenix.Component`, which can't call macros it is still defining. */
        private fun isPhoenixComponents(call: Call): Boolean =
            (CallDefinitionClause.enclosingModularMacroCall(call) as? CanonicallyNamed)?.canonicalName() == PHOENIX_COMPONENT

        /** What [call] is where it is an `attr` or `slot`: `Phoenix.Component`'s, or one that names nothing found. */
        private fun declaration(call: Call): Declaring? {
            val macro = macroName(call) ?: return null
            if (call is DotCall<*>) return Declaring(call, macro, resolved = true)
            val (phoenixs, others) = called(call).partition { it.declaringModuleName() == PHOENIX_COMPONENT }
            if (phoenixs.isEmpty() && others.isNotEmpty()) return null

            return Declaring(call, macro, resolved = phoenixs.isNotEmpty() && others.none { it.candidate.declaration.capabilities.compileTime })
        }

        private fun called(call: Call): List<Found> =
            Callable.answer(call, false, Feature.COMPLETION).projection.filter { it.candidate.applicability.admitted }

        private fun <T> declared(declaration: Declaring, of: (String, PsiElement) -> T): T? {
            val element = nameElement(declaration.call) ?: return null

            return quotedName(element)?.let { of(it, element) }
        }

        private fun nameElement(call: Call): PsiElement? = call.finalArguments()?.firstOrNull()?.stripAccessExpressionAndParentheses()

        /** Whether [statement], no `attr` or `slot` itself, may write one: a macro's call, or that of nothing found. */
        private fun mayDeclare(statement: Call): Boolean {
            ProgressManager.checkCanceled()

            return when (statement) {
                is AtOperation, is AtUnqualifiedNoParenthesesCall<*>, is Operation, is DotCall<*> -> false
                else ->
                    if (UseMacro.`is`(statement)) {
                        mayInject(statement, mutableSetOf())
                    } else {
                        called(statement).let { found ->
                            found.isEmpty() || found.any { it.candidate.declaration.capabilities.compileTime && it.declaringModuleName() !in DECLARING_NOTHING }
                        }
                    }
            }
        }

        /**
         * Whether a `quote` in a module [use] names, or in one reached from there by the `use`s its `quote`s write, writes
         * an `attr` or `slot`, or one of those modules can't be read. One written by another macro, returned by another
         * module's function or built as a tuple isn't seen.
         */
        private fun mayInject(use: Call, visited: MutableSet<Call>): Boolean {
            val names = Alias.moduleNamesIn(use) ?: return true
            if (names.any { (it.stripAccessExpressionAndParentheses() as? Call)?.let(Unquote::`is`) == true }) return true
            val modulars = Alias.modularsNamedBy(use).filterIsInstance<Call>()

            return modulars.isEmpty() || modulars.filter(visited::add).any { modular ->
                PsiTreeUtil.findChildrenOfType(modular, Call::class.java).filter(QuoteMacro::`is`).any { quote ->
                    PsiTreeUtil.findChildrenOfType(quote, Call::class.java).any { call ->
                        ProgressManager.checkCanceled()

                        call.functionName().let { it == ATTR || it == SLOT } && (call.finalArity() ?: 0) > 0 ||
                            UseMacro.`is`(call) && mayInject(call, visited)
                    }
                }
            }
        }
    }
}
