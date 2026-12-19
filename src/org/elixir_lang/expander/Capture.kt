package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_ARGUMENT_BELOW_ONE_IS_INVALID_ARITY
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_ARGUMENT_COUNTER
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_ARGUMENT_IN_ELIXIR_FN_CONTEXT
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_ARGUMENT_IN_NIL_CONTEXT
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_ARGUMENT_POSITION_META
import org.elixir_lang.language_level.ElixirLanguageFeature.CAPTURE_REPORTED_AT_CALL
import org.elixir_lang.language_level.ElixirLanguageFeature.REMOTE_CAPTURE_REPORTED_AT_CALL
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.psi.Import.Term
import java.math.BigInteger

/** The heads of `elixir_fn:capture/4` and `escape/3`, which aren't clauses of `expand`. */
internal val CAPTURE_HEADS = listOf(
    captureHead("{'/',_,[{{'.',_,[_,V1]},_,[]},V2]} when is_atom(V1), is_integer(V2)"),
    captureHead("{'/',_,[{V1,_,V2},V3]} when is_atom(V1), is_integer(V3), is_atom(V2)"),
    captureHead("{{'.',_,[_,V1]},_,V2} when is_atom(V1), is_list(V2)"),
    captureHead("{{'.',_,[_]},_,V1} when is_list(V1)"),
    captureHead("{'__block__',_,[_]}"),
    captureHead("{'__block__',_,_}"),
    captureHead("{V1,_,V2} when is_atom(V1), is_list(V2)"),
    captureHead("{_,_}"),
    captureHead("V1 when is_list(V1)"),
    captureHead("V1 when is_integer(V1)"),
    captureHead("_"),
    escapeHead("{'&',_,[V1]} when is_integer(V1), V1 > 0"),
    escapeHead("{'&',_,[V1]} when is_integer(V1)"),
    escapeHead("{'&',_,_}"),
    escapeHead("{_,_,_}"),
    escapeHead("{_,_}"),
    escapeHead("V1 when is_list(V1)"),
    escapeHead("_"),
)

/**
 * `elixir_expand:expand_fn_capture/4` through `elixir_fn:capture/4`, for [node], `&` of one argument: a capture of a
 * named function, or else the `fn` Elixir rewrites it to.
 */
