package org.elixir_lang.expander.interpreter

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.expander.ModuleClauses
import org.elixir_lang.expander.RescueHead
import org.elixir_lang.expander.children
import org.elixir_lang.expander.eachNodeOnce
import org.elixir_lang.expander.isCall
import org.elixir_lang.expander.isListGenerator
import org.elixir_lang.expander.isNamedCall
import org.elixir_lang.expander.isTrueAt
import org.elixir_lang.expander.isUnderscore
import org.elixir_lang.expander.isVariable
import org.elixir_lang.expander.isVariableNamed
import org.elixir_lang.expander.rescueHead
import org.elixir_lang.expander.sizeAndUnitArguments
import org.elixir_lang.expander.specialForm
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.ArityInterval
import java.util.Collections
import java.util.EnumSet
import java.util.IdentityHashMap

/**
 * What code the evaluator doesn't run would do, read from every clause it could reach: whether it changes nothing, where
 * each question answers `true` only if the whole of the code can be read, and what it may give ([mayGive]).
 */
internal class UnseenCode(private val evaluation: Evaluation) {
    /** Each atom the code read names, each one of the [termsRead] once. */
    private val names = HashSet<String>()

    private val visited = HashSet<Pair<Triple<String, String, Int>, Set<Int>>>()

    /** The code of a struct's module that natives in the code read may call. */
    private val dispatched = HashSet<StructCode>()

    /** The structs a value of the code may be, by what it is given and the terms it reads ([termsRead]). */
    private val structs = StructsHeld(evaluation)

    /** Whether a `try` read keeps what its clauses take, which holds any value. */
    private var keepsWhatItTook = false

    /** The variables the `rescue` clauses read bind, each in the frame of its `try`: each an exception, so no module. */
    private val rescued = HashSet<Pair<Frame, Binding>>()

    /** The functions the code is given, or a term it reads ([termsRead]) holds, at any depth. */
    private val functionsGiven = ArrayList<OtpErlangObject>()

    /** Each `fn` and capture the code reads, with what [reads] reads it by. */
    private val functionsMade = ArrayList<Triple<ElixirAst.Call, Frame, Set<Binding>>>()

    /** The terms the code reads that it isn't given: each atom it names, a module attribute's value, and what a [Store] holds. */
    private val termsRead = ArrayList<OtpErlangObject>()

    /** The attributes' values among the [termsRead], each added once, however often the code that reads it is read. */
    private val valuesRead = Collections.newSetFromMap(IdentityHashMap<OtpErlangObject, Boolean>())
    private val storesRead = EnumSet.noneOf(Store::class.java)

    private val run get() = evaluation.run
    private val natives get() = evaluation.natives

    /**
     * What [code] may give, `null` where it may change anything: a value made of [parts], of the [termsRead], any atom of
     * which may be a struct's module, and, unless it [runsNone] of its own, of what the run wrote to an app's env. A
     * function in it is only what it holds, and whether it may be a [ProtocolCaller], where calling none of them changes
     * anything.
     */
    fun mayGive(parts: Collection<OtpErlangObject>, runsNone: Boolean = false, code: UnseenCode.() -> Boolean): UnknownValue? {
        if (!code()) return null

        val given = if (runsNone) parts else run.shared.reachedFrom(parts)
        var held: List<OtpErlangObject>

        // Reading a function's code may add to the terms read, and to what the code calls by what a value is.
        do {
            val read = termsRead.size
            val terms = given + termsRead
            val withoutFunctions = terms.flatMap(::withoutFunction)

            held = if (noValueRunsCode()) withoutFunctions else terms
        } while (termsRead.size > read)
        if (keepsWhatItTook) return ModuleUnknown
        if (!runsNone && mayGiveAProtocolCaller()) held = held + ProtocolCaller

        val value = unknownOf(held)

        // Given what it gave before, the code gives that again, so a call of it repeats ([RunningCall]).
        return held.firstNotNullOfOrNull { part -> (part as? Holding)?.takeIf { holdsAlready(it, value) } } ?: value
    }

    /** What [term] holds, where it is a function whose own code changes nothing, else [term]. */
    private fun withoutFunction(term: OtpErlangObject): List<OtpErlangObject> =
        when (term) {
            is Closure if changesNothing(term) -> term.marks()
            is OtpErlangExternalFun if changesNothing(term) -> listOf(atom(term.module))
            else -> listOf(term)
        }

