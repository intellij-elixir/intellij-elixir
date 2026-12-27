package org.elixir_lang.code_insight

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.IOLib
import org.elixir_lang.Macro
import org.elixir_lang.Module
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.generatedArguments
import org.elixir_lang.beam.psi.BeamFileImpl
import org.elixir_lang.code.Identifier
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code.InspectTerm
import org.elixir_lang.debugger.stack_frame.value.Presentation
import org.elixir_lang.declaration.ClauseOrder
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.clauseOrder
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.fullArity
import org.elixir_lang.declaration.identity
import org.elixir_lang.declaration.mirroredIn
import org.elixir_lang.declaration.nameUnquotedHead
import org.elixir_lang.documentation.moduleAttributeValue
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.model.psi.config.Keys
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeReference
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeSymbol
import org.elixir_lang.model.psi.module_attribute.accumulates
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirStructOperation
import org.elixir_lang.psi.isDefaultArgument
import org.elixir_lang.psi.Exception as ElixirException
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.moduleAttributeAtom
import org.elixir_lang.psi.impl.moduleAttributeCall
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.writtenReference
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.toOtpErlangList

/**
 * The signature Elixir records for a function in its `Docs` chunk: [text] as `Code.fetch_docs` gives it, and each of
 * its [parameters] as text. [namesRecorded] is false for the stub, whose names the plugin made up where it does not know
 * the clauses Elixir names them from. [beamLanguage] is the language a `.beam`'s `Docs` chunk records as having written
 * the names, where they are read from one.
 */