internal fun expandCapture(node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion =
    capture(node, node.arguments!!.single(), state, env, run)

/** Whether a capture's arguments are `&1` to `&N` in order: `check_sequential_and_not_empty/1`, or `&fun/arity`'s. */
private enum class Arguments { ARITY, SEQUENTIAL, NON_SEQUENTIAL }

private fun capture(amp: ElixirAst.Call, arg: ElixirAst, state: ExState, env: Env, run: Run): Expansion {
    ProgressManager.checkCanceled()

    val call = arg as? ElixirAst.Call
    val dot = (call?.callee as? ElixirAst.Call)
        ?.takeIf { (it.callee as? ElixirAst.Literal.Atom)?.name == "." }
        ?.arguments
    val name = (call?.callee as? ElixirAst.Literal.Atom)?.name
    val atCall = captureAt(amp, arg, run)

    return when {
        isRemoteCapture(arg) -> {
            val (function, arity) = (arg as ElixirAst.Call).arguments!!
            val remote = function as ElixirAst.Call

            argumentsFromArity(amp, arity)?.let { args ->
                val call = ElixirAst.Call(arityCallMeta(amp, remote, run), remote.callee, args)

                captureRequire(amp, call, Arguments.ARITY, state, env, run)
            } ?: Expansion.Error("invalid_arity_for_capture", amp, beforeOperands = true)
        }
        isCall(arg, "/", 2) && isVariable((arg as ElixirAst.Call).arguments!![0]) && isInteger(arg.arguments!![1]) -> {
            val (function, arity) = arg.arguments
            val variable = function as ElixirAst.Call
            val functionName = (variable.callee as ElixirAst.Literal.Atom).name

            argumentsFromArity(amp, arity)?.let { args ->
                val call = ElixirAst.Call(arityCallMeta(amp, variable, run), variable.callee, args)

                val at = captureAt(amp, call, run)

                captureImport(amp, at, call, functionName, args, state, env, run, Arguments.ARITY)
            } ?: Expansion.Error("invalid_arity_for_capture", amp, beforeOperands = true)
        }
        dot?.size == 2 && dot[1] is ElixirAst.Literal.Atom && call.arguments != null ->
            captureRequire(amp, call, arguments(call.arguments), state, env, run)
        dot?.size == 1 && call.arguments != null -> captureExpr(amp, amp, call, Arguments.NON_SEQUENTIAL, beforeOperands = true, state, env, run)
        arg is ElixirAst.Block && arg.expressions.size == 1 -> capture(amp, arg.expressions.single(), state, env, run)
        arg is ElixirAst.Block -> Expansion.Error("block_expr_in_capture", amp, beforeOperands = true)
        name != null && call.arguments != null -> captureImport(amp, atCall, call, name, call.arguments, state, env, run)
        arg is ElixirAst.Alias -> captureImport(amp, atCall, arg, "__aliases__", arg.segments, state, env, run)
        arg is ElixirAst.Tuple && arg.elements.size != 2 -> captureImport(amp, atCall, arg, "{}", arg.elements, state, env, run)
        // `{left, right}` becomes `{'{}', Meta, [left, right]}` with the `&`'s metadata.
        arg is ElixirAst.Tuple -> captureImport(amp, amp, arg, "{}", arg.elements, state, env, run)
        arg is ElixirAst.ListNode -> captureExpr(amp, amp, arg, arguments(arg.elements), beforeOperands = true, state, env, run)
        arg is ElixirAst.Literal.Integer -> Expansion.Error("capture_arg_outside_of_capture", amp, beforeOperands = true)
        arg is ElixirAst.Placeholder && arg.stopsExpansion -> Expansion.Unported(arg)
        else -> Expansion.Error("invalid_args_for_capture", amp, beforeOperands = true)
    }
}

/**
 * `capture_import/4`: `import_function/4` looks up a call of sequential arguments.
 *
 * @param at where the capture's errors are reported
 */
private fun captureImport(
    amp: ElixirAst,
    at: ElixirAst,
    expr: ElixirAst,
    name: String,
    args: List<ElixirAst>,
    state: ExState,
    env: Env,
    run: Run,
    arguments: Arguments = arguments(args),
): Expansion =
    if (arguments == Arguments.NON_SEQUENTIAL) {
        captureExpr(amp, at, expr, arguments, beforeOperands = true, state, env, run)
    } else {
        importFunction(amp, expr, name, args.size, state, env, run)
            ?: captureExpr(amp, at, expr, arguments, beforeOperands = true, state, env, run)
    }

/**
 * `elixir_dispatch:import_function/4` for a capture of [call], and then `expand_fn_capture/4`'s answer, or `null` for
 * Elixir's `false`: a macro, a local macro or a special form, whose capture is an `fn` that calls it. A capture of a
 * local function inside a function is kept for the checks once the module's body has run, as a call is.
 */
private fun importFunction(
    amp: ElixirAst,
    call: ElixirAst,
    name: String,
    arity: Int,
    state: ExState,
    env: Env,
    run: Run,
): Expansion? {
    return when (val match = findImportByNameArity(call.meta, name, arity, emptyList(), env, run.level)) {
        is ImportMatch.Function -> {
            dispatchCapture(amp, call, match.receiver, name, arity, Dispatch.Kind.IMPORTED_FUNCTION, env, run)
            recordImport(NameArity(name, arity), match.receiver, env, run)
            checkDeprecated(CalledKind.FUNCTION, call, match.receiver, name, arity, env, run)

            Expansion.Expanded(state, env, NODE, run.ast { amp })
        }
        is ImportMatch.Macro -> null
        is ImportMatch.Quoted -> requireFunction(amp, call, match.receiver, name, arity, state, env, run)
        ImportMatch.Unreadable -> Expansion.Unported(amp)
        is ImportMatch.Ambiguous -> Expansion.Error("ambiguous_call", call, beforeOperands = true)
        ImportMatch.None -> {
            val nameArity = NameArity(name, arity)

            when {
                specialForm(name, arity, run.level) -> null
                localMacro(nameArity, env, run) != null -> null
                else -> {
                    val module = env.module ?: "nil"

                    run.observer.capturing(amp)
                    run.observer.dispatched(call, Dispatch(Dispatch.Kind.LOCAL_FUNCTION, module, name, arity))
                    recordDispatch(amp, ModuleClauses.Dispatched.Local, env, run)

                    if (env.function == null) {
                        Expansion.Error("undefined_local_capture", amp, beforeOperands = true)
                    } else {
                        recordLocal(call, nameArity, emptyList(), env, run)

                        Expansion.Expanded(state, env, NODE, run.ast { amp })
                    }
                }
            }
        }
    }
}

/**
 * `capture_require/4` for [call], a remote call: the module part, unless it has an `&N`, is expanded first. A module
 * part that expands to a variable needs no lookup, and one that expands to an atom needs `require_function/5`.
 */
private fun captureRequire(
    amp: ElixirAst,
    call: ElixirAst.Call,
    arguments: Arguments,
    state: ExState,
    env: Env,
    run: Run,
): Expansion {
    val module = ((call.callee as ElixirAst.Call).arguments!!)[0]
    val escape = Escape(run, env.module, beforeOperands = true).apply { escape(module) }

    escape.error?.let { return it }

    return if (escape.variables.isNotEmpty()) {
        captureExpr(amp, captureAt(amp, call, run), call, arguments, beforeOperands = true, state, env, run, escape)
    } else {
        Expander.expand(module, state, env, run).thenValue { s, e, value ->
            run.observer.receiver(module, value, e)
            val at = captureAt(amp, call, run, plainRemote = true)
            // The `fn` calls the expanded module part. Only an atom's is known without the expanded tree, so any other
            // module part is expanded again in the `fn`.
            val expanded = (value as? Term.Atom)
                ?.let { withModule(call, ElixirAst.Literal.Atom(module.meta, it.name), run) }
                ?: call

            if (arguments == Arguments.NON_SEQUENTIAL) return@thenValue captureExpr(amp, at, expanded, arguments, beforeOperands = false, s, e, run)
            // `require_function/5` reads it.
            unknownStop(value, module)?.let { return@thenValue it }

            when (value) {
                VARIABLE_NODE -> {
                    recordDispatch(amp, ModuleClauses.Dispatched.Apply, e, run)

                    Expansion.Expanded(s, e, NODE, run.ast { amp })
                }
                is Term.Atom ->
                    requireFunction(amp, call, value.name, remoteName(call), call.arguments!!.size, s, e, run)
                        ?: captureExpr(amp, at, expanded, arguments, beforeOperands = false, s, e, run)
                else -> captureExpr(amp, at, call, arguments, beforeOperands = false, s, e, run)
            }
        }
    }
}

/** The function name of [call], a remote call. */
private fun remoteName(call: ElixirAst.Call): String =
    ((call.callee as ElixirAst.Call).arguments!![1] as ElixirAst.Literal.Atom).name

/**
 * `elixir_dispatch:require_function/5` for a capture of [call], which calls [name]/[arity] on [receiver], and then
 * `expand_fn_capture/4`'s answer, or `null` for Elixir's `false`: a macro, whose capture is an `fn` that calls it.
 */
private fun requireFunction(
    amp: ElixirAst,
    call: ElixirAst,
    receiver: String,
    name: String,
    arity: Int,
    state: ExState,
    env: Env,
    run: Run,
): Expansion? {
    val required = captureRequires(receiver, env)

    when (isMacro(receiver, name, arity, required, run)) {
        null -> return Expansion.Unported(amp)
        // Unrequired, Elixir reads the macros only of a module already loaded on its node.
        true -> return if (required) null else Expansion.Unported(amp)
        false -> Unit
    }

    checkDeprecated(CalledKind.FUNCTION, call, receiver, name, arity, env, run)
    dispatchCapture(amp, call, receiver, name, arity, Dispatch.Kind.REMOTE_FUNCTION, env, run)

    return Expansion.Expanded(state, env, NODE, run.ast { amp })
}

/**
 * [amp], capturing [call], a call of [receiver].[name]/[arity], dispatches as [kind] to the function [importedFunction]
 * inlines it to, which [amp] records.
 */
private fun dispatchCapture(
    amp: ElixirAst,
    call: ElixirAst,
    receiver: String,
    name: String,
    arity: Int,
    kind: Dispatch.Kind,
    env: Env,
    run: Run,
) {
    run.observer.capturing(amp)
    val (inlinedReceiver, inlinedName) = importedFunction(call, receiver, name, arity, kind, run)

    recordDispatch(amp, ModuleClauses.Dispatched.Remote(inlinedReceiver, inlinedName), env, run)
}

/** [call], a remote call, with [module] as its module part, standing where [call] stands. */
private fun withModule(call: ElixirAst.Call, module: ElixirAst, run: Run): ElixirAst.Call {
    val dot = call.callee as ElixirAst.Call
    val rebuiltDot = run.inherits(dot, ElixirAst.Call(dot.meta, dot.callee, listOf(module, dot.arguments!![1]), dot.context))

    return run.inherits(call, ElixirAst.Call(call.meta, rebuiltDot, call.arguments, call.context))
}

/** The metadata of the call `&f/a` or `&M.f/a` captures, built from [name], `f` or `M.f`. */
private fun arityCallMeta(amp: ElixirAst, name: ElixirAst, run: Run): Meta =
    if (REMOTE_CAPTURE_REPORTED_AT_CALL.isSufficient(run.level)) name.meta else amp.meta

/**
 * Where a capture of [call] reports its errors: [call] from 1.16, or from 1.14.0-rc.1 for a [plainRemote] call, one
 * whose module part has no `&N`; [amp] before.
 */
private fun captureAt(amp: ElixirAst, call: ElixirAst, run: Run, plainRemote: Boolean = false): ElixirAst {
    val entry = if (plainRemote) REMOTE_CAPTURE_REPORTED_AT_CALL else CAPTURE_REPORTED_AT_CALL

    return if (entry.isSufficient(run.level)) call else amp
}

/**
 * `capture_expr/6`: [expr] with each `&N` replaced by the variable for `N`, as the body of an `fn` whose parameters are
 * those variables in order, which must be `&1` to the highest `&N`.
 *
 * @param amp the capture, where the `fn` is recorded for the evaluator
 * @param at where the capture's errors are reported, and the `fn`'s metadata
 * @param beforeOperands whether nothing of the capture was expanded yet, so an error here raises before its operands
 * @param escape holding the variables of [expr]'s module part, when `capture_require/4` escaped it first
 */
private fun captureExpr(
    amp: ElixirAst,
    at: ElixirAst,
    expr: ElixirAst,
    arguments: Arguments,
    beforeOperands: Boolean,
    state: ExState,
    env: Env,
    run: Run,
    escape: Escape = Escape(run, env.module, beforeOperands),
): Expansion {
    val body = escape.escape(expr)

    escape.error?.let { return it }

    val positions = escape.variables.keys.toList()

    return when {
        positions.isEmpty() && arguments == Arguments.NON_SEQUENTIAL ->
            Expansion.Error("invalid_args_for_capture", at, beforeOperands)
        positions.withIndex().any { (index, position) -> position != (index + 1).toBigInteger() } ->
            Expansion.Error("capture_arg_without_predecessor", at, beforeOperands)
        else -> {
            val clause = ElixirAst.Call(
                at.meta,
                ElixirAst.Literal.Atom(at.meta, "->"),
                listOf(ElixirAst.ListNode(at.meta, escape.variables.values.toList()), body)
            )

            val fn = ElixirAst.Call(at.meta, ElixirAst.Literal.Atom(at.meta, "fn"), listOf(clause))

            recordDispatch(amp, ModuleClauses.Dispatched.Fn(fn), env, run)
            run.statementsAt(env)?.captured(amp, fn)
            expandFn(fn, state, env, run)
        }
    }
}

/**
 * `escape/3`: a node with each `&N` replaced by the variable for `N`, and the first error an `&` in it gives.
 *
 * @param module the module whose hygiene counter each variable takes
 * @param beforeOperands whether nothing of the capture was expanded yet, as [Expansion.Error.beforeOperands]
 */
private class Escape(private val run: Run, private val module: String?, private val beforeOperands: Boolean) {
    /** The variable for each `N`, at its first `&N`, by `N`. */
    val variables = sortedMapOf<BigInteger, ElixirAst>()
    var error: Expansion.Error? = null
        private set

    fun escape(node: ElixirAst): ElixirAst {
        ProgressManager.checkCanceled()

        if (error != null) return node
        if (node is ElixirAst.Call && (node.callee as? ElixirAst.Literal.Atom)?.name == "&") return argument(node)

        val copy = when (node) {
            is ElixirAst.Call -> ElixirAst.Call(node.meta, escape(node.callee), node.arguments?.map(::escape), node.context)
            is ElixirAst.Tuple -> ElixirAst.Tuple(node.meta, node.elements.map(::escape))
            is ElixirAst.ListNode -> ElixirAst.ListNode(node.meta, node.elements.map(::escape))
            is ElixirAst.Block -> ElixirAst.Block(node.meta, node.expressions.map(::escape))
            is ElixirAst.Alias -> ElixirAst.Alias(node.meta, node.segments.map(::escape))
            is ElixirAst.Literal, is ElixirAst.Placeholder, is ElixirAst.Value -> return node
        }

        return run.inherits(node, copy)
    }

    private fun argument(node: ElixirAst.Call): ElixirAst {
        val position = (node.arguments?.singleOrNull() as? ElixirAst.Literal.Integer)?.value

        error = when {
            position == null -> Expansion.Error("nested_capture", node, beforeOperands)
            position.signum() <= 0 ->
                Expansion.Error(
                    if (CAPTURE_ARGUMENT_BELOW_ONE_IS_INVALID_ARITY.isSufficient(run.level)) {
                        "invalid_arity_for_capture"
                    } else {
                        "unallowed_capture_arg"
                    },
                    node,
                    beforeOperands,
                )
            else -> return variables.getOrPut(position) { variable(node, position) }
        }

        return node
    }

    /**
     * The variable for `N`: `xN` in `elixir_fn`'s context until 1.16, then `&N` in the `nil` context, which no source
     * variable can be named, until each takes the next hygiene counter of [module] instead.
     */
    private fun variable(node: ElixirAst.Call, position: BigInteger): ElixirAst =
        if (CAPTURE_ARGUMENT_COUNTER.isSufficient(run.level)) {
            val counter = Meta.Key.Entry("counter", counterMetaValue(run.counters.next(module)))
            val capture = Meta.Key.Entry("capture", Meta.Value.Integer(position.toLong()))
                .takeIf { CAPTURE_ARGUMENT_POSITION_META.isSufficient(run.level) }
            val keys = listOfNotNull(counter, capture) + node.meta.keys
            val meta = node.meta.withKeys(keys)

            if (CAPTURE_ARGUMENT_IN_ELIXIR_FN_CONTEXT.isSufficient(run.level)) {
                val name = ElixirAst.Literal.Atom(node.meta, "_&")

                ElixirAst.Call(meta, name, null, ElixirAst.VariableContext.Atom("elixir_fn"))
            } else {
                ElixirAst.Call(meta, ElixirAst.Literal.Atom(node.meta, "capture"), null)
            }
        } else if (CAPTURE_ARGUMENT_IN_NIL_CONTEXT.isSufficient(run.level)) {
            ElixirAst.Call(node.meta, ElixirAst.Literal.Atom(node.meta, "&$position"), null)
        } else {
            ElixirAst.Call(
                node.meta,
                ElixirAst.Literal.Atom(node.meta, "x$position"),
                null,
                ElixirAst.VariableContext.Atom("elixir_fn"),
            )
        }
}

/** `args_from_arity/3`: `&1` to `&arity`, or `null` where [arity] is outside 0 to 255. */
private fun argumentsFromArity(amp: ElixirAst, arity: ElixirAst): List<ElixirAst>? {
    val value = (arity as ElixirAst.Literal.Integer).value

    return if (value.signum() >= 0 && value <= 255.toBigInteger()) {
        (1..value.toInt()).map { position ->
            ElixirAst.Call(amp.meta, ElixirAst.Literal.Atom(amp.meta, "&"), listOf(ElixirAst.Literal.Integer(amp.meta, position.toBigInteger())))
        }
    } else {
        null
    }
}

/** `check_sequential_and_not_empty/1`: [args] are `&1` to `&N` in order, and there is at least one. */
private fun arguments(args: List<ElixirAst>): Arguments =
    if (args.isNotEmpty() && args.withIndex().all { (index, arg) ->
            ProgressManager.checkCanceled()

            isCaptureArgument(arg, index + 1)
        }
    ) {
        Arguments.SEQUENTIAL
    } else {
        Arguments.NON_SEQUENTIAL
    }

private fun isCaptureArgument(node: ElixirAst, position: Int): Boolean =
    isCall(node, "&", 1) &&
        ((node as ElixirAst.Call).arguments!!.single() as? ElixirAst.Literal.Integer)?.value == position.toBigInteger()

/** Whether [arg], the argument of `&`, is `Mod.fun/arity` with an integer arity: a capture of a remote function. */
internal fun isRemoteCapture(arg: ElixirAst): Boolean =
    isCall(arg, "/", 2) &&
        isRemoteFunction((arg as ElixirAst.Call).arguments!![0]) &&
        isInteger(arg.arguments!![1])

/** `{{'.', _, [_, Fun]}, _, []}` with an atom `Fun`: a remote call of no arguments. */
private fun isRemoteFunction(node: ElixirAst): Boolean {
    val dot = (node as? ElixirAst.Call)?.callee as? ElixirAst.Call ?: return false

    return (dot.callee as? ElixirAst.Literal.Atom)?.name == "." &&
        dot.arguments?.size == 2 &&
        dot.arguments[1] is ElixirAst.Literal.Atom &&
        node.arguments?.isEmpty() == true
}

private fun isInteger(node: ElixirAst) = node is ElixirAst.Literal.Integer

private fun captureHead(pattern: String) = Clause.Head("elixir_fn", "capture", 2, pattern)

private fun escapeHead(pattern: String) = Clause.Head("elixir_fn", "escape", 1, pattern)
