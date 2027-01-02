package org.elixir_lang.expander.interpreter

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangBitstr
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.ericsson.otp.erlang.OtpOutputStream
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.expander.Around
import org.elixir_lang.expander.Assumptions
import org.elixir_lang.expander.CompiledClause
import org.elixir_lang.expander.Compiling
import org.elixir_lang.expander.ConfigRead
import org.elixir_lang.expander.DefinitionTable
import org.elixir_lang.expander.Dispatch
import org.elixir_lang.expander.Effect
import org.elixir_lang.expander.Env
import org.elixir_lang.expander.ExState
import org.elixir_lang.expander.Expansion
import org.elixir_lang.expander.FileReader
import org.elixir_lang.expander.Linify
import org.elixir_lang.expander.LinifyClause
import org.elixir_lang.expander.LinifyRight
import org.elixir_lang.expander.MacroExpanded
import org.elixir_lang.expander.ModuleClauses
import org.elixir_lang.expander.ModuleClauses.Dispatched
import org.elixir_lang.expander.ModuleEffects
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.NESTS_TOO_DEEPLY
import org.elixir_lang.expander.Place
import org.elixir_lang.expander.ReachedAs
import org.elixir_lang.expander.Reaching
import org.elixir_lang.expander.RescueHead
import org.elixir_lang.expander.Run
import org.elixir_lang.expander.RunState
import org.elixir_lang.expander.Summary
import org.elixir_lang.expander.Warning
import org.elixir_lang.expander.Written
import org.elixir_lang.expander.buildsThreeTuple
import org.elixir_lang.expander.children
import org.elixir_lang.expander.compilingKnown
import org.elixir_lang.expander.createdModule
import org.elixir_lang.expander.inheriting
import org.elixir_lang.expander.givenAt
import org.elixir_lang.expander.interpreter.RowResult.Answered
import org.elixir_lang.expander.interpreter.RowResult.RunsClauses
import org.elixir_lang.expander.isBitstringGenerator
import org.elixir_lang.expander.isEmptyBlock
import org.elixir_lang.expander.isCall
import org.elixir_lang.expander.isListGenerator
import org.elixir_lang.expander.isMap
import org.elixir_lang.expander.isNamedCall
import org.elixir_lang.expander.isTrueAt
import org.elixir_lang.expander.isUnderscore
import org.elixir_lang.expander.isVariable
import org.elixir_lang.expander.isVariableNamed
import org.elixir_lang.expander.keyOf
import org.elixir_lang.expander.lastStatement
import org.elixir_lang.expander.lineOf
import org.elixir_lang.expander.linifyWithContextCounter
import org.elixir_lang.expander.macroEnv
import org.elixir_lang.expander.macroExpand
import org.elixir_lang.expander.macroExpandOnce
import org.elixir_lang.expander.mapUpdate
import org.elixir_lang.expander.metaValue
import org.elixir_lang.expander.orGuards
import org.elixir_lang.expander.rebuilt
import org.elixir_lang.expander.rescueHead
import org.elixir_lang.expander.returnsBooleanCall
import org.elixir_lang.expander.stopGeneratedMarks
import org.elixir_lang.expander.unfollowed
import org.elixir_lang.expander.unlessTooDeep
import org.elixir_lang.expander.unlessTooDeepToRun
import org.elixir_lang.expander.whenArguments
import org.elixir_lang.expander.withFunction
import org.elixir_lang.language_level.ElixirLanguageFeature.EVAL_ENV_KEEPS_CONTEXT_MODULES
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADKEY
import org.elixir_lang.language_level.ElixirLanguageFeature.FN_CLAUSE_ERROR_IS_FUNCTION_CLAUSE
import org.elixir_lang.language_level.ElixirLanguageFeature.MAP_UPDATE_RAISES_WHERE_DISCARDED
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADMAP
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUE_EXCEPTION_KEY_PRESENT
import org.elixir_lang.language_level.ElixirLanguageFeature.RESCUE_LIST_STACKTRACE_FOR_ANY
import org.elixir_lang.language_level.ElixirLanguageFeature.STRUCT_UPDATE_IS_MAP_UPDATE
import org.elixir_lang.language_level.ElixirLanguageFeature.WITH_ELSE_CLAUSE_ERROR
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.lowering.ParserOptions
import org.elixir_lang.psi.Import.Term
import java.util.Collections
import java.util.IdentityHashMap

/** A call of a macro with no summary, answered by evaluating the macro's clauses. */
internal object Interpreter {
    /** The summary of [node], which dispatches as [dispatch], from its macro's clauses, or why they decline it. */
    fun summary(
        dispatch: Dispatch,
        node: ElixirAst.Call,
        state: ExState,
        env: Env,
        run: Run,
    ): Interpreted {
        val output = declining(run) {
            try {
                run.unlessTooDeepToRun(node, env.module, { return Interpreted.Refused(NESTS_TOO_DEEPLY) }) {
                    // A macro's code runs where its call expands, inside no `try` that is running.
                    val outer = run.catching

                    run.catching = 0
                    try {
                        Evaluation(node, state, env, run, isMacro = true).output(dispatch, node.arguments.orEmpty())
                    } finally {
                        run.catching = outer
                    }
                }
            } catch (declined: Declined) {
                val reason = declined.described()

                // The macro's code ran where the expander lost it.
                run.unfollowed { Written(node, reason, env.module) }
                return Interpreted.Refused(reason)
            }
        }

        return Interpreted.Summarised(object : Summary.Rewrite() {
            override fun output(dispatch: Dispatch, node: ElixirAst.Call, state: ExState, env: Env, run: Run) = output
        })
    }

    /**
     * [node], code of a module body or of the file's top level, run where the body runs it, from the variables [values]
     * holds, which it binds into. Code that nests too deeply for the thread's stack [declinesTooDeep], or its overflow
     * escapes to the walk, which stops at the unit running it.
     */
    fun body(
        node: ElixirAst,
        values: HashMap<Binding, OtpErlangObject>,
        state: ExState,
        env: Env,
        run: Run,
        declinesTooDeep: Boolean,
        use: ValueUse = ValueUse.READ,
    ): Evaluated =
        evaluated(node, state, env, run, declinesTooDeep) { evaluation ->
            evaluation.using(use) { evaluation.eval(run.bodyTree(node), Frame(run.bodyClauses(env.module), values)) }
        }

    /**
     * [pattern], of a match in a module body or the file's top level whose right side declined holding [holds]: each
     * variable it binds, binding into [values], holds them too.
     */
    fun bindDeclined(pattern: ElixirAst, holds: List<OtpErlangObject>, values: HashMap<Binding, OtpErlangObject>, env: Env, run: Run) {
        Frame(run.bodyClauses(env.module), values).bindEach(listOf(run.bodyTree(pattern)), unknownOf(holds))
    }

    /**
     * [patterns], of an `fn` in [module]'s body, or the file's top level where that is `null`, that no call has run:
     * each variable they bind that [values] doesn't hold isn't known.
     */
    fun bindUncalled(patterns: List<ElixirAst>, values: HashMap<Binding, OtpErlangObject>, module: String?, run: Run) {
        Frame(run.bodyClauses(module), values).bindUnknownOf(patterns.map(run::bodyTree), ModuleUnknown)
    }

    /**
     * [pattern], of the match [node] in a module body or the file's top level, matched against [value], binding into
     * [values].
     */
    fun bind(
        pattern: ElixirAst,
        value: OtpErlangObject,
        node: ElixirAst,
        values: HashMap<Binding, OtpErlangObject>,
        state: ExState,
        env: Env,
        run: Run,
    ): Evaluated =
        evaluated(node, state, env, run) { evaluation ->
            evaluation.bind(run.bodyTree(pattern), value, Frame(run.bodyClauses(env.module), values))
        }

    /**
     * `elixir_quote:[function]/n` of [args], the run-time helper the escape of a definition at [node] calls for a splice
     * or an unquoted call name.
     */
    fun quoteHelper(function: String, args: List<OtpErlangObject>, node: ElixirAst, state: ExState, env: Env, run: Run): Evaluated =
        evaluated(node, state, env, run) { evaluation -> evaluation.remote(atom("elixir_quote"), function, args) }

    /**
     * `module:function(env, kind, name, args, guards, body)`, an `@on_definition` callback of the definition at [node]
     * that [env]'s function names, given its head's [args] and [guards] and its [body].
     */
    fun onDefinition(
        module: String,
        function: String,
        kind: String,
        args: List<ElixirAst>,
        guards: List<ElixirAst>,
        body: ElixirAst?,
        node: ElixirAst,
        env: Env,
        run: Run,
    ): Evaluated =
        evaluated(node, ExState.empty(run.level), env, run) { evaluation ->
            evaluation.onDefinition(module, function, kind, args, guards, body)
        }

    /** [value] of [node]'s evaluation, which [declinesTooDeep] where it overflows the thread's stack, else lets the overflow escape. */
    private fun evaluated(
        node: ElixirAst,
        state: ExState,
        env: Env,
        run: Run,
        declinesTooDeep: Boolean = true,
        value: (Evaluation) -> OtpErlangObject,
    ): Evaluated =
        declining(run) { evaluatedIn(Evaluation(node, state, env, run), declinesTooDeep, value) }

    /** [block], recording what the calls that decline in it are given ([Run.declinedGiven]) unless an outer one does. */
    private inline fun <T> declining(run: Run, block: () -> T): T {
        val outermost = run.declinedGiven == null
        if (outermost) run.declinedGiven = Given()

        try {
            return block()
        } finally {
            if (outermost) run.declinedGiven = null
        }
    }

    private fun evaluatedIn(evaluation: Evaluation, declinesTooDeep: Boolean, value: (Evaluation) -> OtpErlangObject): Evaluated {
        return try {
            if (declinesTooDeep) {
                // Where the stack overflows, which calls were given what isn't known.
                evaluation.run.unlessTooDeep({
                    evaluation.run.declinedCodeRan()

                    Evaluated.Declined(Given().apply { all() }, declined = Declined(NESTS_TOO_DEEPLY))
                }) {
                    Evaluated.Value(value(evaluation))
                }
            } else {
                Evaluated.Value(value(evaluation))
            }
        } catch (declined: Declined) {
            evaluation.run.declinedCodeRan()

            Evaluated.Declined(declined)
        } catch (thrown: Thrown) {
            val exception = orOnDecline(null) { thrown.takeIf { it.kind == "error" }?.let(evaluation::exceptionModule) }

            Evaluated.Raised(exception, thrown)
        }
    }
}

/** What [Interpreter.summary] gives. */
internal sealed interface Interpreted {
    class Summarised(val summary: Summary) : Interpreted

    /** The macro's clauses declined, for [reason] ([Declined.described]). */
    class Refused(val reason: String) : Interpreted
}

/** What running a module body's code gives. */
internal sealed interface Evaluated {
    data class Value(val value: OtpErlangObject) : Evaluated

    /**
     * It raises [exception], or throws, exits or raises an exception that isn't known where that is `null`.
     *
     * @property thrown the raise as the evaluator ran it
     */
    data class Raised(val exception: String?, val thrown: Thrown) : Evaluated

    /**
     * The evaluator declined it, in calls [given] the modules being compiled they may have written. The value it didn't
     * give may hold what [holds] does ([Declined.holds][org.elixir_lang.expander.interpreter.Declined.holds]).
     *
     * @property declined the decline as the evaluator threw it, where it did: code after it may have [Declined.ended] it
     */
    class Declined(
        val given: Given,
        val holds: List<OtpErlangObject> = emptyList(),
        val declined: org.elixir_lang.expander.interpreter.Declined? = null,
    ) : Evaluated {
        /** [declined] as the evaluator threw it. */
        constructor(declined: org.elixir_lang.expander.interpreter.Declined) : this(declined.given, declined.holds, declined)
    }
}

/**
 * A raise the walk follows: as the evaluator ran it ([thrown]), which a `try`'s clauses are checked against, or else
 * by the [exception] Elixir raises for a unit's error; `null` where it isn't known.
 */
internal class Raise(val thrown: Thrown? = null, val exception: String? = null) {
    /** Whether the raise is known: as the evaluator ran it, or by its [exception]. */
    val known get() = thrown != null || exception != null
}

/**
 * A [raise] the walk follows, passing out of the code the evaluator runs: a `try`'s `after` runs as it passes, through
 * [aside].
 */
internal abstract class Passing(var raise: Raise) : RuntimeException(null, null, false, false) {
    /** Runs [after], code Elixir runs while the raise passes, as the walk runs code before the raise. */
    abstract fun aside(after: () -> Unit)

    /** Puts back what the raise ended, where a `try` rescues or catches it. */
    abstract fun caught()

    /** The declines of the `after`s run as it passed: a `try` that takes it declines with them. */
    var declined: Declined? = null

    /** [ask], whose decline ends the code in the raise's place. */
    inline fun <T> unlessDeclined(ask: () -> T): T =
        try {
            ask()
        } catch (declined: Declined) {
            caught()
            throw declined
        }
}

/**
 * A variable as a [Frame] binds it: the version its expansion gave it, which `elixir_erl_var` keys it by alone, using its
 * name only to spell a new Erlang variable.
 */
internal data class Binding(val version: Int)

/**
 * `__STACKTRACE__`, which `elixir_erl_try` binds as a variable in a `rescue` or `catch` clause, so a unit the walk runs
 * from a clause's bindings reads it. No expansion gives a variable a negative version.
 */
private val STACKTRACE = Binding(-1)

/**
 * The variables a pattern binds, held until all of it matches. [fresh] where its construct binds them afresh, as an
 * Erlang fun head and generator do, rather than matching a version already bound.
 */
internal class PatternBindings(val fresh: Boolean) {
    val vars = HashMap<Binding, OtpErlangObject>()
}

/**
 * The bindings of one clause of [module]'s, the stacktrace a `rescue` or `catch` body reads among them; [compiled] is the
 * debug info clause being run, where it is one.
 */
internal class Frame(
    val module: ModuleClauses,
    val vars: HashMap<Binding, OtpErlangObject> = HashMap(),
    val guard: Boolean = false,
    val compiled: CompiledClause? = null,
) {
    val source get() = module.source == ModuleClauses.Source.SOURCE

    /** The stacktrace a `rescue` or `catch` body reads, `null` outside one. */
    val stacktrace: OtpErlangObject? get() = vars[STACKTRACE]

    /**
     * [node]'s binding, at the version its expansion gave it: from `Dbgi`, the `version:` in its metadata; from source,
     * the version its expansion recorded. `null` where it has none.
     */
    fun binding(node: ElixirAst): Binding? {
        val version = if (source) {
            module.dispatches.versionOf(node)
        } else {
            (metaValue(node.meta, "version") as? Meta.Value.Integer)?.value?.toInt()
        }

        return version?.let(::Binding)
    }

    /**
     * Binds each variable [patterns] bind, but those already bound, to [value], a value that isn't known: none where it
     * came from no module being compiled ([UnknownValue.fromNoModule]).
     */
    fun bindEach(patterns: List<ElixirAst>, value: UnknownValue) {
        if (!value.fromNoModule) bindUnknown(patterns, value)
    }

    /**
     * Binds each variable [patterns] bind, but those already bound, to [value], a value that isn't known, [Unknown]
     * included, as an arm that may be taken reads them.
     */
    private fun bindUnknown(patterns: List<ElixirAst>, value: UnknownValue) = eachBinding(patterns) { vars.putIfAbsent(it, value) }

    /** Unbinds each variable [patterns] bind, as a construct that binds them afresh does before it binds them. */
    fun unbind(patterns: List<ElixirAst>) = eachBinding(patterns) { vars.remove(it) }

    /** [action] on the binding of each variable [patterns] bind. */
    private inline fun eachBinding(patterns: List<ElixirAst>, action: (Binding) -> Unit) =
        eachVariable(patterns) { variable, pinned -> if (!pinned) binding(variable)?.let(action) }

    /** [action] on each variable [patterns] bind or `^` pins, but `_`. */
    inline fun eachVariable(patterns: List<ElixirAst>, action: (variable: ElixirAst, pinned: Boolean) -> Unit) {
        val pending = ArrayDeque(patterns)

        while (pending.isNotEmpty()) {
            ProgressManager.checkCanceled()

            val node = pending.removeLast()

            when {
                isVariable(node) -> if (!isUnderscore(node)) action(node, false)
                isCall(node, "^", 1) -> {
                    val pinned = (node as ElixirAst.Call).arguments!!.single()

                    if (isVariable(pinned)) action(pinned, true)
                }
                // A segment's type and size bind nothing.
                isCall(node, "::", 2) -> pending.add((node as ElixirAst.Call).arguments!!.first())
                else -> pending.addAll(children(node))
            }
        }
    }

    /** Binds each variable [patterns] bind, but those already bound, to what isn't known of [value] ([unknownOf]). */
    fun bindUnknownOf(patterns: List<ElixirAst>, value: OtpErlangObject) = bindUnknown(patterns, unknownOf(listOf(value)))

    /** A copy binding each variable [patterns] bind afresh to what isn't known of [value], as a generator over it does. */
    fun boundAfresh(patterns: List<ElixirAst>, value: OtpErlangObject): Frame =
        copy().apply {
            val unknown = unknownOf(listOf(value))

            eachBinding(patterns) { vars[it] = unknown }
        }

    fun copy() = Frame(module, HashMap(vars), guard, compiled)

    /** A copy in which a `rescue` or `catch` body reads [stacktrace]. */
    fun copy(stacktrace: OtpErlangObject) = copy().apply { vars[STACKTRACE] = stacktrace }

    /** This frame's bindings, read as a guard reads them. */
    fun guarded() = Frame(module, vars, true, compiled)
}

/**
 * Whether the code being evaluated has its value read, as the Erlang compiler sees it, which before
 * [MAP_UPDATE_RAISES_WHERE_DISCARDED] drops a map update whose value is discarded.
 */
internal enum class ValueUse {
    /** Something reads the value: an argument, a function's result, or what a value that is read holds. */
    READ,

    /** Nothing reads the value: an expression before a block's last, or what a value that is discarded holds. */
    DISCARDED,

    /** Whether anything reads the value isn't known: a variable binds it, or a form in discarded code holds it. */
    UNKNOWN,
    ;

    /** The use of [expression], one of a block's with this use whose last is [last]: each before the last is discarded. */
    fun ofExpression(expression: ElixirAst, last: ElixirAst?): ValueUse = if (expression === last) this else DISCARDED

    /**
     * The use of what [node] is given where [node]'s own use is this: a list's, a tuple's, a map's and a match's right
     * side's are its own, but a discarded match binds a variable whose reads aren't known, and what any other form is
     * given is read where its value is.
     */
    fun ofPartsOf(node: ElixirAst): ValueUse =
        when {
            isCall(node, "=", 2) -> if (this == DISCARDED && !isUnderscore((node as ElixirAst.Call).arguments!![0])) UNKNOWN else this
            node is ElixirAst.ListNode || node is ElixirAst.Tuple || isNamedCall(node, "{}") || isMap(node) -> this
            this == READ -> READ
            else -> UNKNOWN
        }

    /** The use of [part], one of what [node] is given: the map a map update updates is read, else it is [ofPartsOf]'s. */
    fun ofPart(node: ElixirAst, part: ElixirAst): ValueUse =
        if (isMap(node) && mapUpdate(node as ElixirAst.Call)?.arguments?.first() === part) READ else ofPartsOf(node)
}