class RecordedSignature(
    val parameters: List<String>,
    val text: String,
    val namesRecorded: Boolean,
    val beamLanguage: String? = null,
) {
    /**
     * One clause of a function, as [form] declares it at [head], the head `DeclaringForm.head` gives, defined at [order]
     * in its module. Where a macro's output injected it and nothing written names its parameters, [head] is only its
     * place, and [stored] the head Elixir stored for it.
     */
    data class Clause(
        val form: Form,
        val head: PsiElement,
        val order: ClauseOrder = ClauseOrder.at(head),
        val stored: ElixirAst.Call? = null,
    )

    companion object {
        /**
         * The signature Elixir records for [name] at the full [arity] in [module], a module's index name
         * (`Module.indexName`), from [clauses] taken in the order the module defines them, or `null` where it records
         * none: `Module.build_signature/2` over each clause's head, merged as `compile_doc` merges them, and printed as
         * `elixir_erl:signature_to_binary/3` prints it.
         */
        @RequiresReadLock
        fun of(module: String?, name: String, arity: Int, clauses: List<Clause>): RecordedSignature? =
            of(module, name, arity, clauses, defaults = emptyList())

        /** [of], the merge's parameters given the [defaults] at their positions, `null` where a parameter takes none. */
        @RequiresReadLock
        private fun of(module: String?, name: String, arity: Int, clauses: List<Clause>, defaults: List<String?>): RecordedSignature? {
            ThreadingAssertions.assertReadAccess()

            if (name == "__struct__" && arity == 0) {
                return module?.let { RecordedSignature(emptyList(), "%${Module.inspect(it)}{}", namesRecorded = true) }
            }

            // Merging a clause again changes nothing, so one that several calls inject counts only where it is first defined.
            val built = clauses.sortedBy(Clause::order).distinctBy { Triple(it.form, it.head, it.stored) }.map { built(module, name, it) }

            if (Built.Unknown in built) return null

            val parameters = built
                .filterIsInstance<Built.Recorded>()
                .map(Built.Recorded::parameters)
                .reduceOrNull { older, newer -> older.zip(newer).mapIndexed { i, (o, n) -> merged(o, n, i + 1) } }
                ?.mapIndexed { i, parameter -> defaults.getOrNull(i)?.let { Defaulted(parameter, it) } ?: parameter }
                ?: return null

            val text = when (name) {
                "__aliases__", "__block__" -> "$name(args)"
                "fn" ->
                    if (ElixirLanguageLevelResolver.isAvailable(ElixirLanguageFeature.DOCS_SIGNATURE_OF_FN_NAMES_CLAUSES, clauses.first().head)) {
                        "fn(clauses)"
                    } else {
                        "fn"
                    }
                "__CALLER__", "__DIR__", "__ENV__", "__MODULE__", "__STACKTRACE__", "%{}" -> name
                "%" -> "%struct{}"
                else -> printed(name, parameters, clauses.first().head)
            }

            return RecordedSignature(parameters.map(Parameter::text), text, namesRecorded = true)
        }

        /**
         * The signature Elixir records for the one definition [found] are finds of, at its [full] arity, in the module that
         * declares it, from each of its source clauses where that module defines it; `null` where a clause's head or place
         * is not known, as without them the merge's names are not. Where every head is placed, it is the [stub] in that case.
         */
        @RequiresReadLock
        fun of(found: List<Found>, full: Int): RecordedSignature? {
            val first = found.firstOrNull() ?: return null
            val name = first.candidate.declaration.name
            val module = first.declaringModuleName()
            if (found.all { it.head.placed }) {
                val clauses = found.flatMap { clauses(it, full) ?: return stub(name, full, first.element) }

                return of(module, name, full, clauses) ?: stub(name, full, first.element)
            }
            // A head with defaults is a find at each arity they add, but one clause of the function.
            val clauses = found
                .filter { it.candidate.declaration.declared is Declared.Source }
                .flatMap { clauses(it, full) ?: return null }
            val compiled = compiledHead(first, name, full)
                ?: return of(module, name, full, clauses)
            val written = clauses.filter { clause -> fullArity(clause.head) == full }
            val defaults = compiled.map(ParameterText::default)

            return of(module, name, full, written, defaults)
        }

        /**
         * [of] [found], the finds of one function in the copy of its module the first is in, and the definitions of its identity
         * among [replaced], what the source reports as replaced of the name in that copy, in the order the module defines
         * them: Elixir's merge names the parameters from the first clause, and an override replaces the clause a `use`
         * defined. A replaced find that [of] can't read as a clause leaves the signature as the held finds give it.
         */
        @RequiresReadLock
        fun ofOverridden(found: List<Found>, full: Int, replaced: List<Found>): RecordedSignature? {
            val identity = (found.firstOrNull() ?: return null).identity()

            // The clauses a macro's loop injects are equal finds, each of which gives every clause.
            return of(replaced.filter { it.identity() == identity && clauses(it, full) != null } + found.distinct(), full)
        }

        /**
         * [found] as clauses of the merge at [full] parameters, [of]'s and [ofOverridden]'s one reading of it, defined where
         * its place says: its written head, else its name-unquoted `def`, else each head Elixir stored for it, which also
         * names what an `unquote` in a written one gives; `null` where it has none of them that names its parameters, or no
         * place.
         */
        @RequiresReadLock
        private fun clauses(found: Found, full: Int): List<Clause>? {
            val form = (found.candidate.declaration.declared as? Declared.Source)?.form ?: return null
            val order = found.clauseOrder() ?: return null

            found.head.written
                ?.takeIf { found.stored.isEmpty() || parameters(it)?.any(::unquotes) != true }
                ?.let { return listOf(Clause(form, it, order)) }
            nameUnquoted(found.element, full, order)?.let { return listOf(it) }

            return found.stored
                .takeIf { heads -> heads.isNotEmpty() && heads.all { it.head.arguments.orEmpty().size == full } }
                ?.map { Clause(Form.CLAUSE, found.element, found.clauseOrder(it.placedBy) ?: return null, it.head) }
        }

        /**
         * The head the `.beam` whose decompiled mirror writes [found] keeps for [name] at the [full] arity, with its
         * defaults; `null` where [found] is written in no mirror, is only placed there, or the `.beam` keeps no head for it.
         */
        @RequiresReadLock
        private fun compiledHead(found: Found, name: String, full: Int): List<String>? {
            if (found.head.placed) return null
            val file = found.candidate.declaration.mirroredIn() ?: return null
            val module = BeamFileImpl.moduleOf(found.element.project, file) ?: return null

            return NameIndex.of(module).named(name).firstNotNullOfOrNull { definition ->
                definition.head.takeIf { it.isNotEmpty() && it.size == full }
            }
        }

        /**
         * [element] as a `def`-family clause written with only its name unquoted, at [arity] parameters, defined at [order];
         * `null` also where it writes an `unquote` among them, which leaves them unknown.
         */
        @RequiresReadLock
        private fun nameUnquoted(element: PsiElement, arity: Int, order: ClauseOrder): Clause? {
            val head = nameUnquotedHead(element)?.takeIf { fullArity(it) == arity } ?: return null

            return Clause(Form.CLAUSE, head, order).takeIf { parameters(head)?.none(::unquotes) == true }
        }

        /** The parameters [head] writes; `null` where it is no call. */
        private fun parameters(head: PsiElement): List<PsiElement>? =
            (CallDefinitionHead.strip(head) as? Call)?.let { CallDefinitionHead.parameters(it).orEmpty().toList() }

        /** [name] at [arity], declared [at], with the names `Macro.generate_arguments/2` gives, as a decompiled stub has them. */
        @RequiresReadLock
        private fun stub(name: String, arity: Int, at: PsiElement): RecordedSignature {
            val parameters = generatedArguments(arity).map { Variable(it, true) }

            return RecordedSignature(parameters.map(Parameter::text), printed(name, parameters, at), namesRecorded = false)
        }

        /**
         * The parameters Elixir names [name]'s one [clause] by, a form that writes no head, at whatever arity: at an
         * open one, those its bindings name before the tail.
         */
        @RequiresReadLock
        fun parameters(name: String, clause: Clause): List<String>? =
            (built(module = null, name, clause) as? Built.Recorded)?.parameters?.map(Parameter::text)

        /** `Module.build_signature/2` over [clause]'s head. */
        private fun built(module: String?, name: String, clause: Clause): Built {
            val simplified = clause.stored?.run { arguments.orEmpty().map(Simplifier(module, clause.head)::stored) } ?: when (clause.form) {
                Form.CLAUSE, Form.DELEGATION -> {
                    val parameters = parameters(clause.head).orEmpty()
                    if (parameters.any(::unquotes)) return Built.Unknown

                    parameters.map(Simplifier(module, clause.head)::argument)
                }
                Form.EXCEPTION -> return exception(name, clause.head as? Call)?.let(Built::Recorded) ?: Built.None
                Form.EEX_FUNCTION_FROM ->
                    (clause.head as? Call)?.let { eexFunctionFrom(Simplifier(module, it), it) } ?: return Built.Unknown
                Form.GENERATOR_EMBED ->
                    (clause.head as? Call)?.let(Declarations::embedParameters).orEmpty().map { Variable(it, false) }
                Form.CALLBACK -> return Built.None
            }

            return if (null in simplified) Built.Unknown else Built.Recorded(expandKeys(simplified.filterNotNull()))
        }

        /** Whether [parameter] holds an `unquote`: Elixir names the parameters it expands to, which its text is not. */
        private fun unquotes(parameter: PsiElement): Boolean =
            !PsiTreeUtil.processElements(parameter, Call::class.java) { Unquote.unquotedArgument(it) == null }

        /**
         * `defexception`'s `exception/1` takes `msg` where the struct has a `:message` field, else `args`, and its
         * `message/1`, defined only with that field, takes `exception`. Fields the plugin cannot read leave `message/1`
         * as the walk declares it, and `exception/1` as every struct defines it.
         */
        private fun exception(name: String, call: Call?): List<Parameter>? {
            val hasMessage = call?.finalArguments()?.singleOrNull()?.let(::fields)?.any { field ->
                field == MESSAGE || (field as? OtpErlangTuple)?.takeIf { it.arity() == 2 }?.elementAt(0) == MESSAGE
            }

            return when (name) {
                ElixirException.EXCEPTION.name -> listOf(Variable(if (hasMessage == true) "msg" else "args", false))
                ElixirException.MESSAGE.name ->
                    listOf(Variable(ElixirException.EXCEPTION.name, false)).takeUnless { hasMessage == false }
                else -> null
            }
        }

        /** The fields `defexception` is given as [fields], written or held by an `@name`, where they are a literal list. */
        private fun fields(fields: PsiElement): Array<OtpErlangObject>? {
            val written = (attributeValue(fields) ?: fields).stripAccessExpression()

            return ((written as? Quotable)?.quote() as? OtpErlangList)?.elements()
        }

        /** The macro's own `[:a, :b]` argument-name list, which no PSI head spells, each name read as a variable. */
        private fun eexFunctionFrom(simplifier: Simplifier, call: Call): List<Simplified>? =
            call.finalArguments()
                ?.let(Declarations::eexBindings)
                ?.first
                ?.map(simplifier::variableNamed)

        private val MESSAGE = OtpErlangAtom("message")
    }
}