    /** Whether a function of two arguments the code is given, reads or makes calls a struct's code, itself or by one it is given. */
    private fun mayGiveAProtocolCaller(): Boolean {
        if (dispatched.isEmpty()) return false

        val takingTwo = functionsMade.filter { (node, frame) -> mayBeEnumerated(node, frame) }
        val given = if (takingTwo.isEmpty()) functionsGiven.filter { natives.enumerates(natives.arity(it)) } else functionsGiven
        // One made where a variable holds a function may call any that the code makes.
        val made = if (takingTwo.any { (_, _, functions) -> functions.isNotEmpty() }) functionsMade else takingTwo
        // One reads them all, as the question is whether any does.
        val read = UnseenCode(evaluation)

        return given.any { !read.changesNothing(it) || read.dispatched.isNotEmpty() } ||
            made.any { (node, frame, functions) -> !read.reads(node, frame, functions) || read.dispatched.isNotEmpty() }
    }

    /** Whether `Enumerable` may call the function [node], an `fn` or a capture, makes. */
    private fun mayBeEnumerated(node: ElixirAst.Call, frame: Frame): Boolean =
        natives.enumerates(
            if (isNamedCall(node, "fn")) evaluation.arityOf(node.arguments!!) else orOnDecline(null) { evaluation.capturedBy(node, frame) }?.arity,
        )

    /** Whether [module]'s own clauses of [function], given [args], change nothing. */
    fun call(module: ModuleClauses, function: String, args: List<OtpErlangObject>): Boolean =
        given(args) { functions -> clauses(module.module, function, args.size, functions) { module } }

    /** Whether the native [module]`.`[function], given [args], changes nothing, where its row declined: the row ran, not its clauses. */
    fun native(module: String, function: String, args: List<OtpErlangObject>): Boolean =
        given(args) { functions ->
            readsAStore(module, function)

            // A function inside another argument may be run, and isn't followed to where it is.
            !holdsAFunction(args.filterNot(::isFunction)) && !natives.changes(module, function, args.size) &&
                natives.dispatches(module, function, args.size)?.let {
                    it.returned && !calls(it.code) || evaluation.mayRunAStructsCode(it, args)
                } != true &&
                runsOnly(functions, module, function, args.size) && !natives.optionsNameAFunction(module, function, args)
        }

    /** Whether [code], a closure's, given [args] and holding [held], changes nothing. */
    fun closure(code: ClosureCode, args: List<OtpErlangObject>, held: Collection<OtpErlangObject>): Boolean =
        given(args + held) { functions -> code(this, functions) }

    /** Whether calling [function], a function, changes nothing, whatever it is given. */
    fun function(function: OtpErlangObject): Boolean = given(listOf(function)) { functions -> functions.isNotEmpty() }

    /**
     * Whether a `try`'s [rescues] and [catches], run in [frame], change nothing, whatever each takes: an exception of any
     * module, or for one of [catches] any value.
     */
    fun taking(rescues: List<ElixirAst>, catches: List<ElixirAst>, frame: Frame): Boolean =
        given(frame.vars.values.toList()) {
            takes(rescues, catches, frame)
            arrows(rescues + catches, emptySet(), frame)
        }

    /** A `try`'s [rescues] and [catches] in [frame] may each take a value the code read doesn't give them. */
    private fun takes(rescues: List<ElixirAst>, catches: List<ElixirAst>, frame: Frame) {
        if ((rescues + catches).any(::keepsWhatItTakes)) keepsWhatItTook = true
        rescues.mapNotNullTo(rescued) { arrow -> rescuedAs(arrow)?.let(frame::binding)?.let { frame to it } }
    }

    /** Whether [arrows], an `fn`'s, change nothing, given functions that change nothing at [functions]. */
    fun arrows(arrows: List<ElixirAst>, functions: Set<Int>, frame: Frame): Boolean =
        arrows.all { arrow ->
            val (head, body) = evaluation.arrowParts(arrow)
            val (patterns, guards) = evaluation.clauseHead(head)
            val bound = bindings(patterns, functions, frame)

            (patterns + guards).all { reads(it, frame, bound) } && reads(body, frame, bound)
        }