/** An evaluation of code at [call]: a macro's clauses for its call where it [isMacro], or a module body's own code. */
internal class Evaluation(
    val call: ElixirAst,
    private val state: ExState,
    private val env: Env,
    val run: Run,
    private val isMacro: Boolean = false,
) {
    /** This code as what reads a file; `null` where no module's body is running. */
    fun fileReader(): FileReader? =
        run.body?.let { FileReader(it, env, call.meta.origin) }
            ?.also { run.unparsed.getOrPut(it.module to it.call, ::ArrayList) += it }

    /** This code parses Elixir, or splits a template's text to compile it: it is the [FileReader.parser] of what was read at [call] before. */
    fun parses() {
        val parser = if (isMacro) FileReader.Parser.MACRO else FileReader.Parser.BODY

        run.body?.let { run.unparsed.remove(it to call.meta.origin) }?.forEach { it.parser = parser }
    }

    /** Each term made from an argument's node, so the output keeps the nodes the macro passed through. */
    private val nodes = IdentityHashMap<OtpErlangObject, ElixirAst>()

    /** Each `{form, meta, args}` node the clauses built, by identity, to the place of the node that built it. */
    private val places = IdentityHashMap<OtpErlangObject, Place>()

    /**
     * Each metadata entry, by identity, to the place of the first node built around it, and that node's build order: an
     * argument's, first, to its node's.
     */
    private val metaPlaces = IdentityHashMap<OtpErlangObject, IndexedValue<Place>>()

    /** The `{M, F, Arity, []}` of each call being evaluated, innermost first. */
    private val stack = ArrayDeque<OtpErlangTuple>()

    /** The calls being evaluated, innermost last: a unit reached in one is reached in the last ([Run.reachedBy]). */
    private val evaluating = ArrayDeque<ElixirAst.Call>()

    val natives = Natives(this)

    /** Whether the value of the code being evaluated is read. */
    private var use = ValueUse.READ

    /**
     * Whether the evaluator went on past code that declined, a part of a value, a check before its other parts or a
     * loop's iteration, which Elixir may have left by a raise, throw or exit, so the code run after it may not run in
     * Elixir. A unit's evaluations start from the evaluation that reached it ([ReachedAs.pastDecline]).
     */
    private var wentOnPastDecline = run.reachedAs?.pastDecline == true

    /**
     * The evaluator goes on past code that declined ([wentOnPastDecline]), whose effects aren't known: whether it had any,
     * as nothing is in doubt where it had none.
     */
    private fun goingOnPastDecline(): Boolean = run.declinedCodeRan().also { if (it) wentOnPastDecline = true }

    /** [block], evaluated as code whose value has [use]. */
    internal inline fun <T> using(use: ValueUse, block: () -> T): T {
        val outer = this.use
        this.use = use

        try {
            return block()
        } finally {
            this.use = outer
        }
    }

    /** The module whose code is evaluated, its body's or the macro's caller's, or `null` at the file's top level. */
    val module: String? get() = env.module

    /**
     * [module], being compiled, where its table and attributes are Elixir's here: as the walk has them
     * ([compilingKnown]), and where no call declined in the code being run may have written it since
     * ([Run.declinedGiven]).
     */
    internal fun compilingKnown(module: String): Compiling? =
        run.compilingKnown(module)?.takeUnless { run.declinedGiven?.contains(module) == true }

    /** [declined], whose call [gives] the modules being compiled it may have written, which reads then don't know. */
    private inline fun gave(declined: Declined, gives: Given.() -> Unit): Declined {
        declined.given.gives()
        if (run.unfinished.changedNothing()) return declined

        declined.given.attributes.forEach { (module, names) -> run.compiling[module]?.attributes?.markUnknown(*names.toTypedArray()) }
        run.declinedGiven?.add(declined.given)

        return declined
    }

    private val bits = Bits(this)

    /** Each env's term, so the env a callback is given, when it equals its caller's, is `__CALLER__`. */
    private val envs = HashMap<Env, OtpErlangObject>()

    /** `__CALLER__`, one term, so `Macro.expand/2` knows the env it is given. */
    private val caller by lazy { envOf(env) }

    /** Records an `IO.warn` of [message] as the warning of the call being evaluated. */
    fun warn(message: String, stacktrace: OtpErlangObject?) {
        run.warn(Warning.Emitted(call, message, stacktrace))
    }

    /**
     * The output of the call, which dispatches as [dispatch], given [arguments], through `stop_generated/1` where the
     * call is in [Run.stopsGenerated].
     */
    fun output(dispatch: Dispatch, arguments: List<ElixirAst>): Summary.Output {
        var quoted: List<OtpErlangObject>? = null

        try {
            val module = run.clausesOf(dispatch.receiver, local = dispatch.kind == Dispatch.Kind.LOCAL_MACRO)
                ?: decline("no clauses of ${dispatch.receiver}")
            val definition = module.definitions[NameArity(dispatch.name, dispatch.arity)]
                ?.takeIf { it.kind.macro }
                ?: decline("${dispatch.receiver} has no macro ${dispatch.name}/${dispatch.arity}")
            run.origins.expanded(call)
            val stops = call in run.stopsGenerated
            val args = arguments.map { arg ->
                val marks = stops && stopGeneratedMarks(arg)

                // A marked argument is found only by its marked term: an equal term without the mark is the macro's own.
                run.givenEnvs[arg]?.let(::envOf)
                    ?: termOf(arg) { each, term -> if (!marks || each !== arg) run.origins.record(each, term) }
                        .let { if (marks) stopGenerated(it, arg) else it }
            }
            quoted = args
            val function = ModuleExports.macroExport(NameArity(dispatch.name, args.size))
            val linifier = Linify(dispatch.receiver, run.level)
            val result = try {
                invoke(module, definition, function.name, args, function.arity)
                    .also { linify(it, linifier, WalkedParts()) }
            } catch (thrown: Thrown) {
                if (thrown.kind != "error") decline("the body ${thrown.kind}s")

                return Summary.Output.Raised(exceptionModule(thrown))
            }
            val code = code(result) ?: decline("the result isn't quoted or is too large to copy")

            return Summary.Output.Built(code, injects = true)
        } catch (declined: Declined) {
            throw declined.from {
                quoted?.let { Origin.Call(atom(dispatch.receiver), dispatch.name, it) }
                    ?: Origin.Macro(dispatch.receiver, dispatch.name, dispatch.arity)
            }
        }
    }

    /**
     * [term], evaluated at the call, as code ([rebuilt]), each node placed where its term was; where [callers], only
     * where the caller wrote it ([placeOf]).
     */
    fun code(term: OtpErlangObject, callers: Boolean = false): ElixirAst? =
        rebuilt(term, call.meta.origin, run, built = false, known = nodes::get) { each, node ->
            placeOf(each, callers)?.let { run.placedAt[node] = it }
        }

    /**
     * Raises where `elixir_quote:linify_with_context_counter/3` raises on [term], the macro's result, before
     * `elixir_dispatch:expand_quoted/7` expands it: at the head [linifier] chooses, each `lists` call it makes on a
     * node's metadata, and its comprehension over a list. What linify gives back is `linifyWithContextCounter`'s. A node
     * [walked] before raised nothing, so it is not walked again.
     */
    private fun linify(term: OtpErlangObject, linifier: Linify, walked: WalkedParts) {
        ProgressManager.checkCanceled()

        if (walked.again(term)) return

        when (term) {
            is OtpErlangTuple if term.arity() == 3 -> {
                // The clause is chosen by all three.
                val (left, meta, right) = term.elements().map(::seen)
                val shape = when {
                    isNonEmptyList(right) -> LinifyRight.NonEmptyList
                    right is OtpErlangAtom -> LinifyRight.Atom(right.atomValue())
                    else -> LinifyRight.Other
                }

                val clause = linifier.clause((left as? OtpErlangAtom)?.atomValue(), isList(meta), shape)

                if (clause != LinifyClause.ELSE) {
                    if (linifier.counted(clause) { keyfind("context", meta) == tuple(CONTEXT, atom(it)) }) {
                        keymember("counter", meta)
                    }
                    linify(left, meta, right, linifier, walked)
                }
            }
            is OtpErlangTuple if term.arity() == 2 -> term.elements().forEach { linify(it, linifier, walked) }
            is OtpErlangList -> {
                term.elements().forEach { linify(it, linifier, walked) }
                term.lastTail?.let { error(tuple(atom("bad_generator"), it)) }
            }
        }
    }

    /** `do_tuple_linify`: [left], then [meta] as the line is written into it, then [right]. */
    private fun linify(
        left: OtpErlangObject,
        meta: OtpErlangObject,
        right: OtpErlangObject,
        linifier: Linify,
        walked: WalkedParts,
    ) {
        if (linifier.readsStopGenerated) keyfind("stop_generated", meta)
        linify(left, linifier, walked)
        if (lineOf(call.meta) != 0) keymember("line", meta)
        linify(right, linifier, walked)
    }

    private fun keyfind(key: String, meta: OtpErlangObject) =
        natives.call("lists", "keyfind", listOf(atom(key), ONE, meta)).answer

    private fun keymember(key: String, meta: OtpErlangObject) {
        natives.call("lists", "keymember", listOf(atom(key), ONE, meta)).answer
    }

    /** The module of the exception Elixir raises for [thrown], an `error`. */
    fun exceptionModule(thrown: Thrown): String {
        // Normalizing a reason not known would only assume on it.
        if (thrown.reason is UnknownValue) decline("the raise's reason isn't known")

        val exception = try {
            normalize(thrown.reason, thrown.stacktrace)
        } catch (_: Thrown) {
            decline("Exception.normalize/3 raised")
        }

        return ((exception as? OtpErlangMap)?.get(STRUCT) as? OtpErlangAtom)?.atomValue()
            ?: decline("Exception.normalize/3 gave %s", exception)
    }

    private fun normalize(reason: OtpErlangObject, stacktrace: OtpErlangObject): OtpErlangObject =
        remote(atom("Elixir.Exception"), "normalize", listOf(atom("error"), reason, stacktrace))

    /** `elixir_dispatch:stop_generated/1` of [term], [arg]'s, which it marks: its meta gains `stop_generated: true`. */
    private fun stopGenerated(term: OtpErlangObject, arg: ElixirAst): OtpErlangObject {
        val (left, meta, right) = (term as OtpErlangTuple).elements()

        return tuple(left, cons(listOf(tuple(atom("stop_generated"), TRUE)), meta as OtpErlangList), right)
            .also {
                nodes[it] = arg
                run.origins.record(arg, it)
            }
    }

    /**
     * `Macro.expand/2`, or with [once] `Macro.expand_once/2`, of [ast] in [env], expanded where the call is: in
     * `__CALLER__`, in `__CALLER__` with only its `:function` or `:line` changed, or in `Macro.Env.to_match/1` of
     * `__CALLER__`.
     * Any other env declines.
     */
    fun macroExpand(ast: OtpErlangObject, env: OtpErlangObject, once: Boolean): OtpErlangObject {
        val (given, expandState, line) = expansionEnv(env) ?: decline("Macro.expand/2 in an env other than __CALLER__")
        val expanding = givenAt(given, line, run.level)
        val node = rebuilt(ast, call.meta.origin, run, built = false, known = nodes::get)
            ?: decline("Macro.expand/2 of a term it can't read or copy")
        val drawn = run.counters.count(expanding.module)
        val expanded =
            if (once) macroExpandOnce(node, expandState, expanding, run) else macroExpand(node, expandState, expanding, run)
        // A macro it expanded drew the caller's counter, as the code runs.
        if (run.counters.count(expanding.module) != drawn) drawingCounter(expanding.module)

        return when (expanded) {
            // A node that didn't expand is the term given, metadata the node doesn't hold included.
            is MacroExpanded.Node -> if (expanded.expanded) readableTermOf(expanded.node) else ast
            MacroExpanded.Dir -> UnknownBinary
            is MacroExpanded.Stopped -> decline("Macro.expand/2 stops")
        }
    }

    /**
     * The env [given] stands for, and its line, where it is `__CALLER__` on every key but `:function`, which is
     * `{name, arity}` or `nil`, and `:line`. `null` where it is any other term.
     */
    private fun changedCaller(given: OtpErlangObject): Pair<Env, Int>? {
        val map = seen(given) as? OtpErlangMap ?: return null
        val caller = caller as? OtpErlangMap ?: return null
        val functionKey = atom("function")
        val lineKey = atom("line")

        if (map.arity() != caller.arity()) return null

        for ((field, value) in entries(caller)) {
            val held = map.get(field) ?: return null

            if (field != functionKey && field != lineKey && held !== value && !equal(held, value, true)) return null
        }

        val line = smallInt(seen(map.get(lineKey)!!))?.takeIf { it >= 0 } ?: return null
        val function = envFunction(map.get(functionKey)!!) { return null }

        return (withFunction(run, env, function) ?: return null) to line
    }

    /** `run_on_definition_callbacks/8`'s call of `module:function/6` (`elixir_def.erl:255–262`). */
    fun onDefinition(
        module: String,
        function: String,
        kind: String,
        args: List<ElixirAst>,
        guards: List<ElixirAst>,
        body: ElixirAst?,
    ): OtpErlangObject =
        remote(
            atom(module),
            function,
            listOf(
                envOf(env),
                atom(kind),
                atom(env.function!!.name),
                list(args.map(::termOf)),
                list(guards.map(::termOf)),
                body?.let(::termOf) ?: NIL,
            ),
        )

    /** [node] as the term a macro is given, each of its terms remembering the node it came from. */
    private fun termOf(node: ElixirAst): OtpErlangObject = termOf(node) { _, _ -> }

    /** [node] as a term the macro's body reads, where a compiled node's stand-in would answer in place of its bytes. */
    private fun readableTermOf(node: ElixirAst): OtpErlangObject =
        termOf(node) { each, _ -> if (each is ElixirAst.Placeholder) decline("Macro.expand/2's result holds a placeholder") }

    private fun termOf(node: ElixirAst, onNode: (ElixirAst, OtpErlangObject) -> Unit): OtpErlangObject =
        node.toOtp(ParserOptions.DEFAULT) { each, term ->
            when (each) {
                is ElixirAst.Placeholder -> if (each.stopsExpansion) decline("an argument holds a placeholder")
                is ElixirAst.Literal.Atom -> run.atoms += each.name
                else -> {}
            }

            nodes[term] = each
            onNode(each, term)
            val place = run.placedAt[each] ?: Place.Written(null, each.meta.origin)
            metaOf(term).forEach { metaPlaces.putIfAbsent(it, IndexedValue(CALLERS, place)) }
        }

    /**
     * [definition] of [module]'s, called as [function] with [args]; [arity] is its stacktrace entry's. In [tail]
     * position, the call is made, not run ([called]). Called from a [guard], its clauses run as the guard, which Elixir
     * compiles the call into.
     */
    fun invoke(
        module: ModuleClauses,
        definition: ModuleClauses.Definition,
        function: String,
        args: List<OtpErlangObject>,
        arity: Int = args.size,
        tail: Boolean = false,
        guard: Boolean = false,
    ): OtpErlangObject =
        called(tail, args, guard, { call(module, function, args) }) { invoked(module, definition, function, args, arity, guard) }

    /**
     * The value of [call], given [args], or what it may give where it can't be finished ([unfinished]), its code read as
     * [code] reads it. In [tail] position, the call itself, which the loop its caller runs in runs ([looped]) once its
     * caller has returned, so the caller's frame has left the stack, as on the BEAM.
     */
    private inline fun called(
        tail: Boolean,
        args: List<OtpErlangObject>,
        guard: Boolean = false,
        noinline code: UnseenCode.() -> Boolean,
        crossinline call: () -> OtpErlangObject,
    ): OtpErlangObject {
        val givenUp = { unlessRaisedIn(guard) { givenUp(args, code) } }

        return if (tail) {
            TailCall({ unfinished(args, { true }, { true }, givenUp) { nested { call() } } })
        } else {
            unfinished(args, { true }, { true }, givenUp) { looped(nested { call() }) }
        }
    }

    /**
     * [call]'s value, or [givenUp]'s where it declines, given a value not known in [args], and changed nothing
     * ([UnfinishedCalls]): Elixir finishes it, or raises in it, and what comes after reads the same but for its value.
     * [changesNothing] is whether what [call] runs without its being tracked changes nothing.
     */
    private inline fun <T> unfinished(
        args: List<OtpErlangObject>,
        noinline restsOnMore: () -> Boolean,
        noinline changesNothing: () -> Boolean,
        givenUp: () -> T,
        call: () -> T,
    ): T {
        val running = run.unfinished.enter(args, restsOnMore, changesNothing)
        val arms = run.arms.enter()

        try {
            return call()
        } catch (declined: Declined) {
            if (declined.ended || declined.stops || !running.tryGivingUp()) throw declined
            arms.giveUp()
            return givenUp()
        } finally {
            arms.leave()
            run.unfinished.leave(running)
        }
    }

    /** What a call that changed nothing may give ([UnseenCode.mayGive]), and any value where its [code] can't all be read. */
    private fun givenUp(parts: List<OtpErlangObject>, code: UnseenCode.() -> Boolean): UnknownValue =
        UnseenCode(this).mayGive(parts, code = code) ?: ModuleUnknown

    /** [ask], which runs a native only to learn whether it answers ([UnfinishedCalls.probing]), leaving no mark. */
    internal fun <T> probing(ask: () -> T): T {
        val pastRaise = run.pastRaise
        val assumed = listOfNotNull(run.assumptions, run.config?.assumptions).map(Assumptions::mark)

        try {
            return run.shared.inPart.probing { run.unfinished.probing(ask) }
        } finally {
            run.pastRaise = pastRaise
            assumed.forEach(Assumptions.Mark::restore)
        }
    }

    /**
     * [call]'s value, run one call deeper on this thread. Past [NESTED_CALLS], the call is too deep to run, as an overflow
     * of the thread's stack is ([unlessTooDeep]), wherever that stack would end.
     */
    private inline fun nested(call: () -> OtpErlangObject): OtpErlangObject {
        val depth = nesting.get()
        if (depth.calls >= NESTED_CALLS) throw StackOverflowError("calls nested past $NESTED_CALLS")
        depth.calls++

        try {
            return call()
        } finally {
            depth.calls--
        }
    }

    /**
     * [value], once each tail call it is has run, one after another, each the call the one before it gave in place of
     * its value. Where one declines, the marks its call makes ([TailCall.gives]) are made: those of the calls before it
     * aren't, as their code had ended and what they gave it is what it was given. Past [TAIL_CALLS] calls, the loop is
     * too deep to run, as an overflow of the thread's stack is ([unlessTooDeep]).
     */
    private fun looped(value: OtpErlangObject): OtpErlangObject {
        var next = value
        var calls = 0

        while (next is TailCall) {
            val call = next

            if (++calls > TAIL_CALLS) throw StackOverflowError("a tail loop past $TAIL_CALLS calls")

            next = try {
                call.evaluate()
            } catch (declined: Declined) {
                throw call.gives(declined)
            }
        }

        return next
    }

    /** [definition]'s clauses, run as [invoke] calls them ([clauseRun]). */
    private fun invoked(
        module: ModuleClauses,
        definition: ModuleClauses.Definition,
        function: String,
        args: List<OtpErlangObject>,
        arity: Int,
        guard: Boolean,
    ): OtpErlangObject {
        ProgressManager.checkCanceled()

        val clauses = definition.clauses ?: noClauses(module.module, function, args.size)
        // In an arm that may not run, a call over a value not known that repeats one running, from the same state, gives
        // what that one does, which isn't known and may be anything its body builds, or raises as it may.
        if (!run.mayNotRun || !anyHeld(args, visit = ::isUnknown)) {
            return clauseRun(module, clauses, function, args, arity, guard)
        }

        val running = RunningCall(module.module, function, args, run.state())

        run.runningOverUnknown.firstOrNull(running::repeats)?.let { matched ->
            // It stands for Elixir's call inside, which ends where the one it repeats may: it leaves the run where that
            // one's passes so far may have ended, or as it is before one has.
            matched.repeated = true
            matched.ended?.let(run::restore)
            return unlessRaised(ModuleUnknown)
        }

        run.runningOverUnknown.add(running)
        var returned = false
        try {
            var value = clauseRun(module, clauses, function, args, arity, guard)

            // Once it has run to its end, its tail call included, a pass whose call repeating it gave in its place runs
            // again from where the call started, the call repeating it now leaving the run where the passes before may
            // have ended, until a pass ends where those before it may have ([RunState.isAt]) or repeats no call.
            while (running.repeated) {
                value = looped(value)
                val before = running.ended
                val ended = before?.let { run.joinedState(running.state, listOf(run.state(), it)) } ?: run.state()
                if (before != null && ended.isAt(before)) break

                running.ended = ended
                running.repeated = false
                run.takeArm()
                run.restore(running.state)
                value = clauseRun(module, clauses, function, args, arity, guard)
            }

            returned = true

            return value
        } finally {
            // Past a raise, a decline or the thread's stack, code past the call may read what its passes so far wrote.
            if (!returned) running.ended?.let { run.keepWritten(listOf(it)) }
            run.runningOverUnknown.removeAt(run.runningOverUnknown.lastIndex)
        }
    }

    /**
     * The clause of [clauses] that [args] match, run, in a [guard]'s frames where it is called from one; a call in the
     * body's tail position is made, not run.
     */
    private fun clauseRun(
        module: ModuleClauses,
        clauses: List<ModuleClauses.Clause>,
        function: String,
        args: List<OtpErlangObject>,
        arity: Int,
        guard: Boolean,
    ): OtpErlangObject {
        stack.addFirst(frame(module.module, function, integer(arity.toLong())))
        try {
            val arms = Arms(values = args) {
                soleArm(clauses.filter { it.args.size == args.size }.map { it.body }, Frame(module, guard = guard))
            }

            run.unfinished.running({ UnseenCode(this).call(module, function, args) }) {
                for (clause in clauses) {
                    if (clause.args.size != args.size) continue

                    val frame = Frame(module, guard = guard, compiled = clause.compiled)

                    val body = clause.body

                    if (arms.tested(body, frame, clause.args, clause.guards) { matches(clause.args, args, frame) && guards(clause.guards, frame) }) {
                        // A function's result is read, as the compiler sees its body, wherever it is called.
                        return using(ValueUse.READ) {
                            arms.taken(body ?: decline("$function/${args.size} matches a clause that stopped expanding"), frame, tail = true)
                        }
                    }
                }

                arms.none()?.let { return it }
            }
        } finally {
            stack.removeFirst()
        }

        functionClause(module.module, function, args)
    }

    /** Raises [reason] as an `error`, with [top] above the calls being evaluated. */
    fun error(reason: OtpErlangObject, top: OtpErlangTuple? = null): Nothing = throw thrownError(reason, top)

    /** The `error` [error] raises. */
    private fun thrownError(reason: OtpErlangObject, top: OtpErlangTuple? = null) = Thrown("error", reason, list(listOfNotNull(top) + stack))

    /** Raises `function_clause` from [module]`.`[function] given [args]. */
    fun functionClause(module: String, function: String, args: List<OtpErlangObject>): Nothing =
        error(atom("function_clause"), frame(module, function, list(args)))

    /** Raises `badarg` from [module]`.`[function] given [args]. */
    fun badargOf(module: String, function: String, args: List<OtpErlangObject>): Nothing =
        error(atom("badarg"), frame(module, function, list(args)))

    /**
     * Raises [reason] as `error/2` and `error/3` do: the raising function's frame takes [args] in place of its arity
     * where they are or may be a list, and [errorInfo] at the end of its location (`erts_build_mfa_item`). Raised
     * from a module body, whose frame is the compiler's, the frame is [Unknown].
     */
    fun error(reason: OtpErlangObject, args: OtpErlangObject, errorInfo: OtpErlangMap?): Nothing {
        val (module, function, arity, location) = stack.firstOrNull()?.elements()
            ?: throw Thrown("error", reason, list(listOf(Unknown)))
        val givesArgs = if (isUnknown(args)) mayBeOf(args, EMPTY) else isList(args)
        val top = OtpErlangTuple(
            arrayOf(
                module,
                function,
                if (givesArgs) args else arity,
                errorInfo?.let { list((location as OtpErlangList).elements().toList() + tuple(atom("error_info"), it)) }
                    ?: location,
            ),
        )

        throw Thrown("error", reason, list(listOf(top) + stack.drop(1)))
    }

    /** Raises [reason] as [kind], with [stacktrace], or else the calls being evaluated. */
    fun raiseAs(kind: String, reason: OtpErlangObject, stacktrace: OtpErlangObject? = null): Nothing =
        throw Thrown(kind, reason, stacktrace ?: list(stack.toList()))

    /**
     * An effect no decline's marks name, a created module or a drawn counter, is applied: where the evaluator went on
     * past code that declined to reach it ([wentOnPastDecline]), Elixir may have left before it, which is taken not to
     * happen ([assume]). In an arm that may not run ([Run.mayNotRun]), it declines, as nothing joins it.
     */
    fun reachingAnEffect() {
        run.unjoined("an effect")
        if (wentOnPastDecline) assume()
    }

    /**
     * A counter of [module] drawn as code runs (`elixir_module:next_counter/1`), an effect ([reachingAnEffect]): where
     * that declines, or the code may run any number of times, or never ([Run.joinsOnly]), it declines, as Elixir may have
     * drawn any number, so the module's later counters aren't known; so does a draw of a counter not known. Code that
     * declines whole is taken not to draw one.
     */
    fun drawingCounter(module: String?) {
        val compiling = module?.let(run.compiling::get)
        if (compiling?.counterLost == true) decline("$module's counter isn't known")

        try {
            run.unjoinedOrRepeated("$module's counter")
            reachingAnEffect()
        } catch (declined: Declined) {
            compiling?.counterLost = true
            throw declined
        }
    }

    /**
     * [file] imported in [read] here, its run inside what this code is inside ([Run.around]). The file has its own run,
     * so the code after the import learns only here what the file assumed.
     */
    fun <T> importing(read: ConfigRead, file: () -> T): T {
        val around = read.around
        val assumed = read.assumptions.mark()

        read.around = run.around()
        val imported = try {
            file()
        } finally {
            read.around = around
        }

        assumed.handOn(run.assumptions)
        return imported
    }

    /** The [Carry] of a call, from the code here, of a closure another run [made], `null` where none did. */
    private fun carry(made: Run?): Carry? =
        if (made == null || made === run) {
            null
        } else {
            // The `try`s around the call alone. One that ended in the made run, its file's import's among them, is around
            // nothing now; one still around the made run's code is around the import that runs this code too.
            Carry(made, run.around(), run)
        }

    /** [value], where Elixir may raise instead, which is taken not to happen ([assume]). */
    fun unlessRaised(value: OtpErlangObject): OtpErlangObject = value.also { assume() }

    /**
     * Code that raises a raise the evaluator knows, built from fields it doesn't, ran. Under a `try` that may catch the
     * raise ([Run.catching]), the build goes on either way, so it declines.
     */
    fun mayRaise() {
        if (run.catching > 0) decline("a raise a `try` may catch")
    }

    /** A raise over what the evaluator doesn't know is taken not to happen, inside a `try` as outside one. */
    fun assume() {
        run.assumptions.raise()
        run.config?.assumptions?.raise()
    }

    /** An answer that holds only where what it reads stays as read (`Run.assumptions`, [ConfigRead.assumptions]). */
    fun assumeUnchanged() {
        run.assumptions.unchanged()
        run.config?.assumptions?.unchanged()
    }

    /** As [assumeUnchanged], of an answer that is the default build's config's. */
    fun assumeDefaultBuild() {
        run.assumptions.defaultBuild()
        run.config?.assumptions?.defaultBuild()
    }

    /** [equal], by the type of a value not known too, which answers in part ([InPart][org.elixir_lang.expander.InPart]). */
    fun equal(left: OtpErlangObject, right: OtpErlangObject, exact: Boolean): Boolean =
        equal(left, right, exact, run.level, run.shared.inPart::tryAnswer)

    /** [InPart.mayBeOf][org.elixir_lang.expander.InPart.mayBeOf] for what this runs. */
    fun mayBeOf(value: OtpErlangObject, vararg terms: OtpErlangObject): Boolean = run.shared.inPart.mayBeOf(value, *terms)

    /** Whether [term] is neither `false` nor `nil`, which declines where it isn't known and may be either. */
    fun truthy(term: OtpErlangObject): Boolean =
        isUnknown(term) && !mayBeOf(term, FALSE, NIL) || seen(term) != FALSE && term != NIL

    /** Raises [module]'s exception, its struct with [fields] put. */
    fun raise(module: String, vararg fields: Pair<String, OtpErlangObject>): Nothing =
        error(mapOf(entries(exceptionStruct(module)) + fields.map { (key, value) -> atom(key) to value }, run.level))

    /** [module]'s struct, which its exception is raised as. */
    private fun exceptionStruct(module: String): OtpErlangMap =
        remote(atom(module), "__struct__", emptyList()) as? OtpErlangMap ?: decline("$module has no struct")

    /**
     * [expr] read as a guard reads it in [frame], `null` where it raises, which fails its guard or its pattern: a raise
     * after a decline ([Declined.ended]) included, as it raises whatever the decline gave.
     */
    internal fun guardValue(expr: ElixirAst, frame: Frame): OtpErlangObject? =
        try {
            eval(expr, frame.guarded())
        } catch (_: Thrown) {
            null
        } catch (declined: Declined) {
            if (declined.ended) null else throw declined
        }

    /** [node]'s value in [frame]; in [tail] position, a function call in it is made, not run ([called]). */
    internal fun eval(node: ElixirAst, frame: Frame, tail: Boolean = false): OtpErlangObject {
        ProgressManager.checkCanceled()

        val written = run.writtenOf(node)

        reached(written?.first() ?: node, frame)?.let { return it }
        if (written == null || written.size == 1) return evaluatedNode(node, frame, tail)

        // Each macro call [node] stands for is one it is evaluated in, as the walk may run its output.
        val outer = evaluating.size

        try {
            for ((call, output) in written.zipWithNext()) {
                (call as? ElixirAst.Call)?.let(evaluating::addLast)
                bodyValues.ranGave(output, run)?.let { return taken(it) }
                reached(output, frame)?.let { return it }
            }

            return evaluatedNode(node, frame, tail)
        } finally {
            while (evaluating.size > outer) evaluating.removeLast()
        }
    }

    /**
     * What [written], where it is a unit of the statement being run, gives: the walk runs it where the evaluator reaches
     * it.
     */
    private fun reached(written: ElixirAst, frame: Frame): OtpErlangObject? {
        val unit = run.reached[written] ?: return null

        run.reachedBy += Reaching(call, evaluating.lastOrNull(), ReachedAs(use, wentOnPastDecline))

        return try {
            unit(frame.vars)
        } finally {
            run.reachedBy.removeLast()
        }
    }

    private fun evaluatedNode(node: ElixirAst, frame: Frame, tail: Boolean): OtpErlangObject =
        when (node) {
            is ElixirAst.Literal.Atom -> atom(node.name).also {
                run.atoms += node.name
                made(it, node, frame)
            }
            is ElixirAst.Literal.Integer -> integer(node.value)
            is ElixirAst.Literal.Float -> OtpErlangDouble(node.value)
            is ElixirAst.Literal.Binary -> OtpErlangBinary(node.bytes).also { made(it, node, frame) }
            is ElixirAst.ListNode -> using(use.ofPartsOf(node)) { evalList(node.elements, frame) }
            is ElixirAst.Tuple ->
                using(use.ofPartsOf(node)) { placed(OtpErlangTuple(parts(node.elements, frame).toTypedArray()), node, frame) }
            is ElixirAst.Block -> block(node.expressions, frame, tail)
            is ElixirAst.Alias -> if (frame.source) unreached() else decline("an alias in debug info")
            is ElixirAst.Placeholder -> if (node.stopsExpansion) decline("a placeholder") else CompiledRegex
            // A function's arguments are read wherever it is called ([operands]).
            is ElixirAst.Call -> using(use.ofPartsOf(node)) { evalCall(node, frame, tail) }
            is ElixirAst.Value -> held(node.term)
        }

    /** `apply/3` calls [module]`.`[function] with [arity] arguments: its name is tied to the written node that made [function]. */
    fun applied(module: OtpErlangObject, function: OtpErlangAtom, arity: Int) {
        val receiver = (module as? OtpErlangAtom)?.atomValue() ?: return
        // An atom among the macro's own arguments has the node it was made from, and no mark.
        val atom = run.marks.of(function) ?: nodes[function]?.meta?.origin ?: return

        run.names.named(atom, call, NamedFunction(receiver, function.atomValue(), arity), run.origins)
    }

    /** [term], made from [node], marked only where [frame]'s code is in the run's file: another file's nodes have its offsets. */
    private fun made(term: OtpErlangObject, node: ElixirAst, frame: Frame) {
        if (frame.module.file == run.virtualFile) run.marks.made(term, node)
    }

    /**
     * [tuple], which [node] of [frame]'s clause built, placed where [node]'s clause carried it from, else at [node], or
     * at the clause for a debug info clause.
     */
    private fun placed(tuple: OtpErlangTuple, node: ElixirAst, frame: Frame): OtpErlangTuple {
        if (!buildsThreeTuple(node)) return tuple
        val place = if (frame.source) {
            frame.module.places.of(node) ?: Place.Written(frame.module.file, node.meta.origin)
        } else {
            frame.compiled?.let(Place::Compiled)
        } ?: return tuple
        places[tuple] = place
        metaOf(tuple).forEach { metaPlaces.putIfAbsent(it, IndexedValue(places.size, place)) }

        return tuple
    }

    /**
     * Where [term] was written: where its metadata was first built into a node, else where it was built, so a node the
     * macro rebuilds, or whose metadata it edits, keeps the place its metadata was written at. Where
     * [callers], only a place the code the macro was given wrote ([termOf]), else `null`.
     */
    private fun placeOf(term: OtpErlangObject, callers: Boolean): Place? {
        val first = metaOf(term).mapNotNull(metaPlaces::get).minByOrNull { it.index }

        return if (callers) first?.takeIf { it.index == CALLERS }?.value else first?.value ?: places[term]
    }

    /** The metadata entries of [term], when it is a `{form, meta, args}` node. */
    private fun metaOf(term: OtpErlangObject): List<OtpErlangObject> = nodeMeta(term)?.elements()?.asList().orEmpty()

    /** The values of the module body or the file's top level the code runs in, which the walk ran. */
    private val bodyValues get() = module?.let(run.compiling::get)?.values ?: run.fileValues

    /**
     * The last of [expressions], each evaluated in turn as [parts] are, so one that declines runs those after it, past
     * those before the last the walk ran without a value
     * ([ranWithoutValue][org.elixir_lang.expander.BodyValues.ranWithoutValue]). In [tail] position, so is the last.
     */
    private fun block(expressions: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val last = expressions.lastOrNull() ?: return NIL
        val before = partsOf(expressions.dropLast(1).filterNot { bodyValues.ranWithoutValue(outermost(it)) }, rest = listOf(last)) {
            using(use.ofExpression(it, last)) { part(it, frame) }
        }.valuesOrThrow()

        return holding(before, emptyList(), frame) { once(last, frame, tail) }
    }

    private fun evalList(elements: List<ElixirAst>, frame: Frame): OtpErlangObject {
        val last = elements.lastOrNull()

        if (last != null && isCall(last, "|", 2)) {
            val values = parts(elements.dropLast(1) + (last as ElixirAst.Call).arguments!!, frame)

            return cons(values.dropLast(1), values.last())
        }

        return list(parts(elements, frame))
    }

    /** [parts] of a value built from them, evaluated in turn ([partsOf]). */
    private fun parts(
        parts: List<ElixirAst>,
        frame: Frame,
        before: List<OtpErlangObject> = emptyList(),
        rest: List<ElixirAst> = emptyList(),
        of: ElixirAst? = null,
    ): List<OtpErlangObject> = partsOf(parts, before, rest) { if (of == null) part(it, frame) else using(use.ofPart(of, it)) { part(it, frame) } }.valuesOrThrow()

    /** [evaluate]'s value: where it declines, what the value built from it would have held includes [held] and [rest]. */
    private inline fun <T> holding(held: List<OtpErlangObject>, rest: List<ElixirAst>, frame: Frame, evaluate: () -> T): T =
        try {
            evaluate()
        } catch (declined: Declined) {
            declined.holds += held
            if (rest.isNotEmpty()) goingOnPastDecline()
            holdRest(declined, rest) { part(it, frame) }
            throw declined
        }

    /** [node]'s value as a part of a value built from parts ([partsOf]), evaluated [once]. */
    private fun part(node: ElixirAst, frame: Frame): PartOutcome<Thrown> = part { once(node, frame) }

    /**
     * [node]'s value: a statement the walk ran gives what it gave
     * ([ranGave][org.elixir_lang.expander.BodyValues.ranGave]), not a second run.
     */
    private fun once(node: ElixirAst, frame: Frame, tail: Boolean = false): OtpErlangObject =
        bodyValues.ranGave(outermost(node), run)?.let(::taken) ?: eval(node, frame, tail)

    /** The written node [node] stands for that the walk knows a statement by, which may be a macro's call. */
    private fun outermost(node: ElixirAst): ElixirAst = run.writtenOf(node)?.first() ?: node

    /** The written node [node] was made from, past each macro call it stands for. */
    private fun innermost(node: ElixirAst): ElixirAst = run.writtenOf(node)?.last() ?: node

    /** What code the walk ran gives the code around it, as it [gave] it. */
    private fun taken(gave: Evaluated): OtpErlangObject =
        when (gave) {
            is Evaluated.Value -> gave.value
            is Evaluated.Declined -> throw Declined("code the walk ran")
                .from(gave.declined?.origin)
                .apply { holds += gave.holds }
            is Evaluated.Raised -> throw Declined("code the walk ran")
        }

    /** What [evaluate] gives, as a part of a value built from parts ([partsOf]). */
    internal inline fun part(evaluate: () -> OtpErlangObject): PartOutcome<Thrown> =
        try {
            PartOutcome.Value(evaluate())
        } catch (declined: Declined) {
            goingOnPastDecline()
            PartOutcome.Declines(declined)
        } catch (thrown: Thrown) {
            PartOutcome.Raises(thrown)
        }

    /**
     * [iteration], the next of a loop's, taken in turn ([InTurn]): where it declines, the loop goes on, and [declines] is
     * told what it held. A raise ends the loop, as the first decline where one came before it.
     */
    private inline fun InTurn<Thrown>.iterate(declines: (Declined) -> Unit, iteration: () -> Unit) {
        try {
            iteration()
        } catch (declined: Declined) {
            if (goingOnPastDecline()) run.continuedDeclines++
            declines(declined)
            take(PartOutcome.Declines(declined))
        } catch (thrown: Thrown) {
            take(PartOutcome.Raises(thrown))
            throw declined ?: thrown
        }

        if (raised) throw declined!!
    }

    /** [build]'s value, made of [parts]: where it declines, what it would have held is them. */
    private inline fun <T> built(parts: List<OtpErlangObject>, build: () -> T): T =
        try {
            build()
        } catch (declined: Declined) {
            declined.holds += parts
            throw declined
        }

    private fun evalCall(node: ElixirAst.Call, frame: Frame, tail: Boolean): OtpErlangObject {
        evaluating.addLast(node)

        return try {
            evaluated(node, frame, tail)
        } finally {
            evaluating.removeLast()
        }
    }

    private fun evaluated(node: ElixirAst.Call, frame: Frame, tail: Boolean): OtpErlangObject {
        val callee = node.callee
        val args = node.arguments

        if (callee is ElixirAst.Literal.Atom) {
            return if (args == null) variable(callee.name, node, frame, tail) else named(callee.name, args, node, frame, tail)
        }
        if (args == null) decline("a variable whose name isn't an atom")
        if (isCall(callee, ".", 2)) return dot(callee as ElixirAst.Call, node, args, frame, tail)
        if (isCall(callee, ".", 1)) {
            val function = operands(listOf((callee as ElixirAst.Call).arguments!!.single()), frame, rest = args).single()

            return apply(function, operands(args, frame, before = listOf(function)), tail)
        }

        decline("a call of ${callee.javaClass.simpleName}")
    }

    private fun variable(name: String, node: ElixirAst.Call, frame: Frame, tail: Boolean): OtpErlangObject {
        frame.binding(node)?.let(frame.vars::get)?.let { return it }

        return when (name) {
            "__CALLER__" -> caller
            "__STACKTRACE__" -> frame.stacktrace ?: decline("__STACKTRACE__ outside a rescue or catch")
            else if isUnreachedModule(node, frame) -> atom(frame.module.module)
            "__DIR__" if frame.source -> unreached()
            "__ENV__" if frame.source -> givingAll { dispatched(name, emptyList(), node, frame, tail) }
            // Before 1.15, the local call its expansion made of it.
            else if frame.source && frame.module.dispatches.of(node) != null -> dispatched(name, emptyList(), node, frame, tail)
            else -> decline("reads $name, which isn't bound here")
        }
    }

    /** [env] at the call, as `__CALLER__` reads it: the leg's `Macro.Env` ([macroEnv]). */
    private fun envOf(env: Env): OtpErlangObject = envs.getOrPut(env) {
        macroEnv(env, state, lineAt(env), false, run)
    }

    /** The line the macro runs at in [env]: [Env.line], or the call's. */
    private fun lineAt(env: Env): Int = env.line ?: lineOf(call.meta)

    /**
     * The env, state and line [term] is: `__CALLER__`'s, `__CALLER__`'s with only its `:function` or `:line` changed
     * ([changedCaller]), or the caller's in a match, as `Macro.Env.to_match/1` gives it, with the variables read before
     * the match those it can read now.
     */
    private fun expansionEnv(term: OtpErlangObject): Triple<Env, ExState, Int>? {
        if (term === caller) return Triple(env, state, lineAt(env))
        changedCaller(term)?.let { (changed, line) -> return Triple(changed, state, line) }

        val matchEnv = env.copy(context = Env.Context.MATCH)
        val matchState = state.copy(prematch = ExState.Prematch.InMatch(state.read, state.version, emptyMap(), emptyList()))
        val line = lineAt(matchEnv)
        val match = macroEnv(matchEnv, matchState, line, false, run)

        return Triple(matchEnv, matchState, line).takeIf { term == match }
    }

    /**
     * `Module.create/3`: [args]' module compiled here, through the compile `defmodule` reaches, from the env its third
     * argument gives and no variables, once its quoted body is code. Its clauses run, and raise, where Elixir's guards
     * refuse the arguments or `:file` is missing. Its `binary` and the value of its last expression aren't known,
     * and the value may be or hold a module being compiled ([ModuleUnknown]).
     * A body, a name or an env that isn't known declines, and so does a module that stops; one that raises raises its
     * exception, whose fields aren't known. One that compiled where it may have raised isn't taken to have raised
     * ([assume]), and neither is the code the evaluator went on past to reach the call ([reachingAnEffect]).
     */
    fun createModule(args: List<OtpErlangObject>): RowResult {
        val name = (seen(args[0]) as? OtpErlangAtom)?.atomValue() ?: return RunsClauses
        val created = macroEnvOf(args[2])?.let { CreateEnv(evalEnv(it), generated = false) }
            ?: createEnv(properElements(seen(args[2]))?.map(::seen) ?: return RunsClauses)
            ?: return RunsClauses
        val at = call as? ElixirAst.Call ?: decline("Module.create/3 outside a call")
        // The body is placed at the call that made the module, but for code a macro was given, which keeps its own.
        val body = code(args[1], callers = true) ?: decline("Module.create/3 of a body that isn't code")

        reachingAnEffect()

        val linified = linifyWithContextCounter(
            created.line,
            name,
            run.counters.next(null),
            run.level,
            body,
            created.generated,
            onNode = inheriting(at, run),
        )

        val result = createdModule(name, linified, created.eval.env, at, run, bodyValues)

        return when (val outcome = result.ended.seenAt(at)) {
            null -> {
                if (!result.certain) assume()

                Answered(tuple(atom("module"), atom(name), Unknown, ModuleUnknown))
            }
            is Expansion.Error -> raiseFieldsUnknown(
                Expansion.Error.exception(outcome.kind, run.level) ?: decline("Module.create/3 of a body whose raise isn't known"),
            )
            else -> decline("Module.create/3 of a module that stopped")
        }
    }

    /**
     * The env `Module.create/3` compiles its module in ([eval]'s), and the line and `generated: true`
     * `linify_with_context_counter/3` reads from its metadata.
     */
    private class CreateEnv(val eval: EvalEnv, val generated: Boolean) {
        val line: Int get() = eval.line ?: 0
    }

    /** What `elixir:env_for_eval/1` gives its callers: the [env], and the [line] it was given, `null` where none was. */
    class EvalEnv(val env: Env, val line: Int?)

    /**
     * `elixir:env_for_eval/1` of a `%Macro.Env{}` [term]: the term's aliases, requires, imports, file and line, with no
     * macro aliases or context, and its context modules from [EVAL_ENV_KEEPS_CONTEXT_MODULES]. It reads no module or
     * function, which each caller keeps or clears itself. An entry that isn't known, or isn't the shape `Macro.Env`
     * holds, declines, but for a file that isn't known where the run's isn't either.
     */
    fun evalEnv(term: OtpErlangMap): EvalEnv {
        fun field(name: String) = macroEnvField(term, name)
        fun name(value: OtpErlangObject) = (seen(value) as? OtpErlangAtom)?.atomValue() ?: decline("a Macro.Env's name %s", value)
        fun elements(value: OtpErlangObject) = properElements(seen(value)) ?: decline("a Macro.Env's list %s", value)
        fun pair(value: OtpErlangObject) =
            (seen(value) as? OtpErlangTuple)?.takeIf { it.arity() == 2 }?.elements() ?: decline("a Macro.Env's pair %s", value)
        fun imports(value: OtpErlangObject) = elements(value).map { entry ->
            val (module, names) = pair(entry)

            Env.Imports(
                name(module),
                elements(names).map { nameArity ->
                    val (function, arity) = pair(nameArity)

                    NameArity(name(function), smallInt(arity) ?: decline("a Macro.Env's arity %s", arity))
                },
            )
        }

        val env = Env(
            aliases = elements(field("aliases")).map { entry -> pair(entry).let { (alias, module) -> Env.Alias(name(alias), name(module)) } },
            requires = elements(field("requires")).map(::name),
            functions = imports(field("functions")),
            macros = imports(field("macros")),
            macroAliases = emptyList(),
            context = Env.Context.NONE,
            contextModules = if (EVAL_ENV_KEEPS_CONTEXT_MODULES.isSufficient(run.level)) elements(field("context_modules")).map(::name) else emptyList(),
            module = null,
            function = null,
            file = macroEnvEntry(term, "file")
                // The run's file not being known is why its env's isn't, as it is in the created module.
                .takeUnless { isUnknown(it) && run.file() == null }
                ?.let(::fileText),
        )

        return EvalEnv(env, field("line").let { smallInt(it) ?: decline("a Macro.Env's line %s", it) })
    }

    /**
     * `elixir:env_for_eval/1` of [options], a keyword list: `elixir_env:new()`'s env with the given `:file`, else
     * `"nofile"`, and the `:line` given. An option that sets the env otherwise declines.
     */
    fun evalEnv(options: List<OtpErlangObject>): EvalEnv {
        val file = option(options, "file")
        ENV_OPTIONS.firstOrNull { option(options, it) != null }?.let { decline("env_for_eval/1 with the option $it") }
        val newEnv = run.emptyEnv ?: decline("env_for_eval/1 of options outside a file's expansion")
        val line = option(options, "line")?.let { smallInt(seen(it)) ?: decline("env_for_eval/1 with the line %s", it) }

        return EvalEnv(newEnv.copy(file = file?.let(::fileText) ?: "nofile"), line)
    }

    /**
     * `Module.create/3`'s env from [options], a keyword list ([evalEnv]), and the metadata it takes from them: the
     * `:line`, else 0, and `generated: true`. `null` without `:file`, for its clause to raise.
     */
    private fun createEnv(options: List<OtpErlangObject>): CreateEnv? {
        option(options, "file") ?: return null
        val eval = evalEnv(options)

        return CreateEnv(eval, generated = option(options, "generated")?.let(::seen) == TRUE)
    }

    /** The value of [key] in [options], a keyword list, `null` where it has none. */
    private fun option(options: List<OtpErlangObject>, key: String) = keyValue(options) { seen(it) == atom(key) }

    /** [term], a file `elixir_utils:get_file/2` takes, as text; any other term declines. */
    private fun fileText(term: OtpErlangObject): String = natives.nameText("a file", term)

    /**
     * Raises [exception] with every field but those that make it an exception unknown, since Elixir's aren't known: they
     * may hold a struct of a module being compiled.
     */
    fun raiseFieldsUnknown(exception: String): Nothing = throw fieldsUnknown(exception)

    /** [exception] raised with every field but those that make it an exception unknown, as [raiseFieldsUnknown] raises it. */
    private fun fieldsUnknown(exception: String): Thrown =
        thrownError(
            mapOf(
                entries(exceptionStruct(exception)).map { (key, value) -> key to if (key == STRUCT || key == EXCEPTION) value else ModuleUnknown },
                run.level,
            ),
        )

    /** [raise] as a `try`'s clauses are checked against it: as the evaluator ran it, or else its exception, where known. */
    private fun thrownOf(raise: Raise): Thrown? = raise.thrown ?: raise.exception?.let(::fieldsUnknown)

    /** `Left.right(args)`: a remote call, or a field of a map. */
    private fun dot(callee: ElixirAst.Call, node: ElixirAst.Call, args: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val (left, right) = callee.arguments!!
        val name = (right as? ElixirAst.Literal.Atom)?.name ?: decline("a remote call whose name isn't an atom")
        val marks = innermost(node) !in run.effects

        if (frame.source) {
            when (val dispatched = frame.module.dispatches.of(node)) {
                is Dispatched.Remote ->
                    return remoteCall(atom(dispatched.module), dispatched.name, args, frame, marks, tail)
                        .also { value -> module?.let(run.compiling::get)?.bodyRead(innermost(node), value) }
                Dispatched.Apply -> {}
                Dispatched.Local, is Dispatched.Super, null -> decline("a remote call its expansion didn't reach")
            }
        }

        // In source, only a receiver that is a tuple in the expanded AST gets here.
        if (args.isEmpty() && (frame.source || isFieldReceiver(left))) {
            // A field read reads its receiver, whatever reads its value.
            return field(using(ValueUse.READ) { eval(left, frame) }, name, node.meta, frame, marks, tail)
        }

        return remoteCall(operands(listOf(left), frame, marks, rest = args).single(), name, args, frame, marks, tail)
    }

    /**
     * `receiver.name(args)`, `:erlang.andalso/2` and `orelse/2` evaluating their right only where it is needed. A call
     * whose effect the walk applies [marks] nothing it is given. In [tail] position, so is the right.
     */
    private fun remoteCall(
        receiver: OtpErlangObject,
        name: String,
        args: List<ElixirAst>,
        frame: Frame,
        marks: Boolean,
        tail: Boolean,
    ): OtpErlangObject {
        if (receiver is OtpErlangAtom && shortCircuits(receiver.atomValue(), name, args.size)) {
            val value = selecting(args.subList(1, 2), emptyList(), emptyList(), frame) {
                // `andalso` and `orelse` read their left, whatever reads their value.
                val left = using(ValueUse.READ) { once(args[0], frame) }

                if (isUnknown(left) && !mayBeOf(left, TRUE)) return@selecting left

                // Outside a guard, whose test declines on it, a left not known may run the right, and may raise where
                // it may not be a boolean.
                if (!frame.guard && isUnknown(left)) {
                    if (mayBeOtherThanBoolean(left)) assume()

                    return joined(listOf(armOf(args[1], frame.copy())), skipped = left)
                }

                seen(left)
            }

            if (value != TRUE && value != FALSE) error(tuple(atom("badarg"), value))

            return if ((value == TRUE) == (name == "andalso")) eval(args[1], frame, tail) else value
        }

        return remote(receiver, name, operands(args, frame, marks, before = listOf(receiver)), marks, tail, frame.guard)
    }

    /** Whether [value] may be other than `true` or `false` ([allBooleans]). */
    private fun mayBeOtherThanBoolean(value: OtpErlangObject): Boolean = !allBooleans(listOf(value))

    /**
     * The native [module]`.`[function] over each of the values [args] may be ([possibleValues]), where one is a boolean
     * not known and none may be any value: what their values join to ([joinOf]); where some raise, Elixir may raise
     * ([unlessRaisedIn]), and where all do, it raises the one raise they are ([joinedRaise]). `null` where the native may
     * write or not return ([mayWriteOrNotReturn]), has no row or declines on one of them, or where all raise but not as
     * one raise.
     */
    private fun overPossible(
        module: String,
        function: String,
        args: List<OtpErlangObject>,
        guard: Boolean,
    ): OtpErlangObject? {
        if (args.none { it === UnknownBoolean }) return null

        if (mayWriteOrNotReturn(module, function, args)) return null
        if (natives.readsTheConfig(module, function) && !run.shared.inPart.tryAnswer()) return null

        val combinations = possibleCombinations(args) ?: return null
        val values = ArrayList<OtpErlangObject>()
        val raised = ArrayList<Thrown>()

        for (combination in combinations) {
            try {
                values += when (val result = natives.call(module, function, combination)) {
                    is Answered -> result.value
                    RunsClauses -> return null
                }
            } catch (thrown: Thrown) {
                raised += thrown
            } catch (_: Declined) {
                return null
            }
        }

        if (values.isEmpty()) throw joinedRaise(raised) ?: return null
        if (raised.isEmpty()) return joinOf(values)

        return unlessRaisedIn(guard) { joinOf(values) }
    }

    /**
     * Each way to pick one of what each of [values] may be ([possibleValues]), in order; `null` where one may be any value,
     * or past [COMBINATIONS].
     */
    private fun possibleCombinations(values: List<OtpErlangObject>): List<List<OtpErlangObject>>? {
        val each = values.map { possibleValues(it) ?: return null }
        var count = 1L
        for (possible in each) {
            // Counted no further than the bound, so the count can't wrap.
            count *= possible.size
            if (count > COMBINATIONS) return null
        }

        val empty: List<List<OtpErlangObject>> = listOf(emptyList())

        return each.fold(empty) { prefixes, possible ->
            prefixes.flatMap { prefix -> possible.map { prefix + it } }
        }
    }

    /**
     * [args], a call's, evaluated in turn, [parts] of the call's value with [before] and [rest], each read, as the
     * function is given it. Where one declines, the call isn't run: where it [marks] what it is given, it is a declined
     * call given what its value would have held.
     */
    private fun operands(
        args: List<ElixirAst>,
        frame: Frame,
        marks: Boolean = true,
        before: List<OtpErlangObject> = emptyList(),
        rest: List<ElixirAst> = emptyList(),
    ): List<OtpErlangObject> =
        try {
            using(ValueUse.READ) { parts(args, frame, before, rest) }
        } catch (declined: Declined) {
            throw if (marks) gave(declined) { add(declined.holds, run.compiling.keys) } else declined
        }

    /** Whether `left.key` reads a field: where [left] is a tuple in the expanded AST, or, from 1.14, a boolean or `nil`. */
    private fun isFieldReceiver(left: ElixirAst): Boolean =
        when (left) {
            is ElixirAst.Call, is ElixirAst.Tuple, is ElixirAst.Block -> true
            is ElixirAst.Literal.Atom ->
                FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(run.level) && left.name in BOOLEANS_AND_NIL
            else -> false
        }

    private fun field(value: OtpErlangObject, name: String, meta: Meta, frame: Frame, marks: Boolean, tail: Boolean): OtpErlangObject {
        val key = atom(name)

        if (frame.guard) return natives.mapGet(key, value)
        received(value, emptyList(), marks) { Origin.Field(value, name) }
        (value as? OtpErlangMap)?.get(key)?.let { return it }

        if (!FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(run.level)) {
            if (value is OtpErlangMap) error(tuple(atom("badkey"), key, value))

            return remote(value, name, emptyList(), marks, tail)
        }

        if (!isTrueAt(meta, "no_parens")) return remote(value, name, emptyList(), marks, tail)

        val badmap = FIELD_OF_NON_MAP_RAISES_BADMAP.isSufficient(run.level)

        return when {
            value is OtpErlangMap -> error(tuple(atom("badkey"), key, value))
            value is OtpErlangAtom && value.atomValue() !in BOOLEANS_AND_NIL -> remote(value, name, emptyList(), marks, tail)
            badmap -> error(tuple(atom("badmap"), value))
            else -> error(tuple(atom("badkey"), key, value))
        }
    }

    /**
     * [pattern] matched against [value], as `=` matches: [value], or a `badmatch`. Where it declines on a value not
     * known ([Declined.onValue]), it is a `case` of one clause: it may match, or raise.
     */
    fun bind(pattern: ElixirAst, value: OtpErlangObject, frame: Frame): OtpErlangObject {
        val matched = try {
            matches(listOf(pattern), listOf(value), frame)
        } catch (declined: Declined) {
            if (declined.onValue) {
                assume()
                frame.bindUnknownOf(listOf(pattern), value)

                return value
            }
            // Where what it declined on came from a module being compiled, so may what the pattern binds.
            frame.bindEach(listOf(pattern), unknownOf(declined.holds + value))
            throw declined
        }

        if (!matched) error(tuple(atom("badmatch"), value))

        return value
    }

    /** [pattern] matched against [right]'s value; where [right] declines, each variable it binds holds what that held. */
    private fun match(pattern: ElixirAst, right: ElixirAst, frame: Frame): OtpErlangObject {
        val value = try {
            eval(right, frame)
        } catch (declined: Declined) {
            frame.bindEach(listOf(pattern), unknownOf(declined.holds))
            throw declined
        }

        return bind(pattern, value, frame)
    }

    /**
     * A call of [name], a special form at the arity `elixir_expand` and `translate/3` take it, else a call. In [tail]
     * position, so is the value of a form that gives one of its own.
     */
    private fun named(name: String, args: List<ElixirAst>, node: ElixirAst.Call, frame: Frame, tail: Boolean): OtpErlangObject =
        when (name) {
            "=" if args.size == 2 -> match(args[0], args[1], frame)
            "{}" -> placed(OtpErlangTuple(parts(args, frame).toTypedArray()), node, frame)
            "%{}" -> map(node, frame)
            "%" if args.size == 2 -> struct(args, frame)
            // A bitstring reads its segments, whatever reads its value.
            "<<>>" -> using(ValueUse.READ) { bits.build(args, frame) }
            "__block__" -> block(args, frame, tail)
            "case" if args.size == 2 -> {
                val arrows = arrows(doOption(args[1]))
                val value = try {
                    selecting(arrows, heads(arrows), emptyList(), frame) { once(args[0], frame) }
                } catch (declined: Declined) {
                    // An arm after those that only raise may still be taken.
                    return clauses(arrows, listOf(unknownOf(declined.holds)), frame, subject = declined, tail = tail)!!
                }

                clauses(arrows, listOf(value), frame, tail = tail) ?: error(tuple(atom("case_clause"), value))
            }
            "cond" if args.size == 1 -> cond(arrows(doOption(args[0])), frame, tail)
            "fn" -> fn(node, args, frame)
            "&" if args.size == 1 -> capture(node, frame)
            "try" if args.size == 1 -> evalTry(args.single(), frame, tail)
            "for" if args.isNotEmpty() -> evalFor(args, frame)
            "with" if args.isNotEmpty() -> evalWith(args, frame, tail)
            "quote" if args.size in 1..2 ->
                decline(if (frame.source) "a quote whose escaped block wasn't built" else "a quote in debug info")
            "receive" if args.size == 1 -> receive(args.single(), frame, tail)
            "super" -> superCall(node, args, frame, tail)
            // Outside a pattern, only in the size `expand_specs/7` infers for a pin: `byte_size(^x)`.
            "^" if args.size == 1 -> eval(args.single(), frame)
            else -> if (frame.source) dispatched(name, args, node, frame, tail) else local(name, args, frame, tail)
        }

    /** A source call of [name], as its expansion dispatched it. */
    private fun dispatched(name: String, args: List<ElixirAst>, node: ElixirAst.Call, frame: Frame, tail: Boolean): OtpErlangObject =
        when (val dispatched = frame.module.dispatches.of(node)) {
            Dispatched.Local -> local(name, args, frame, tail)
            is Dispatched.Remote -> remoteCall(atom(dispatched.module), dispatched.name, args, frame, marks = true, tail)
            Dispatched.Apply, is Dispatched.Super, null ->
                decline("calls $name/${args.size}, which its expansion didn't reach")
        }

    /** Declines at a source form its expansion would have replaced by its value. */
    private fun unreached(): Nothing = decline("a form its expansion didn't reach")

    /**
     * `translate/3`'s `super` [node]: a call of the definition its `{super, {Kind, Name}}` names, or a source `super`'s
     * expansion stored, and a macro's given `__CALLER__`.
     */
    private fun superCall(node: ElixirAst.Call, args: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val (kind, name) = superOf(node, frame) ?: decline("a super its expansion didn't reach")
        val nameArity = NameArity(name, args.size)
        val definition = frame.module.definitions[nameArity]
            ?.takeIf { it.kind.macro == kind.macro }
            ?: decline("super calls $name/${args.size}, which ${frame.module.module} doesn't hold")
        val function = if (kind.macro) ModuleExports.macroExport(nameArity) else nameArity
        val values = operands(args, frame)

        return calling(values, { Origin.Call(atom(frame.module.module), function.name, values) }) {
            invoke(frame.module, definition, function.name, values, function.arity, tail)
        }
    }

    /** The kind and name of the definition [node], a `super`, calls. */
    internal fun superOf(node: ElixirAst.Call, frame: Frame): Dispatched.Super? {
        (frame.module.dispatches.of(node) as? Dispatched.Super)?.let { return it }

        val (kind, name) = (metaValue(node.meta, "super") as? Meta.Value.Tuple)
            ?.elements
            ?.map { (it as? Meta.Value.Atom)?.name ?: return null }
            ?.takeIf { it.size == 2 }
            ?: return null

        return DefinitionTable.Kind.entries.find { it.name.lowercase() == kind }?.let { Dispatched.Super(it, name) }
    }

    /** The definition of its own module that [node], in code of [frame] that isn't run, calls by its name, where it is such a call. */
    fun localOf(node: ElixirAst.Call, frame: Frame): ModuleClauses.Definition? {
        if (if (frame.source) frame.module.dispatches.of(node) !is Dispatched.Local else node.arguments == null) return null

        val name = (node.callee as? ElixirAst.Literal.Atom)?.name ?: return null

        return frame.module.definitions[NameArity(name, node.arguments?.size ?: 0)]
    }

    /** [value], its atoms seen. */
    fun held(value: OtpErlangObject): OtpErlangObject =
        value.also {
            anyHeld(listOf(it)) { term ->
                if (term is OtpErlangAtom) run.atoms += term.atomValue()
                false
            }
        }

    /** A call of a function of the clause's own module. */
    private fun local(name: String, args: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val definition = frame.module.definitions[NameArity(name, args.size)]
            ?.takeIf { !it.kind.macro }
            ?: decline("calls $name/${args.size}, which isn't a function of ${frame.module.module}")

        val values = operands(args, frame)

        return when (val result = nativeResult(frame.module.module, name, values, marks = true, tail)) {
            is Answered -> result.value
            RunsClauses ->
                calling(values, { Origin.Call(atom(frame.module.module), name, values) }) {
                    invoke(frame.module, definition, name, values, tail = tail)
                }
        }
    }

    private fun map(node: ElixirAst.Call, frame: Frame): OtpErlangObject {
        val args = node.arguments!!
        val update = mapUpdate(node)

        if (update != null) {
            val (left, pairs) = update.arguments!!
            val values = parts(listOf(left) + pairNodes(listOf(pairs)), frame, of = node)

            return update(values.first(), pairsOf(values.drop(1)))
        }

        val pairs = pairsOf(parts(pairNodes(args), frame))
        run.names.held(pairs.map { it.second }, run.marks, run.origins)

        return mapOf(pairs, run.level)
    }

    /** The key and the value of each `key => value` of [args]: a keyword list's pairs, or the tuples a map's arguments are. */
    private fun pairNodes(args: List<ElixirAst>): List<ElixirAst> =
        args.flatMap { arg -> (arg as? ElixirAst.ListNode)?.elements ?: listOf(arg) }.flatMap { pair ->
            (pair as? ElixirAst.Tuple)?.elements?.takeIf { it.size == 2 } ?: decline("a map pair")
        }

    /** [values], each key followed by its value, as pairs. */
    private fun pairsOf(values: List<OtpErlangObject>): List<Pair<OtpErlangObject, OtpErlangObject>> =
        values.chunked(2) { (key, value) -> key to value }

    /** `%{map | pairs}`: every key must already be in [map]. Where it declines, what it would have held is them. */
    private fun update(map: OtpErlangObject, pairs: List<Pair<OtpErlangObject, OtpErlangObject>>): OtpErlangObject =
        built(listOf(map) + pairs.flatMap { it.toList() }) {
            seen(map)
            if (map !is OtpErlangMap) error(tuple(atom("badmap"), map))

            val missing = pairs.firstOrNull { (key, _) -> valueAt(map, key, run.level) == null }?.first

            when {
                missing == null -> mapOf(entries(map) + pairs, run.level)
                MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(run.level) || use == ValueUse.READ ->
                    error(tuple(atom("badkey"), missing))
                // The compiler dropped the update, so nothing raises, and nothing reads what it gives.
                use == ValueUse.DISCARDED -> map
                else -> decline("a map update whose value may be discarded, which this OTP doesn't raise for")
            }
        }

    /**
     * `%Name{pairs}`, from debug info its defaults escaped among its pairs, or `%Name{value | pairs}`. From source, the
     * defaults are what `Name.__struct__/1` gives, as `elixir_map:expand_struct/5` reads them.
     */
    private fun struct(args: List<ElixirAst>, frame: Frame): OtpErlangObject {
        val (nameNode, mapNode) = args
        val map = mapNode.takeIf(::isMap) as ElixirAst.Call? ?: decline("a struct whose fields aren't a map")
        val mapArgs = map.arguments!!
        val update = mapUpdate(map)

        if (update == null) {
            val values = parts(listOf(nameNode) + pairNodes(mapArgs), frame)
            val name = values.first()
            val given = pairsOf(values.drop(1))

            if (!frame.source) return mapOf(listOf(STRUCT to name) + given, run.level)

            val held = listOf(name) + given.flatMap { it.toList() }
            val result = built(held) {
                remote(name, "__struct__", listOf(list(given.map { (key, value) -> tuple(key, value) })))
            }

            // Before `DEFSTRUCT_ESCAPES_STRUCT`, `__struct__/1` builds on an attribute that isn't known, and may raise on a key.
            if (isUnknown(result)) return unlessRaised(unknownOf(held + result))

            val struct = result as? OtpErlangMap ?: decline("a struct whose __struct__/1 isn't a map")
            val defaults = entries(struct).filter { (key, _) -> key != STRUCT && given.none { equal(it.first, key, true) } }

            return mapOf(
                buildList {
                    add(STRUCT to name)
                    addAll(defaults)
                    addAll(given)
                },
                run.level,
            )
        }

        val (left, pairs) = update.arguments!!
        val pairNodes = pairNodes(listOf(pairs))
        val (name, value) = holding(emptyList(), pairNodes, frame) { parts(listOf(nameNode, left), frame, of = mapNode) }

        // `translate_struct/4` checks the struct before it runs the pairs, which the value it doesn't build holds.
        if (!STRUCT_UPDATE_IS_MAP_UPDATE.isSufficient(run.level)) {
            holding(listOf(name, value), pairNodes, frame) { seen(value) }
            if ((value as? OtpErlangMap)?.get(STRUCT)?.let { equal(it, name, true) } != true) {
                error(tuple(atom("badstruct"), name, value))
            }
        }

        return update(value, pairsOf(parts(pairNodes, frame, before = listOf(name, value))))
    }

    /**
     * A `cond` of [arrows]. Where a test's truth isn't known, its arm may be taken, and so may the rest of the `cond`, the
     * later tests' code included, as arms that may not run ([joined]).
     */
    private fun cond(arrows: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val arms = Arms { soleArm(arrows.map { arrowParts(it).second }, frame) }

        for ((index, arrow) in arrows.withIndex()) {
            val (head, body) = arrowParts(arrow)
            val scope = frame.copy()
            val later = arrows.subList(index + 1, arrows.size)
            val rest = listOf(body) + later

            val test = {
                val value = selecting(rest, emptyList(), emptyList(), scope) {
                    try {
                        // The `cond` reads its test, whatever reads the `cond`'s value.
                        using(ValueUse.READ) { eval(head.single(), scope) }
                    } catch (declined: Declined) {
                        // The test's own code declined, which isn't a test of a value already evaluated.
                        declined.onValue = false
                        throw declined
                    }
                }

                truthy(value)
            }

            if (arms.tested(body, scope, test = test)) return arms.taken(body, scope, tail)
            if (arms.uncertain) return arms.taken(MaybeArm({ marks(later, frame) }) { cond(later, frame, false) })
        }

        arms.none()?.let { return it }
        error(atom("cond_clause"))
    }

    private fun fn(node: ElixirAst, arrows: List<ElixirAst>, frame: Frame): OtpErlangObject {
        val closed = frame.copy()
        val arity = arityOf(arrows)
        // The walk finds a unit's `fn` by its written node.
        val written = innermost(node)
        val code: ClosureCode = { unseen, functions -> unseen.arrows(arrows, functions, closed) }

        return Closure(arity, { marks(arrows, closed) }, written, run, code) { values ->
            run.entered += written
            run.running.addLast(written)

            try {
                run.unfinished.running({ UnseenCode(this).closure(code, values, closed.vars.values) }) {
                    clauses(arrows, values, closed, fresh = true, tail = true)
                } ?: noClause(closed, values)
            } finally {
                run.running.removeLast()
            }
        }
    }

    /**
     * A `receive` of [options]. Where the mailbox is known to be empty
     * ([mailboxIsEmpty][org.elixir_lang.expander.Run.mailboxIsEmpty]) no `do` clause
     * matches: its `after` timeout ([receiveTimeout]) runs out, at once or later, to the `after` body in the scope the
     * timeout bound, or raises `timeout_value`. Where the mailbox may hold a message, or there is no `after`, or its
     * timeout is `infinity` or not known, it declines, and any of its bodies may run.
     */
    private fun receive(options: ElixirAst, frame: Frame, tail: Boolean): OtpErlangObject {
        val after = optionOrNull(options, "after")?.let(::arrows).orEmpty()
        // `receive do after ... end`'s `do` is an empty block: no clauses, as `expandReceive` reads it.
        val clauses = optionOrNull(options, "do")?.takeUnless { it.isEmptyBlock }?.let(::arrows).orEmpty()
        val arrows = clauses + after

        val (body, scope) = selecting(arrows, heads(arrows), emptyList(), frame) {
            val clause = after.singleOrNull() ?: decline("receive")
            val (heads, body) = arrowParts(clause)
            val scope = frame.copy()
            val timeoutNode = heads.singleOrNull() ?: decline("an after clause without one timeout")
            // The `receive` reads its timeout, whatever reads the `receive`'s value.
            val timeout = receiveTimeout(using(ValueUse.READ) { eval(timeoutNode, scope) })

            // Read after the timeout, whose own code may run what the expander doesn't follow.
            if (!run.mailboxIsEmpty()) decline("receive")
            when (timeout) {
                ReceiveTimeout.AT_ONCE, ReceiveTimeout.LATER -> body to scope
                ReceiveTimeout.BAD -> error(atom("timeout_value"))
                ReceiveTimeout.NEVER, null -> decline("receive")
            }
        }

        return eval(body, scope, tail)
    }

    /**
     * [select]'s value, which picks which of [branches] run. Where it declines, any of them may: the calls in them were
     * given what they hold ([marks]), each variable of [patterns] holding what [values] and the decline do. Where it
     * [tests] a value and declines on one not known ([Declined.onValue]), the arms decide.
     */
    private inline fun <T> selecting(
        branches: List<ElixirAst>,
        patterns: List<ElixirAst>,
        values: List<OtpErlangObject>,
        frame: Frame,
        tests: Boolean = false,
        select: () -> T,
    ): T =
        try {
            select()
        } catch (declined: Declined) {
            // A test of a value not known: its arm may be taken ([Arms.tested]).
            if (tests && declined.onValue) throw declined

            val scope = frame.copy()
            val value = unknownOf(values + declined.holds)

            scope.bindEach(patterns, value)
            throw gave(declined) { add(marks(branches, scope), run.compiling.keys) }
        }

    /** The head of each of [arrows]. */
    private fun heads(arrows: List<ElixirAst>): List<ElixirAst> = arrows.flatMap { arrowParts(it).first }

    /**
     * What an `fn` of [arrows] closing over [closed] holds ([Closure.marks]): each atom its code names, and the values of
     * the variables it captures and of the `__MODULE__`, `__ENV__` and `__CALLER__` it reads. A call whose effect the walk
     * applies ([Run.effects]) gives its module only through its other arguments: the effect says what it writes there,
     * which a read beside it needs too ([effectWritten]). A call whose writes are read from its callee's clauses
     * ([attributesWritten]) does too. Code that only raises holds only what its arguments write ([raiseWritten]).
     */
    private fun marks(arrows: List<ElixirAst>, closed: Frame): List<OtpErlangObject> {
        val marks = ArrayList<OtpErlangObject>()
        val pending = ArrayDeque(arrows)
        val walked: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

        while (pending.isNotEmpty()) {
            ProgressManager.checkCanceled()

            val node = pending.removeLast()

            if (!walked.add(node) || saysWhereQuoted(node)) continue

            when {
                onlyRaises(node, closed) -> raiseWritten(node as ElixirAst.Call, closed)?.let { marks += it }
                node is ElixirAst.Call && innermost(node) in run.effects -> {
                    effectWritten(node, closed)?.let { marks += it }
                    pending.addAll(children(node).filterNot { isModule(it, closed) })
                }
                node is ElixirAst.Call && attributesWritten(node, closed)?.also { marks += it } != null ->
                    pending.addAll(children(node).filterNot { isModule(it, closed) })
                else -> {
                    val value = leafValue(node, closed)

                    when {
                        value != null -> marks += value
                        !isVariable(node) -> pending.addAll(children(node))
                    }
                }
            }
        }

        return marks
    }

    /**
     * What [call], in code of [frame], writes of the module [frame] runs in where it is given that module and that can be
     * read from its callee's clauses ([attributesWritten]), `null` otherwise.
     */
    private fun attributesWritten(call: ElixirAst.Call, frame: Frame): AttributesWritten? {
        val args = call.arguments ?: return null
        val (module, function) = remoteOf(call, frame) ?: return null

        return attributesWritten(frame.module.module, module, function, args.size, args.indices.filter { isModule(args[it], frame) })
    }

    /** What [call], whose effect the walk applies ([Run.effects]), writes of the module [frame] runs in, for a read of it beside it. */
    private fun effectWritten(call: ElixirAst.Call, frame: Frame): EffectWritten? {
        val given = frame.module.module
        val writes = CalleeWrites(given)

        return if (given in run.compiling && writes.effect(call, frame)) EffectWritten(given, writes.names) else null
    }

    /**
     * What the arguments of [call], which only raises, write of the module [frame] runs in: the module itself where a
     * writer can't be read, `null` where they write nothing.
     */
    private fun raiseWritten(call: ElixirAst.Call, frame: Frame): OtpErlangObject? {
        val given = frame.module.module

        if (given !in run.compiling) return null

        val writes = CalleeWrites(given)

        return when {
            !writes.effect(call, frame) -> OtpErlangAtom(given)
            writes.names.isEmpty() -> null
            else -> AttributesWritten(given, writes.names, writes.read)
        }
    }

    /**
     * What a call of [module]'s [function] of [arity], given [given], a module being compiled, at [positions], writes of
     * it: the attributes [CalleeWrites] reads from its clauses, or `null` where it isn't given it or that read fails.
     */
    private fun attributesWritten(given: String, module: String, function: String, arity: Int, positions: List<Int>): AttributesWritten? {
        if (positions.isEmpty() || given !in run.compiling) return null
        if (ModuleEffects.target(module, function, arity, run.level) != null) return null

        val writes = CalleeWrites(given)

        return if (writes.of(module, function, arity, positions.toSet())) AttributesWritten(given, writes.names, writes.read) else null
    }

    /**
     * What a call writes of [given], a module being compiled, read from the clauses of the function it calls, as the
     * module stands at the call: [names], the attributes its writers name, and [read], those whose value there the reading
     * rests on. Where a callee's clauses aren't held, or a writer's target or attribute isn't known, [of] is `false`.
     */
    private inner class CalleeWrites(private val given: String) {
        val names = HashSet<String>()
        val read = HashSet<String>()

        private val visited = HashSet<Pair<Triple<String, String, Int>, Set<Int>>>()
        private var writerUnread = false

        /**
         * Adds what [module]'s [function] of [arity], given the module at [positions], writes to [names]; `false` where it
         * can't. [moduleClauses] gives the module's clauses, where the caller has them.
         */
        fun of(
            module: String,
            function: String,
            arity: Int,
            positions: Set<Int>,
            moduleClauses: () -> ModuleClauses? = { run.clausesOf(module) },
        ): Boolean {
            if (!visited.add(Triple(module, function, arity) to positions)) return true

            val clauses = moduleClauses()
            val definition = clauses?.definitions[NameArity(function, arity)]

            if (nativeWritesNothing(module, function, arity) { definition }) return true

            val bodies = definition?.clauses

            if (clauses == null || bodies == null) return false

            val frame = Frame(clauses)

            return bodies.all { clause ->
                val held = HashMap<String, MutableSet<Binding?>>()

                variables(positions.mapNotNull(clause.args::getOrNull), frame, held)
                clause.body?.let { walk(it, frame, held, HashMap()) } == true
            }
        }

        /** Adds what [call], in code of the module itself, writes to [names]; `false` where it can't. */
        fun effect(call: ElixirAst.Call, frame: Frame): Boolean = walk(call, frame, HashMap(), HashMap())

        /** Adds what [node] writes to [names], [held] the variables that hold the module, by name; `false` where it can't. */
        private fun walk(node: ElixirAst, frame: Frame, held: MutableMap<String, MutableSet<Binding?>>, listed: MutableMap<Binding, List<String>>): Boolean {
            ProgressManager.checkCanceled()

            val walkAll = { nodes: List<ElixirAst> -> nodes.all { walk(it, frame, held, listed) } }

            if (node !is ElixirAst.Call || node.arguments == null) return walkAll(children(node))

            val args = node.arguments

            remoteOf(node, frame)?.let { (module, function) -> return remote(module, function, args, frame, held, listed) }

            val name = (node.callee as? ElixirAst.Literal.Atom)?.name
                ?: return !holds(node, frame, held) && walkAll(children(node))

            when {
                isCall(node, "=", 2) -> {
                    val right = walk(args[1], frame, held, listed)

                    if (holds(args[1], frame, held)) variables(listOf(args[0]), frame, held)
                    return right
                }
                isCall(node, "case", 2) && holds(args[0], frame, held) -> variables(listOf(args[1]), frame, held)
                isCall(node, "<-", 2) -> generator(args[0], args[1], frame, held, listed)
            }

            // From debug info `super` is also a default-argument clause's call of its full arity, and isn't followed.
            val callee = localOf(node, frame)
            val follows = callee != null && !nativeWritesNothing(frame.module.module, name, args.size) { callee }

            if (name == "super" && frame.source || follows) {
                val positions = args.indices.filter { holds(args[it], frame, held) }.toSet()
                val definition = if (name == "super") superOf(node, frame)?.name else name

                return when {
                    positions.isEmpty() -> walkAll(args)
                    definition == null -> false
                    else -> (!readsArguments(frame.module) || walkAll(args)) && of(frame.module.module, definition, args.size, positions)
                }
            }

            return walkAll(args)
        }

        /** The generator [pattern] `<-` [enumerable]: its elements hold the module where it does, or are named by it. */
        private fun generator(pattern: ElixirAst, enumerable: ElixirAst, frame: Frame, held: MutableMap<String, MutableSet<Binding?>>, listed: MutableMap<Binding, List<String>>) {
            if (holds(enumerable, frame, held)) variables(listOf(pattern), frame, held)

            val attribute = attributeRead(enumerable, frame, held) ?: return

            read += attribute

            val value = natives.attributeAt(given, attribute) as? OtpErlangList ?: return
            val elements = value.elements().map { (it as? OtpErlangAtom)?.atomValue() ?: return }

            frame.binding(pattern)?.let { listed[it] = elements }
        }

        /** The attribute of the module that [node] reads by a literal name, where it is such a read. */
        private fun attributeRead(node: ElixirAst, frame: Frame, held: Map<String, Set<Binding?>>): String? {
            val args = (node as? ElixirAst.Call)?.arguments ?: return null
            val (module, function) = remoteOf(node, frame) ?: return null

            if (!natives.onlyReads(module, function, args.size) || args.size < 2) return null
            val receiver = args[0]

            if (!heldModule(receiver, frame, held)) return null
            // A name is held once any variable of it is, but the attribute is of what this one is bound to.
            if (isVariable(receiver) && held[variableName(receiver)]?.contains(frame.binding(receiver)) == false) return null

            return (args[1] as? ElixirAst.Literal.Atom)?.name
        }

        /**
         * Whether only a native answers [module]'s [function] of [arity], whose [definition] its clauses give, so it
         * writes nothing it is given, unless it runs a function it is given.
         */
        private inline fun nativeWritesNothing(
            module: String,
            function: String,
            arity: Int,
            definition: () -> ModuleClauses.Definition? = { run.clausesOf(module)?.definitions[NameArity(function, arity)] },
        ): Boolean = nativeOnly(module, definition) && !natives.runsAFunction(module, function, arity)

        private fun remote(module: String, function: String, args: List<ElixirAst>, frame: Frame, held: MutableMap<String, MutableSet<Binding?>>, listed: MutableMap<Binding, List<String>>): Boolean {
            // A raise's arguments run before it and a `try` can catch it, so what they write is written. A message that
            // can't be read, as one interpolating the module, doesn't end the reading.
            if (natives.neverReturns(module, function, args.size)) {
                args.forEach { walk(it, frame, held, listed) }
                return !writerUnread
            }

            val walkArgs = { args.all { walk(it, frame, held, listed) } }
            val target = ModuleEffects.target(module, function, args.size, run.level)

            if (target != null) {
                val written = args[target]

                if (written is ElixirAst.Literal.Atom && written.name != given) return walkArgs()

                if (!heldModule(written, frame, held) || !wrote(module, function, args, frame, listed)) {
                    writerUnread = true
                    return false
                }

                return walkArgs()
            }

            if (natives.onlyReads(module, function, args.size) || nativeWritesNothing(module, function, args.size)) return walkArgs()

            val positions = args.indices.filter { holds(args[it], frame, held) }.toSet()

            if (positions.isEmpty()) return walkArgs()

            val callee = run.clausesOf(module)

            return (!readsArguments(callee) || walkArgs()) && of(module, function, args.size, positions) { callee }
        }

        /**
         * Whether a call followed into [callee]'s clauses also reads its own arguments: where the clauses are an Erlang
         * module's. An Elixir callee's stay unread (#4509).
         */
        private fun readsArguments(callee: ModuleClauses?): Boolean = callee?.source == ModuleClauses.Source.ERL

        /**
         * Adds what `Module`'s writer [function] writes, its attribute named by a literal or by a variable [listed], as
         * its row in [ModuleEffects] has it. A delete known to change nothing writes nothing.
         */
        private fun wrote(module: String, function: String, args: List<ElixirAst>, frame: Frame, listed: Map<Binding, List<String>>): Boolean {
            val attribute = args.getOrNull(1) ?: return false
            val attributes = when {
                attribute is ElixirAst.Literal.Atom -> listOf(attribute.name)
                else -> frame.binding(attribute)?.let(listed::get) ?: return false
            }

            return attributes.all { name ->
                val terms = args.indices.map { if (it == 0) Term.Atom(given) else if (it == 1) Term.Atom(name) else Term.Unexpanded }
                val change = ModuleEffects.of(Term.Atom(module), function, terms, args, given, run.level)

                when ((change as? ModuleEffects.Change.Attributes)?.effect) {
                    is Effect.Write, is Effect.Register -> names.add(name).let { true }
                    is Effect.Delete -> {
                        if (!natives.deleteChangesNothing(given, name)) names += name
                        true
                    }
                    else -> false
                }
            }
        }

        /** Whether [node] is the module, by its atom or a variable that holds it. */
        private fun heldModule(node: ElixirAst, frame: Frame, held: Map<String, Set<Binding?>>): Boolean =
            isVariable(node) && variableName(node) in held || leafValue(node, frame) == OtpErlangAtom(given)

        /** Whether [node]'s value may hold the module: code that only raises doesn't. */
        private fun holds(node: ElixirAst, frame: Frame, held: Map<String, Set<Binding?>>): Boolean {
            ProgressManager.checkCanceled()

            if (saysWhereQuoted(node)) return false
            if (heldModule(node, frame, held)) return true
            // `heldModule` has answered for an atom.
            if (leafValue(node, frame)?.let { it !is OtpErlangAtom && valueHolds(it) } == true) return true
            if (onlyRaises(node, frame)) return false
            if (node is ElixirAst.Call) {
                val args = node.arguments.orEmpty()

                remoteOf(node, frame)?.let { (module, function) ->
                    if (natives.onlyReads(module, function, args.size)) {
                        val returned = natives.returnable(module, function, args)

                        return returned.isNotEmpty() && readHolds(node, returned, frame, held)
                    }
                }
            }

            return children(node).any { holds(it, frame, held) }
        }

        /** Whether what [call], a read of an attribute, gives may hold the module: its value there, or the rest of [returned]. */
        private fun readHolds(call: ElixirAst.Call, returned: List<ElixirAst>, frame: Frame, held: Map<String, Set<Binding?>>): Boolean {
            val attribute = attributeRead(call, frame, held) ?: return true
            val value = natives.attributeAt(given, attribute) ?: return true

            read += attribute

            return valueHolds(value) || returned.drop(1).any { holds(it, frame, held) }
        }

        private fun valueHolds(value: OtpErlangObject): Boolean = !Given().apply { add(listOf(value), setOf(given)) }.none

        private fun variables(patterns: List<ElixirAst>, frame: Frame, into: MutableMap<String, MutableSet<Binding?>>) =
            frame.eachVariable(patterns) { variable, _ -> into.getOrPut(variableName(variable), ::HashSet) += frame.binding(variable) }

        private fun variableName(variable: ElixirAst): String =
            ((variable as ElixirAst.Call).callee as ElixirAst.Literal.Atom).name
    }

    /**
     * Whether [node] says only where a quoted node was written, so a value that holds it doesn't give the module away.
     */
    internal fun saysWhereQuoted(node: ElixirAst): Boolean = node.meta.saysWhereQuoted

    /** Whether [node] is the module [frame] runs in: `__MODULE__`, or its atom. */
    private fun isModule(node: ElixirAst, frame: Frame): Boolean =
        when (node) {
            is ElixirAst.Literal.Atom -> node.name == frame.module.module
            else -> isUnreachedModule(node, frame)
        }

    /**
     * What [node], in code of [frame] that isn't run, gives where it is an atom, a value or a variable; `null` for any
     * other node, and for a variable nothing is known of.
     */
    private fun leafValue(node: ElixirAst, frame: Frame): OtpErlangObject? =
        when {
            node is ElixirAst.Literal.Atom -> atom(node.name)
            node is ElixirAst.Value -> node.term
            !isVariable(node) -> null
            isUnreachedModule(node, frame) -> atom(frame.module.module)
            frame.source && isVariableNamed(node, "__ENV__") -> ModuleUnknown
            isVariableNamed(node, "__CALLER__") -> caller
            else -> frame.binding(node)?.let(frame.vars::get)
        }

    /**
     * Whether [node] is a `__MODULE__` that the expansion of [frame]'s code never reached, as it stopped before it: one
     * it reached is the module's atom.
     */
    private fun isUnreachedModule(node: ElixirAst, frame: Frame): Boolean = frame.source && isVariableNamed(node, "__MODULE__")

    /** What an `fn` of [closed] raises where none of its clauses matches [values]. */
    private fun noClause(closed: Frame, values: List<OtpErlangObject>): Nothing {
        if (!FN_CLAUSE_ERROR_IS_FUNCTION_CLAUSE.isSufficient(run.level)) decline("an fn clause error")

        // Its name is the compiler's, from its fun counter and what it inlines.
        error(atom("function_clause"), OtpErlangTuple(arrayOf(atom(closed.module.module), Unknown, list(values), EMPTY)))
    }

    /**
     * The function a capture names: [name] of [arity], [module]'s, or that of the module [receiver] gives as it runs, else
     * its clause's own module's.
     */
    class Captured(val module: String?, val receiver: ElixirAst?, val name: String, val arity: Int)

    /**
     * What `&` at [amp] captures: from source, as its expansion dispatched it; from `Dbgi`, `&name/arity` or
     * `&Module.name/arity`, the captures `elixir_expand` leaves.
     */
    fun capturedBy(amp: ElixirAst.Call, frame: Frame): Captured {
        val dispatched = if (frame.source) frame.module.dispatches.of(amp) else null
        val captured = amp.arguments!!.single() as? ElixirAst.Call ?: decline("a capture's function")
        val (function, arity) = when {
            isCall(captured, "/", 2) -> {
                val (function, arity) = captured.arguments!!

                function to ((arity as? ElixirAst.Literal.Integer)?.value?.toInt() ?: decline("a capture's arity"))
            }
            // `&f(&1, &2)`, where its expansion dispatched it, captures `f/2`.
            frame.source -> captured to (captured.arguments?.size ?: decline("a capture's arity"))
            else -> decline("a capture other than name/arity")
        }
        val callee = (function as? ElixirAst.Call)?.callee ?: decline("a capture's function")

        val remote = if (frame.source) {
            when (dispatched) {
                is Dispatched.Remote -> return Captured(dispatched.module, null, dispatched.name, arity)
                Dispatched.Local, is Dispatched.Super -> false
                Dispatched.Apply -> true
                else -> decline("a capture its expansion didn't reach")
            }
        } else {
            isCall(callee, ".", 2)
        }

        if (remote) {
            val (receiver, name) = (callee as ElixirAst.Call).arguments!!

            return Captured(null, receiver, (name as? ElixirAst.Literal.Atom)?.name ?: decline("a capture's name"), arity)
        }

        val name = (dispatched as? Dispatched.Super)?.name
            ?: (callee as? ElixirAst.Literal.Atom)?.name
            ?: decline("a capture's name")

        return Captured(null, null, name, arity)
    }

    /** `&` at [amp], a capture of a function ([capturedBy]). */
    private fun capture(amp: ElixirAst.Call, frame: Frame): OtpErlangObject {
        val captured = capturedBy(amp, frame)
        val name = captured.name
        val arity = captured.arity
        val receiver = captured.module ?: captured.receiver?.let {
            val value = eval(it, frame)

            (value as? OtpErlangAtom ?: built(listOf(value)) { decline("a capture's module") }).atomValue()
        }
        if (receiver != null) return OtpErlangExternalFun(receiver, name, arity)

        val module = frame.module
        val definition = module.definitions[NameArity(name, arity)]
            ?.takeIf { !it.kind.macro }
            ?: decline("a capture of $name/$arity, which isn't a function of ${module.module}")

        val code: ClosureCode = { unseen, functions -> unseen.remote(module.module, name, arity, functions) }

        return Closure(arity, { listOf(OtpErlangAtom(module.module)) }, run = run, code = code) { values ->
            invoked(module, definition, name, values, values.size, guard = false)
        }
    }

    /** [function] applied to [args]; in [tail] position, the call is made, not run ([called]). */
    fun apply(function: OtpErlangObject, args: List<OtpErlangObject>, tail: Boolean = false): OtpErlangObject {
        // As [invoke] does, so a loop calling an `fn` checks once per call, though the `fn` calls nothing.
        ProgressManager.checkCanceled()

        return when (function) {
            is Closure ->
                if (function.arity == args.size) {
                    // A closure's body makes the call in its tail position, which this runs.
                    val carry = carry(function.run)
                    val code: UnseenCode.() -> Boolean = { function.code?.let { closure(it, args, function.marks()) } == true }

                    calling(args, { Origin.Apply(function, args) }) {
                        called(tail, args + function, code = code) {
                            // What a run sharing nothing with this one leaves undone is that run's to know.
                            if (carry != null && carry.made.shared !== run.shared) run.unfinished.changing()
                            using(ValueUse.READ) { carried(carry) { function.invoke(args) } }
                        }
                    }
                } else {
                    error(tuple(atom("badarity"), tuple(function, list(args))))
                }
            is OtpErlangExternalFun ->
                if (function.arity == args.size) {
                    remote(atom(function.module), function.function, args, tail = tail)
                } else {
                    error(tuple(atom("badarity"), tuple(function, list(args))))
                }
            is UnknownValue -> calling(args + function, { Origin.Apply(function, args) }) { unread("an unknown value") }
            else -> error(tuple(atom("badfun"), function))
        }
    }

    /**
     * `receiver:function(args)`: a native, else a public function of a module whose clauses can be read. A decline in
     * it [marks] what [args] give it ([calling]). A native's unknown result is [nativeResult]'s. In [tail] position,
     * the call is made, not run ([called]).
     * In a [guard], a native that may raise on a value not known gives [GuardUnknown] ([unlessRaisedIn]).
     */
    fun remote(
        receiver: OtpErlangObject,
        function: String,
        args: List<OtpErlangObject>,
        marks: Boolean = true,
        tail: Boolean = false,
        guard: Boolean = false,
    ): OtpErlangObject {
        received(receiver, args, marks) { Origin.Call(receiver, function, args) }

        val module = (receiver as? OtpErlangAtom)?.atomValue()
            ?: badargOf("erlang", "apply", listOf(receiver, atom(function), list(args)))

        return when (val result = nativeResult(module, function, args, marks, tail, guard)) {
            is Answered -> result.value
            RunsClauses ->
                if (marks) {
                    callingDefined(module, function, args, tail, guard)
                } else {
                    defined(module, function, args, tail, guard)
                }
        }
    }

    /**
     * [module]`.`[function]`(`[args]`)` where it is a native, else [RunsClauses], called by its module or from outside
     * it alike. Its unknown result is a boolean not known where the call returns a boolean (Elixir's `returns_boolean`,
     * [returnsBooleanCall]), an integer not known where it returns only integers ([Natives.returnsInteger]), and else
     * came from a module being compiled where an argument it may return ([Natives.returnable]) gives one. In a [guard],
     * given a value a guard's call that may have raised gave ([GuardUnknown]), at any depth, it may fail as that one
     * did, as every call a guard can make is a native or one of Kernel's guard functions over one. Where it declines and
     * may have run nothing that changes anything, it gives what it may return ([unfinished]).
     */
    private fun nativeResult(
        module: String,
        function: String,
        args: List<OtpErlangObject>,
        marks: Boolean,
        tail: Boolean,
        guard: Boolean = false,
    ): RowResult {
        if (guard && anyHeld(args) { it === GuardUnknown }) return Answered(GuardUnknown)

        val returnable = { natives.returnable(module, function, args) }
        val unknown = { other: () -> UnknownValue ->
            when {
                natives.returnsInteger(module, function, args.size) -> UnknownInteger
                returnsBooleanCall(module, function, args.size, run.level) -> UnknownBoolean
                // A function of any module, which may write.
                natives.makesAFunction(module, function, args.size) -> ModuleUnknown
                else -> other()
            }
        }
        val answer = {
            when (val result = native(module, function, args, marks, tail, guard)) {
                is Answered ->
                    if (result.value !== Unknown) {
                        run.marks.answered(result.value, args).let { if (it === result.value) result else Answered(it) }
                    } else {
                        Answered(unknown { unknownOf(returnable()) })
                    }
                RunsClauses -> result
            }
        }

        // It gives nothing on them, or declines on what isn't known in a raise.
        if (natives.neverReturns(module, function, args.size) || natives.alwaysRaises(module, function, args)) return answer()

        val unseen by lazy(LazyThreadSafetyMode.NONE) { UnseenCode(this) }

        return unfinished(
            args,
            { natives.readsTheConfig(module, function) || natives.runsAFunction(module, function, args) },
            { unseen.native(module, function, args) },
            {
                // It is given up only once [unseen] has read it. Only a function it is given is code that isn't its row's.
                val givenUp = { unseen.mayGive(returnable(), runsNone = !holdsAFunction(args)) { true } ?: ModuleUnknown }

                Answered(unlessRaisedIn(guard) { unknown(givenUp) })
            },
            answer,
        )
    }

    /**
     * [receiver], a remote call's given [args]: one that isn't known may be any module's code, and where the call [marks]
     * what it is given, that code is given it and [args] ([calling]), of [callee].
     */
    private inline fun received(
        receiver: OtpErlangObject,
        args: List<OtpErlangObject>,
        marks: Boolean,
        crossinline callee: () -> Origin?,
    ) {
        if (isUnknown(receiver)) run.unfinished.changing()

        // As `calling` does, but `args + receiver` is built only where the receiver declines.
        if (marks) marking(callee, { calledGave(it, args + receiver) }) { seen(receiver) } else seen(receiver)
    }

    /**
     * [module]`.`[function]`(`[args]`)` where it is a native, else [RunsClauses]. Given a struct whose implementation
     * it may call ([givenAStruct]), it may call code. Where it declines, what it didn't
     * return may hold the arguments it can return ([Natives.returnable]), and where it [marks] what it is given, it may
     * have written what those it runs give it ([Natives.runs]) and the module it writes ([Natives.writes]). A write whose
     * effect the walk applies declines, as its row applies it.
     */
    private fun native(
        module: String,
        function: String,
        args: List<OtpErlangObject>,
        marks: Boolean,
        tail: Boolean,
        guard: Boolean,
    ): RowResult =
        marking(
            { Origin.Call(atom(module), function, args) },
            { declined -> nativeGave(declined, module, function, args, marks) },
        ) {
            if ((!marks || run.mayNotRun) && natives.writes(module, function, args).isNotEmpty()) {
                if (!marks) decline("$module:$function/${args.size}'s effect is applied by the walk")

                run.unjoined("$module:$function/${args.size} writes a module")
            }

            val dispatch = natives.dispatches(module, function, args.size)
            val struct = dispatch?.let { givenAStruct(it, args, marks) { null } } == true

            if (!struct) {
                // `concat/2` enumerates its second argument after the first, whose code may have written.
                if (dispatch?.code == StructCode.Enumerable) enumerated(args[dispatch.arguments.first()])
                overPossible(module, function, args, guard)?.let { return@marking Answered(it) }
            }
            if (natives.changes(module, function, args.size)) run.unfinished.changing()

            natives.call(module, function, args, tail)
        }

    /**
     * What code that may have raised, a call or a binary's build, gives, where it may not have given [value]: outside a
     * [guard], [value] ([unlessRaised]); in one, where the raise fails the guard, [GuardUnknown].
     */
    internal inline fun unlessRaisedIn(guard: Boolean, value: () -> OtpErlangObject): OtpErlangObject =
        if (guard) GuardUnknown else unlessRaised(value())

    /**
     * Whether the native [module]`.`[function], given [args], may change what later code reads ([Natives.changes]),
     * may run a function they name, which may write ([Natives.runsAFunction], as `inspect/2` may on options not known),
     * never returns ([Natives.neverReturns]) or always raises on them ([Natives.alwaysRaises]).
     */
    private fun mayWriteOrNotReturn(module: String, function: String, args: List<OtpErlangObject>): Boolean =
        natives.changes(module, function, args.size) || natives.runsAFunction(module, function, args) ||
            natives.neverReturns(module, function, args.size) || natives.alwaysRaises(module, function, args)

    /**
     * Whether the native [dispatch] describes is given a struct in [args], or a term that may be of a type whose
     * protocol Elixir doesn't implement ([Natives.unimplementedTypes]), whose module's code it may call
     * ([Natives.mayRunCodeOf]). That code may write, and where the struct isn't known, or the native doesn't run the code
     * itself ([StructCode.Protocol]), the native declines as a call of it would ([received]), of [callee].
     */
    private fun givenAStruct(
        dispatch: StructDispatch,
        args: List<OtpErlangObject>,
        marks: Boolean,
        callee: () -> Origin?,
    ): Boolean {
        val code = dispatch.code
        val runs = HashMap<String, Boolean>()
        val visit = { term: OtpErlangObject ->
            val struct = (term as? OtpErlangMap)?.get(STRUCT)

            unknownStruct(code, term, struct)?.let { received(it, args, marks, callee) }

            for (module in modulesAsked(code, term, struct)) {
                if (runs.getOrPut(module) { natives.mayRunCodeOf(code, module) } && code is StructCode.Protocol) {
                    val refuse = { decline("${code.protocol} of %s", term) }

                    if (marks) calling(args, { null }, refuse) else refuse()
                }
            }
            false
        }

        anyDispatched(dispatch, args, visit)

        // Whether it may run any module's code; a protocol's has declined above.
        return true in runs.values
    }

    /**
     * Raises what Elixir does on enumerating [value], where it isn't known and is of a type Elixir doesn't implement
     * `Enumerable` for. Asked where [givenAStruct] finds that the project doesn't either.
     */
    private fun enumerated(value: OtpErlangObject) {
        if (isUnknown(value) && !mayBeOf(value, *StructCode.Enumerable.implemented)) natives.undefinedProtocol("Enumerable", value)
    }

    /** Whether [visit] gives `true` for a term of [args] whose struct's code the native [dispatch] describes calls. */
    private inline fun anyDispatched(dispatch: StructDispatch, args: List<OtpErlangObject>, visit: (OtpErlangObject) -> Boolean): Boolean =
        dispatch.arguments.map(args::get).let { terms -> if (dispatch.nested) anyHeld(terms, visit = visit) else terms.any(visit) }

    /** As [givenAStruct], without declining: whether the native may run code of a struct's module, or a type's, for [args]. */
    internal fun mayRunAStructsCode(dispatch: StructDispatch, args: List<OtpErlangObject>): Boolean {
        val code = dispatch.code

        return anyDispatched(dispatch, args) { term ->
            val struct = (term as? OtpErlangMap)?.get(STRUCT)

            unknownStruct(code, term, struct) != null || modulesAsked(code, term, struct).any { natives.mayRunCodeOf(code, it) }
        }
    }

    /** The modules a native looks for [code] by, for [term]: its known [struct]'s, else the types it may be of. */
    private fun modulesAsked(code: StructCode, term: OtpErlangObject, struct: OtpErlangObject?): Iterable<String> =
        (struct as? OtpErlangAtom)?.let { listOf(it.atomValue()) } ?: natives.unimplementedTypes(code, term)

    /**
     * What names [term]'s struct where that isn't known: [term] itself where it may be, or hold, a struct whose module's
     * [code] would run, its [struct], a map's `__struct__`, where that isn't known; else `null`. That a value not known
     * is no such struct is an answer in part.
     */
    private fun unknownStruct(code: StructCode, term: OtpErlangObject, struct: OtpErlangObject?): OtpErlangObject? =
        if (fromCompiling(term) && (mayBeAStruct(code, term) || !run.shared.inPart.tryAnswer())) {
            term
        } else {
            struct?.takeIf(::isUnknown)
        }

    /**
     * Whether [term], a value not known, may be a struct whose module's [code] would run ([StructsHeld]), which a
     * function it holds may build.
     */
    private fun mayBeAStruct(code: StructCode, term: OtpErlangObject): Boolean =
        StructsHeld(this).apply { add(listOf(term)) { true } }.mayRun(code)

    /** Whether enumerating [term], known, may run code that changes something: a struct's implementation, or a function. */
    fun mayChangeEnumerated(term: OtpErlangObject): Boolean =
        if (isFunction(term)) {
            natives.enumerates(natives.arity(term)) && !UnseenCode(this).function(term)
        } else {
            mayRunAStructsCode(ENUMERABLE, listOf(term))
        }

    /** [declined], escaping the native [module]`.`[function]`(`[args]`)`, holding and giving what [native] says. */
    private fun nativeGave(declined: Declined, module: String, function: String, args: List<OtpErlangObject>, marks: Boolean): Declined {
        declined.holds += natives.returnable(module, function, args)
        if (!marks) return declined

        return calledGave(declined, natives.runs(module, function, args) + natives.writes(module, function, args))
    }

    /**
     * Whether only a native answers [module]'s function whose [definition] its clauses give, or nothing does: a function
     * of a [Natives.ROW_MODULES] module with no clauses, such as a BIF. [definition] is read only for those modules.
     */
    private inline fun nativeOnly(module: String, definition: () -> ModuleClauses.Definition?): Boolean =
        module in Natives.ROW_MODULES && definition()?.clauses == null

    /**
     * Declines a call of [module]'s [function] of [arity], which has no clauses to run: in a [Natives.ROW_MODULES]
     * module, as no native answers it.
     */
    private fun noClauses(module: String, function: String, arity: Int): Nothing =
        unread(if (module in Natives.ROW_MODULES) "$module:$function/$arity isn't a native" else "$module.$function/$arity's clauses aren't known")

    /** Declines a call for [reason], of [terms]: code that can't be read, which may change anything. */
    private fun unread(reason: String, vararg terms: OtpErlangObject): Nothing {
        run.unfinished.changing()
        decline(reason, *terms)
    }

    /**
     * [module]`.`[function]`(`[args]`)`, from its clauses: what Elixir runs where it isn't a native; from a [guard], as
     * one ([invoke]).
     */
    private fun defined(
        module: String,
        function: String,
        args: List<OtpErlangObject>,
        tail: Boolean,
        guard: Boolean,
    ): OtpErlangObject {
        val nameArity = NameArity(function, args.size)
        val clauses = run.clausesOf(module)
        val definition = clauses?.definitions[nameArity]

        if (nativeOnly(module) { definition }) noClauses(module, function, args.size)
        if (clauses == null) unread("no clauses of $module")

        when (definition?.kind) {
            DefinitionTable.Kind.DEF -> return invoke(clauses, definition, function, args, tail = tail, guard = guard)
            DefinitionTable.Kind.DEFMACRO, DefinitionTable.Kind.DEFMACROP -> decline("calls the macro $module.$function/${args.size}")
            DefinitionTable.Kind.DEFP, null -> {}
        }

        when (val exports = run.exports.of(module)) {
            is ModuleExports.Present ->
                if (nameArity in exports.exported) unread("$module exports $function/${args.size}, whose clauses aren't read")
            ModuleExports.Absent, ModuleExports.Unreadable -> unread("$module's exports aren't known")
        }

        error(atom("undef"), frame(module, function, list(args)))
    }

    /** [read] of a value that would give every module being compiled ([ModuleUnknown]): a decline in it gives them all. */
    private inline fun <T> givingAll(read: () -> T): T =
        try {
            read()
        } catch (declined: Declined) {
            throw gave(declined) { all() }
        }

    /**
     * [module]'s [function] run from its clauses, given [args]: a decline in it may have written each module being
     * compiled that [args] give it ([calling]), but an argument that is one whose writes its clauses say
     * ([attributesWritten]) gives only those.
     */
    private fun callingDefined(
        module: String,
        function: String,
        args: List<OtpErlangObject>,
        tail: Boolean,
        guard: Boolean,
    ): OtpErlangObject =
        marking({ Origin.Call(atom(module), function, args) }, { declined ->
            val written = run.compiling.keys.mapNotNull { given ->
                attributesWritten(given, module, function, args.size, args.indices.filter { args[it] == atom(given) })
            }

            calledGave(declined, args, written)
        }) { defined(module, function, args, tail, guard) }

    /**
     * [call] of [callee], given [args]: a decline in it may have written each module being compiled that [args] give it
     * ([Given]).
     */
    private inline fun <T> calling(args: List<OtpErlangObject>, crossinline callee: () -> Origin?, call: () -> T): T =
        marking(callee, { calledGave(it, args) }, call)

    /** What [code], run in the env of [module], gives: a decline in it may have written that module. */
    internal fun <T> runningIn(module: String?, code: () -> T): T =
        if (module == null) code() else calling(listOf(atom(module)), { null }, code)

    /**
     * [call]'s value, where a decline in it escaped [callee] ([Declined.from]) and makes the marks [gives] makes: where
     * its value is a tail call ([TailCall]), or a row's answer that is one, a decline in that call does both too, after
     * its own.
     */
    private inline fun <T> marking(
        crossinline callee: () -> Origin?,
        crossinline gives: (Declined) -> Declined,
        call: () -> T,
    ): T {
        val value = try {
            call()
        } catch (declined: Declined) {
            throw gives(declined.from(callee))
        }

        @Suppress("UNCHECKED_CAST")
        return when (value) {
            is TailCall -> value.marked { gives(it.from(callee)) } as T
            is Answered -> if (value.value is TailCall) Answered(value.value.marked { gives(it.from(callee)) }) as T else value
            else -> value
        }
    }

    /** This call, where a decline in it makes the marks [outer] makes, after its own. */
    private inline fun TailCall.marked(crossinline outer: (Declined) -> Declined): TailCall =
        TailCall(evaluate) { outer(gives(it)) }

    /**
     * [declined], escaping a call given [args], which may have written each module being compiled that [args] give it,
     * but an argument that is a module whose writes the call's clauses say ([written]) gives only those.
     */
    private fun calledGave(declined: Declined, args: List<OtpErlangObject>, written: List<AttributesWritten> = emptyList()): Declined =
        gave(declined) {
            written.forEach(::written)
            add(args.filterNot { arg -> written.any { arg == atom(it.module) } }, run.compiling.keys)
        }

    /** A `try` of [options]; in [tail] position, so are its arms' values, where it has no `after`. */
    private fun evalTry(options: ElixirAst, frame: Frame, tail: Boolean): OtpErlangObject {
        // How the `try` left, where it raised or declined.
        var escaped: RuntimeException? = null
        val after = optionOrNull(options, "after")
        val armsTail = tail && after == null

        try {
            val rescueClauses = clausesAt(options, "rescue")
            val catchClauses = clausesAt(options, "catch")
            val rescues = rescueClauses + catchClauses
            val elses = optionOrNull(options, "else")?.let(::arrows)
            // Where the body declines, it may have raised, thrown or exited, or not.
            val branches = rescues + elses.orEmpty()
            val catches = rescues.isNotEmpty()
            val assumed = run.assumptions.mark()
            val ran = run.unfinished.mark()
            // What each clause may have given, where the body was taken not to make a raise one may take.
            var caught = emptyList<OtpErlangObject>()
            val mayHaveCaught = { run.shared.inPart.mayHaveCaught(caught) }
            // What the `try` changed stands, though Elixir may have made the raise before it.
            val minded = {
                if (ran.changedSince() && mayHaveCaught()) unread("a `try` that changed something, and whose clauses may have run")
            }
            // A raise that leaves the `try`, which a clause may have kept from being made.
            val leaves = { raise: RuntimeException ->
                minded()
                if (mayHaveCaught()) decline("a raise after one the `try` may have caught") else throw raise
            }
            val bodyEnded = {
                if (catches && assumed.raiseSince()) {
                    caught = unlessCaught(rescueClauses, catchClauses, frame)
                    minded()
                }
            }
            // The `else`, or the clause that takes a raise.
            val arm = { ends: () -> OtpErlangObject ->
                try {
                    ends()
                } catch (thrown: Thrown) {
                    leaves(thrown)
                } catch (raising: Passing) {
                    raising.unlessDeclined { leaves(raising) }
                }.also { minded() }
            }
            // A value known is what Elixir gives where it makes no raise, unless it may rest on an answer given in part.
            val orCaught = { value: OtpErlangObject ->
                when {
                    // `mayHaveCaught` is asked only where what a clause gives is left out by it.
                    caught.all { sameKnownTerm(it, value) } -> value
                    !anyHeld(listOf(value), visit = ::isUnknown) && !mayHaveCaught() -> value
                    else -> joinOf(caught + value, integers = true)
                }
            }
            val value = try {
                selecting(branches, heads(branches), emptyList(), frame) {
                    if (catches) run.catching++

                    try {
                        // The `try` reads its body's value, and a `rescue` or `catch` clause's, whatever reads its own.
                        using(ValueUse.READ) { eval(doOption(options), frame.copy()) }.also { bodyEnded() }
                    } catch (thrown: Thrown) {
                        bodyEnded()
                        throw thrown
                    } catch (raising: Passing) {
                        if (!catches || raising.raise.known) {
                            raising.unlessDeclined { bodyEnded() }
                            throw raising
                        }
                        // A clause may take the raise, which the walk can't give it, and the code after the `try` runs on.
                        raising.caught()
                        throw Declined("a raise the walk follows, which a `try` may catch").apply {
                            raising.declined?.let { absorb(it, holds = false) }
                        }
                    } finally {
                        if (catches) run.catching--
                    }
                }
            } catch (thrown: Thrown) {
                val (body, scope) = taking(thrown, rescueClauses, catchClauses, frame)
                    ?: leaves(thrown)

                return orCaught(arm { using(ValueUse.READ) { eval(body, scope, armsTail && caught.isEmpty()) } })
            } catch (raising: Passing) {
                if (!catches) throw raising

                val (body, scope) = raising.unlessDeclined {
                    taking(thrownOf(raising.raise) ?: throw raising, rescueClauses, catchClauses, frame)
                        ?: leaves(raising)
                }

                raising.caught()

                val value = orCaught(arm { using(ValueUse.READ) { eval(body, scope, armsTail && caught.isEmpty()) } })

                // An `after` it passed declined, so what ran there isn't known.
                raising.declined?.let { after ->
                    throw Declined("an `after` a raise a `try` took passed").from(after.origin).apply {
                        absorb(after, holds = false)
                        holds += value
                    }
                }
                return value
            } catch (body: Declined) {
                body.endedBy?.let { raise -> rescuedAfter(raise, body, rescueClauses, catchClauses, frame) }
                throw body
            }

            return orCaught(
                elses?.let {
                    arm { clauses(it, listOf(value), frame, tail = armsTail && caught.isEmpty()) ?: error(tuple(atom("try_clause"), value)) }
                } ?: value,
            )
        } catch (body: Declined) {
            run.declinedCodeRan()
            escaped = body
            throw body
        } catch (thrown: Thrown) {
            escaped = thrown
            throw thrown
        } catch (raise: Passing) {
            escaped = raise
            throw raise
        } finally {
            if (after != null) {
                val ending = escaped

                // Nothing reads `after`'s value.
                using(ValueUse.DISCARDED) {
                    when (ending) {
                        is Declined -> afterDeclined(after, ending, frame)
                        is Thrown -> afterRaised(after, ending, frame)
                        is Passing -> try {
                            ending.aside { eval(after, frame.copy()) }
                        } catch (declined: Declined) {
                            // The raise passes on, or one `after` raised in its place: either ends the code around it.
                            // Which it is is known only where `after` raised past its decline.
                            run.declinedCodeRan()
                            if (declined.ended) ending.raise = Raise(declined.endedBy)
                            ending.declined = ending.declined?.apply { absorb(declined, holds = false) } ?: declined
                            throw ending
                        }
                        else -> eval(after, frame.copy())
                    }
                }
            }
        }
    }

    /**
     * Declines where a `try`'s [rescueClauses], or one of its [catchClauses] that can match, may change anything: they run
     * where Elixir makes the raise its body was taken not to. Gives what each that returns may give.
     */
    private fun unlessCaught(rescueClauses: List<ElixirAst>, catchClauses: List<ElixirAst>, frame: Frame): List<OtpErlangObject> {
        val catching = catchClauses.filter { arrow ->
            val (patterns, guards) = clauseHead(arrowParts(arrow).first)

            mayMatch(patterns, guards, Unknown, frame.copy()) != null
        }

        UnseenCode(this).mayGive(frame.vars.values) { taking(rescueClauses, catching, frame) }?.let { value ->
            return (rescueClauses + catching).mapNotNull { arrow -> gives(arrow, frame, value) }
        }

        unread("a `try` whose clauses may have run")
    }

    /**
     * The clause of a `try`'s that takes [raise], which ended the body's decline ([Declined.ended]), run: where one takes
     * it and returns, the decline ends nothing and holds what it returns; where it raises, or none takes it, the decline
     * stays ended.
     */
    private fun rescuedAfter(
        raise: Thrown,
        declined: Declined,
        rescueClauses: List<ElixirAst>,
        catchClauses: List<ElixirAst>,
        frame: Frame,
    ) {
        run.declinedCodeRan()

        try {
            rescued(raise, rescueClauses, catchClauses, frame)?.let { value ->
                declined.holds.add(value)
                declined.caught()
            }
        } catch (other: Declined) {
            declined.absorb(other)
            if (other.ended) declined.end(other.endedBy) else declined.caught()
        } catch (thrown: Thrown) {
            declined.end(thrown)
        }
    }

    /** `after`, where the body raised [raised]: where `after` declines, the `try` still raises it ([Declined.ended]). */
    private fun afterRaised(after: ElixirAst, raised: Thrown, frame: Frame) {
        try {
            eval(after, frame.copy())
        } catch (declined: Declined) {
            if (!declined.ended) declined.end(raised)
            throw declined
        }
    }

    /**
     * `after`, where the body [declined]: the decline holds what `after`'s calls were given, and where `after` raises,
     * or raises after a decline of its own, the `try` raises whatever the body did, which ends the decline
     * ([Declined.ended]).
     */
    private fun afterDeclined(after: ElixirAst, declined: Declined, frame: Frame) {
        try {
            eval(after, frame.copy())
        } catch (other: Declined) {
            // `after`'s value isn't the `try`'s.
            declined.absorb(other, holds = false)
            if (other.ended) declined.end(other.endedBy)
        } catch (thrown: Thrown) {
            declined.end(thrown)
        }
    }

    /** The body of the first of [rescueClauses] or [catchClauses] [thrown] matches, evaluated, or `null` where none does. */
    private fun rescued(
        thrown: Thrown,
        rescueClauses: List<ElixirAst>,
        catchClauses: List<ElixirAst>,
        frame: Frame,
    ): OtpErlangObject? =
        taking(thrown, rescueClauses, catchClauses, frame)?.let { (body, scope) -> using(ValueUse.READ) { eval(body, scope) } }

    /**
     * The body of the first of [rescueClauses] or [catchClauses] [thrown] matches, and the scope it runs in, or `null`
     * where none does.
     */
    private fun taking(
        thrown: Thrown,
        rescueClauses: List<ElixirAst>,
        catchClauses: List<ElixirAst>,
        frame: Frame,
    ): Pair<ElixirAst, Frame>? {
        for (arrow in rescueClauses) {
            val (head, body) = arrowParts(arrow)
            val scope = frame.copy(thrown.stacktrace)

            if (thrown.kind == "error" && rescue(head.single(), thrown, scope)) return body to scope
        }

        for (arrow in catchClauses) {
            val (head, body) = arrowParts(arrow)
            val (patterns, guards) = clauseHead(head)
            val scope = frame.copy(thrown.stacktrace)
            val kindPattern = when (patterns.size) {
                1 -> null
                2 -> patterns[0]
                else -> decline("a catch clause of ${patterns.size} patterns")
            }
            val values = listOfNotNull(kindPattern?.let { atom(thrown.kind) }, thrown.reason)

            if (kindPattern == null && thrown.kind != "throw") continue
            if (matches(listOfNotNull(kindPattern, patterns.last()), values, scope) && guards(guards, scope)) return body to scope
        }

        return null
    }

    /** Whether a `rescue` clause's [head] rescues [thrown], binding its variable in [scope] where it does. */
    private fun rescue(head: ElixirAst, thrown: Thrown, scope: Frame): Boolean {
        val reason = thrown.reason
        val (left, aliases) = rescues(head, scope)
        val erlangAliases = if (aliases == null) {
            listOf(ERLANG_ERROR)
        } else {
            seen(reason)

            val elixir = aliases.any { alias ->
                reason is OtpErlangMap && reason.get(STRUCT)?.let { equal(it, atom(alias), false) } == true &&
                    isException(reason)
            }
            val erlang = aliases.filter { erlangGuard(it) != null }

            // `rescue_guards/3` gives no guard for no aliases, so they rescue every error.
            if (aliases.isNotEmpty() && !elixir && erlang.none { erlangGuard(it)!!(reason) }) return false

            erlang.reversed()
        }

        if (isUnderscore(left)) return true

        val value = if (erlangAliases.isEmpty()) {
            reason
        } else {
            normalize(reason, rescueStacktrace(reason, thrown.stacktrace, erlangAliases))
        }

        // `elixir_erl_try` binds the variable by a `=` heading the clause's body.
        if (!matches(listOf(left), listOf(value), scope)) error(tuple(atom("badmatch"), value))

        return true
    }

    /** A rescue clause's variable and the aliases it rescues, `null` for a variable's, as `expand_rescue` reads it. */
    private fun rescues(node: ElixirAst, frame: Frame): Pair<ElixirAst, List<String>?> =
        when (val head = rescueHead(node, run.level)) {
            is RescueHead.Variable -> head.variable to null
            is RescueHead.In ->
                if (isVariable(head.left)) head.left to rescuedBy(head.right, frame)
                else decline("a rescue whose left isn't a variable")
            RescueHead.Expanded, RescueHead.Stopped -> decline("a rescue clause's head")
        }

    /** The aliases [right] evaluates to, which `normalize_rescue` takes as an atom or a list of atoms. */
    private fun rescuedBy(right: ElixirAst, frame: Frame): List<String> {
        val value = eval(right, frame)
        val elements = if (value is OtpErlangAtom) listOf(value) else properElements(value)

        return elements?.map { (it as? OtpErlangAtom)?.atomValue() ?: decline("a rescue of a value that isn't an alias") }
            ?: decline("a rescue of a value that isn't an alias")
    }

    /** The stacktrace `normalize_rescue/5` passes `Exception.normalize/3` for [reason], rescued by [erlangAliases]. */
    private fun rescueStacktrace(
        reason: OtpErlangObject,
        stacktrace: OtpErlangObject,
        erlangAliases: List<String>,
    ): OtpErlangObject {
        val requires = REQUIRES_STACKTRACE +
            if (RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO.isSufficient(run.level)) REQUIRES_STACKTRACE_FROM_ERROR_INFO else emptyList()
        val dynamic = { modules: List<String> ->
            if (modules.any { stacktraceGuard(it)(reason) }) stacktrace else EMPTY
        }

        if (ERLANG_ERROR in erlangAliases) return dynamic(requires)

        val (some, rest) = if (RESCUE_LIST_STACKTRACE_FOR_ANY.isSufficient(run.level)) {
            erlangAliases.partition { it in requires }
        } else {
            erlangAliases.takeWhile { it in requires } to erlangAliases.dropWhile { it in requires }
        }

        return when {
            some.isEmpty() -> EMPTY
            rest.isEmpty() -> stacktrace
            else -> dynamic(some)
        }
    }

    /** `erl_rescue_stacktrace_for/3`. */
    private fun stacktraceGuard(module: String): (OtpErlangObject) -> Boolean =
        if (module == "Elixir.KeyError") {
            { reason -> isRecord(reason, 2, "badkey") }
        } else {
            erlangGuard(module) ?: { false }
        }

    /** `erl_rescue_guard_for/3`: whether an Erlang error is [module]'s exception, `null` where none is. */
    private fun erlangGuard(module: String): ((OtpErlangObject) -> Boolean)? {
        val equals = { name: String -> { reason: OtpErlangObject -> reason == atom(name) } }
        val record = { size: Int, name: String -> { reason: OtpErlangObject -> isRecord(reason, size, name) } }

        return when (module) {
            "Elixir.UndefinedFunctionError" -> equals("undef")
            "Elixir.FunctionClauseError" -> equals("function_clause")
            "Elixir.SystemLimitError" -> equals("system_limit")
            "Elixir.ArithmeticError" -> equals("badarith")
            "Elixir.CondClauseError" -> equals("cond_clause")
            "Elixir.BadArityError" -> record(2, "badarity")
            "Elixir.BadFunctionError" -> record(2, "badfun")
            "Elixir.MatchError" -> record(2, "badmatch")
            "Elixir.CaseClauseError" -> record(2, "case_clause")
            "Elixir.WithClauseError" ->
                record(2, if (WITH_ELSE_CLAUSE_ERROR.isSufficient(run.level)) "else_clause" else "with_clause")
            "Elixir.TryClauseError" -> record(2, "try_clause")
            "Elixir.BadStructError" ->
                if (STRUCT_UPDATE_IS_MAP_UPDATE.isSufficient(run.level)) null else record(3, "badstruct")
            "Elixir.BadMapError" -> record(2, "badmap")
            "Elixir.BadBooleanError" -> record(3, "badbool")
            "Elixir.KeyError" -> { reason -> isRecord(reason, 2, "badkey") || isRecord(reason, 3, "badkey") }
            "Elixir.ArgumentError" -> { reason -> reason == atom("badarg") || isRecord(reason, 2, "badarg") }
            ERLANG_ERROR -> { reason ->
                val struct = !RESCUE_EXCEPTION_KEY_PRESENT.isSufficient(run.level) || (reason as? OtpErlangMap)?.get(STRUCT) != null

                !(reason is OtpErlangMap && struct && reason.get(EXCEPTION) != null)
            }
            else -> null
        }
    }

    /** Whether [map]'s `__exception__` marks it an exception, as a `rescue` of its struct's alias reads it. */
    private fun isException(map: OtpErlangMap): Boolean {
        val exception = map.get(EXCEPTION) ?: return false

        return RESCUE_EXCEPTION_KEY_PRESENT.isSufficient(run.level) || seen(exception) == TRUE
    }

    private fun evalFor(args: List<ElixirAst>, frame: Frame): OtpErlangObject {
        val qualifiers = args.dropLast(1)
        val options = args.last()
        val body = doOption(options)
        val reduce = optionOrNull(options, "reduce")
        // `expand_for/4` expands the options first, and the generators start from their scope.
        val outer = frame.copy()
        val start = frame.copy()
        val arrows = if (reduce != null) arrows(body) else emptyList()
        // Where an option declines, the qualifiers and the body may run. The `for` reads each option, as it does each
        // generator's enumerable, each filter and a `reduce:`'s body, whatever reads the `for`'s value.
        val option = { node: ElixirAst ->
            selecting(qualifiers + arrows.ifEmpty { listOf(body) }, heads(arrows), emptyList(), start) {
                using(ValueUse.READ) { eval(node, start) }
            }
        }

        if (reduce != null) {
            var acc = option(reduce)
            // What the last pass that moved the accumulator moved it to.
            var movedTo: OtpErlangObject? = null
            val comprehended = Comprehended(
                false,
                outer,
                arrows,
                heads(arrows),
                { listOf(acc) },
                // An iteration that declines gives the next an accumulator that isn't known.
                { acc = unknownOf(listOf(acc) + it.holds) },
            ) { iterations ->
                // Any number of them, none included, may run: each starts from, and ends in, an accumulator not known.
                val started = acc
                val before = joinedUnknown(listOf(acc))

                acc = before
                if (!iterations()) {
                    acc = started
                    return@Comprehended false
                }
                val joined = if (holdsAlready(before, acc)) before else joinedUnknown(listOf(before, acc))
                // A pass that moves it on from where the last one moved it may build on it without end, as a body
                // building a container around it, or a function, does.
                acc = if (joined !== before && before === movedTo) ModuleUnknown else joined
                (acc !== before).also { if (it) movedTo = acc }
            }

            try {
                comprehend(qualifiers, 0, start, comprehended) { scope ->
                    acc = using(ValueUse.READ) { clauses(arrows, listOf(acc), scope) } ?: error(tuple(atom("case_clause"), acc))
                }
            } catch (declined: Declined) {
                declined.holds += acc
                throw declined
            }

            return acc
        }

        val intoNode = optionOrNull(options, "into")
        // `Collectable.into/1` runs before the generators.
        val into = intoNode?.let(option)
        val uniqNode = optionOrNull(options, "uniq")
        // `build_inline/7`: an Erlang comprehension where every generator is a bitstring's, with no `uniq: true`, into
        // `[]` or `{bin, _, []}`, which both `""` and `<<>>` translate to.
        val intoForm = intoFormOf(intoNode)
        val inline = (uniqNode as? ElixirAst.Literal.Atom)?.name != "true" &&
            (intoForm == IntoForm.LIST || intoForm == IntoForm.BINARY) &&
            qualifiers.all { isBitstringGenerator(it) || !isListGenerator(it) }
        val collection = selecting(qualifiers + body, emptyList(), emptyList(), start) { collection(intoForm, into) }
        val uniq = uniqNode?.let { truthy(option(it)) } == true
        val values = mutableListOf<OtpErlangObject>()
        val comprehended = Comprehended(inline, outer, listOf(body))

        // Where it collects `into:` something, the `for` reads its body's value, whatever reads its own.
        val bodyUse = if (intoNode == null) use else ValueUse.READ

        built(values) {
            comprehend(qualifiers, 0, start, comprehended) { scope ->
                val value = using(bodyUse) { eval(body, scope) }

                if (!uniq || values.none { ProgressManager.checkCanceled(); equal(it, value, true) }) {
                    collection.take(value)
                    values += value
                }
            }
        }

        if (!comprehended.overUnknown) return collection.collect(values)
        // Any of them may be collected, so where the collection may reject one, Elixir may raise.
        if (values.any(collection.mayReject)) assume()

        return collection.unknown(values)
    }

    /**
     * What a `for` collects into: [take] each result as its body gives it, after `uniq:`, and [collect] them at the
     * end, as `elixir_erl_for` builds the collection; [unknown], what the collection is where any of the results may be
     * collected; and [mayReject], whether [collect] may raise on a result, where [take] doesn't check it.
     */
    private class Collection(
        val take: (OtpErlangObject) -> Unit,
        val collect: (List<OtpErlangObject>) -> OtpErlangObject,
        val unknown: (List<OtpErlangObject>) -> OtpErlangObject = ::unknownOf,
        val mayReject: (OtpErlangObject) -> Boolean = { false },
    )

    /** A `for`'s `into:` form, as `inline_or_into/1` and `build_into/7` read it. */
    private enum class IntoForm {
        /** `[]`, or no `into:`. */
        LIST,

        /** `%{}`. */
        MAP,

        /** `""` or `<<>>`, which both translate to `{bin, _, []}`. */
        BINARY,

        /** Any other, which `Collectable.into/1` collects into. */
        COLLECTABLE,
    }

    /** Whether a `for` of [options] collects through a `Collectable` implementation. */
    internal fun collects(options: ElixirAst): Boolean = intoFormOf(optionOrNull(options, "into")) == IntoForm.COLLECTABLE

    private fun intoFormOf(form: ElixirAst?): IntoForm =
        when {
            form == null || form is ElixirAst.ListNode && form.elements.isEmpty() -> IntoForm.LIST
            isCall(form, "%{}", 0) -> IntoForm.MAP
            form is ElixirAst.Literal.Binary && form.bytes.isEmpty() || isCall(form, "<<>>", 0) -> IntoForm.BINARY
            else -> IntoForm.COLLECTABLE
        }

    /**
     * [IntoForm.LIST] and [IntoForm.BINARY] collect inline, [IntoForm.MAP] into a list `maps:from_list/1` converts at
     * the end, and [IntoForm.COLLECTABLE] through `Collectable.into/1`, which takes each result as it comes.
     */
    private fun collection(intoForm: IntoForm, into: OtpErlangObject?): Collection {
        val fromList = { results: List<OtpErlangObject> -> natives.call("maps", "from_list", listOf(list(results))).answer }

        return when (intoForm) {
            IntoForm.LIST -> Collection({}, ::list)
            // `maps:from_list/1` raises only on an element that isn't a pair.
            IntoForm.MAP -> Collection({}, fromList) { pairKey(it) == null }
            // `build_inline_each/7`.
            IntoForm.BINARY ->
                Collection({ if (seen(it) !is OtpErlangBitstr) error(tuple(atom("badarg"), it)) }, bits::concat, unknown = ::unknownBinaryOf)
            // A collector rejects a result with an `ArgumentError` from 1.17, a `FunctionClauseError` before.
            IntoForm.COLLECTABLE -> when (into) {
                is OtpErlangList if into.arity() == 0 -> Collection({}, ::list)
                is OtpErlangMap if into.arity() == 0 ->
                    Collection({ if (pairKey(seen(it)) == null) decline("for into a map: %s", it) }, fromList)
                is OtpErlangBinary if into.size() == 0 ->
                    Collection({ if (seen(it) !is OtpErlangBitstr) decline("for into a binary: %s", it) }, bits::concat, unknown = ::unknownBinaryOf)
                // `Collectable.into/1` is given it.
                else -> {
                    if (mayRunAStructsCode(COLLECTABLE, listOf(into!!))) run.unfinished.changing()
                    calling(listOf(into), { null }) { decline("for into: %s", into) }
                }
            }
        }
    }

    /**
     * How `elixir_erl_for` translates a `for`: as an Erlang comprehension or not, and the scope the `for` starts in; and
     * its [body], which runs for each element the qualifiers reach, with [patterns], each bound to an unknown holding
     * what [held] gives when a qualifier declines, [declines], told what an iteration that declines held, and [repeated],
     * which runs the iterations past a generator over a value not known, told whether one reached the body, and gives
     * whether what a later pass starts from moved.
     */
    private class Comprehended(
        val inline: Boolean,
        val outer: Frame,
        val body: List<ElixirAst>,
        val patterns: List<ElixirAst> = emptyList(),
        val held: () -> List<OtpErlangObject> = { emptyList() },
        val declines: (Declined) -> Unit = {},
        val repeated: (iterations: () -> Boolean) -> Boolean = { it(); false },
    ) {
        /** How many iterations reached the body ([comprehend]). */
        var reached = 0

        /** Whether an iteration past a generator over an enumerable not known reached the body, so what the `for` gives isn't known. */
        var overUnknown = false
    }

    /**
     * A generator over [value], which isn't known: the qualifiers after it and the body, [rest], may run any number of
     * times, none included, and none where [patterns], a bitstring generator's [segments] or a list generator's
     * pattern, can match no element ([mayMatchUnknown]). They run as an arm that may not ([joined]), each of [patterns]
     * bound afresh to what isn't known ([Frame.boundAfresh]), where [guards] may keep it ([keeps]), [continuing] from
     * them, each pass in its own [Comprehended.repeated], again from where the read and the pass joined, as a later
     * iteration sees what an earlier one configured, wrote or left, until neither the state ([RunState.isAt]) nor what
     * it left moves.
     */
    private fun overUnknown(
        value: OtpErlangObject,
        patterns: List<ElixirAst>,
        rest: List<ElixirAst>,
        frame: Frame,
        comprehended: Comprehended,
        guards: List<ElixirAst> = emptyList(),
        segments: Boolean = false,
        continuing: (Frame) -> Unit,
    ) {
        val bound = { frame.boundAfresh(patterns, value) }
        val mayMatch = if (segments) bits.mayMatchUnknown(patterns, bound()) else patterns.all { mayMatchUnknown(it, Unknown, bound) }

        if (!mayMatch) return

        do {
            val before = run.state()
            val moved = comprehended.repeated {
                val scope = bound()

                mayReach(comprehended, scope, rest) {
                    // The guards run as each iteration's filters ([guardsKeep]), so they may raise past what earlier
                    // ones wrote.
                    if (keeps(guards, scope)) continuing(scope)
                }
            }
        } while (moved || !before.isAt(run.state()))
    }

    /**
     * Runs [body] in [scope] as an arm that may not be taken ([joined]), before [rest]: whether it reached the `for`'s
     * body, which then makes the `for`'s value one not known.
     */
    private fun mayReach(comprehended: Comprehended, scope: Frame, rest: List<ElixirAst>, body: () -> Unit): Boolean {
        val reached = comprehended.reached

        joined(listOf(MaybeArm({ marks(rest, scope) + comprehended.held() }) { body(); NIL }), skipped = NIL)

        return (comprehended.reached > reached).also { if (it) comprehended.overUnknown = true }
    }

    /**
     * [select], a qualifier of this comprehension, [selecting] [rest]: where it declines, [patterns] hold [values] and
     * what [Comprehended.held] gives then, the accumulator the iterations before it left.
     */
    private inline fun <T> Comprehended.qualifying(
        rest: List<ElixirAst>,
        patterns: List<ElixirAst>,
        values: List<OtpErlangObject>,
        frame: Frame,
        select: () -> T,
    ): T =
        selecting(rest, patterns, values, frame) {
            try {
                select()
            } catch (declined: Declined) {
                declined.holds += held()
                throw declined
            }
        }

    /** [emit] once per element the qualifiers from [index] reach, with a scope binding each generator's pattern. */
    private fun comprehend(qualifiers: List<ElixirAst>, index: Int, frame: Frame, comprehended: Comprehended, emit: (Frame) -> Unit) {
        ProgressManager.checkCanceled()

        if (index == qualifiers.size) {
            comprehended.reached++
            return emit(frame)
        }

        fun next(scope: Frame) = comprehend(qualifiers, index + 1, scope, comprehended, emit)

        val qualifier = qualifiers[index]
        // Where a qualifier declines, the qualifiers after it and the body may run.
        val rest = qualifiers.subList(index + 1, qualifiers.size) + comprehended.body
        // An iteration that declines doesn't end the loop.
        val turn = InTurn<Thrown>()

        // The qualifiers after this one and the body, in [scope], as an arm that may not be taken ([mayReach])
        // where the qualifier may keep the element.
        fun follow(keep: Keep, scope: Frame) {
            when (keep) {
                Keep.YES -> next(scope)
                Keep.NO -> {}
                Keep.MAYBE -> mayReach(comprehended, scope, rest) { next(scope) }
            }
        }

        if (isListGenerator(qualifier)) {
            val (head, enumerable) = (qualifier as ElixirAst.Call).arguments!!
            val (patterns, guards) = clauseHead(ElixirAst.ListNode(head.meta, listOf(head)))
            val heads = listOf(head) + comprehended.patterns
            val value = comprehended.qualifying(rest, heads, emptyList(), frame) { using(ValueUse.READ) { eval(enumerable, frame) } }

            if (isUnknown(value)) {
                // The generator calls its `Enumerable` implementation, which may be a module being compiled's or the project's.
                comprehended.qualifying(rest, heads, listOf(value), frame) {
                    if (givenAStruct(ENUMERABLE, listOf(value), marks = true) { Origin.Enumerable(value) }) {
                        unread("Enumerable of %s", value)
                    }
                    enumerated(value)
                }

                assume()
                return overUnknown(value, patterns, rest, frame, comprehended, guards = guards, continuing = ::next)
            }

            for (element in comprehended.qualifying(rest, heads, listOf(value), frame) { natives.enumerate(value) }) {
                turn.iterate(comprehended.declines) {
                    val scope = frame.copy()

                    val keep = comprehended.qualifying(rest, heads, listOf(element), frame) {
                        val matched = matches(patterns, listOf(element), scope, fresh = true)

                        if (matched) guardsKeep(guards, scope) else Keep.NO
                    }

                    follow(keep, scope)
                }
            }
        } else if (isBitstringGenerator(qualifier)) {
            val generator = (qualifier as ElixirAst.Call).arguments!!
            val (segments, bitstring) = if (frame.source) {
                val (last, bitstring) = (generator.last() as ElixirAst.Call).arguments!!

                generator.dropLast(1) + last to bitstring
            } else {
                // Expanded, it is `<<(<<segments>>) <- bitstring>>`.
                val (left, bitstring) = (generator.single() as ElixirAst.Call).arguments!!

                ((left as? ElixirAst.Call)?.takeIf { isCall(it, "<<>>", it.arguments?.size ?: -1) }?.arguments
                    ?: decline("a bitstring generator that isn't expanded")) to bitstring
            }

            val heads = segments + comprehended.patterns
            val value = comprehended.qualifying(rest, heads, emptyList(), frame) { using(ValueUse.READ) { eval(bitstring, frame) } }

            if (isUnknown(value) && mayBeOf(value, UnknownBinary)) {
                // A bitstring generator takes any binary, which segments that match none skip.
                if (value !== UnknownBinary) assume()

                return overUnknown(value, segments, rest, frame, comprehended, segments = true, continuing = ::next)
            }

            comprehended.qualifying(rest, heads, listOf(value), frame) {
                bits.generate(segments, value, frame, comprehended.inline, comprehended.outer) { scope ->
                    turn.iterate(comprehended.declines) { next(scope) }
                }
            }
        } else {
            // A filter tests truthiness, so it raises on no value.
            val keep = comprehended.qualifying(rest, comprehended.patterns, emptyList(), frame) {
                val value = using(ValueUse.READ) { eval(qualifier, frame) }

                orOnUnknown(Keep.MAYBE) { if (truthy(value)) Keep.YES else Keep.NO }
            }

            follow(keep, frame)
        }

        turn.declined?.let { throw it }
    }

    /**
     * A `with` of [args]; in [tail] position, so are its `do` and its `else` clauses' values. Where a clause's match
     * declines on a value not known ([Declined.onValue]), the clauses after it and what the `with` gives where it doesn't
     * match are arms that may be taken ([joined]).
     */
    private fun evalWith(args: List<ElixirAst>, frame: Frame, tail: Boolean): OtpErlangObject {
        val clauses = args.dropLast(1)
        val options = args.last()
        val elseOption = optionOrNull(options, "else")
        val elses = elseOption?.let(::arrows).orEmpty()
        val elseHeads = heads(elses)

        /** The `with` from its clause [from] on in [scope]; in [atTail] position, so are its `do` and `else` values. */
        fun evalFrom(from: Int, scope: Frame, atTail: Boolean): OtpErlangObject {
            for (index in from until clauses.size) {
                val clause = clauses[index]
                // Where it declines, the clauses after it, the `do` and the `else` clauses may run.
                val rest = buildList {
                    addAll(clauses.subList(index + 1, clauses.size))
                    add(doOption(options))
                    addAll(elses)
                }

                if (!isCall(clause, "<-", 2)) {
                    // The `with` discards the value of a clause that isn't a match.
                    selecting(rest, elseHeads, emptyList(), scope) {
                        using(ValueUse.DISCARDED) { eval(clause, scope) }
                    }
                    continue
                }

                val (head, right) = (clause as ElixirAst.Call).arguments!!
                val (patterns, guards) = clauseHead(ElixirAst.ListNode(head.meta, listOf(head)))
                val heads = listOf(head) + elseHeads
                val value = selecting(rest, heads, emptyList(), scope) { eval(right, scope) }
                fun unmatched(inTail: Boolean): OtpErlangObject {
                    if (elseOption == null) return value
                    // `translate_with_else/3` makes a lone variable clause the last of the `case`, not one of its own.
                    val error = when {
                        elses.singleOrNull()?.let(::clauseVariables)?.size == 1 -> "case_clause"
                        WITH_ELSE_CLAUSE_ERROR.isSufficient(run.level) -> "else_clause"
                        else -> "with_clause"
                    }

                    return clauses(elses, listOf(value), frame, tail = inTail) ?: error(tuple(atom(error), value))
                }
                val matched = try {
                    selecting(rest, heads, listOf(value), scope, tests = true) {
                        matches(patterns, listOf(value), scope) && guards(guards, scope)
                    }
                } catch (declined: Declined) {
                    if (!declined.onValue) throw declined

                    val bound = mayMatch(patterns, guards, value, scope.copy()) ?: return unmatched(atTail)

                    return joined(
                        listOf(
                            MaybeArm({ marks(rest, bound) }) { evalFrom(index + 1, bound, false) },
                            MaybeArm({ marks(elses, frame) }) { unmatched(false) },
                        ),
                    )
                }

                if (!matched) return unmatched(atTail)
            }

            return eval(doOption(options), scope, atTail)
        }

        return evalFrom(0, frame.copy(), tail)
    }

    /** [arrow]'s patterns where its head is only variables, with no guard, else `null`. */
    private fun clauseVariables(arrow: ElixirAst): List<ElixirAst>? {
        val (patterns, guards) = clauseHead(arrowParts(arrow).first)

        return patterns.takeIf { guards.isEmpty() && it.all(::isVariable) }
    }

    /**
     * The body of the first of [arrows] whose head matches [values], evaluated, or `null` where none does; [fresh] as
     * [matches] takes it. Where [subject] declined, [values] hold what it would have given, and only an arm after one
     * passed over is taken ([Arms]). In [tail] position, so is the body's value.
     */
    private fun clauses(
        arrows: List<ElixirAst>,
        values: List<OtpErlangObject>,
        frame: Frame,
        fresh: Boolean = false,
        subject: Declined? = null,
        tail: Boolean = false,
    ): OtpErlangObject? {
        val arms = Arms(subject, values) { soleArm(arrows.map { arrowParts(it).second }, frame) }

        for ((index, arrow) in arrows.withIndex()) {
            val (head, body) = arrowParts(arrow)
            val (patterns, guards) = clauseHead(head)

            if (patterns.size != values.size) continue

            val scope = frame.copy()
            val rest = arrows.subList(index, arrows.size)
            val test = {
                selecting(rest, heads(rest), values, frame, tests = true) { matches(patterns, values, scope, fresh) && guards(guards, scope) }
            }

            if (arms.tested(body, scope, patterns, guards, test)) return arms.taken(body, scope, tail)
        }

        return arms.none()
    }

    /**
     * The arms of a loop that takes the first whose test holds. An arm whose test declines is passed over where its
     * value only raises ([onlyRaises]) and the decline is [passable]: a project that compiles doesn't take it, so the
     * next arm is tried, and one taken after it assumes the raise away. Where every other arm only raises, whichever
     * order they come in, [sole] is the one left: it is taken, on the same assumption, where its test or a [passable]
     * [subject] declines. Where [subject], the decline that gave the values the arms test, is set, only an arm after one
     * passed over, or [sole], is taken; otherwise the loop declines as [subject] did. Where [subject] isn't set and a test
     * declines on one of [values] that isn't known ([Declined.onValue]), its arm may be taken: it and the arm taken, or
     * where none is, the others that may be, run as arms that may not run, and they join ([joined]).
     */
    private inner class Arms(
        private val subject: Declined? = null,
        private val values: List<OtpErlangObject> = emptyList(),
        sole: () -> ElixirAst? = { null },
    ) {
        private val sole by lazy(LazyThreadSafetyMode.NONE, sole)

        /** The unguarded patterns of the arms that may be taken, each with the frame it matches in. */
        private val covering = ArrayList<Pair<List<ElixirAst>, Frame>>()

        /**
         * The combinations of what [values] may be ([possibleCombinations]) that none of [covering] matches yet, `null`
         * where they can't be listed.
         */
        private val uncovered by lazy(LazyThreadSafetyMode.NONE) {
            values.ifEmpty { null }?.let { possibleCombinations(it) }?.toMutableList()
        }

        /** How many of [covering] [uncovered] was read over. */
        private var coveredOver = 0

        /**
         * Whether every combination of what [values] may be matches one of [covering], so that the raise of no arm matching
         * can't come.
         */
        private fun covered(): Boolean {
            if (covering.isEmpty()) return false
            val left = uncovered ?: return false

            while (coveredOver < covering.size) {
                val (patterns, frame) = covering[coveredOver++]

                left.removeAll { combination -> orOnDecline(false) { matches(patterns, combination, frame.copy(), fresh = true) } }
            }

            return left.isEmpty()
        }

        /** The decline of the first arm passed over. */
        private var passed: Declined? = null

        /** The arms that may be taken, whose tests declined on a value not known; made at the first. */
        private var maybe: ArrayList<MaybeArm>? = null

        /** Whether an arm tested before may have been taken. */
        val uncertain get() = maybe != null

        /**
         * What [test], of the arm whose value is [body], whose [patterns] bind [frame] and whose [guards] it checks,
         * gives: `false` where it declines and the arm is passed over, or may be taken unless its guards can't hold.
         */
        fun tested(
            body: ElixirAst?,
            frame: Frame,
            patterns: List<ElixirAst> = emptyList(),
            guards: List<ElixirAst> = emptyList(),
            test: () -> Boolean,
        ): Boolean {
            // Past arms that may be taken for every value the subject may be, no later arm is.
            return (maybe == null || !covered()) && try {
                test()
            } catch (declined: Declined) {
                if (subject == null && declined.onValue) {
                    if (guards.isEmpty() && patterns.size == values.size && uncovered != null) covering += patterns to frame.copy()
                    if (mayBind(patterns, guards, frame)) {
                        (maybe ?: ArrayList<MaybeArm>().also { maybe = it }) += armOf(body, frame)
                    }

                    return false
                }

                val left = body != null && body === sole

                if (subject?.let(::passable) == false || !passable(declined) || !left && !onlyRaises(body, frame)) {
                    throw subject ?: declined
                }

                run.unfollowedCodeRan()
                passed = passed ?: declined
                left
            }
        }

        /**
         * Whether the arm whose test declined on a value not known may be taken, binding [patterns] in [frame] as it
         * reads them: each pattern is matched against its value, and none may fail to match where the parts it reads are
         * known; the variables a match left unbound are bound to what their own value may hold ([Frame.bindUnknownOf]);
         * and one of [guards] may hold there ([mayHold]).
         */
        private fun mayBind(patterns: List<ElixirAst>, guards: List<ElixirAst>, frame: Frame): Boolean {
            val pending = PatternBindings(fresh = false)
            val pairs = patterns.zip(values)
            val noneFails = pairs.all { (pattern, value) ->
                orOnDecline(true) { match(pattern, value, frame, pending) }
            }

            if (!noneFails) return false

            frame.vars.putAll(pending.vars)
            pairs.forEach { (pattern, value) -> frame.bindUnknownOf(listOf(pattern), value) }

            return mayHold(guards, frame)
        }

        /** [body], of the arm taken, evaluated in [frame], in [tail] position or not. */
        fun taken(body: ElixirAst, frame: Frame, tail: Boolean): OtpErlangObject {
            if (passed == null && subject != null && passable(subject) && body === sole) {
                run.unfollowedCodeRan()
                passed = subject
            }
            if (uncertain) return taken(armOf(body, frame))
            pastPassedOver()

            return eval(body, frame, tail)
        }

        /** [arm], which may be taken where none of the arms that may be is, joined with them. */
        fun taken(arm: MaybeArm): OtpErlangObject {
            pastPassedOver()

            return joined(maybe.orEmpty() + arm)
        }

        /** Where an arm before was passed over, Elixir may have raised there, which is taken not to happen ([assume]); else [subject] declines. */
        private fun pastPassedOver() {
            if (passed == null) subject?.let { throw it } else assume()
        }

        /**
         * No arm is known to be taken: where some may be, their join, as no clause may match unless they cover every
         * value the subject may be ([covered]); where one was passed over, or the values weren't known, the loop
         * declines; else `null`.
         */
        fun none(): OtpErlangObject? {
            maybe?.let {
                if (!covered()) assume()

                return joined(it)
            }
            (subject ?: passed)?.let { throw it }

            return null
        }
    }

    /** An arm that may not be taken: what it is given ([marks]), whether it only [raises], and its value once [run]. */
    private class MaybeArm(val marks: () -> List<OtpErlangObject>, val raises: () -> Boolean = { false }, val run: () -> OtpErlangObject)

    /** The arm whose value is [body], evaluated in [frame]. */
    private fun armOf(body: ElixirAst?, frame: Frame) =
        MaybeArm({ marks(listOfNotNull(body), frame) }, { onlyRaises(body, frame) }) {
            eval(body ?: decline("an arm that stopped expanding"), frame)
        }

    /**
     * What [arms], any of which may be the one Elixir takes, give, with, where none of them may run, [skipped], the
     * value then, and the run as it was before them: each runs from the run's state before them ([RunState]), as code
     * that may not run ([Run.mayNotRun]), and their values and the states they end in join ([joinOf]); the states join
     * as [Run.joinedState] says. An arm that only raises isn't run. Where every arm raises, they raise the one raise they
     * are ([joinedRaise]), else a value not known. Where an arm raises, that raise is taken not to happen ([assume]);
     * where one declines, every arm was given what it holds. Nested past the thread's stack, the arms decline at the
     * outermost.
     */
    private fun joined(arms: List<MaybeArm>, skipped: OtpErlangObject? = null): OtpErlangObject {
        val before = run.state()
        val values = ArrayList<OtpErlangObject>()
        val returned = ArrayList<RunState>()
        val raisedIn = ArrayList<RunState>()
        val raised = ArrayList<Thrown>()
        var raises = false

        val outermost = run.speculating == 0
        var ran = false

        run.speculating++
        try {
            fun runEach() {
                for (arm in arms) {
                    run.takeArm()
                    if (arm.raises()) {
                        raises = true
                        continue
                    }
                    run.restore(before)
                    try {
                        values += arm.run()
                        returned += run.state()
                    } catch (thrown: Thrown) {
                        raised += thrown
                        raisedIn += run.state()
                    }
                }
            }

            if (outermost) run.unlessTooDeep({ decline("arms over a value not known nested past the thread's stack") }) { runEach() } else runEach()
            ran = true
        } catch (declined: Declined) {
            before.read?.let { run.config?.restore(it) }
            throw gave(declined) { add(arms.flatMap { it.marks() }, run.compiling.keys) }
        } finally {
            run.speculating--
            // Past a decline or the thread's stack, the code past the arms may read what those that ran wrote.
            if (!ran) run.keepWritten(returned + raisedIn)
        }

        run.restore(run.joinedState(before, if (skipped != null) returned + before else returned, raisedIn))
        if (values.isEmpty() && skipped == null) {
            // Every arm raises.
            if (!raises && raised.isNotEmpty()) joinedRaise(raised)?.let { throw it }

            return unlessRaised(Unknown)
        }
        if (raised.isNotEmpty() || raises) assume()

        return joinOf(values + listOfNotNull(skipped))
    }

    /** Whether [body] only raises: it is a call of a native that never returns ([Natives.neverReturns]). */
    private fun onlyRaises(body: ElixirAst?, frame: Frame): Boolean {
        val call = body as? ElixirAst.Call ?: return false
        val (module, function) = remoteOf(call, frame) ?: return false

        return natives.neverReturns(module, function, call.arguments?.size ?: return false)
    }

    /** The one of [bodies], each an arm's value, that doesn't only raise, where there are others and each of them does. */
    private fun soleArm(bodies: List<ElixirAst?>, frame: Frame): ElixirAst? =
        bodies.filterNot { onlyRaises(it, frame) }.singleOrNull()?.takeIf { bodies.size > 1 }

    /** Whether [declined] leaves nothing a pass-over would drop: it neither stops nor ended, and was given no module. */
    private fun passable(declined: Declined) = !declined.stops && !declined.ended && declined.given.none

    /** The module and function [call] runs, where it is a remote call of a module its code names: a capture runs none. */
    fun remoteOf(call: ElixirAst.Call, frame: Frame): Pair<String, String>? {
        if (isCall(call, "&", 1)) return null
        if (frame.source) return (frame.module.dispatches.of(call) as? Dispatched.Remote)?.let { it.module to it.name }

        val callee = call.callee as? ElixirAst.Call ?: return null
        if (!isCall(callee, ".", 2)) return null
        val (left, right) = callee.arguments!!.map { (it as? ElixirAst.Literal.Atom)?.name ?: return null }

        return left to right
    }

    /**
     * Whether each of [patterns] matches its value, binding their variables in [frame] where all do, or, where it
     * declines on a value not known ([Declined.onValue]), those that matched: afresh where [fresh], as a fun
     * head and a generator bind them, the others then unbound.
     */
    private fun matches(
        patterns: List<ElixirAst>,
        values: List<OtpErlangObject>,
        frame: Frame,
        fresh: Boolean = false,
    ): Boolean {
        val pending = PatternBindings(fresh)
        val matched = try {
            patterns.indices.all { match(patterns[it], values[it], frame, pending) }
        } catch (declined: Declined) {
            if (declined.onValue) {
                if (fresh) frame.unbind(patterns)
                frame.vars.putAll(pending.vars)
            }

            throw declined
        }

        if (!matched) return false

        frame.vars.putAll(pending.vars)

        return true
    }

    /** Whether [pattern] matches [value], binding its variables in [pending]. */
    internal fun match(pattern: ElixirAst, value: OtpErlangObject, frame: Frame, pending: PatternBindings): Boolean {
        ProgressManager.checkCanceled()

        if (isVariable(pattern)) {
            if (isUnderscore(pattern)) return true

            val binding = frame.binding(pattern) ?: decline("binds a variable with no version")
            // A version already bound is the same Erlang variable, so it is matched, unless the construct binds afresh.
            val bound = pending.vars[binding] ?: frame.vars[binding]?.takeUnless { pending.fresh }
                ?: return true.also { pending.vars[binding] = value }

            return equal(bound, value, true)
        }
        if (isUnknown(value) && !mayMatchUnknown(pattern, value) { if (pending.fresh) frame.boundAfresh(listOf(pattern), value) else frame }) return false
        seen(value)

        return when (pattern) {
            is ElixirAst.Literal, is ElixirAst.Alias, is ElixirAst.Value -> equal(eval(pattern, frame), value, true)
            is ElixirAst.Tuple -> matchTuple(pattern.elements, value, frame, pending)
            is ElixirAst.ListNode -> matchList(pattern.elements, value, frame, pending)
            is ElixirAst.Call -> matchCall(pattern, value, frame, pending)
            is ElixirAst.Block, is ElixirAst.Placeholder -> decline("a ${pattern.javaClass.simpleName} pattern")
        }
    }

    private fun matchTuple(
        patterns: List<ElixirAst>,
        value: OtpErlangObject,
        frame: Frame,
        pending: PatternBindings,
    ): Boolean =
        value is OtpErlangTuple && value.arity() == patterns.size &&
            allMatch(patterns.size) { match(patterns[it], value.elementAt(it), frame, pending) }

    /**
     * Whether each of [count] parts of a pattern matches ([part]), which a pattern needs all of: where one declines on a
     * value not known ([Declined.onValue]), the rest are matched still, as one that doesn't match fails the pattern
     * whatever that value is, and where none fails, the first such decline is thrown.
     */
    private inline fun allMatch(count: Int, part: (Int) -> Boolean): Boolean {
        var declined: Declined? = null

        for (index in 0 until count) {
            val matched = try {
                part(index)
            } catch (decline: Declined) {
                if (!decline.onValue) throw decline

                declined = declined ?: decline
                continue
            }

            if (!matched) return false
        }

        declined?.let { throw it }

        return true
    }

    private fun matchList(
        patterns: List<ElixirAst>,
        value: OtpErlangObject,
        frame: Frame,
        pending: PatternBindings,
    ): Boolean {
        val (elements, tail) = cells(value) ?: return false
        val last = patterns.lastOrNull()

        if (last != null && isCall(last, "|", 2)) {
            val (head, tailPattern) = (last as ElixirAst.Call).arguments!!
            val heads = patterns.dropLast(1) + head

            return elements.size >= heads.size && allMatch(heads.size + 1) {
                if (it < heads.size) match(heads[it], elements[it], frame, pending)
                else match(tailPattern, cons(elements.drop(heads.size), tail ?: EMPTY), frame, pending)
            }
        }

        return tail == null && elements.size == patterns.size &&
            allMatch(patterns.size) { match(patterns[it], elements[it], frame, pending) }
    }

    private fun matchCall(
        pattern: ElixirAst.Call,
        value: OtpErlangObject,
        frame: Frame,
        pending: PatternBindings,
    ): Boolean {
        val args = pattern.arguments ?: decline("a pattern call")

        return when ((pattern.callee as? ElixirAst.Literal.Atom)?.name) {
            "^" -> equal(pinnedValue(pattern, frame), value, true)
            "=" -> allMatch(args.size) { match(args[it], value, frame, pending) }
            "{}" -> matchTuple(args, value, frame, pending)
            "%{}" -> matchMap(args, value, frame, pending)
            "%" -> {
                val (name, fields) = args
                val struct = (value as? OtpErlangMap)?.get(STRUCT) ?: return false

                allMatch(2) {
                    if (it == 0) {
                        (!isUnknown(struct) || mayBeOf(struct, TRUE)) && seen(struct) is OtpErlangAtom && match(name, struct, frame, pending)
                    } else {
                        matchMap((fields as? ElixirAst.Call)?.arguments ?: decline("a struct pattern's fields"), value, frame, pending)
                    }
                }
            }
            "<<>>" -> bits.match(args, value, frame, pending)
            else -> decline("a pattern ${pattern.callee}")
        }
    }

    /** The value of the variable [pin], a `^`, pins. */
    private fun pinnedValue(pin: ElixirAst.Call, frame: Frame): OtpErlangObject =
        frame.binding(pin.arguments!!.single())?.let(frame.vars::get) ?: decline("a pin of an unbound variable")

    private fun matchMap(
        args: List<ElixirAst>,
        value: OtpErlangObject,
        frame: Frame,
        pending: PatternBindings,
    ): Boolean {
        val map = value as? OtpErlangMap ?: return false

        val pairs = args.flatMap { arg -> (arg as? ElixirAst.ListNode)?.elements ?: listOf(arg) }

        return allMatch(pairs.size) { index ->
            val (key, valuePattern) = (pairs[index] as? ElixirAst.Tuple)?.elements?.takeIf { it.size == 2 } ?: decline("a map pattern pair")
            val keyValue = if (isCall(key, "^", 1)) pinnedValue(key as ElixirAst.Call, frame) else eval(key, frame)
            val found = if (isUnknown(keyValue) && !mayBeOf(keyValue, *map.keys())) null else valueAt(map, keyValue, run.level)

            found != null && match(valuePattern, found, frame, pending)
        }
    }

    /** Whether any of [guards] holds, as a guard does: one that raises doesn't. */
    private fun guards(guards: List<ElixirAst>, frame: Frame): Boolean =
        guards.isEmpty() || guards.any { guard ->
            val value = guardValue(guard, frame) ?: FALSE

            (!isUnknown(value) || mayBeOf(value, TRUE)) && seen(value) == TRUE
        }

    /**
     * Whether any of [guards] may hold in [frame], which binds what a value not known holds: unless each gives a known
     * value other than `true`, or raises ([guards]).
     */
    private fun mayHold(guards: List<ElixirAst>, frame: Frame): Boolean = orOnDecline(true) { guards(guards, frame) }

    /**
     * [frame] with each variable [patterns] bind bound to what isn't known of [value] ([Frame.bindUnknownOf]), where each
     * may match it ([mayMatchUnknown]) and one of [guards] may hold there ([mayHold]); else `null`.
     */
    private fun mayMatch(patterns: List<ElixirAst>, guards: List<ElixirAst>, value: OtpErlangObject, frame: Frame): Frame? =
        frame.also { it.bindUnknownOf(patterns, value) }.takeIf { scope ->
            patterns.all { mayMatchUnknown(it, value) { scope } } && mayHold(guards, scope)
        }

    /**
     * Whether [pattern] may match [value], not known or holding what isn't, in the [frame] it gives: not where it is of
     * another type ([mayBe]), nor where a bitstring it holds can match none ([Bits.mayMatchUnknown]).
     */
    private fun mayMatchUnknown(pattern: ElixirAst, value: OtpErlangObject, frame: () -> Frame): Boolean {
        val parts = { nodes: List<ElixirAst> -> nodes.all { mayMatchUnknown(it, Unknown, frame) } }
        val mayBeOf = { term: OtpErlangObject -> mayBeOf(value, term) }

        return when (pattern) {
            is ElixirAst.Literal, is ElixirAst.Alias, is ElixirAst.Value -> mayBeOf(eval(pattern, frame()))
            is ElixirAst.Tuple -> mayBeOf(tuple()) && parts(pattern.elements)
            is ElixirAst.ListNode -> mayBeOf(EMPTY) && parts(pattern.elements)
            is ElixirAst.Call ->
                when ((pattern.callee as? ElixirAst.Literal.Atom)?.name) {
                    "<<>>" -> mayBeOf(UnknownBinary) && bits.mayMatchUnknown(pattern.arguments.orEmpty(), frame())
                    "=" -> pattern.arguments.orEmpty().all { mayMatchUnknown(it, value, frame) }
                    "{}" -> mayBeOf(tuple()) && parts(pattern.arguments.orEmpty())
                    "%{}", "%" -> mayBeOf(OtpErlangMap()) && parts(pattern.arguments.orEmpty())
                    "^" -> mayBeOf(orOnDecline(Unknown) { pinnedValue(pattern, frame()) })
                    "|" -> parts(pattern.arguments.orEmpty())
                    else -> true
                }
            else -> true
        }
    }

    /** Whether a generator's [guards] may keep the element [frame] binds ([guardsKeep]), as where they decline. */
    private fun keeps(guards: List<ElixirAst>, frame: Frame): Boolean =
        orOnUnknown(true) { guardsKeep(guards, frame) != Keep.NO }

    /** Whether a qualifier keeps an element: [YES], [NO], or, where what it reads isn't known, [MAYBE]. */
    private enum class Keep { YES, NO, MAYBE }

    /**
     * Whether a generator's [guards] keep the element [frame] binds, as `elixir_erl_for:translate_gen/5` runs them:
     * not as a guard but as a filter, joined by `orelse`, in which `true` keeps it and `false` skips it, and any other
     * value raises, as an error in them does. Where a guard's value isn't known, they may keep it ([Keep.MAYBE]), and
     * where that value may be other than a boolean ([mayBeOtherThanBoolean]), Elixir may raise there. Past a guard that
     * may have kept the element, a raise or a value that isn't a boolean may not come.
     */
    private fun guardsKeep(guards: List<ElixirAst>, frame: Frame): Keep {
        var maybe = false

        for ((index, guard) in guards.withIndex()) {
            val value = try {
                eval(guard, frame)
            } catch (thrown: Thrown) {
                if (!maybe) throw thrown
                assume()
                return Keep.MAYBE
            }

            when {
                // A guard after one not known runs only where that one gave `false`.
                value == TRUE -> return Keep.YES
                value == FALSE -> {}
                isUnknown(value) && mayBeOf(value, TRUE) -> {
                    if (mayBeOtherThanBoolean(value)) assume()
                    maybe = true
                }
                maybe -> {
                    assume()
                    return Keep.MAYBE
                }
                else -> error(tuple(atom(if (index < guards.lastIndex) "badarg" else "case_clause"), value))
            }
        }

        return when {
            guards.isEmpty() -> Keep.YES
            maybe -> Keep.MAYBE
            else -> Keep.NO
        }
    }

    /** What [arrow], a `rescue` or `catch` clause in [frame], gives: the literal it ends in, `null` where it never returns, else [other]. */
    private fun gives(arrow: ElixirAst, frame: Frame, other: UnknownValue): OtpErlangObject? {
        val (head, body) = arrowParts(arrow)
        val last = lastStatement(body)
        if (last is ElixirAst.Literal) return eval(last, frame.copy())
        if (onlyRaises(last, frame)) return null

        val (module, function) = remoteOf(last as? ElixirAst.Call ?: return other, frame) ?: return other
        val args = last.arguments.orEmpty()
        val raises =
            natives.raisesAgain(module, function, args.size) && isVariableNamed(args[2], "__STACKTRACE__") && isKind(args[0], head, frame)

        return other.takeUnless { raises }
    }

    /** Whether [node] is a class `erlang:raise/3` takes: a literal one, or the kind a `catch` clause's [head] binds. */
    private fun isKind(node: ElixirAst, head: List<ElixirAst>, frame: Frame): Boolean {
        if (node is ElixirAst.Literal.Atom) return node.name in Natives.CLASSES

        val kind = clauseHead(head).first.takeIf { it.size == 2 }?.first() ?: return false

        return isVariable(node) && isVariable(kind) && frame.binding(node)?.let { it == frame.binding(kind) } == true
    }

    /** The value of `do:` in the keyword list [keywords]. */
    private fun doOption(keywords: ElixirAst): ElixirAst = optionOrNull(keywords, "do") ?: decline("no do:")

    /** The clauses of a `try`'s [options] at [key], none where it has no such option. */
    internal fun clausesAt(options: ElixirAst, key: String): List<ElixirAst> = optionOrNull(options, key)?.let(::arrows).orEmpty()

    private fun optionOrNull(keywords: ElixirAst, key: String): ElixirAst? =
        (keywords as? ElixirAst.ListNode ?: decline("options that aren't a keyword list"))
            .elements.firstOrNull { keyOf(it) == key }?.let { (it as ElixirAst.Tuple).elements[1] }

    private fun arrows(value: ElixirAst): List<ElixirAst> =
        (value as? ElixirAst.ListNode)?.elements ?: decline("clauses that aren't a list")

    /** The head's patterns and the body of the `->` [arrow]. */
    internal fun arrowParts(arrow: ElixirAst): Pair<List<ElixirAst>, ElixirAst> {
        val (head, body) = (arrow as? ElixirAst.Call)?.takeIf { isCall(it, "->", 2) }?.arguments ?: decline("a clause that isn't ->")

        return ((head as? ElixirAst.ListNode)?.elements ?: decline("a clause head that isn't a list")) to body
    }

    /** [head]'s patterns and guards, as `elixir_utils:extract_splat_guards/1` reads them. */
    internal fun clauseHead(head: List<ElixirAst>): Pair<List<ElixirAst>, List<ElixirAst>> {
        val splat = head.singleOrNull()?.let(::whenArguments)

        return if (splat != null) splat.dropLast(1) to orGuards(splat.last()) else head to emptyList()
    }

    private fun clauseHead(head: ElixirAst.ListNode) = clauseHead(head.elements)

    /** The arity of an `fn` of [arrows], each of which has it. */
    internal fun arityOf(arrows: List<ElixirAst>): Int = clauseHead(arrowParts(arrows.first()).first).first.size

    private companion object {
        val EXCEPTION = atom("__exception__")
        val CONTEXT = atom("context")
        val ONE = integer(1)
        val BOOLEANS_AND_NIL = setOf("nil", "true", "false")

        /** The options `elixir:env_for_eval/1` sets an env's field from, other than `:file` and `:line`. */
        val ENV_OPTIONS = listOf("module", "function", "tracers", "aliases", "requires", "functions", "macros", "lexical_tracker")
        const val ERLANG_ERROR = "Elixir.ErlangError"
        val REQUIRES_STACKTRACE = listOf("Elixir.FunctionClauseError", "Elixir.UndefinedFunctionError", "Elixir.KeyError")
        val REQUIRES_STACKTRACE_FROM_ERROR_INFO = listOf("Elixir.ArgumentError", "Elixir.SystemLimitError")
    }
}

