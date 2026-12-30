package org.elixir_lang.declaration

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code_insight.RecordedSignature
import org.elixir_lang.expander.HeldAnswer
import org.elixir_lang.expander.isVariableNamed
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.injection.sigilLanguage
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.DotCall
import org.elixir_lang.psi.Quotable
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
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.reference.resolver.Callable
import org.elixir_lang.structure_view.element.CallDefinitionHead

/** An `attr` [call] and the [nameElement] that writes the attribute's [name]. */
class ComponentAttribute(val call: Call, val name: String, val nameElement: PsiElement)

/** A `slot` [call], the [nameElement] that writes the slot's [name], and what its block declares for the slot's own tag. */
class ComponentSlot(val call: Call, val name: String, val nameElement: PsiElement, val declared: ComponentAttributes)

/** What is declared of a name looked up in a [ComponentAttributes]. */
sealed interface DeclaredName<out T> {
    data class Declared<T>(val declaration: T) : DeclaredName<T>

    data object NotDeclared : DeclaredName<Nothing>

    /** Something that can't be read may declare it, or what looks like its declaration may not be one. */
    data object NotKnown : DeclaredName<Nothing>
}

/**
 * The [attributes] and [slots] the `attr`s and `slot`s of [statements], those pending above a function component's first
 * clause or in a `slot`'s block, declare, in source order; `null` where the statements can't be read.
 */
class ComponentAttributes private constructor(private val statements: List<Call>?) {
    private val declarations = statements.orEmpty().mapNotNull(::declaration)

    val attributes: List<ComponentAttribute> =
        declarations.filter { it.macro == ATTR }.mapNotNull { declared(it) { name, element -> ComponentAttribute(it.call, name, element) } }

    val slots: List<ComponentSlot> =
        declarations.filter { it.macro == SLOT }
            .mapNotNull { declared(it) { name, element -> ComponentSlot(it.call, name, element, inBlock(it.call)) } }

    @RequiresReadLock
    fun attribute(name: String): DeclaredName<ComponentAttribute> = named(name, attributes, ComponentAttribute::name, ComponentAttribute::call)

    @RequiresReadLock
    fun slot(name: String): DeclaredName<ComponentSlot> = named(name, slots, ComponentSlot::name, ComponentSlot::call)

    private fun <T> named(name: String, all: List<T>, nameOf: (T) -> String, callOf: (T) -> Call): DeclaredName<T> {
        ThreadingAssertions.assertReadAccess()

        val found = all.firstOrNull { nameOf(it) == name }

        return when {
            found != null && declarations.single { it.call === callOf(found) }.resolved -> DeclaredName.Declared(found)
            found != null || mayDeclareMore -> DeclaredName.NotKnown
            else -> DeclaredName.NotDeclared
        }
    }

    /** Whether a statement may declare a name [attributes] and [slots] lack. */
    private val mayDeclareMore: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        statements == null ||
            declarations.any { !it.resolved || nameElement(it.call)?.let(::quotedName) == null } ||
            (statements - declarations.map(Declaring::call).toSet()).any(::mayDeclare)
    }

    /** An `attr` or `slot` [call], by its [macro], and whether it [resolved] to `Phoenix.Component`'s. */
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

            return DECLARED.of(clause) { ComponentAttributes(pendingByComponent(modular)[name].orEmpty()) } ?: UNREAD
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

        /**
         * The statements pending above the first clause of each function component of [modular], by its name. As
         * `Phoenix.Component.Declarative.__on_definition__/6` does, any definition ends what is pending, but for one with
         * a name that starts `__`, unless it is a component with a body.
         */
        private fun pendingByComponent(modular: Call): Map<String, List<Call>> =
            CachedValuesManager.getCachedValue(modular) {
                val byComponent = mutableMapOf<String, List<Call>>()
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
                        if (isComponent && name != null) byComponent.putIfAbsent(name, pending)
                        pending = mutableListOf()
                    } else {
                        pending += statement
                        if (macroName(statement) == SLOT) end = statement.textRange.endOffset
                    }
                }

                CachedValueProvider.Result.create(byComponent.toMap(), modular.containingFile)
            }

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
            val modules = called(call).map(Found::declaringModuleName)

            return Declaring(call, macro, resolved = modules.isNotEmpty()).takeIf { modules.isEmpty() || PHOENIX_COMPONENT in modules }
        }

        private fun called(call: Call): List<Found> =
            Callable.answer(call, false, Feature.COMPLETION).projection.filter { it.candidate.applicability.admitted }

        private fun <T> declared(declaration: Declaring, of: (String, PsiElement) -> T): T? {
            val element = nameElement(declaration.call) ?: return null

            return quotedName(element)?.let { of(it, element) }
        }

        private fun nameElement(call: Call): PsiElement? = call.finalArguments()?.firstOrNull()?.stripAccessExpressionAndParentheses()

        private fun quotedName(element: PsiElement): String? = (element as? Quotable)?.let(::quotedAtomValue)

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