    /** Whether [module]'s [function] of [arity], a native or not, changes nothing, given functions that change nothing at [functions]. */
    fun remote(
        module: String,
        function: String,
        arity: Int,
        functions: Set<Int>,
        args: List<ElixirAst>? = null,
        held: () -> ModuleClauses? = { run.clausesOf(module) },
    ): Boolean =
        when {
            // What it is given is read where it is called.
            natives.neverReturns(module, function, arity) -> true
            // As the call of a function whose module isn't known.
            natives.makesAFunction(module, function, arity) -> false
            natives.changes(module, function, arity) -> false
            natives.answers(module, function, arity) ->
                native(module, function, arity, functions, namesAFunction = { natives.optionsMayNameAFunction(module, function, arity, args) })
            else -> clauses(module, function, arity, functions, held)
        }

    /** What [read] gives of code given [values], the indices of those that are functions that change nothing. */
    private inline fun given(values: List<OtpErlangObject>, read: (functions: Set<Int>) -> Boolean): Boolean {
        mayReach(run.shared.reachedFrom(values))

        return read(values.indices.filterTo(HashSet()) { changesNothing(values[it]) }) && noValueRunsCode()
    }

    /** The code read may be given any of [terms], or a part of one, by a call or by what it reads. */
    private fun mayReach(terms: List<OtpErlangObject>) =
        structs.add(terms) { function ->
            functionsGiven += function
            // The code of any other is read where it is called.
            function is Closure && function.code == null
        }

    /** The code read calls [module]`.`[function], which may give what a store holds. */
    private fun readsAStore(module: String, function: String) {
        val store = natives.storeOf(module, function) ?: return

        if (storesRead.add(store)) natives.held(store).forEach(::mayRead)
    }

    /** The code read may read [term]. */
    private fun mayRead(term: OtpErlangObject) {
        termsRead += term
        mayReach(listOf(term))
    }

    /** Whether [value] is a function whose own code changes nothing: what that calls by what a value is, [noValueRunsCode] says. */
    private fun changesNothing(value: OtpErlangObject): Boolean {
        if (!isFunction(value)) return false

        val before = HashSet(visited)
        val changesNothing = when (value) {
            is Closure -> value.code?.invoke(this, emptySet()) == true
            is OtpErlangExternalFun -> remote(value.module, value.function, value.arity, emptySet())
            else -> false
        }

        // What it calls is read again where something else calls it.
        if (!changesNothing) visited.retainAll(before)

        return changesNothing
    }

    /**
     * Whether nothing the code calls by what a value is changes anything: a function it enumerates, or a struct's
     * implementation ([dispatched]), each of any the code may be given, or names.
     */
    private fun noValueRunsCode(): Boolean {
        if (StructCode.Enumerable in dispatched) {
            var read = 0

            // Reading one that reads the config adds the functions that holds.
            while (read < functionsGiven.size) {
                val function = functionsGiven[read++]
                if (natives.enumerates(natives.arity(function)) && !changesNothing(function)) return false
            }
        }

        return dispatched.isEmpty() || !keepsWhatItTook && dispatched.none(structs::mayRun)
    }

    private inline fun native(module: String, function: String, arity: Int, functions: Set<Int>, namesAFunction: () -> Boolean): Boolean {
        readsAStore(module, function)

        return natives.dispatches(module, function, arity)?.code?.let(::calls) != false &&
            runsOnly(functions, module, function, arity) && !namesAFunction()
    }

    /** The code read calls [code] for a value: whether that changes nothing where the value is no struct ([noValueRunsCode]). */
    private fun calls(code: StructCode): Boolean {
        dispatched += code

        return code.unimplemented.none { natives.mayRunCodeOf(code, it) }
    }

    private fun runsOnly(functions: Set<Int>, module: String, function: String, arity: Int): Boolean =
        functions.containsAll(natives.functionsRun(module, function, arity))

    private fun clauses(
        module: String,
        function: String,
        arity: Int,
        functions: Set<Int>,
        held: () -> ModuleClauses?,
    ): Boolean {
        if (!visited.add(Triple(module, function, arity) to functions)) return true
        ProgressManager.checkCanceled()

        val clauses = held() ?: return false
        val frame = Frame(clauses)

        return clauses.definitions[NameArity(function, arity)]?.clauses?.all { clause ->
            clause.body?.let { reads(it, frame, bindings(clause.args, functions, frame)) } == true
        } == true
    }

    /** The variables that [patterns] bind to the arguments at [functions]. */
    private fun bindings(patterns: List<ElixirAst>, functions: Set<Int>, frame: Frame): Set<Binding> =
        functions.mapNotNullTo(HashSet()) { patterns.getOrNull(it)?.takeIf(::isVariable)?.let(frame::binding) }

