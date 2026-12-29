package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.lowering.ElixirAst
import java.util.IdentityHashMap

/**
 * The env each node of a file's expansion was entered in, by the node's origin. A node entered more than once keeps the
 * env of its first entry.
 *
 * @param top the env the file's expansion started from
 */
internal class EnvIndex(private val top: Env) {
    /**
     * @property body where the call's `do` body ([doBody]) is written, `null` where it has none
     * @property captures whether the node is a capture `&`
     */
    private class Entry(val start: Int, val end: Int, val env: Env, val body: TextRange?, val captures: Boolean) {
        /** Whether a node entered at this origin after the first was in an env with other aliases or imports. */
        var renames = false

        /** The modules an env a node entered at this origin was in requires. */
        var alsoRequired: MutableSet<String>? = null

        /** How the node entered first dispatched, `null` where it didn't. */
        var dispatch: Dispatch? = null

        /** Where its expansion stopped, at an error or at what isn't ported: that node's start, or `null`. */
        var stop: Int? = null

        /** The first stop left here. A macro's output shares this origin, and a unit it queued can stop after the output. */
        var stopped: Expansion.Stop? = null

        /** [stopped]'s env when this node was left; a stamp further out is not this level's. */
        var stopEnv: Env? = null

        /** Where the run left the module this `defmodule` defines uncompiled: its body's start, or `null`. */
        var uncompiled: Int? = null

        /** Where an [Expansion.Opaque] ended this node: the opaque call's start, or `null`. */
        var opaque: Int? = null

        /** Where the expansion stopped reaching this node's descendants, or `null`. */
        val reachedUntil: Int? get() = listOfNotNull(stop, uncompiled).minOrNull()

        /** Whether the expansion stopped reaching this node's descendants before [range] ends. */
        fun stopsBefore(range: TextRange): Boolean = (reachedUntil ?: Int.MAX_VALUE) < range.endOffset

        /**
         * Whether the expansion stopped before it reached [range]'s start: at a node starting before it, other than at
         * [raisedBeforeOperands], or with the module left uncompiled. A node starting at or after [range]'s start leaves
         * everything before [range] expanded.
         */
        fun stopsBeforeReaching(range: TextRange, raisedBeforeOperands: Int?): Boolean =
            (stop?.takeIf { it != raisedBeforeOperands } ?: Int.MAX_VALUE) < range.startOffset ||
                (uncompiled ?: Int.MAX_VALUE) < range.endOffset
    }

    private val byRange = LinkedHashMap<Long, Entry>()

    /**
     * The entry of each node entered first at its origin, until [seal]: a macro's evaluation dispatches nodes it rebuilt
     * at the macro call's origin before the call itself.
     */
    private var byNode: IdentityHashMap<ElixirAst, Entry>? = IdentityHashMap()

    /** The entries by start, outermost first, each with the index of the nearest entry before it that contains it. */
    private class Sorted(val entries: List<Entry>, val enclosing: IntArray)

    @Volatile
    private var sorted: Sorted? = null

    fun entering(node: ElixirAst, env: Env) {
        val origin = node.meta.origin
        val entry = byRange.computeIfAbsent(key(origin.startOffset, origin.endOffset)) {
            Entry(origin.startOffset, origin.endOffset, env, (node as? ElixirAst.Call)?.let(::doBody)?.meta?.origin, isNamedCall(node, "&"))
                .also { byNode?.put(node, it) }
        }
        if (!entry.env.namesAs(env)) entry.renames = true
        if (entry.env.requires != env.requires) {
            (entry.alsoRequired ?: HashSet<String>().also { entry.alsoRequired = it }) += env.requires
        }
        sorted = null
    }

    fun dispatched(node: ElixirAst, dispatch: Dispatch) {
        byNode?.get(node)?.takeIf { it.dispatch == null }?.dispatch = dispatch
    }

    /** Drops what only the run needs. */
    fun seal() {
        byNode = null
    }

    fun left(node: ElixirAst, expansion: Expansion) {
        if (expansion is Expansion.Opaque) {
            val origin = node.meta.origin
            byRange[key(origin.startOffset, origin.endOffset)]?.let { it.opaque = it.opaque ?: expansion.at.meta.origin.startOffset }
            return
        }
        if (expansion !is Expansion.Stop) return
        val at = when (expansion) {
            is Expansion.Error -> expansion.at
            is Expansion.Unported -> expansion.at
        }
        val origin = node.meta.origin
        val entry = byRange[key(origin.startOffset, origin.endOffset)] ?: return
        entry.stop = at.meta.origin.startOffset
        if (entry.stopped == null || entry.stopped === expansion) {
            entry.stopped = expansion
            entry.stopEnv = expansion.envAtStop
        }
    }

