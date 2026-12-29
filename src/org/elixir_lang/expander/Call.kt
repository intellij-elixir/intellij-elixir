package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.expander.interpreter.Binding
import org.elixir_lang.expander.interpreter.Evaluated
import org.elixir_lang.expander.interpreter.Natives
import org.elixir_lang.expander.interpreter.shortCircuits
import org.elixir_lang.expander.interpreter.termOf
import org.elixir_lang.language_level.ElixirLanguageFeature.ANONYMOUS_CALL_OF_ATOM_REFUSED
import org.elixir_lang.language_level.ElixirLanguageFeature.CLAUSES_REFUSED_IN_CALL
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORTED_FUNCTION_NOT_REEXPANDED
import org.elixir_lang.language_level.ElixirLanguageFeature.PARENS_MAP_LOOKUP_ATOM
import org.elixir_lang.language_level.ElixirLanguageFeature.QUOTED_IMPORT_FUNCTION_TRACED
import org.elixir_lang.language_level.ElixirLanguageFeature.REMOTE_CALL_IN_PATTERN_EXPANDS_ARGUMENTS_IN_TURN
import org.elixir_lang.language_level.ElixirLanguageFeature.REMOTE_MACRO_FROM_STATE_BEFORE_RECEIVER
import org.elixir_lang.language_level.ElixirLanguageFeature.SIGNED_NUMBER_REWRITTEN_EVERYWHERE
import org.elixir_lang.language_level.ElixirLanguageFeature.SYSTEM_STACKTRACE_REWRITTEN
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_SEEN_ONLY_WHEN_LOADED
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.psi.Import.Term

/**
 * The local-call head, `{Atom, Meta, Args}`: `assert_no_ambiguous_op/5`, then `elixir_dispatch:dispatch_import/6`, then
 * `expand_local/5`.
 */