/** What Elixir records for one clause's head. */
private sealed interface Built {
    data class Recorded(val parameters: List<Parameter>) : Built

    /** Its form records nothing. */
    data object None : Built

    /**
     * A parameter is named by a module the plugin cannot name, or written by an `unquote`, so what Elixir records is not
     * known.
     */
    data object Unknown : Built
}

/** A parameter of a recorded signature: a variable, or one with a default. Named already, so `expand_keys` keeps it. */
private sealed interface Parameter : Simplified {
    val text: String
}

/** A variable named [name]; [guessed] where the name is only Elixir's guess, which a later clause can replace. */
private data class Variable(val name: String, val guessed: Boolean) : Parameter {
    override val text: String get() = name
}

/** [left] with the default [default], as written. */
private data class Defaulted(val left: Parameter, val default: String) : Parameter {
    override val text: String get() = "${left.text} \\\\ $default"
}

/** A parameter as `simplify_arg` leaves it, before `expand_keys` names its keys: a [Parameter] where named already. */
private sealed interface Simplified {
    /** A name Elixir makes from what the argument is, numbered where it makes it more than once. */
    data class Key(val key: String) : Simplified

    /** [left] with [default]. */
    data class Default(val left: Simplified, val default: String) : Simplified
}

/** `simplify_var(var, Elixir)`: a leading `_` is dropped, and only a name with one is a guess. */
private fun variable(name: String): Simplified =
    if (name.startsWith("_")) Variable(namedBy(name), true) else Variable(name, false)