    /** [defmodule]'s module was never compiled, so nothing in its [body] was reached. */
    fun uncompiled(defmodule: ElixirAst, body: ElixirAst) {
        val origin = defmodule.meta.origin
        byRange[key(origin.startOffset, origin.endOffset)]?.uncompiled = body.meta.origin.startOffset
    }

    /** Whether a node whose origin is exactly [range] was entered, so [at] gives its own env, not an enclosing node's. */
    fun entered(range: TextRange): Boolean = byRange.containsKey(key(range.startOffset, range.endOffset))

    /** Whether the run came to what is at [range]: it [entered] it, or the capture around it, which doesn't enter the call it captures. */
    fun ran(range: TextRange): Boolean = entered(range) || enclosing(range)?.entry?.captures == true

    /** Whether the node entered first with the origin [range] was expanded as a macro's call. */
    fun expandedAsMacro(range: TextRange): Boolean =
        when (byRange[key(range.startOffset, range.endOffset)]?.dispatch?.kind) {
            Dispatch.Kind.IMPORTED_MACRO, Dispatch.Kind.REMOTE_MACRO, Dispatch.Kind.LOCAL_MACRO -> true
            Dispatch.Kind.IMPORTED_FUNCTION, Dispatch.Kind.REMOTE_FUNCTION, Dispatch.Kind.LOCAL_FUNCTION, null -> false
        }

    /**
     * Whether the expansion of the node whose origin is [range], a macro's output included, entered a node there in an env
     * of other aliases or imports than the first's.
     */
    fun renames(range: TextRange): Boolean = byRange[key(range.startOffset, range.endOffset)]?.renames == true

    /**
     * Whether [module] may be required somewhere in the expansion of the node whose origin is [range], a macro's output
     * included: an env a node there was entered in requires it, or the expansion didn't finish.
     */
    fun mayRequire(range: TextRange, module: String): Boolean {
        val entry = byRange[key(range.startOffset, range.endOffset)] ?: return true

        return !finished(range) || module in entry.env.requires || entry.alsoRequired?.contains(module) == true
    }

    /** [range]'s env as [placed] reads it. */
    fun at(range: TextRange): Env = placed(range).env

    /** An env [placed] reads for a range, and why it may not be the env Elixir expands the range in, `null` where it is. */
    class Placed(val env: Env, val uncertain: Uncertain?)

    /**
     * The env of the innermost node entered whose origin contains [range]. Where none was, as for a `defmodule` Elixir
     * compiles directly, the [top] env, [Uncertain.UNREACHED]. A node after a stop in that node takes the env as it stood
     * at the stop, or, where the stop held none when the stopped node was left, the env that node was entered in, and is
     * [Uncertain.STOP]; past a stop at a node starting before it, or an opaque call, in a node containing it, it is
     * [Uncertain.STOP] or [Uncertain.OPAQUE], except past an error the innermost node holding it raised before expanding
     * any of its operands ([Expansion.Error.beforeOperands]). Otherwise, in the body of a call that defines a module ([definesModule]),
     * where the run never entered that body, as at a `defimpl` of a protocol that isn't available, no module's: the [top]
     * env, [Uncertain.UNREACHED].
     */
    fun placed(range: TextRange): Placed {
        byRange[key(range.startOffset, range.endOffset)]?.let { return Placed(it.env, null) }
        val enclosing = enclosing(range) ?: return Placed(top, Uncertain.UNREACHED)
        enclosing.stoppedBefore()?.let { return Placed(it.stopEnv ?: it.env, Uncertain.STOP) }
        // Elixir raised at the node holding the range before expanding any of its operands, so the range reads the env
        // that node was entered in, as each node holding it that stopped there does.
        val raisedBeforeOperands = (enclosing.entry.stopped as? Expansion.Error)
            ?.takeIf { it.beforeOperands }
            ?.at?.meta?.origin?.startOffset
        val uncertain = enclosing.chain().firstNotNullOfOrNull { entry ->
            when {
                entry.stopsBeforeReaching(range, raisedBeforeOperands) -> Uncertain.STOP
                (entry.opaque ?: Int.MAX_VALUE) < range.endOffset -> Uncertain.OPAQUE
                else -> null
            }
        }

        if (uncertain == null && neverEntered(enclosing.entry, range)) return Placed(top, Uncertain.UNREACHED)

        return Placed(enclosing.entry.env, uncertain)
    }