internal fun expandLocalCall(node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion {
    val name = (node.callee as ElixirAst.Literal.Atom).name
    val args = node.arguments!!

    if (args.size == 1 && hasMetaKey(node.meta, "ambiguous_op") && Variable(name, Variable.NIL) in state.read) {
        return Expansion.Error("op_ambiguity", node)
    }

    return expandImport(
        node,
        env,
        run,
        macro = { dispatch -> macro(dispatch, node, state, env, run, stopGenerated = true) },
        function = { receiver, kind ->
            // Before 1.18 the function is dispatched again as a remote call, which traces it where the arm didn't.
            val traced = kind
                ?: Dispatch.Kind.REMOTE_FUNCTION.takeUnless { IMPORTED_FUNCTION_NOT_REEXPANDED.isSufficient(run.level) }
            val (inlinedReceiver, inlined) = importedFunction(node, receiver, traced, run)

            recordDispatch(node, ModuleClauses.Dispatched.Remote(inlinedReceiver, inlined), env, run)

            if (inlinedReceiver == receiver) {
                checkDeprecated(CalledKind.FUNCTION, node, receiver, name, args.size, env, run)
            }

            stacktrace(inlinedReceiver, inlined, node, state, env, run) ?: expandRemote(
                Term.Atom(inlinedReceiver),
                ExpandedAst.NotAsked,
                inlined,
                node,
                state,
                receiverState(state, env, run),
                env,
                run,
            )
        },
        none = {
            if (env.function == null) Expansion.Error("undefined_function", node) else expandLocal(node, state, env, run)
        },
        stop = { it },
        external = false,
    )
}

/**
 * `elixir_dispatch:do_expand_import/7`'s trace of [call] as a function of [receiver], an event of [kind], or none when
 * it is `null`: the receiver and name after `inline/3`, which it reports.
 */
internal fun importedFunction(
    call: ElixirAst.Call,
    receiver: String,
    kind: Dispatch.Kind?,
    run: Run,
): Pair<String, String> =
    importedFunction(call, receiver, (call.callee as ElixirAst.Literal.Atom).name, call.arguments!!.size, kind, run)

/** As [importedFunction] of a call, for [node], which calls or captures [name]/[arity]. */
internal fun importedFunction(
    node: ElixirAst,
    receiver: String,
    name: String,
    arity: Int,
    kind: Dispatch.Kind?,
    run: Run,
): Pair<String, String> {
    val inlined = inline(receiver, name, arity, run.level) ?: (receiver to name)

    kind?.let {
        run.dispatched(node, Dispatch(it, inlined.first, inlined.second, arity), called = NamedFunction(receiver, name, arity))
    }

    return inlined
}

/**
 * `elixir_import:record/4`: inside a function, [nameArity] dispatched through an import of [receiver], another module,
 * is kept for the import-conflict check once the module's body has run.
 */
internal fun recordImport(nameArity: NameArity, receiver: String, env: Env, run: Run) {
    if (env.function != null && receiver != env.module) run.compiling[env.module]?.imports?.put(nameArity, receiver)
}

/** [node] expanded as [dispatched]. */
internal fun recordDispatch(node: ElixirAst, dispatched: ModuleClauses.Dispatched, env: Env, run: Run) {
    run.dispatchesAt(env)?.put(node, dispatched)
    run.carryPlaces(run.placesAt(env), dispatched.evaluated)
}

/** [node], a bitstring segment, has [segment]'s spec. */
internal fun recordSegment(node: ElixirAst, segment: ModuleClauses.Segment, env: Env, run: Run) {
    run.dispatchesAt(env)?.putSegment(node, segment)
}

/** [node], a variable, was bound or read at [version]. */
internal fun recordVersion(node: ElixirAst, version: Int, env: Env, run: Run) {
    run.dispatchesAt(env)?.putVersion(node, version)
}

/** [expansion] of [node], whose value, if it has one, is recorded as what `translate/3` receives in its place. */
internal fun recordingValue(node: ElixirAst, env: Env, run: Run, expansion: Expansion): Expansion =
    expansion.also { if (it is Expansion.Expanded) recordDispatch(node, ModuleClauses.Dispatched.Value(it.value), env, run) }

/**
 * `elixir_dispatch:expand_import/7` of [call], a local call or what `Macro.expand/2` reads as one: [macro] gets a quoted
 * import's required macro, then a local macro, then an imported macro, [function] a function's module and its trace
 * event's kind (`null` when it traces none), [none] a call nothing imports, and [stop] an error or where the port
 * stops.
 *
 * @param external whether [call] is `Macro.expand/2`'s, which reads the module's macros wherever it is.
 *   `dispatch_import/6` reads them only inside a function, and never for the function being defined.
 */
internal fun <R> expandImport(
    call: ElixirAst.Call,
    env: Env,
    run: Run,
    macro: (Dispatch) -> R,
    function: (receiver: String, kind: Dispatch.Kind?) -> R,
    none: () -> R,
    stop: (Expansion) -> R,
    external: Boolean = true,
): R {
    val name = (call.callee as ElixirAst.Literal.Atom).name
    val arity = call.arguments!!.size
    val nameArity = NameArity(name, arity)
    val match = findImportByNameArity(call.meta, name, arity, emptyList(), env, run.level)

    // A quoted import is dispatched before the locals.
    val localMacro = when (match) {
        is ImportMatch.Ambiguous, is ImportMatch.Quoted, ImportMatch.Unreadable -> null
        else -> localMacro(nameArity, env, run, external)
    }

    if (localMacro != null) {
        val module = env.module!!
        val imported = (match as? ImportMatch.Function)?.receiver ?: (match as? ImportMatch.Macro)?.receiver

        if (imported != null && imported != module) return stop(Expansion.Error("macro_conflict", call))

        if (localMacro == DefinitionTable.Kind.DEFMACROP) run.compiling.getValue(module).usedPrivate += nameArity

        return macro(Dispatch(Dispatch.Kind.LOCAL_MACRO, module, name, arity))
    }

    return when (match) {
        is ImportMatch.Ambiguous -> stop(Expansion.Error("ambiguous_call", call))
        is ImportMatch.Macro -> {
            recordImport(nameArity, match.receiver, env, run)
            macro(Dispatch(Dispatch.Kind.IMPORTED_MACRO, match.receiver, name, arity))
        }
        is ImportMatch.Function -> {
            recordImport(nameArity, match.receiver, env, run)
            function(match.receiver, Dispatch.Kind.IMPORTED_FUNCTION)
        }
        ImportMatch.None -> none()
        // `expand_require(true, ...)`.
        is ImportMatch.Quoted ->
            when (isMacro(match.receiver, name, arity, required = true, run)) {
                true -> macro(Dispatch(Dispatch.Kind.REMOTE_MACRO, match.receiver, name, arity))
                false ->
                    function(
                        match.receiver,
                        Dispatch.Kind.REMOTE_FUNCTION.takeIf { QUOTED_IMPORT_FUNCTION_TRACED.isSufficient(run.level) },
                    )
                null -> stop(Expansion.Unported(call))
            }
        ImportMatch.Unreadable -> stop(Expansion.Unported(call))
    }
}

/**
 * `elixir_def:local_for/5` for a macro, where `elixir_dispatch` allows locals: the kind of [nameArity] if [env]'s module
 * has defined it as a macro so far. Locals are allowed for an [external] lookup, and inside a function for every name
 * and arity but the function's own.
 */
internal fun localMacro(nameArity: NameArity, env: Env, run: Run, external: Boolean = false): DefinitionTable.Kind? =
    if (external || env.function != null && env.function != nameArity) {
        run.compiling[env.module]?.table?.get(nameArity)?.kind?.takeIf { it.macro }
    } else {
        null
    }

/**
 * `expand_local/5` inside a function: in a pattern or guard the call is an error and its arguments are expanded;
 * otherwise it is a call of the module's own function, kept for the checks once the module's body has run.
 */
private fun expandLocal(node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion {
    val args = node.arguments!!

    if (env.context != Env.Context.NONE) {
        return report(ErrorSite.INVALID_LOCAL_INVOCATION, node, env, run) {
            expandArgs(args, state, env, run).thenAst { s, e, _, asts ->
                Expansion.Expanded(s, e, NODE, run.ast { ElixirAst.Call(node.meta, node.callee, asts.elements) })
            }
        }
    }

    val name = (node.callee as ElixirAst.Literal.Atom).name
    val called = NameArity(name, args.size)

    run.dispatched(node, Dispatch(Dispatch.Kind.LOCAL_FUNCTION, env.module ?: "nil", name, args.size))
    recordDispatch(node, ModuleClauses.Dispatched.Local, env, run)
    run.statementsAt(env)?.called(node)

    val inArguments = mutableListOf<LocalCall<ElixirAst>>()

    run.callArguments.addLast(inArguments)

    val expansion = try {
        expandArgs(args, state, env, run)
    } finally {
        run.callArguments.removeLast()
    }
    recordLocal(node, called, inArguments, env, run)

    return expansion.thenAst { s, e, _, asts ->
        Expansion.Expanded(
            s,
            e,
            if (called == GENERATOR_CALL) GENERATOR_NODE else NODE,
            run.ast { ElixirAst.Call(node.meta, node.callee, asts.elements) },
        )
    }
}

/**
 * Keeps [call], a local call of [called] inside a function, for the checks once the module's body has run: in the
 * arguments of the local call it is in, or else in its definition's calls.
 */
internal fun recordLocal(
    call: ElixirAst,
    called: NameArity,
    inArguments: List<LocalCall<ElixirAst>>,
    env: Env,
    run: Run,
) {
    val position = location(call.meta)

    keepLocal(LocalCall(call, called, position?.line ?: 0, position?.column ?: 0, inArguments), env, run)
}

/** Keeps [local] in the arguments of the local call it is in, or else in its definition's calls. */
internal fun keepLocal(local: LocalCall<ElixirAst>, env: Env, run: Run) {
    (run.callArguments.lastOrNull() ?: run.compiling[env.module]?.calls?.getOrPut(env.function!!) { mutableListOf() })
        ?.add(local)
}

/**
 * The remote-call head, `{{'.', DotMeta, [Left, Right]}, Meta, Args}`: the receiver is expanded, then
 * `elixir_dispatch:dispatch_require/7` decides between a macro and a function.
 */
internal fun expandRemoteCall(node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion {
    val (left, right) = (node.callee as ElixirAst.Call).arguments!!
    val name = (right as ElixirAst.Literal.Atom).name

    return Expander.expand(left, receiverState(state, env, run), env, run).thenAst { after, receiverEnv, receiver, leftAst ->
        run.observer.receiver(left, receiver, receiverEnv)
        // `dispatch_require/7` reads it.
        unknownStop(receiver, left)?.let { return@thenAst it }

        if (receiver is Term.Atom) {
            val macroState = if (REMOTE_MACRO_FROM_STATE_BEFORE_RECEIVER.isSufficient(run.level)) state else after

            dispatchRequire(receiver.name, name, node, macroState, receiverEnv, run) { functionReceiver, functionName ->
                val called = NamedFunction(receiver.name, name, node.arguments!!.size)

                remoteFunction(called, functionReceiver, functionName, node, state, after, receiverEnv, run)
            }
        } else {
            recordDispatch(node, ModuleClauses.Dispatched.Apply, env, run)
            expandRemote(receiver, leftAst, name, node, state, after, receiverEnv, run)
        }
    }
}

/**
 * The anonymous-call head, `{{'.', DotMeta, [Expr]}, Meta, Args}`: no dispatch, and the value is a call at run time.
 */
internal fun expandAnonymousCall(node: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion {
    noMatchOrGuardScope(node, state, env)?.let { return it }

    val function = (node.callee as ElixirAst.Call).arguments!!.single()
    run.statementsAt(env)?.called(node)

    return expandArgs(listOf(function) + node.arguments!!, state, env, run).thenAst { s, e, values, asts ->
        val called = (values as Term.List).elements.first()

        if (ANONYMOUS_CALL_OF_ATOM_REFUSED.isSufficient(run.level)) unknownStop(called, function)?.let { return@thenAst it }

        val ast = run.ast {
            val dot = node.callee
            val (expr, args) = asts.elements.let { it.first() to it.drop(1) }

            ElixirAst.Call(node.meta, ElixirAst.Call(dot.meta, dot.callee, listOf(expr)), args)
        }

        if (called is Term.Atom && ANONYMOUS_CALL_OF_ATOM_REFUSED.isSufficient(run.level)) {
            report(ErrorSite.INVALID_FUNCTION_CALL, node, env, run) { Expansion.Expanded(s, e, NODE, ast) }
        } else {
            Expansion.Expanded(s, e, NODE, ast)
        }
    }
}

/** `elixir_env:prepare_write/2`, or before 1.18 `prepare_write/1`: the state a remote call's receiver starts from. */
private fun receiverState(state: ExState, env: Env, run: Run): ExState =
    if (env.context == Env.Context.NONE || !REMOTE_CALL_IN_PATTERN_EXPANDS_ARGUMENTS_IN_TURN.isSufficient(run.level)) {
        state.prepareWrite()
    } else {
        state
    }

/** Inside `rescue` or `catch`, before 1.14, `System.stacktrace()` is rewritten to `{'__STACKTRACE__', [], nil}`. */
private fun stacktrace(
    receiver: String,
    name: String,
    node: ElixirAst.Call,
    state: ExState,
    env: Env,
    run: Run,
): Expansion? =
    if (receiver == SYSTEM && name == "stacktrace" && node.arguments!!.isEmpty() && state.stacktrace &&
        SYSTEM_STACKTRACE_REWRITTEN.isSufficient(run.level)
    ) {
        val variable = Synthetic(node.meta).variable("__STACKTRACE__", "nil")

        recordDispatch(node, ModuleClauses.Dispatched.Macro(variable), env, run)
        Expansion.Expanded(state, env, VARIABLE_NODE, run.ast { variable }, variable)
    } else {
        null
    }

/**
 * `elixir_dispatch:dispatch_require/7` for an atom [receiver]: an inlined function, a required macro, or else a
 * function, which [function] is given as its receiver and name.
 */
internal fun dispatchRequire(
    receiver: String,
    name: String,
    node: ElixirAst.Call,
    state: ExState,
    env: Env,
    run: Run,
    function: (receiver: String, name: String) -> Expansion,
): Expansion {
    val arity = node.arguments!!.size

    stacktrace(receiver, name, node, state, env, run)?.let { return it }

    inline(receiver, name, arity, run.level)?.let { (inlinedReceiver, inlinedName) ->
        return function(inlinedReceiver, inlinedName)
    }

    return expandRequire(
        receiver,
        name,
        node,
        env,
        run,
        macro = { dispatch -> macro(dispatch, node, state, env, run, stopGenerated = false) },
        function = {
            checkDeprecated(CalledKind.FUNCTION, node, receiver, name, arity, env, run)

            function(receiver, name)
        },
        stop = { it },
    )
}

/**
 * `elixir_dispatch:expand_require/6`'s `Required`: whether a call on [receiver] in [env] may call its macros.
 * [requiredMeta] is the call's `required: true`, which Elixir gives only the module callbacks it calls itself.
 */
internal fun callRequires(receiver: String, env: Env, requiredMeta: Boolean): Boolean =
    receiver == env.module || requiredMeta || receiver in env.requires

/** `elixir_dispatch:require_function/5`'s `Required`: whether a capture on [receiver] in [env] may capture its macros. */
internal fun captureRequires(receiver: String, env: Env): Boolean = receiver in env.requires

/**
 * `elixir_dispatch:expand_require/6` of [call], which calls [name] of the atom [receiver]: [macro] gets a required
 * macro, [function] the rest, and [stop] an unrequired macro or a module whose exports can't be read.
 */
internal fun <R> expandRequire(
    receiver: String,
    name: String,
    call: ElixirAst.Call,
    env: Env,
    run: Run,
    macro: (Dispatch) -> R,
    function: () -> R,
    stop: (Expansion) -> R,
): R {
    val arity = call.arguments!!.size
    val required = callRequires(receiver, env, isTrueAt(call.meta, "required"))

    return when (isMacro(receiver, name, arity, required, run)) {
        null -> stop(Expansion.Unported(call))
        true ->
            when {
                required -> macro(Dispatch(Dispatch.Kind.REMOTE_MACRO, receiver, name, arity))
                // Inside a function the deprecation check doesn't load the module first.
                UNREQUIRED_MACRO_SEEN_ONLY_WHEN_LOADED.isSufficient(run.level) || env.function != null ->
                    stop(Expansion.Unported(call))
                else -> {
                    // Before 1.12.2 every remote call is checked before it is known to be a macro.
                    checkDeprecated(CalledKind.FUNCTION, call, receiver, name, arity, env, run)

                    stop(Expansion.Error("unrequired_module", call))
                }
            }
        false -> function()
    }
}

/**
 * `elixir_dispatch:is_macro/4`, or before 1.13 `get_macros/2`: whether [name]/[arity] is a macro of [receiver], or
 * `null` where its exports can't be read. From 1.13 an unrequired [receiver]'s macros aren't read, and `:erlang`'s never
 * are, as it has none.
 */
internal fun isMacro(receiver: String, name: String, arity: Int, required: Boolean, run: Run): Boolean? =
    isMacro(receiver, name, arity, required, run.exports, run.level)

/** [isMacro], a module's exports read from [exports] at [level]. */
internal fun isMacro(
    receiver: String,
    name: String,
    arity: Int,
    required: Boolean,
    exports: Exports,
    level: ElixirLanguageLevel,
): Boolean? =
    if (receiver != ERLANG && (required || !UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(level))) {
        when (val read = exports.of(receiver)) {
            ModuleExports.Absent -> false
            ModuleExports.Unreadable -> null
            is ModuleExports.Present -> NameArity(name, arity) in read.macros
        }
    } else {
        false
    }

/** [node], a call of [called], which `inline/3` makes [receiver]'s [name]. */
private fun remoteFunction(
    called: NamedFunction,
    receiver: String,
    name: String,
    node: ElixirAst.Call,
    state: ExState,
    after: ExState,
    env: Env,
    run: Run,
): Expansion {
    run.dispatched(node, Dispatch(Dispatch.Kind.REMOTE_FUNCTION, receiver, name, called.arity), called = called)
    recordDispatch(node, ModuleClauses.Dispatched.Remote(receiver, name), env, run)

    return expandRemote(Term.Atom(receiver), ExpandedAst.NotAsked, name, node, state, after, env, run)
}

/**
 * `expand_remote/8`: [node]'s arguments expanded, and the call rewritten for its context by `elixir_rewrite`.
 *
 * @param receiver the expanded receiver, after `inline/3`
 * @param receiverAst the expanded receiver's node, read only where it isn't an atom
 * @param name the name, after `inline/3`
 * @param state the state before the call, `S`
 * @param after the state after the receiver, `SL`
 */
private fun expandRemote(
    receiver: Term,
    receiverAst: ExpandedAst,
    name: String,
    node: ElixirAst.Call,
    state: ExState,
    after: ExState,
    env: Env,
    run: Run,
): Expansion {
    val level = run.level
    val args = node.arguments!!
    // An imported call's dot takes the call's metadata.
    val dotMeta = (node.callee as? ElixirAst.Call)?.meta ?: node.meta
    val receiverNode = {
        if (receiver is Term.Atom) ElixirAst.Literal.Atom(dotMeta, receiver.name) else receiverAst.node
    }

    // `andalso` and `orelse` run their right only where their left doesn't decide.
    val running = args.takeIf { receiver is Term.Atom && shortCircuits(receiver.name, name, args.size) }?.take(1) ?: args
    run.statementsAt(env)?.called(node, running)

    if (receiver !is Term.Atom && receiver !is Term.Pair && receiver !is Term.Tuple && receiver !is Term.Node) {
        return Expansion.Error("invalid_call", node)
    }

    if (CLAUSES_REFUSED_IN_CALL.isSufficient(level) && hasClauses(args)) return Expansion.Error("invalid_clauses", node)

    if (env.context == Env.Context.GUARD && receiver !is Term.Atom) {
        val ast = run.ast {
            val dot = ElixirAst.Call(
                dotMeta,
                ElixirAst.Literal.Atom(dotMeta, "."),
                listOf(receiverNode(), ElixirAst.Literal.Atom(dotMeta, name)),
            )

            ElixirAst.Call(node.meta, dot, emptyList())
        }

        return when {
            isTrueAt(node.meta, "no_parens") -> Expansion.Expanded(after, env, NODE, ast)
            PARENS_MAP_LOOKUP_ATOM.isSufficient(level) ->
                report(ErrorSite.PARENS_MAP_LOOKUP, node, env, run) { Expansion.Expanded(after, env, NODE, ast) }
            else -> Expansion.Error("parens_map_lookup_guard", node)
        }
    }

    val isSign = (receiver as? Term.Atom)?.name == ERLANG && (name == "+" || name == "-") && args.size == 1

    if (env.context != Env.Context.NONE && REMOTE_CALL_IN_PATTERN_EXPANDS_ARGUMENTS_IN_TURN.isSufficient(level)) {
        if (isSign && isSignedNumber(name, args)) {
            val literal = args.single()

            return folded(node, name, literalValue(literal as ElixirAst.Literal), run.ast { literal }, after, env, run)
        }

        return mapfold(args, after, env, run) { arg, s, e -> Expander.expand(arg, s, e, run) }.thenAst { s, e, values, asts ->
            rewrite(receiver, name, values as Term.List, node, s, e, run, run.ast { receiverNode() }, dotMeta, asts)
        }
    }

    val from = run.pending.size

    return mapfold(args, after, env, run) { arg, s, e -> expandArg(arg, s, state, e, run) }.thenAst { s, e, values, asts ->
        if (env.context == Env.Context.NONE) queueEffect(receiver, name, node, values as Term.List, from, state, env, run)
        if ((receiver as? Term.Atom)?.name == ERLANG && name == "apply" && args.size == 3) {
            run.names.applies(node, values as Term.List, run.origins)
        }

        val closed = s.closeWrite(state)
        val arg = (values as Term.List).elements.singleOrNull()
        val folds = env.context == Env.Context.MATCH || SIGNED_NUMBER_REWRITTEN_EVERYWHERE.isSufficient(level)

        if (isSign && folds) unknownStop(arg, node)?.let { return@thenAst it }

        // Every `NonTuple` the expander gives is a float.
        if (isSign && folds && (arg is Term.Integer || arg is Term.NonTuple)) {
            folded(node, name, arg, asts.map { (it as ElixirAst.ListNode).elements.single() }, closed, e, run)
        } else {
            rewrite(receiver, name, values, node, closed, e, run, run.ast { receiverNode() }, dotMeta, asts)
        }
    }
}

/**
 * What a call of [receiver] with [values] in a module body does to the module's attributes or definitions, if anything,
 * queued at its place in the order the body runs. A call in a function runs only when the function does. Where the
 * call is a statement, each argument whose value its expansion doesn't know is evaluated where the walk reaches it.
 */
private fun queueEffect(
    receiver: Term,
    name: String,
    node: ElixirAst.Call,
    values: Term.List,
    from: Int,
    state: ExState,
    env: Env,
    run: Run,
) {
    val module = env.module ?: return
    val compiling = run.compiling[module] ?: return

    if (env.function != null) return

    val at = compiling.site(node)
    val statements = compiling.statements

    // A statement whose value another takes, as a match's right side's, runs once inside it, where the native answers it.
    // So does a statement of its own whose arguments queued units, each one the walk reaches as it runs, which would
    // otherwise run before it, not in order with it. Where one runs before it anyway, apart from the code holding it,
    // the write keeps its own unit.
    val queuedRunInside = { run.pending.size > from && run.pending.drop(from).all { statements.runs(it.site) } }

    if ((receiver as? Term.Atom)?.name in Natives.WRITES_BY_ROW &&
        statements.runs(at) &&
        (!statements.isWhole(at) || at === node && queuedRunInside())
    ) {
        return
    }

    val statement = compiling.isStatement(at)
    val nodes = node.arguments.orEmpty()
    val change = ModuleEffects.of(receiver, name, values.elements, nodes, module, run.level) ?: return

    run.effects += node
    // The walk evaluates an unknown argument only where it runs the effect as a statement, from the bindings it has
    // there: once per run of the effect, which a followed `fn` may run more than once. A write's value is evaluated
    // even where known, so the table holds the term its code made, which a read answers with that term's marks.
    val written = ModuleEffects.WRITTEN.takeIf { (change as? ModuleEffects.Change.Attributes)?.effect is Effect.Write }
    val evaluates = written != null || values.elements.any { AttributeValue.of(it) is AttributeValue.Unknown }
    var last: Pair<HashMap<Binding, OtpErlangObject>, ArgumentValues>? = null
    val arguments = { bindings: HashMap<Binding, OtpErlangObject> ->
        last?.takeIf { it.first === bindings }?.second
            ?: evaluatedArguments(values.elements, nodes, compiling, state, env, run, bindings, written).also { last = bindings to it }
    }
    val evaluated = { bindings: HashMap<Binding, OtpErlangObject> ->
        (arguments(bindings) as? ArgumentValues.Evaluated)?.let {
            ModuleEffects.of(receiver, name, it.terms, nodes, module, run.level, it.values)
        }
    }

    when (change) {
        is ModuleEffects.Change.Attributes -> {
            val injectedBy = run.injecting?.takeIf { builtBy(at, it) }

            run.pending += if (evaluates) {
                Pending.Attribute(
                    change.effect,
                    at,
                    statement,
                    raises = { bindings -> (arguments(bindings) as? ArgumentValues.Raised)?.expansion },
                    injectedBy = injectedBy,
                    resolve = { _, bindings ->
                        (evaluated(bindings) as? ModuleEffects.Change.Attributes)?.effect ?: Effect.UnknownEffect
                    },
                )
            } else {
                Pending.Attribute(change.effect, at, statement, injectedBy = injectedBy)
            }
        }
        is ModuleEffects.Change.Definitions ->
            run.pending += Pending.Effect(node, statement) { compiling, ordered, bindings ->
                val resolved = if (evaluates && ordered) arguments(bindings) else null

                if (resolved is ArgumentValues.Raised) {
                    resolved.expansion
                } else {
                    val definitions = resolved?.let { evaluated(bindings) } as? ModuleEffects.Change.Definitions ?: change

                    definitions.apply(compiling, node, run, ordered)
                }
            }
    }
}

/** A call's arguments, evaluated where the walk reaches it. */
internal sealed interface ArgumentValues {
    class Evaluated(val terms: List<Term>, val values: List<OtpErlangObject?>) : ArgumentValues

    /** Evaluating one of them raises or stops, ending the module body with [expansion]. */
    class Raised(val expansion: Expansion) : ArgumentValues
}

/**
 * [terms], the values [nodes] expanded to, each one that isn't known, and the one at [known], evaluated from the values
 * [compiling]'s body has bound. The evaluated value replaces its term where it is exact, or shaped while the term is
 * not; else the term is kept, as it is where the evaluator can't produce a value or a [Term] can't hold it. At [known]
 * the value is kept beside an exact term too, so what holds it holds the term the code made.
 */
internal fun evaluatedArguments(
    terms: List<Term>,
    nodes: List<ElixirAst>,
    compiling: Compiling,
    state: ExState,
    env: Env,
    run: Run,
    bindings: HashMap<Binding, OtpErlangObject> = compiling.values.bindings,
    known: Int? = null,
): ArgumentValues {
    val evaluated = ArrayList<Term>(terms.size)
    val values = ArrayList<OtpErlangObject?>(terms.size)

    for ((index, termNode) in terms.zip(nodes).withIndex()) {
        val (term, node) = termNode
        val isKnown = AttributeValue.of(term) is AttributeValue.Known

        if (isKnown && index != known) {
            evaluated += term
            values += null
            continue
        }

        val value = compiling.values.evaluate(node, state, env, run, bindings)

        // A known term's value is already settled: it is evaluated only for the term its code makes.
        if (!isKnown) value.error(node)?.let { return ArgumentValues.Raised(it) }

        if (value is Evaluated.Value) {
            val exact = if (isKnown) term else termOf(value.value).takeIf {
                AttributeValue.of(it) is AttributeValue.Known || it.isShaped() && !term.isShaped()
            }

            evaluated += exact ?: term
            values += value.value.takeIf { exact == null || index == known && (isKnown || AttributeValue.of(exact) is AttributeValue.Known) }
        } else {
            evaluated += term
            values += null
        }
    }

    return ArgumentValues.Evaluated(evaluated, values)
}

/**
 * `elixir_rewrite`'s `match/6` or `guard/6`, or `rewrite/5` with no context, on the expanded [args]: the error, or the
 * call's value.
 */
private fun rewrite(
    receiver: Term,
    name: String,
    args: Term.List,
    node: ElixirAst.Call,
    state: ExState,
    env: Env,
    run: Run,
    receiverAst: ExpandedAst,
    dotMeta: Meta,
    argAsts: ExpandedAst,
): Expansion {
    val atom = (receiver as? Term.Atom)?.name
    val rewrittenNode = {
        val row = atom?.let { rewriteRow(it, name, args.elements.size, env.context, run.level) }
        val rule = row?.rewritten
        // `guard/6`'s own clauses increment an index with the call's metadata, `inner_rewrite/5`'s with the dot's.
        val incrementMeta = if (row?.ownGuardClause == true) node.meta else dotMeta
        val erlangModule = rule?.erlangModule?.let { ElixirAst.Literal.Atom(dotMeta, it) } ?: receiverAst.node
        val erlangName = rule?.erlangName ?: name
        val erlangArgs = rule?.let { rewrittenArgs(it, argAsts.elements, incrementMeta) } ?: argAsts.elements
        val dot = ElixirAst.Call(
            dotMeta,
            ElixirAst.Literal.Atom(dotMeta, "."),
            listOf(erlangModule, ElixirAst.Literal.Atom(dotMeta, erlangName)),
        )

        ElixirAst.Call(node.meta, dot, erlangArgs)
    }

    return when (env.context) {
        // The `String.Chars.to_string/1` fold: a binary is its own string, and an argument that is always one is its
        // own node.
        Env.Context.NONE -> {
            val arg = args.elements.singleOrNull()
            val isToString = atom == STRING_CHARS && name == "to_string" && arg != null

            if (isToString) unknownStop(arg, node)?.let { return it }

            val ast = if (isToString) {
                run.ast { argAsts.elements.single().takeIf(::isAlwaysString) ?: rewrittenNode() }
            } else {
                run.ast(rewrittenNode)
            }
            val value = if (isToString && arg is Term.Binary) arg else callValue(atom, name, args.elements, run.level)

            Expansion.Expanded(state, env, value, ast)
        }
        Env.Context.MATCH ->
            if (atom == ERLANG && name == "++" && args.elements.size == 2) {
                // `static_append/3` reads each tail of the left side.
                unknownStop(generateSequence(args.elements[0]) { (it as? Term.List)?.tail }.last(), node)?.let {
                    return it
                }

                staticAppend(args.elements[0], args.elements[1])?.let {
                    Expansion.Expanded(state, env, it, run.ast {
                        val (left, right) = argAsts.elements

                        staticAppendNode(left, right, node.meta)
                    })
                }
                    ?: Expansion.Error("invalid_match_append", node)
            } else {
                Expansion.Error("invalid_match", node)
            }
        Env.Context.GUARD ->
            if (atom != null && isAllowedInGuard(atom, name, args.elements.size, run.level)) {
                Expansion.Expanded(state, env, NODE, run.ast(rewrittenNode))
            } else {
                Expansion.Error("invalid_guard", node)
            }
    }
}

/** Whether [name] over [args] is `+` or `-` over one number literal. */
internal fun isSignedNumber(name: String?, args: List<ElixirAst>): Boolean =
    (name == "+" || name == "-") && args.singleOrNull().let { it is ElixirAst.Literal.Integer || it is ElixirAst.Literal.Float }

/**
 * [node], `+N` or `-N` over [number], an integer or a float, folded: `translate/3` receives the signed number in its
 * place. A float's value isn't held, so its sign is applied to its literal, when the argument is written as one.
 *
 * @param numberAst the expanded number's node
 */
private fun folded(
    node: ElixirAst.Call,
    name: String,
    number: Term,
    numberAst: ExpandedAst,
    state: ExState,
    env: Env,
    run: Run,
): Expansion {
    val signed = { literal: ElixirAst -> if (name == "-") negated(literal) else literal }
    val dispatched = when (number) {
        is Term.Integer -> ModuleClauses.Dispatched.Value(if (name == "-") Term.Integer(number.value.negate()) else number)
        else -> (node.arguments!!.single() as? ElixirAst.Literal.Float)?.let {
            ModuleClauses.Dispatched.Macro(signed(ElixirAst.Literal.Float(node.meta, it.value)))
        }
    }

    dispatched?.let { recordDispatch(node, it, env, run) }

    return Expansion.Expanded(state, env, (dispatched as? ModuleClauses.Dispatched.Value)?.value ?: number, numberAst.map(signed))
}

/** The number literal [node] negated. */
private fun negated(node: ElixirAst): ElixirAst =
    when (node) {
        is ElixirAst.Literal.Integer -> ElixirAst.Literal.Integer(node.meta, node.value.negate())
        is ElixirAst.Literal.Float -> ElixirAst.Literal.Float(node.meta, -node.value)
        else -> node
    }

/** `static_append/3` of the expanded list [left] and [right]: the last element becomes `{'|', Meta, [Last, Right]}`. */
private fun staticAppendNode(left: ElixirAst, right: ElixirAst, meta: Meta): ElixirAst {
    val elements = (left as ElixirAst.ListNode).elements

    if (elements.isEmpty()) return right

    val last = elements.last()
    val bar = ElixirAst.Literal.Atom(meta, "|")
    val tail = if (isCall(last, "|", 2)) {
        val (head, innerTail) = (last as ElixirAst.Call).arguments!!

        ElixirAst.Call(last.meta, last.callee, listOf(head, staticAppendNode(innerTail, right, meta)))
    } else {
        ElixirAst.Call(meta, bar, listOf(last, right))
    }

    return ElixirAst.ListNode(left.meta, elements.dropLast(1) + tail)
}

/** `assert_no_clauses/4`: whether the last of [args] is a keyword list with `->` clauses as a value. */
private fun hasClauses(args: List<ElixirAst>): Boolean {
    for (element in (args.lastOrNull() as? ElixirAst.ListNode)?.elements.orEmpty()) {
        ProgressManager.checkCanceled()

        val (key, value) = (element as? ElixirAst.Tuple)?.elements?.takeIf { it.size == 2 } ?: return false

        if (key !is ElixirAst.Literal.Atom) return false

        val first = (value as? ElixirAst.ListNode)?.elements?.firstOrNull()

        if (first != null && isNamedCall(first, "->")) return true
    }

    return false
}

/** `elixir_rewrite:is_always_string/1`: a binary, or a remote call of a function that always gives one. */
private fun isAlwaysString(node: ElixirAst): Boolean {
    if (node is ElixirAst.Literal.Binary) return true

    val dot = (node as? ElixirAst.Call)?.callee as? ElixirAst.Call ?: return false
    val (module, function) = dot.takeIf { isCall(it, ".", 2) }?.arguments?.map { (it as? ElixirAst.Literal.Atom)?.name } ?: return false

    return (module to function) in ALWAYS_STRING
}

/** The functions `is_always_string/3` holds of, at any arity. */
private val ALWAYS_STRING = setOf(
    "Elixir.Enum" to "join",
    "Elixir.Enum" to "map_join",
    "Elixir.Kernel" to "inspect",
    "Elixir.Macro" to "to_string",
    STRING_CHARS to "to_string",
    "Elixir.Path" to "join",
)

private const val STRING_CHARS = "Elixir.String.Chars"
private const val SYSTEM = "Elixir.System"