    /** Whether [node] changes nothing, [functions] the variables that hold functions that don't. */
    private fun reads(node: ElixirAst, frame: Frame, functions: Set<Binding>): Boolean {
        if (evaluation.saysWhereQuoted(node)) return true

        val all = { nodes: List<ElixirAst> -> nodes.all { reads(it, frame, functions) } }

        (node as? ElixirAst.Literal.Atom)?.name?.let { if (names.add(it)) mayRead(atom(it)) }
        (node as? ElixirAst.Value)?.term?.let { if (valuesRead.add(it)) mayRead(it) }
        if (node !is ElixirAst.Call) return all(children(node))

        val remote = evaluation.remoteOf(node, frame)
        val own = evaluation.localOf(node, frame)

        // Before Elixir 1.15 a name alone can be a call.
        if (node.arguments == null && remote == null && own == null) return all(children(node))

        val args = node.arguments.orEmpty()
        // An `fn` or a capture among them is read as one of the arguments.
        val given = { args.indices.filterTo(HashSet()) { isReadFunction(args[it], frame, functions) } }

        remote?.let { (module, function) ->
            // Elixir compiles nothing after a raise, so what builds its exception isn't read, only what that is given.
            if (natives.neverReturns(module, function, args.size) || natives.raisesAgain(module, function, args.size)) {
                return args.all { all(exceptionOf(it, frame) ?: listOf(it)) }
            }

            return all(args) && (shortCircuits(module, function, args.size) || remote(module, function, args.size, given(), args))
        }

        val name = (node.callee as? ElixirAst.Literal.Atom)?.name ?: return all(args) && callsAValue(node, frame, functions)

        val isSpecialForm = specialForm(name, ArityInterval.exactly(args.size), run.level)

        if (isSpecialForm) {
            if (name in FUNCTIONS) functionsMade += Triple(node, frame, functions)

            when (name) {
                "receive" -> return false
                "::" -> return args.let { (value, spec) -> all(sizeAndUnitArguments(spec) + value) }
                "try" -> args.single().let { takes(evaluation.clausesAt(it, "rescue"), evaluation.clausesAt(it, "catch"), frame) }
                "for" -> return all(args) && comprehends(args)
                "&" -> return capture(node, frame) ?: all(args)
                "super" -> {
                    val definition = evaluation.superOf(node, frame) ?: return false

                    return all(args) && clauses(frame.module.module, definition.name, args.size, given()) { frame.module }
                }
            }
        }

        return all(args) && when {
            own != null -> local(name, args.size, given(), frame, args)
            // Any other is a definition, which the walk runs, or a call its expansion didn't reach.
            else -> name in CLAUSE_PARTS || isSpecialForm
        }
    }

    /** Whether what a `for` of [args] calls itself changes nothing: `Enumerable` for each generator, `Collectable` for its `into:`. */
    private fun comprehends(args: List<ElixirAst>): Boolean =
        (args.none(::isListGenerator) || calls(StructCode.Enumerable)) &&
            (!evaluation.collects(args.last()) || calls(COLLECTABLE.code))

    /** What [node] is given, where it builds the exception a `raise` raises: `exception/1`, or `Kernel.Utils.raise/1`, which calls it. */
    private fun exceptionOf(node: ElixirAst, frame: Frame): List<ElixirAst>? {
        val args = (node as? ElixirAst.Call)?.arguments?.takeIf { it.size == 1 } ?: return null
        val callee = node.callee as? ElixirAst.Call
        val name = evaluation.remoteOf(node, frame)
            ?: callee?.takeIf { isCall(it, ".", 2) }?.arguments?.let { (_, name) -> null to (name as? ElixirAst.Literal.Atom)?.name }
            ?: return null

        return when {
            name.second == "exception" -> args + listOfNotNull(callee?.arguments?.first()?.takeIf { name.first == null })
            name == "Elixir.Kernel.Utils" to "raise" -> args
            else -> null
        }
    }

    private fun local(name: String, arity: Int, functions: Set<Int>, frame: Frame, args: List<ElixirAst>? = null): Boolean =
        remote(frame.module.module, name, arity, functions, args) { frame.module }