    /**
     * Whether [range] is in the body of [entry], a call that defines a module ([definesModule]), and the run never entered
     * it: [entry] is the innermost node entered holding [range], so a body entered would be found in its place.
     */
    private fun neverEntered(entry: Entry, range: TextRange): Boolean =
        entry.body?.contains(range) == true && definesModule(entry.dispatch)

    /**
     * Whether the expansion finished [range]: [placed] it with nothing uncertain and [atReached] it, and where it entered
     * [range]'s own node, neither stopped nor ended opaque in it.
     */
    fun finished(range: TextRange): Boolean =
        byRange[key(range.startOffset, range.endOffset)]?.let { it.stop == null && it.opaque == null }
            ?: (placed(range).uncertain == null && atReached(range) != null)

    /**
     * [at]'s env, except `null` where the expansion did not reach [range]: [range] was never entered, and no node
     * containing it was, or one that was stopped, or whose module was left uncompiled, before [range] ends, or whose body
     * holding [range] was never entered.
     */
    fun atReached(range: TextRange): Env? {
        byRange[key(range.startOffset, range.endOffset)]?.let { return it.env }
        val enclosing = enclosing(range) ?: return null

        if (enclosing.chain().any { it.stopsBefore(range) } || neverEntered(enclosing.entry, range)) return null

        return enclosing.entry.env
    }

    /** The innermost entry containing a range, at [index] in [sorted], and the last entry before the range in it. */
    private class Enclosing(val sorted: Sorted, val index: Int, val before: Entry?) {
        val entry: Entry get() = sorted.entries[index]

        /** The node before the range in [entry] where that node stopped, or `null`. */
        fun stoppedBefore(): Entry? = before?.takeIf { it.stop != null }

        /** [entry], then each entry containing it, outward. */
        fun chain(): Sequence<Entry> =
            generateSequence(index) { sorted.enclosing[it].takeIf { enclosing -> enclosing >= 0 } }.map { sorted.entries[it] }
    }

    private fun enclosing(range: TextRange): Enclosing? {
        val sorted = sorted ?: sort().also { sorted = it }
        var index = upperBound(sorted.entries, range.startOffset) - 1
        var examined = 0
        var before: Entry? = null
        while (index >= 0) {
            examined++
            if (sorted.entries[index].end >= range.endOffset) break
            before = sorted.entries[index]
            // The entries between this one and the one enclosing it end before this one does, so they miss too.
            index = sorted.enclosing[index]
        }
        ExpanderSource.Probe.count(ExpanderSource.Probe.Counter.EXAMINED, examined)

        return if (index >= 0) Enclosing(sorted, index, before) else null
    }

    private fun sort(): Sorted {
        val entries = byRange.values.sortedWith(compareBy<Entry> { it.start }.thenByDescending { it.end })
        val enclosing = IntArray(entries.size)
        val open = ArrayDeque<Int>()
        entries.forEachIndexed { index, entry ->
            while (open.isNotEmpty() && entries[open.last()].end < entry.end) open.removeLast()
            enclosing[index] = open.lastOrNull() ?: -1
            open.addLast(index)
        }

        return Sorted(entries, enclosing)
    }

    /** The index of the first entry starting after [offset]. */
    private fun upperBound(entries: List<Entry>, offset: Int): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].start <= offset) low = mid + 1 else high = mid
        }
        return low
    }

    private fun key(start: Int, end: Int): Long = (start.toLong() shl 32) or end.toLong()
}

/** Whether this env and [other] hold the same aliases and import the same names, wherever each `import` is. */
internal fun Env.namesAs(other: Env): Boolean =
    this === other || aliases == other.aliases && functions.nameAs(other.functions) && macros.nameAs(other.macros)

/** An env holds one entry for each module, and which comes first changes no name. */
private fun List<Env.Imports>.nameAs(other: List<Env.Imports>): Boolean =
    this === other || size == other.size &&
        all { entry -> other.any { it.module == entry.module && it.nameArities == entry.nameArities } }