/** `simplify_var(var, nil)`: a leading `_` is dropped, but not from `_` itself. */
private fun namedBy(name: String): String = if (name == "_") name else name.removePrefix("_")

/** `expand_keys/3`: a key made once is its own name, and one made more often is numbered from 1 in order. */
private fun expandKeys(simplified: List<Simplified>): List<Parameter> {
    fun key(parameter: Simplified): String? =
        when (parameter) {
            is Simplified.Key -> parameter.key
            is Simplified.Default -> key(parameter.left)
            is Parameter -> null
        }

    val totals = simplified.mapNotNull(::key).groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()

    fun expanded(parameter: Simplified): Parameter =
        when (parameter) {
            is Parameter -> parameter
            is Simplified.Key -> {
                val key = parameter.key
                val nth = seen.merge(key, 1, Int::plus)!!

                Variable(if (totals.getValue(key) > 1) "$key$nth" else key, true)
            }
            is Simplified.Default -> Defaulted(expanded(parameter.left), parameter.default)
        }

    return simplified.map(::expanded)
}

/** `merge_signature/3` of an [older] clause's parameter at 1-based [position] with a [newer] one's. */
private fun merged(older: Parameter, newer: Parameter, position: Int): Parameter =
    when {
        older is Defaulted -> Defaulted(merged(older.left, newer, position), older.default)
        newer is Defaulted -> merged(older, newer.left, position)
        older is Variable && !older.guessed -> older
        newer is Variable && !newer.guessed -> newer
        older is Variable && newer is Variable && older.name == newer.name -> older
        else -> Variable("arg$position", true)
    }

/** `Code.quoted_to_algebra/2` of a call to [name] with [parameters], as `signature_to_binary` prints it at [at]'s language level. */
@RequiresReadLock
private fun printed(name: String, parameters: List<Parameter>, at: PsiElement): String {
    val operands = parameters.map { if (it is Defaulted) "(${it.text})" else it.text }
    val call = "$name(${parameters.joinToString(", ", transform = Parameter::text)})"
    val level = { ElixirLanguageLevelResolver.languageLevelFor(at) }

    return when (operands.size) {
        1 ->
            when {
                (name == "not" || name == "&") && !ElixirLanguageFeature.MACRO_TO_STRING_FORMATS.isSufficient(level()) -> call
                name == "not" -> "not ${operands[0]}"
                Identifier.unaryOperator(name, level) != null -> "$name${operands[0]}"
                else -> call
            }
        2 ->
            when {
                name == ".." -> "${operands[0]}..${operands[1]}"
                InspectAtom.isBinaryOperator(name, level) -> "${operands[0]} $name ${operands[1]}"
                else -> call
            }
        3 -> if (name == "..//" && InspectAtom.parsedAt(name, level)) "${operands[0]}..${operands[1]}//${operands[2]}" else call
        else -> call
    }
}

