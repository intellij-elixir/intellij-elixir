package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.expander.ModuleClauses.Dispatched
import org.elixir_lang.expander.ModuleClauses.Dispatches
import org.elixir_lang.expander.interpreter.otpOf
import org.elixir_lang.lowering.ElixirAst
import java.util.Collections
import java.util.IdentityHashMap

/** Each `quote` code holds, as the escaped block its expansion built. */
internal class Quotes {
    private val byNode = IdentityHashMap<ElixirAst, ElixirAst>()

    /** Told of each node recorded. */
    var recorded: (ElixirAst) -> Unit = {}

    fun put(call: ElixirAst, block: ElixirAst) {
        byNode[call] = block
        recorded(call)
    }

    fun of(call: ElixirAst): ElixirAst? = byNode[call]
}

/**
 * One rebuild of code whose expansion has ended, as the tree it expanded to: each node that [dispatches] or [quotes] has
 * other code or a value for is replaced by it, at every depth, and what the evaluator reads of any node goes to [to],
 * under the node that stands for it. A node met twice is rebuilt once, one with no changed part stays itself, and a
 * replaced node always gets one of its own.
 */
internal class ExpandedTree(
    private val dispatches: Dispatches<Dispatched>,
    private val quotes: Quotes,
    private val places: ModuleClauses.Places,
    private val to: ModuleClauses.Records,
    private val run: Run,
) {
    /** Each written node read, to the node that stands for it. */
    private val done = IdentityHashMap<ElixirAst, ElixirAst>()

    val read: Set<ElixirAst> get() = done.keys

    /** Each node made, to the written nodes it stands for, outermost first: a call, then its output. */
    val written = IdentityHashMap<ElixirAst, List<ElixirAst>>()

    /** The clauses of each `with` read that `expand_with/2` rewrites to `var = e` ([isWithMatch]). */
    private val matches = Collections.newSetFromMap(IdentityHashMap<ElixirAst, Boolean>())

    fun of(node: ElixirAst): ElixirAst {
        done[node]?.let { return it }
        ProgressManager.checkCanceled()

        return rebuilt(node).also { done[node] = it }
    }

    fun of(clause: ModuleClauses.Clause) =
        ModuleClauses.Clause(clause.args.map(::of), clause.guards.map(::of), clause.body?.let(::of))

    private fun rebuilt(node: ElixirAst): ElixirAst =
        when (val dispatched = dispatches.of(node)) {
            is Dispatched.Macro -> replaced(node, dispatched.output)
            is Dispatched.Value -> {
                val value = literalOf(node, dispatched.value) ?: ElixirAst.Value(node.meta, otpOf(dispatched.value))

                made(value, listOf(node)).also { putSegment(node, it) }
            }
            is Dispatched.Fn -> replaced(node, dispatched.fn)
            is Dispatched.Clauses -> {
                val case = node as ElixirAst.Call

                kept(node, ElixirAst.Call(case.meta, case.callee, listOf(of(case.arguments!![0]), of(dispatched.options)), case.context))
            }
            else -> quotes.of(node)?.let { replaced(node, it) } ?: kept(node, withParts(node))
        }

    /** What stands in [node]'s place: [output], rebuilt. */
    private fun replaced(node: ElixirAst, output: ElixirAst): ElixirAst {
        val rebuilt = of(output)

        return made(copy(rebuilt), listOf(node) + (written[rebuilt] ?: listOf(rebuilt))).also {
            move(rebuilt, it, to.dispatches, to.places)
            putSegment(node, it)
        }
    }

    /** What stands in [node]'s place where nothing replaces it: [result], of its parts rebuilt. */
    private fun kept(node: ElixirAst, result: ElixirAst): ElixirAst {
        move(node, result, dispatches, places)
        putSegment(node, result)

        return if (result === node) node else made(result, listOf(node))
    }

    private fun made(node: ElixirAst, written: List<ElixirAst>): ElixirAst = node.also { this.written[it] = written }

    /** What [dispatches], but for a segment ([putSegment]), and [places] have for [node], put for [copy], which stands where it stands. */
    private fun move(node: ElixirAst, copy: ElixirAst, dispatches: Dispatches<*>, places: ModuleClauses.Places) {
        (dispatches.of(node) as? Dispatched.Target)?.let { to.dispatches.put(copy, it) }
        dispatches.versionOf(node)?.let { to.dispatches.putVersion(copy, it) }
        places.of(node)?.let { to.places.put(copy, it) }
        if (copy !== node) run.inherits(node, copy)
    }

    /** [node]'s bitstring segment, if it is one, its size rebuilt, put for [copy]. */
    private fun putSegment(node: ElixirAst, copy: ElixirAst) {
        val segment = dispatches.segmentOf(node) ?: return

        to.dispatches.putSegment(copy, segment.withSize(segment.size?.let(::of)))
    }

    private fun withParts(node: ElixirAst): ElixirAst =
        when (node) {
            is ElixirAst.Call -> {
                if (isNamedCall(node, "with")) node.arguments!!.filterTo(matches) { isWithMatch(it, run.level) }
                val callee = when {
                    node in matches -> ElixirAst.Literal.Atom(node.callee.meta, "=")
                    node.callee is ElixirAst.Literal -> node.callee
                    else -> of(node.callee)
                }
                val arguments = argumentsOf(node)?.let(::all)

                if (callee === node.callee && arguments === node.arguments) node
                else ElixirAst.Call(node.meta, callee, arguments, node.context)
            }
            is ElixirAst.Alias -> all(node.segments).let { if (it === node.segments) node else ElixirAst.Alias(node.meta, it) }
            is ElixirAst.ListNode -> all(node.elements).let { if (it === node.elements) node else ElixirAst.ListNode(node.meta, it) }
            is ElixirAst.Tuple -> all(node.elements).let { if (it === node.elements) node else ElixirAst.Tuple(node.meta, it) }
            is ElixirAst.Block -> all(node.expressions).let { if (it === node.expressions) node else ElixirAst.Block(node.meta, it) }
            is ElixirAst.Literal, is ElixirAst.Placeholder, is ElixirAst.Value -> node
        }

    /** [node]'s arguments: a `for`'s or a `with`'s with the options written before its last merged into it, as Elixir's are. */
    private fun argumentsOf(node: ElixirAst.Call): List<ElixirAst>? {
        val args = node.arguments ?: return null
        val (cases, options) = when {
            isFor(node) -> forOptions(args)
            isNamedCall(node, "with") -> withOptions(args, run.level)
            else -> return args
        }

        return if (cases.size == args.size - 2) cases + ElixirAst.ListNode(args.last().meta, options) else args
    }

    /** [nodes] rebuilt: themselves where none changed. */
    private fun all(nodes: List<ElixirAst>): List<ElixirAst> {
        val rebuilt = nodes.map(::of)

        return if (rebuilt.indices.all { rebuilt[it] === nodes[it] }) nodes else rebuilt
    }

    /** Another node of [node]'s parts. */
    private fun copy(node: ElixirAst): ElixirAst =
        when (node) {
            is ElixirAst.Call -> ElixirAst.Call(node.meta, node.callee, node.arguments, node.context)
            is ElixirAst.Alias -> ElixirAst.Alias(node.meta, node.segments)
            is ElixirAst.ListNode -> ElixirAst.ListNode(node.meta, node.elements)
            is ElixirAst.Tuple -> ElixirAst.Tuple(node.meta, node.elements)
            is ElixirAst.Block -> ElixirAst.Block(node.meta, node.expressions)
            is ElixirAst.Value -> ElixirAst.Value(node.meta, node.term)
            is ElixirAst.Placeholder -> ElixirAst.Placeholder(node.meta, node.reason)
            is ElixirAst.Literal.Atom -> ElixirAst.Literal.Atom(node.meta, node.name)
            is ElixirAst.Literal.Integer -> ElixirAst.Literal.Integer(node.meta, node.value)
            is ElixirAst.Literal.Float -> ElixirAst.Literal.Float(node.meta, node.value)
            is ElixirAst.Literal.Binary -> ElixirAst.Literal.Binary(node.meta, node.bytes)
        }
}
