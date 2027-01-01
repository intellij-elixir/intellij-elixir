package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import java.util.Collections
import java.util.IdentityHashMap

/**
 * What [at], a node or a clause, holds, where Elixir raised at it before expanding any of its operands, so that each
 * would have been read in [env], the one [at] was entered in.
 *
 * @property dispatch how [at] dispatched, `null` where it didn't
 */
internal class RaisedNode(
    val at: ElixirAst,
    val env: Env,
    private val dispatch: Dispatch?,
    private val level: ElixirLanguageLevel,
) {
    enum class Reading {
        /** Read in [env], and run there. */
        RUN,

        /** Read in [env], and perhaps run in a function. */
        HELD,

        /** Not known to be read in [env]. */
        LEFT_OUT,
    }

    /**
     * [visit] of [at] and each part of its tree, as written, each once, the right side of a match before its left, as
     * Elixir expands them. Left out are each expression of a block after the first, and each part after a call that
     * [stores], which one before it may give other aliases or imports; the arguments of a call held that has a `do`,
     * which may run in another module, in a function or nowhere; and, where [at] defines a module, its `do`. Each part
     * of a macro's call, and the `do` and the blocks beside it of any call, may be run in a function.
     */
    inline fun eachPart(visit: (part: ElixirAst, reading: Reading) -> Unit) {
        val seen: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())
        // `null` is where a call that [stores] ends.
        val pending = ArrayDeque<Pair<ElixirAst, Reading>?>()
        pending += at to if (expandedAsMacro(dispatch)) Reading.HELD else Reading.RUN
        var stored = false

        while (pending.isNotEmpty()) {
            ProgressManager.checkCanceled()

            val next = pending.removeLast()
            if (next == null) {
                stored = true
                continue
            }
            val (part, most) = next
            if (!seen.add(part)) continue
            val reading = if (stored) Reading.LEFT_OUT else most
            // Between the expressions of a block is after one of them.
            visit(part, if (part is ElixirAst.Block && part.expressions.size > 1) Reading.LEFT_OUT else reading)

            if (stores(part)) pending += null
            val children = children(part)
            val rightFirst = isCall(part, "=", 2) || isListGenerator(part)
            // The last added is the first visited.
            for (index in if (rightFirst) listOf(1, 2, 0) else children.indices.reversed()) {
                pending += children[index] to maxOf(reading, limitOf(part, index, children.lastIndex))
            }
        }
    }

    /** The most that is known of the reading of the child at [index], to [last], of [part], whatever [part]'s is. */
    private fun limitOf(part: ElixirAst, index: Int, last: Int): Reading =
        when {
            part is ElixirAst.Block -> if (index == 0) Reading.RUN else Reading.LEFT_OUT
            part !is ElixirAst.Call || index == 0 || doBody(part) == null -> Reading.RUN
            part !== at -> Reading.LEFT_OUT
            index != last -> Reading.RUN
            definesModule(dispatch) -> Reading.LEFT_OUT
            else -> Reading.HELD
        }

    /** Whether [part] calls a macro that may give what follows it other aliases or imports. */
    private fun stores(part: ElixirAst): Boolean = macroStore(part, env, level).let { it != null && it != MacroStore.NONE }
}

/** Watches the nodes and clauses a run enters for one Elixir raised at before anything else was entered. */
internal class RaiseWatch(private val level: ElixirLanguageLevel) {
    private var last: ElixirAst? = null
    private var env: Env? = null
    private var dispatch: Dispatch? = null

    fun entering(node: ElixirAst, env: Env) {
        last = node
        this.env = env
        dispatch = null
    }

    fun dispatched(node: ElixirAst, dispatch: Dispatch) {
        if (node === last && this.dispatch == null) this.dispatch = dispatch
    }

    /** What [node], which Elixir raised at or in, holds, where nothing was entered after it. */
    fun raised(node: ElixirAst): RaisedNode? =
        env?.takeIf { node === last }?.let { RaisedNode(node, it, dispatch, level) }
}