@RequiresReadLock
internal fun attributeValue(use: PsiElement): PsiElement? = attributeDeclaration(use)?.moduleAttributeValue()

/**
 * Where the attribute [use], an `@name` use, is set, or `null` where [use] is no `@name`, names none, may accumulate,
 * as its value is then every write, which the plugin does not gather, or reads a value set before any write it sees.
 */
@RequiresReadLock
internal fun attributeDeclaration(use: PsiElement): AtUnqualifiedNoParenthesesCall<*>? {
    val at = use.stripAccessExpression() as? AtOperation ?: return null
    val call = moduleAttributeCall(at) ?: return null
    val name = moduleAttributeAtom(at) ?: return null

    if (accumulates(name, ElixirLanguageLevelResolver.languageLevelFor(at))) return null

    return ModuleAttributeReference.resolveDeclaration(call)
        ?.takeUnless { ModuleAttributeReference.holds(it, use) || registeredToAccumulate(name, it, at) }
}

/**
 * Whether a `Module.register_attribute/3` call for the attribute [name] before [use], or one a `use` before it injects,
 * may accumulate it: once one does, a later one that does not leaves it accumulating.
 */
private fun registeredToAccumulate(name: String, write: PsiElement, use: PsiElement): Boolean {
    val attribute = "@$name"
    val offset = use.textOffset

    return ModuleAttributeSymbol.bodies(use, name, write)
        .flatMap(CallDefinitionClause::modularChildCalls)
        .any { call -> call.textOffset < offset && registers(call, use, attribute) }
}

/**
 * Whether a `Module.register_attribute/3` call [call] makes in its module, itself or one its `use` injects, walked from
 * [entrance], registers [attribute] so it may accumulate.
 */
private fun registers(call: Call, entrance: PsiElement, attribute: String): Boolean {
    fun registersToAccumulate(statement: Call): Boolean {
        val registration = Keys.pipedInto(statement) ?: statement

        return RegisterAttribute.`is`(registration) && RegisterAttribute.name(registration) == attribute && mayAccumulate(registration)
    }

    return if (Use.`is`(call)) {
        // Not the walk's answer: an applied module's copies are all walked, and the last answers.
        var matched = false
        Use.treeWalkUp(call, ResolveState.initial().put(ENTRANCE, entrance)) { element, _ ->
            if (element is Call && registersToAccumulate(element)) matched = true
            !matched
        }
        matched
    } else {
        registersToAccumulate(call)
    }
}

/**
 * Whether [registration], a `Module.register_attribute/3` call, may accumulate its attribute: its options are not a
 * literal keyword list whose `accumulate:`, where it has one, is `false`.
 */
private fun mayAccumulate(registration: Call): Boolean {
    val options = (registration.finalArguments()?.lastOrNull()?.stripAccessExpression() as? Quotable)
        ?.quote() as? OtpErlangList
        ?: return true
    val pairs = options.elements().map { element ->
        (element as? OtpErlangTuple)?.takeIf { it.arity() == 2 && it.elementAt(0) is OtpErlangAtom } ?: return true
    }
    val accumulate = pairs.firstOrNull { it.elementAt(0) == ACCUMULATE }?.elementAt(1)

    return accumulate != null && accumulate != OtpErlangAtom(false)
}

private val ACCUMULATE = OtpErlangAtom("accumulate")

/** `simplify_args/4` over one head's arguments, for a function in [module], at [head]'s language level. */
private class Simplifier(private val module: String?, head: PsiElement) {
    private val varBang = ElixirLanguageLevelResolver.isAvailable(ElixirLanguageFeature.DOCS_SIGNATURE_NAMES_VAR_BANG, head)