    /** Whether [node] is an `fn`, a capture, or a variable of [functions]. */
    private fun isReadFunction(node: ElixirAst, frame: Frame, functions: Set<Binding>): Boolean =
        if (isVariable(node)) {
            frame.binding(node) in functions
        } else {
            ((node as? ElixirAst.Call)?.callee as? ElixirAst.Literal.Atom)?.name in FUNCTIONS
        }

    /**
     * Whether [node], a call of no named function, only calls a function that changes nothing, or reads a field of what a
     * `rescue` took: any other `x.name` calls `name/0` where `x` is a module.
     */
    private fun callsAValue(node: ElixirAst.Call, frame: Frame, functions: Set<Binding>): Boolean {
        val callee = node.callee as? ElixirAst.Call ?: return false
        val receiver = callee.arguments?.firstOrNull() ?: return false

        return reads(receiver, frame, functions) && when {
            isCall(callee, ".", 1) -> isReadFunction(receiver, frame, functions)
            isCall(callee, ".", 2) -> node.arguments!!.isEmpty() && isTrueAt(node.meta, "no_parens") &&
                isRescued(receiver, frame)
            else -> false
        }
    }

    /** Whether [arrow], a `rescue` or `catch` clause, can use what it takes: by a variable, or by the calls `__STACKTRACE__` holds. */
    private fun keepsWhatItTakes(arrow: ElixirAst): Boolean {
        val (head, body) = evaluation.arrowParts(arrow)

        return head.any { holds(it) { node -> isVariable(node) && !isUnderscore(node) } } ||
            holds(body) { isVariableNamed(it, "__STACKTRACE__") }
    }

    private inline fun holds(node: ElixirAst, what: (ElixirAst) -> Boolean): Boolean {
        eachNodeOnce(listOf(node)) { if (what(it)) return true }

        return false
    }

    /** The variable a `rescue` clause's [arrow] binds. */
    private fun rescuedAs(arrow: ElixirAst): ElixirAst? =
        when (val head = rescueHead(evaluation.arrowParts(arrow).first.single(), run.level)) {
            is RescueHead.Variable -> head.variable
            is RescueHead.In -> head.left
            RescueHead.Expanded, RescueHead.Stopped -> null
        }

    private fun isRescued(node: ElixirAst, frame: Frame): Boolean =
        isVariable(node) && frame.binding(node)?.let { frame to it in rescued } == true

    /** Whether the function that [amp], a capture, names changes nothing; `null` where it names none. */
    private fun capture(amp: ElixirAst.Call, frame: Frame): Boolean? {
        val captured = orOnDecline(null) { evaluation.capturedBy(amp, frame) } ?: return null
        val module = captured.module ?: (captured.receiver as? ElixirAst.Literal.Atom)?.name

        return when {
            module != null -> remote(module, captured.name, captured.arity, emptySet())
            captured.receiver != null -> false
            else -> local(captured.name, captured.arity, emptySet(), frame)
        }
    }

    private companion object {
        val FUNCTIONS = setOf("fn", "&")

        /** What a clause's head, a `rescue`'s among them, and a generator are written with, which no call is. */
        val CLAUSE_PARTS = setOf("when", "in", "<-")
    }
}

/** The structs a value not known may be, made of the terms [add]ed. */
internal class StructsHeld(private val evaluation: Evaluation) {
    /** Each atom the terms hold, any of which may be a struct's module, and whether a struct may be of any other. */
    private val modules = HashSet<String>()
    private var any = false
    private var protocolCaller = false

    /** Adds [terms], each function they hold given to [mayBuildAny]: whether it may build a struct of a module they don't name. */
    fun add(terms: List<OtpErlangObject>, mayBuildAny: (function: OtpErlangObject) -> Boolean) {
        // A module being compiled that they name holds structs of its own in its attributes.
        if (!Given().apply { add(terms, evaluation.run.compiling.keys) }.none) any = true
        anyHeld(terms) { term ->
            if (mayBeAnyStruct(term) || isFunction(term) && mayBuildAny(term)) any = true
            when (term) {
                ProtocolCaller -> protocolCaller = true
                is OtpErlangAtom -> modules += term.atomValue()
                is OtpErlangExternalFun -> modules += term.module
            }
            false
        }
    }

    /** Whether a native that calls [code] may run some that changes something for one of them. */
    fun mayRun(code: StructCode): Boolean =
        any || protocolCaller && code == StructCode.Enumerable ||
            modules.any { evaluation.natives.mayRunCodeForUnknownOf(code, it) }
}
