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
    private class Entry(override val start: Int, override val end: Int, val env: Env, val body: TextRange?, val captures: Boolean) : Span {
        /** Whether a node entered at this origin after the first was in an env with other aliases or imports. */
        var renames = false

        /** Whether a node entered at this origin after the first. */
        var again = false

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

        /** The first [Expansion.Opaque] that ended this node, or `null`. */
        var opaqued: Expansion.Opaque? = null

        /** [opaqued]'s env when this node was left, as [stopEnv] is [stopped]'s. */
        var opaqueEnv: Env? = null

        /** Where [opaqued]'s call starts, or `null`. */
        val opaque: Int? get() = opaqued?.at?.meta?.origin?.startOffset
    }

    /** A `->` clause or an option the run entered of the construct written at [construct]. */
    private class Clause(override val start: Int, override val end: Int, val construct: TextRange) : Span

    /** A part of what a node raised before expanding, or the [raised] node itself, with the [env] it was entered in. */
    private class HeldPart(
        override val start: Int,
        override val end: Int,
        val env: Env,
        val reading: RaisedNode.Reading,
        val raised: Boolean,
    ) : Span

    private interface Span {
        val start: Int
        val end: Int
    }

    private val byRange = LinkedHashMap<Long, Entry>()

    /**
     * The entry of each node entered first at its origin, until [seal]: a macro's evaluation dispatches nodes it rebuilt
     * at the macro call's origin before the call itself.
     */
    private var byNode: IdentityHashMap<ElixirAst, Entry>? = IdentityHashMap()

    private val clauses = LinkedHashMap<Long, Clause>()

    private val heldParts = LinkedHashMap<Long, HeldPart>()

    /** [entries] by start, outermost first, each with the index of the nearest one before it that contains it. */
    private class Sorted<T : Span>(entries: Collection<T>) {
        val entries: List<T> = entries.sortedWith(compareBy<T> { it.start }.thenByDescending { it.end })
        val enclosing = IntArray(entries.size)

        init {
            val open = ArrayDeque<Int>()
            this.entries.forEachIndexed { index, entry ->
                while (open.isNotEmpty() && this.entries[open.last()].end < entry.end) open.removeLast()
                enclosing[index] = open.lastOrNull() ?: -1
                open.addLast(index)
            }
        }

        /** The index of the innermost entry containing [range], or -1; [passing] each entry before [range] it passes. */
        inline fun innermost(range: TextRange, passing: (T) -> Unit = {}): Int {
            var index = upperBound(range.startOffset) - 1
            while (index >= 0 && entries[index].end < range.endOffset) {
                passing(entries[index])
                // The entries between this one and the one enclosing it end before this one does, so they miss too.
                index = enclosing[index]
            }

            return index
        }

        /** The entry at [index], if it is one, then each entry containing it, outward. */
        fun chain(index: Int): Sequence<T> =
            generateSequence(index.takeIf { it >= 0 }) { enclosing[it].takeIf { outer -> outer >= 0 } }.map { entries[it] }

        /** The index of the first entry starting after [offset]. */
        fun upperBound(offset: Int): Int {
            var low = 0
            var high = entries.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (entries[mid].start <= offset) low = mid + 1 else high = mid
            }
            return low
        }
    }

    @Volatile
    private var sorted: Sorted<Entry>? = null

    @Volatile
    private var sortedClauses: Sorted<Clause>? = null

    @Volatile
    private var sortedHeld: Sorted<HeldPart>? = null

    fun entering(node: ElixirAst, env: Env) {
        val origin = node.meta.origin
        val key = key(origin.startOffset, origin.endOffset)
        val entry = byRange[key]?.also { it.again = true }
            ?: Entry(origin.startOffset, origin.endOffset, env, (node as? ElixirAst.Call)?.let(::doBody)?.meta?.origin, isNamedCall(node, "&"))
                .also {
                    byRange[key] = it
                    byNode?.put(node, it)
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

    fun enteringClause(construct: ElixirAst, clause: ElixirAst) {
        val origin = clause.meta.origin
        clauses.computeIfAbsent(key(origin.startOffset, origin.endOffset)) {
            Clause(origin.startOffset, origin.endOffset, construct.meta.origin)
        }
        sortedClauses = null
    }

    fun held(held: RaisedNode) {
        held.eachPart { part, reading ->
            val origin = part.meta.origin
            heldParts.computeIfAbsent(key(origin.startOffset, origin.endOffset)) {
                HeldPart(origin.startOffset, origin.endOffset, held.env, reading, part === held.at)
            }
        }
        sortedHeld = null
    }

    /** Drops what only the run needs, and each held part at an origin another node was entered at. */
    fun seal() {
        byNode = null
        heldParts.entries.removeIf { (key, part) -> byRange[key]?.let { it.again || !part.raised } == true }
        sortedHeld = null
    }

    fun left(node: ElixirAst, expansion: Expansion) {
        if (expansion !is Expansion.Unfinished) return
        val origin = node.meta.origin
        val entry = byRange[key(origin.startOffset, origin.endOffset)] ?: return
        when (expansion) {
            is Expansion.Opaque ->
                if (entry.opaqued == null || entry.opaqued === expansion) {
                    entry.opaqued = expansion
                    entry.opaqueEnv = expansion.envAtStop
                }
            is Expansion.Stop -> {
                entry.stop = expansion.at.meta.origin.startOffset
                if (entry.stopped == null || entry.stopped === expansion) {
                    entry.stopped = expansion
                    entry.stopEnv = expansion.envAtStop
                }
            }
        }
    }

    /** [defmodule]'s module was never compiled, so nothing in its [body] was reached. */
    fun uncompiled(defmodule: ElixirAst, body: ElixirAst) {
        val origin = defmodule.meta.origin
        byRange[key(origin.startOffset, origin.endOffset)]?.uncompiled = body.meta.origin.startOffset
    }

    /** Whether a node whose origin is exactly [range] was entered, so [at] gives its own env, not an enclosing node's. */
    fun entered(range: TextRange): Boolean = byRange.containsKey(key(range.startOffset, range.endOffset))

    /**
     * Whether the run came to what is at [range]: it [entered] it, or the capture around it, which doesn't enter the call
     * it captures, or it would have run it but for the raise of what holds it ([RaisedNode]).
     */
    fun ran(range: TextRange): Boolean {
        if (entered(range)) return true
        val entry = enclosing(range)?.entry ?: return false

        return entry.captures || heldAround(range, entry)?.reading == RaisedNode.Reading.RUN
    }

    /** Whether the node entered first with the origin [range] was expanded as a macro's call. */
    fun expandedAsMacro(range: TextRange): Boolean =
        expandedAsMacro(byRange[key(range.startOffset, range.endOffset)]?.dispatch)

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

    /**
     * An env [placed] reads for a range, and why it may not be the env Elixir expands the range in, `null` where it is.
     *
     * @property from where a form written from there on isn't in [env], `null` where [env] is the range's or that isn't
     *   known
     * @property at where the stop or the opaque call before the range is, with [from]
     */
    class Placed(val env: Env, val uncertain: Uncertain?, val from: Int? = null, val at: Int? = null)

    /**
     * The env of the innermost node entered whose origin contains [range]. Where none was, as for a `defmodule` Elixir
     * compiles directly, the [top] env, [Uncertain.UNREACHED]; so too in the body, where the run never entered it, of a
     * call that defines a module ([definesModule]), as of a `defimpl` of a protocol that isn't available.
     *
     * What a node raised before expanding ([RaisedNode]) is read in the env that node was entered in. Anything else after a
     * stop or an opaque call in a node containing it is [Uncertain.STOP] or [Uncertain.OPAQUE], and after either in the
     * last node entered before it, its env is the one recorded there ([Expansion.Unfinished.envAtStop]), or, where none
     * was, the one that node was entered in.
     */
    fun placed(range: TextRange): Placed {
        byRange[key(range.startOffset, range.endOffset)]?.let { return Placed(it.env, null) }
        val enclosing = enclosing(range) ?: return Placed(top, Uncertain.UNREACHED)
        heldAround(range, enclosing.entry)?.takeIf { it.reading != RaisedNode.Reading.LEFT_OUT }?.let { return Placed(it.env, null) }
        val before = enclosing.before
        val entry = enclosing.entry
        before?.stop?.takeIf { it.isBefore(range) }?.let { return before.past(Uncertain.STOP, it, before.stopEnv) }
        val uncertain = enclosing.chain().firstNotNullOfOrNull { around ->
            val stop = around.stop?.takeIf { it < range.startOffset && it.isBefore(range) }
                ?: around.uncompiled?.takeIf { it < range.endOffset }

            if (stop != null) Uncertain.STOP to stop else around.opaque?.takeIf { it.isBefore(range) }?.let { Uncertain.OPAQUE to it }
        }

        return when {
            uncertain == null ->
                if (neverEntered(entry, range)) Placed(top, Uncertain.UNREACHED) else Placed(entry.env, null)
            uncertain.first == Uncertain.OPAQUE && before?.opaque?.isBefore(range) == true ->
                before.past(Uncertain.OPAQUE, uncertain.second, before.opaqueEnv)
            else -> entry.past(uncertain.first, uncertain.second, null)
        }
    }

    /** A place after this entry's node stopped at [at], where the env stood as [env], `null` where that isn't recorded. */
    private fun Entry.past(uncertain: Uncertain, at: Int, env: Env?): Placed =
        if (env == null) Placed(this.env, uncertain, from = start, at) else Placed(env, uncertain, from = at, at)

    /**
     * Whether an expansion that ended at this offset, where one did, came to nothing in [range]: it is before [range]'s
     * end, and the run entered no clause that holds [range] and not the offset, of a construct that starts before the
     * offset and holds both. Each clause is expanded whatever another holds, and a stop at the construct itself is before
     * all of them.
     */
    private fun Int.isBefore(range: TextRange): Boolean =
        this < range.endOffset && clausesAround(range).none { clause ->
            this !in clause.start until clause.end && this > clause.construct.startOffset && this <= clause.construct.endOffset
        }

    /** The innermost held part containing [range], where it is in [entry], the innermost node entered that does. */
    private fun heldAround(range: TextRange, entry: Entry): HeldPart? {
        if (heldParts.isEmpty()) return null
        val sorted = sortedHeld ?: Sorted(heldParts.values).also { sortedHeld = it }

        return sorted.chain(sorted.innermost(range)).firstOrNull()?.takeIf { it.start >= entry.start && it.end <= entry.end }
    }

    private fun clausesAround(range: TextRange): Sequence<Clause> {
        val sorted = sortedClauses ?: Sorted(clauses.values).also { sortedClauses = it }

        return sorted.chain(sorted.innermost(range))
    }

    /**
     * Whether [range] is in the body of [entry], a call that defines a module ([definesModule]), and the run never entered
     * it: [entry] is the innermost node entered holding [range], so a body entered would be found in its place.
     */
    private fun neverEntered(entry: Entry, range: TextRange): Boolean =
        entry.body?.contains(range) == true && definesModule(entry.dispatch)

    /**
     * Whether the expansion finished [range]: [placed] it with nothing uncertain and stopped nowhere before [range] ends
     * in a node containing it, and where it entered [range]'s own node, neither stopped nor ended opaque in it.
     */
    fun finished(range: TextRange): Boolean =
        byRange[key(range.startOffset, range.endOffset)]?.let { it.stop == null && it.opaque == null }
            ?: (placed(range).uncertain == null &&
                enclosing(range)?.chain()?.none { it.stop?.isBefore(range) == true } == true)

    /** The env [placed] reads for [range], where it is certain. */
    fun certainAt(range: TextRange): Env? = placed(range).takeIf { it.uncertain == null }?.env

    /** The innermost entry containing a range, at [index] in [sorted], and the last entry before the range in it. */
    private class Enclosing(private val sorted: Sorted<Entry>, private val index: Int, val before: Entry?) {
        val entry: Entry get() = sorted.entries[index]

        /** [entry], then each entry containing it, outward. */
        fun chain(): Sequence<Entry> = sorted.chain(index)
    }

    private fun enclosing(range: TextRange): Enclosing? {
        val sorted = sorted ?: Sorted(byRange.values).also { sorted = it }
        var passed = 0
        var before: Entry? = null
        val index = sorted.innermost(range) {
            passed++
            before = it
        }
        ExpanderSource.Probe.count(ExpanderSource.Probe.Counter.EXAMINED, if (index >= 0) passed + 1 else passed)

        return if (index >= 0) Enclosing(sorted, index, before) else null
    }

    private fun key(start: Int, end: Int): Long = (start.toLong() shl 32) or end.toLong()
}

/** Whether [dispatch], `null` for a call that didn't, is of a macro. */
internal fun expandedAsMacro(dispatch: Dispatch?): Boolean =
    when (dispatch?.kind) {
        Dispatch.Kind.IMPORTED_MACRO, Dispatch.Kind.REMOTE_MACRO, Dispatch.Kind.LOCAL_MACRO -> true
        Dispatch.Kind.IMPORTED_FUNCTION, Dispatch.Kind.REMOTE_FUNCTION, Dispatch.Kind.LOCAL_FUNCTION, null -> false
    }

/** Whether this env and [other] hold the same aliases and import the same names, wherever each `import` is. */
internal fun Env.namesAs(other: Env): Boolean =
    this === other || aliases == other.aliases && functions.nameAs(other.functions) && macros.nameAs(other.macros)

/** An env holds one entry for each module, and which comes first changes no name. */
private fun List<Env.Imports>.nameAs(other: List<Env.Imports>): Boolean =
    this === other || size == other.size &&
        all { entry -> other.any { it.module == entry.module && it.nameArities == entry.nameArities } }