    /** The variable the atom [element] evaluates to names, as `EEx.function_from_string/5` makes one, else `arg`. */
    @RequiresReadLock
    fun variableNamed(element: PsiElement): Simplified =
        when (val stripped = element.stripAccessExpression()) {
            is ElixirAtom -> quotedAtomValue(stripped)
            is AtOperation -> attribute(stripped)?.atom
            else -> null
        }
            ?.let(::variable)
            ?: Simplified.Key("arg")

    /** `simplify_arg/3`, or `null` where it names the argument by a module the plugin cannot name. */
    fun argument(element: PsiElement): Simplified? {
        val stripped = element.stripAccessExpression()

        // Only a default's text is shown, so it is read from the PSI rather than quoted.
        if (stripped is Infix && stripped.isDefaultArgument()) {
            val left = stripped.leftOperand()?.let { argument(it) ?: return null } ?: Simplified.Key("arg")

            return Simplified.Default(left, stripped.rightOperand()?.let(::defaultText).orEmpty())
        }

        return argument((stripped as? Quotable)?.quote() ?: return Simplified.Key("arg"), stripped)
    }

    /** [argument], of a [parameter] Elixir stored. */
    fun stored(parameter: ElixirAst): Simplified? {
        // Given each node, it keeps a list of bytes, as the arguments of `1 + 2` are, a list, which the printer reads.
        val quoted = parameter.toOtp(onNode = { _, _ -> })
        if (!quoted.isCall("\\\\", 2)) return argument(quoted, stripped = null)
        val left = quoted.argument(0)?.let { argument(it, stripped = null) } ?: return null

        return Simplified.Default(left, ParameterText.normalised(Macro.toString(quoted.argument(1)!!)))
    }

    /** [argument], of one quoted as [quoted], which [stripped] writes, `null` where nothing does. */
    private fun argument(quoted: OtpErlangObject, stripped: PsiElement?): Simplified? {
        val variableName = quoted.variableName()

        return when {
            quoted.isCall("=", 2) ->
                (quoted.argument(0).variableName() ?: quoted.argument(1).variableName())
                    ?.let { Variable(namedBy(it), false) }
                    ?: Simplified.Key("arg")
            variableName != null -> variable(variableName)
            quoted.isCall("%", 2) -> structKey(stripped as? ElixirStructOperation, quoted.argument(0))?.let(Simplified::Key)
            quoted.isCall("%{}") -> Simplified.Key("map")
            quoted.isCall("@") -> Simplified.Key(stripped?.let(::attribute)?.key ?: "arg")
            varBang && quoted.isCall("var!") ->
                quoted.argument(0).variableName()?.let(::variable) ?: Simplified.Key("arg")
            else -> Simplified.Key(literal(quoted))
        }
    }

    /**
     * What `Macro.expand_once/2` makes of [use], an `@name` use: the value the attribute holds, where it is data the
     * plugin reads without evaluating code.
     */
    private fun attribute(use: PsiElement): Value? = attributeValue(use)?.let(::value)

    /** The value [element], written data, evaluates to: an alias names the module its `alias` gives it. */
    private fun value(element: PsiElement): Value? {
        val stripped = element.stripAccessExpression()
        val quoted = (stripped as? Quotable)?.quote() ?: return null
        val aliased = quoted.takeIf { it.isCall("__aliases__") }
            ?.let { ((stripped as? QualifiableAlias)?.writtenReference()?.resolve() as? CanonicallyNamed)?.canonicalName() }

        return aliased?.let(Module::atom)?.let(::atom) ?: value(quoted)
    }