/** `is_list/1`, true of an improper list too. */
private fun isList(term: OtpErlangObject) = term is OtpErlangList || term is OtpErlangString

/** `[_ | _]`. */
private fun isNonEmptyList(term: OtpErlangObject) =
    term is OtpErlangList && term.arity() > 0 || term is OtpErlangString && term.stringValue().isNotEmpty()

/**
 * Whether `module.name/arity` is `:erlang.andalso/2` or `orelse/2`, which evaluate their right only where the left
 * doesn't decide.
 */
internal fun shortCircuits(module: String, name: String, arity: Int): Boolean =
    module == "erlang" && arity == 2 && (name == "andalso" || name == "orelse")

/** The calls one tail loop runs before it is too deep to run, where the BEAM runs it until it ends. */
private const val TAIL_CALLS = 1_000_000

/**
 * The calls that may run one inside another on a thread before the next is too deep to run: four times the deepest
 * nesting measured code reaches in one expansion (4,112, `use Credo.Check`), rounded up.
 */
internal const val NESTED_CALLS = 20_000

/** The calls running one inside another on this thread, across every evaluation on it, counted against [NESTED_CALLS]. */
private class Nesting {
    var calls = 0
}

private val nesting = ThreadLocal.withInitial(::Nesting)

/** The build order of the metadata of code a macro is given, before any node its clauses build. */
private const val CALLERS = 0

