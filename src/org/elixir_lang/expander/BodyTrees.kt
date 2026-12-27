package org.elixir_lang.expander

import org.elixir_lang.lowering.ElixirAst
import java.util.IdentityHashMap

/**
 * The statements of a run's bodies as they expanded ([ExpandedTree]), each built when the evaluator is first given it,
 * and again once a node in it has been recorded since; and the written nodes each rebuilt one stands for, which the walk
 * knows its units by.
 */
internal class BodyTrees(
    private val dispatches: ModuleClauses.Dispatches<ModuleClauses.Dispatched>,
    private val quotes: Quotes,
    private val places: ModuleClauses.Places,
    private val run: Run,
) {
    /** What the evaluator reads beside the trees. */
    val records = ModuleClauses.Records()

    /** Each statement's tree, until a node in it is recorded again. */
    private val trees = IdentityHashMap<ElixirAst, ElixirAst>()

    /** The statements whose trees each written node was read for. */
    private val readBy = IdentityHashMap<ElixirAst, MutableList<ElixirAst>>()

    /** Each node made for any tree, a dropped one included, as an evaluation may still be in it. */
    private val written = IdentityHashMap<ElixirAst, List<ElixirAst>>()

    init {
        dispatches.recorded = ::recorded
        quotes.recorded = ::recorded
    }

    fun of(statement: ElixirAst): ElixirAst =
        trees[statement] ?: ExpandedTree(dispatches, quotes, places, records, run).let { tree ->
            tree.of(statement).also {
                written.putAll(tree.written)
                tree.read.forEach { node ->
                    val readers = readBy.getOrPut(node) { ArrayList(1) }

                    if (readers.lastOrNull() !== statement) readers += statement
                }
                trees[statement] = it
            }
        }

    private fun recorded(node: ElixirAst) {
        readBy.remove(node)?.forEach(trees::remove)
    }

    /** The written nodes [node] stands for, outermost first: a call, then its output; `null` where it is one. */
    fun writtenOf(node: ElixirAst): List<ElixirAst>? = written[node]
}
