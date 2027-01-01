package org.elixir_lang.expander

import org.elixir_lang.declaration.MacroKey
import org.elixir_lang.expander.interpreter.Interpreted
import org.elixir_lang.expander.interpreter.Interpreter
import org.elixir_lang.expander.interpreter.UnknownBinary
import org.elixir_lang.expander.interpreter.nodeMeta
import org.elixir_lang.language_level.ElixirLanguageFeature.MACRO_ARGUMENTS_STOP_GENERATED
import org.elixir_lang.lowering.ElixirAst
import java.util.Collections
import java.util.IdentityHashMap

/** A macro whose expansion is modelled. */
internal fun interface Summary {
    /** What expanding [node], a call that dispatches as [dispatch], gives. */
    fun expand(dispatch: Dispatch, node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion

    /** A macro whose output is built, then expanded where the call was; `Macro.expand/2` takes the output itself. */
    abstract class Rewrite : Summary {
        /** The macro's output for [node], a call that dispatches as [dispatch]. */
        abstract fun output(dispatch: Dispatch, node: ElixirAst.Call, state: ExState, env: Env, run: Run): Output

        final override fun expand(
            dispatch: Dispatch,
            node: ElixirAst.Call,
            state: ExState,
            env: Env,
            run: Run,
        ): Expansion =
            when (val output = output(dispatch, node, state, env, run)) {
                is Output.Built ->
                    run.unlessTooDeepToRun(node, env.module, { Expansion.Opaque(node, dispatch, NESTS_TOO_DEEPLY) }) {
                        if (output.injects) {
                            run.expandInjected(node) {
                                expandQuoted(node, dispatch.receiver, output.ast, state, env, run)
                            }
                        } else {
                            expandQuoted(node, dispatch.receiver, output.ast, state, env, run)
                        }
                    }
                is Output.Raised -> Expansion.Error(output.kind, node)
                is Output.Unported -> Expansion.Unported(output.at)
                is Output.Stopped -> output.expansion
            }
    }

    /** What a [Rewrite]'s macro gives. */
    sealed class Output {
        /** The macro's output, [ast], which [injects] what it defines where it is a user macro's. */
        class Built(val ast: ElixirAst, val injects: Boolean = false) : Output()

        /** The macro raised, an error of [kind]. */
        class Raised(val kind: String) : Output()

        /** An input the port can't follow, at [at]. */
        class Unported(val at: ElixirAst) : Output()

        /** The macro's own `Macro.expand/2` stopped where the port does, as [expansion]. */
        class Stopped(val expansion: Expansion) : Output()
    }
}

internal const val NESTS_TOO_DEEPLY = "nests too deeply to run"

/**
 * [block], or [tooDeep] where it overflows the thread's stack. The BEAM's stack grows as code, a macro's body or its
 * output nests, so a deeper one declines. A tail loop past the calls the evaluator runs one for overflows too.
 */
internal inline fun <T> Run.unlessTooDeep(tooDeep: () -> T, block: () -> T): T =
    try {
        block()
    } catch (_: StackOverflowError) {
        shared.endless++
        tooDeep()
    }

/**
 * [node] through the macro's own `Macro.expand/2`, or [stopped] of the [Summary.Output] the macro gives where that
 * expansion can't be followed.
 */
internal inline fun expandArgument(
    node: ElixirAst,
    state: ExState,
    env: Env,
    run: Run,
    stopped: (Summary.Output) -> Nothing,
): ElixirAst =
    when (val expanded = macroExpand(node, state, env, run)) {
        is MacroExpanded.Node -> expanded.node
        MacroExpanded.Dir -> Synthetic(node.meta).variable("__DIR__", "nil")
        is MacroExpanded.Stopped -> stopped(Summary.Output.Stopped(expanded.expansion))
    }

internal fun isDirBinary(node: ElixirAst): Boolean = isVariableNamed(node, "__DIR__")

/** `is_binary/1` of [node], an [expandArgument] result: a binary, `__DIR__`, or a value whose bytes are unknown. */
internal fun isBinaryValue(node: ElixirAst): Boolean =
    node is ElixirAst.Literal.Binary || isDirBinary(node) || (node as? ElixirAst.Value)?.term === UnknownBinary

/** The summary registry: each modelled macro, by its [MacroKey]. */
internal object Summaries {
    fun of(dispatch: Dispatch): Summary? = MacroKey.of(dispatch.receiver, dispatch.name, dispatch.arity)?.let(::of)

    /** [key]'s summary, or `null` until its expansion is modelled. */
    fun of(key: MacroKey): Summary? =
        when (key) {
            MacroKey.VAR_BANG_1, MacroKey.VAR_BANG_2 -> VAR_BANG
            MacroKey.ALIAS_BANG -> ALIAS_BANG
            MacroKey.DEF_1, MacroKey.DEF_2, MacroKey.DEFP_1, MacroKey.DEFP_2, MacroKey.DEFMACRO_1, MacroKey.DEFMACRO_2,
            MacroKey.DEFMACROP_1, MacroKey.DEFMACROP_2 -> DEFINE
            MacroKey.DEFMODULE -> DEFMODULE
            MacroKey.IF -> IF
            MacroKey.UNLESS -> UNLESS
            MacroKey.AND_AND -> AND_AND
            MacroKey.OR_OR -> OR_OR
            MacroKey.NOT -> NOT
            MacroKey.AND -> AND
            MacroKey.OR -> OR
            MacroKey.TO_STRING -> TO_STRING
            MacroKey.RAISE_1 -> RAISE_1
            MacroKey.RAISE_2 -> RAISE_2
            MacroKey.BINDING_0, MacroKey.BINDING_1 -> BINDING
            MacroKey.DESTRUCTURE -> DESTRUCTURE
            MacroKey.PIPE -> PIPE
            MacroKey.CONCAT -> CONCAT
            MacroKey.RANGE -> RANGE
            MacroKey.STEP_RANGE -> STEP_RANGE
            MacroKey.FULL_RANGE -> FULL_RANGE
            MacroKey.IN -> IN
            MacroKey.AT, MacroKey.BOOTSTRAP_AT -> ATTRIBUTE
            MacroKey.DEFOVERRIDABLE -> DEFOVERRIDABLE
            MacroKey.DEFGUARD -> DEFGUARD
            MacroKey.DEFGUARDP -> DEFGUARDP
            MacroKey.UTILS_DEFGUARD -> UTILS_DEFGUARD
            MacroKey.DEFSTRUCT -> DEFSTRUCT
            MacroKey.BOOTSTRAP_DEF -> BOOTSTRAP_DEF
            MacroKey.DEFEXCEPTION -> DEFEXCEPTION
            MacroKey.USE_1, MacroKey.USE_2 -> USE
            MacroKey.SIGIL_S_UPPER -> SIGIL_S_UPPER
            MacroKey.SIGIL_S -> SIGIL_S
            MacroKey.SIGIL_C_UPPER -> SIGIL_C_UPPER
            MacroKey.SIGIL_C -> SIGIL_C
            MacroKey.SIGIL_W_UPPER -> SIGIL_W_UPPER
            MacroKey.SIGIL_W -> SIGIL_W
            MacroKey.SIGIL_R_UPPER -> SIGIL_R_UPPER
            MacroKey.SIGIL_R -> SIGIL_R
            MacroKey.SIGIL_D -> SIGIL_D
            MacroKey.SIGIL_T -> SIGIL_T
            MacroKey.SIGIL_N -> SIGIL_N
            MacroKey.SIGIL_U -> SIGIL_U
            MacroKey.DEFDELEGATE -> DEFDELEGATE
            MacroKey.DEFPROTOCOL -> DEFPROTOCOL
            MacroKey.PROTOCOL_DEF -> PROTOCOL_DEF
            MacroKey.DEFIMPL_2, MacroKey.DEFIMPL_3 -> DEFIMPL
        }
}

/**
 * A call of a macro, which [node] dispatches as [dispatch]: its summary's expansion, or [Expansion.Opaque] where the
 * macro has none, after the check for a deprecation. The observer is told of the dispatch only when it is modelled.
 *
 * @param stopGenerated whether `elixir_dispatch` gives the macro its arguments through `stop_generated/1`, as
 *   `dispatch_import/6` does and `dispatch_require/7` doesn't
 */
internal fun macro(
    dispatch: Dispatch,
    node: ElixirAst.Call,
    state: ExState,
    env: Env,
    run: Run,
    stopGenerated: Boolean,
): Expansion {
    checkDeprecated(dispatch, node, env, run)

    return summarised(dispatch, node, state, env, run, stopGenerated, opaque = { it }) { summary ->
        run.observer.dispatched(node, dispatch, dispatch.function)

        summary.expand(dispatch, node, state, env, run)
    }
}

/**
 * [summarised] of [dispatch]'s summary, else of the one its macro's clauses give, or [opaque] of the
 * [Expansion.Opaque] a call [node] gives where neither does. Whether the call's `generated: true` stops at its
 * arguments is decided here, from [MACRO_ARGUMENTS_STOP_GENERATED], and kept in [Run.stopsGenerated] while its summary
 * is found and runs, for the linify of its output.
 *
 * @param stopGenerated whether the macro is given its arguments through `stop_generated/1`
 */
internal inline fun <T> summarised(
    dispatch: Dispatch,
    node: ElixirAst.Call,
    state: ExState,
    env: Env,
    run: Run,
    stopGenerated: Boolean,
    opaque: (Expansion.Opaque) -> T,
    summarised: (Summary) -> T,
): T {
    if (stopGenerated && MACRO_ARGUMENTS_STOP_GENERATED.isSufficient(run.level)) {
        val marked = node.arguments.orEmpty().filter(::stopGeneratedMarks)

        if (marked.isNotEmpty()) {
            run.stopsGenerated[node] = marked.mapTo(Collections.newSetFromMap(IdentityHashMap(marked.size))) { it.meta }
        }
    }

    // Told first: finding the summary runs the macro, which tells of its own calls and counts [node] as expanded.
    run.names.dispatched(node, dispatch.function, run.origins)

    val outermost = run.shared.expanding.add(dispatch.function)

    return try {
        val summary = Summaries.of(dispatch)
            ?: when (val interpreted = Interpreter.summary(dispatch, node, state, env, run)) {
                is Interpreted.Summarised -> interpreted.summary
                is Interpreted.Refused -> {
                    if (!outermost) run.shared.endless++

                    return opaque(Expansion.Opaque(node, dispatch, interpreted.reason))
                }
            }

        summarised(summary)
    } finally {
        if (outermost) run.shared.expanding.remove(dispatch.function)
        run.stopsGenerated.remove(node)
    }
}

/** Whether `elixir_dispatch:stop_generated/1` marks [argument], a macro's: its term is `{_, Meta, _}`, `Meta` a list. */
internal fun stopGeneratedMarks(argument: ElixirAst): Boolean =
    when (argument) {
        is ElixirAst.Value -> nodeMeta(argument.term) != null
        else -> argument.hasMetadata()
    }