/** The arms that may not be taken, past which the next declines, as arms calling functions with arms double. */
internal const val ARM_BUDGET = 256

/**
 * The combinations of what a call's or a clause's values may be that are tried ([Evaluation.overPossible],
 * [Evaluation.Arms]), past which none is.
 */
private const val COMBINATIONS = 16

/** A call of [module]'s [function] over [args], one of which isn't known, from the run's [state] as it was then. */
internal class RunningCall(
    private val module: String,
    private val function: String,
    args: List<OtpErlangObject>,
    val state: RunState,
) {
    private val terms = list(args)

    /** Whether a call repeating this one ([repeats]) gave in its place. */
    var repeated = false

    /** Where the call's passes so far may have ended, `null` before one has: a call repeating it leaves the run there. */
    var ended: RunState? = null

    /** Whether [other] calls the same function over the same terms ([sameTerm]) from the same state ([RunState.isAt]). */
    fun repeats(other: RunningCall): Boolean =
        module == other.module && function == other.function && sameTerm(terms, other.terms, held = true) && state.isAt(other.state)
}

/**
 * A call in tail position, made but not run: [Evaluation.looped] runs it by [evaluate], once its caller has returned,
 * and makes the marks [gives] makes where it declines.
 */
private open class TailCall(val evaluate: () -> OtpErlangObject, val gives: (Declined) -> Declined = { it }) : OtpErlangObject() {
    override fun encode(buf: OtpOutputStream) = throw UnsupportedOperationException("a tail call isn't a term")

    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    override fun toString() = "#TailCall"
}