    /**
     * The value [quoted] evaluates to, where it is data, with the term `Macro.escape/1` makes of it where the plugin
     * prints that as Elixir does. A container holding anything else has only its key. Elixir prints a float with its
     * digits grouped (`100_000.0`), a binary that is not UTF-8 as a string with escapes (`"\xFF"`), a non-empty map
     * with its keys sorted, and a struct with every field its module's compile gives it, so none of them has a term.
     * Nor has a list of integers that either Elixir or the plugin prints as a charlist, since they accept different
     * characters (`List.ascii_printable?/1`, `:io_lib.printable_list/1`). An alias that an `alias` can rename has no
     * term here either, as only [value] of its element reads the `alias`.
     */
    private fun value(quoted: OtpErlangObject): Value? =
        when {
            quoted is OtpErlangAtom -> atom(quoted.atomValue())
            quoted is OtpErlangLong -> Value(literal(quoted), quoted)
            quoted is OtpErlangBinary -> Value(literal(quoted), quoted.takeIf { Presentation.toUtf8String(it) != null })
            quoted is OtpErlangList -> {
                val elements = quoted.elements()
                val charlist = elements.isNotEmpty() && (IOLib.printableList(quoted) || InspectTerm.asciiPrintable(elements))

                Value(
                    literal(quoted),
                    elements.takeIf { quoted.lastTail == null && !charlist }?.map(::value)?.escaped()?.let(::OtpErlangList)
                )
            }
            quoted.isCall("-", 1) || quoted.isCall("+", 1) ->
                when (val number = quoted.argument(0)) {
                    is OtpErlangLong ->
                        value(OtpErlangLong(number.bigIntegerValue().let { if (quoted.isCall("-")) it.negate() else it }))
                    is OtpErlangDouble -> Value(literal(number), null)
                    else -> null
                }
            quoted.isCall("__MODULE__") -> module?.let(Module::atom)?.let(::atom) ?: UNNAMED_MODULE
            quoted.isCall("__aliases__") ->
                aliased(quoted as OtpErlangTuple)?.let { name ->
                    if (renamesNone(quoted)) atom(name) else Value("atom", null, name)
                } ?: UNNAMED_MODULE.takeIf { module == null && quoted.argument(0).isCall("__MODULE__") }
            quoted.isCall("%{}") -> Value("map", quoted.takeIf { it.arguments()?.isEmpty() == true })
            quoted.isCall("%", 2) -> Value("map", null)
            quoted.isCall("{}") ->
                Value(literal(quoted), quoted.arguments()?.map(::value)?.escaped()?.let { Macro.expr("{}", OtpErlangList(it)) })
            quoted is OtpErlangTuple && quoted.arity() == 2 ->
                Value(literal(quoted), quoted.elements().map(::value).escaped()?.let(::OtpErlangTuple))
            // A list of bytes is quoted as a string.
            quoted is OtpErlangString -> value(quoted.toOtpErlangList())
            quoted is OtpErlangDouble -> Value(literal(quoted), null)
            else -> null
        }

    /**
     * The atom naming the module [aliases], `__aliases__`, names as written: nested in the module after `__MODULE__`
     * where it starts with it, as `elixir_aliases:concat/1` composes it.
     */
    private fun aliased(aliases: OtpErlangTuple): String? {
        val segments = aliases.arguments() ?: return null
        val first = segments.first()
        val rest = segments.drop(1).map { (it as? OtpErlangAtom)?.atomValue() ?: return null }

        return when {
            first.isCall("__MODULE__") ->
                module?.let { if (rest.isEmpty()) it else Module.nest(it, Module.concat(rest)) }?.let(Module::atom)
            first !is OtpErlangAtom -> null
            // `Elixir.Foo` is written with the prefix it expands to.
            first.atomValue() == "Elixir" -> if (rest.isEmpty()) "Elixir" else Module.atom(Module.concat(rest))
            else -> Module.atom(Module.concat(listOf(first.atomValue()) + rest))
        }
    }

    /** Whether [aliases] starts where no `alias` renames it: `__MODULE__` or `Elixir`. */
    private fun renamesNone(aliases: OtpErlangTuple): Boolean =
        aliases.argument(0).let { it.isCall("__MODULE__") || (it as? OtpErlangAtom)?.atomValue() == "Elixir" }

    /** The value that is the atom [name]. */
    private fun atom(name: String): Value = OtpErlangAtom(name).let { Value(literal(it), it, name) }

    /**
     * `simplify_module_name/1` of the module `%left{}` names, `Macro.expand_once/2`'d, or `struct` where it is no module;
     * `null` where it is a module the plugin cannot name.
     */
    private fun structKey(struct: ElixirStructOperation?, left: OtpErlangObject?): String? {
        val value = when {
            left.isCall("@") -> struct?.matchedExpression?.let(::attribute)
            left.isCall("__aliases__") -> struct?.alias?.let(::value) ?: left?.let(::value)
            else -> left?.let(::value)
        }

        return if (value === UNNAMED_MODULE) null else value?.atom?.let(::moduleKey) ?: "struct"
    }