/**
 * How a call of a closure another run [made] runs that run's code, from code of the run [into]: inside what the call is
 * inside ([around]). It is taken where the call is made, so a call made in a tail runs as carried once the code it was
 * made in has ended.
 */
private data class Carry(val made: Run, val around: Around, val into: Run)

/**
 * [call] of a closure, as its [carry] says: a raise the made run takes not to happen ([Run.assumptions]) is one the
 * calling run does. A call in the body's tail is the made run's code too, so where the loop around this call runs it
 * ([Evaluation.looped]), it runs carried ([CarriedCall]).
 */
private inline fun carried(carry: Carry?, call: () -> OtpErlangObject): OtpErlangObject {
    if (carry == null) return call()

    val made = carry.made
    val leave = made.enter(carry.around)
    val assumed = made.assumptions.mark()

    try {
        return when (val value = call()) {
            // The tail call of the closure this body called in its tail, whose body has ended.
            is CarriedCall -> CarriedCall(value.carry.copy(into = carry.into), value.call)
            is TailCall -> CarriedCall(carry, value)
            else -> value
        }
    } finally {
        leave()
        assumed.handOn(carry.into.assumptions)
        if (made.unfollowedRan) carry.into.unfollowedRanBefore()
    }
}

/**
 * [call], made in the tail of a closure's body, run as [carry] says once the loop it is given to reaches it: a loop of
 * them runs one after another.
 */
private class CarriedCall(val carry: Carry, val call: TailCall) : TailCall({ carried(carry) { call.evaluate() } }, call.gives)