    /** A default as written, on one line, with each attribute replaced by its value where the plugin prints it. */
    private fun defaultText(default: PsiElement): String {
        val start = default.textRange.startOffset
        val replacements = PsiTreeUtil.findChildrenOfAnyType(default, false, AtOperation::class.java)
            .mapNotNull { at -> attribute(at)?.escaped?.let { at.textRange to Macro.toString(it) } }
            .sortedByDescending { (range, _) -> range.startOffset }
        val text = StringBuilder(default.text)

        for ((range, value) in replacements) {
            text.replace(range.startOffset - start, range.endOffset - start, value)
        }

        return ParameterText.normalised(text.toString())
    }
}

/**
 * A value Elixir evaluates written data to: `simplify_arg/3`'s [key] for it, the term `Macro.escape/1` makes of it
 * where the plugin prints that as Elixir does, and the [atom] it is, where it is one.
 */
private class Value(val key: String, val escaped: OtpErlangObject?, val atom: String? = null)

/** `__MODULE__`, or an alias nested in it, where the module a head is in is not known, as in a `quote`: an atom with no name. */
private val UNNAMED_MODULE = Value("atom", null)

/** The values' escaped terms, where every one has its term. */
private fun List<Value?>.escaped(): Array<OtpErlangObject>? = map { it?.escaped ?: return null }.toTypedArray()

/** `simplify_module_name/1` of the atom [name]: an Elixir module's last segment underscored, else the atom itself. */
private fun moduleKey(name: String): String =
    if (name.startsWith("Elixir.")) underscore(name.substringAfterLast('.')) else name

/** `simplify_arg/3`'s last clauses: what a literal is, by its type, else `arg`. */
private fun literal(quoted: OtpErlangObject): String =
    when (quoted) {
        is OtpErlangLong -> "int"
        is OtpErlangAtom -> if (quoted.atomValue() == "true" || quoted.atomValue() == "false") "bool" else "atom"
        is OtpErlangList, is OtpErlangString -> "list"
        is OtpErlangDouble -> "float"
        is OtpErlangBinary -> "binary"
        else -> "arg"
    }

/** Whether this is `{name, meta, args}`, with [arity] arguments where given; `__MODULE__` has a context, not a list. */
private fun OtpErlangObject?.isCall(name: String, arity: Int? = null): Boolean =
    this is OtpErlangTuple && Macro.isExpression(this) && (elementAt(0) as? OtpErlangAtom)?.atomValue() == name &&
        if (Macro.isLocalCall(this)) {
            arity == null || Macro.callArguments(this).arity() == arity
        } else {
            arity == null && name == "__MODULE__" && elementAt(2) is OtpErlangAtom
        }

private fun OtpErlangObject?.arguments(): Array<OtpErlangObject>? =
    (this as? OtpErlangTuple)?.takeIf(Macro::isLocalCall)?.let(Macro::callArguments)?.elements()

private fun OtpErlangObject?.argument(index: Int): OtpErlangObject? = arguments()?.getOrNull(index)

/** The name of `{name, meta, context}`, a variable. */
private fun OtpErlangObject?.variableName(): String? =
    ((this as? OtpErlangTuple)?.takeIf(Macro::isVariable)?.elementAt(0) as? OtpErlangAtom)?.atomValue()

/**
 * `Macro.underscore/1` of one segment. Elixir walks bytes, but it tests each only against ASCII, which no byte of a
 * multi-byte character is, so walking characters gives the same text.
 */
private fun underscore(segment: String): String {
    fun Char.upper() = this in 'A'..'Z'
    fun Char.lower() = if (upper()) this + 32 else this

    if (segment.isEmpty()) return ""

    val out = StringBuilder().append(segment[0].lower())
    var prev = segment[0]
    var i = 1

    while (i < segment.length) {
        val h = segment[i]
        val t = segment.getOrNull(i + 1)

        when {
            h.upper() && t != null && !t.upper() && t !in '0'..'9' && t != '.' && t != '_' -> {
                out.append('_').append(h.lower()).append(t)
                prev = t
                i += 2
            }
            h.upper() && !prev.upper() && prev != '_' -> {
                out.append('_').append(h.lower())
                prev = h
                i++
            }
            else -> {
                out.append(h.lower())
                prev = h
                i++
            }
        }
    }

    return out.toString()
}
