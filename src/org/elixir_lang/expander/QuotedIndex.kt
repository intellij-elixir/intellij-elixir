package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.SmartList
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import java.util.IdentityHashMap

/**
 * Each call and alias of a macro's output that a file's expansion entered, by the place its clauses wrote it at
 * ([Run.placedAt]): the module, imports and aliases of the env it was entered in, where in this file it was injected (its
 * origin, the outermost injecting call's), and how it dispatched.
 */
internal class QuotedIndex {
    data class Entry(
        val module: String?,
        val injectedAt: TextRange,
        /** The imports of the env the node was entered in: what a call there, or one dispatched to an import, may call. */
        val imports: List<Env.Imports>,
        /** The aliases of that env, through which the `quote`'s aliases expand. */
        val aliases: AliasTable,
        /** Whether that env is in a function, not the module's body. */
        val inFunction: Boolean,
        /**
         * The counter `quote` marked the alias with, or the qualifier of the call, of the one a capture dispatches, or
         * of a struct, or the module an `import` names, which picks the aliases it stored from [aliases]'s macro aliases.
         */
        var counter: Env.Counter?,
        var dispatch: Dispatch? = null,
        /** The function [dispatch] is a call of, before `inline/3`. */
        var called: NamedFunction? = null,
        /**
         * Whether it is the entry of the node asked for, or would be but for a raise ([RaisedNode.Reading.RUN]), not of one
         * around it, whose env may not be that node's.
         */
        val entered: Boolean,
    )

    /** Each file's entries, by where in it their nodes are written. */
    private val byPlace = HashMap<VirtualFile?, HashMap<TextRange, MutableList<Entry>>>()

    /**
     * Where each part of what a node raised before expanding ([RaisedNode]) is written, with an entry in the env that
     * node was entered in for each run that reads it there.
     */
    private val held = HashMap<VirtualFile?, HashMap<TextRange, MutableList<Entry>>>()

    /** The [entries] of the nodes written at [origin]. */
    private class Written(val origin: TextRange, val entries: List<Entry>) : EnvIndex.Span {
        override val start get() = origin.startOffset
        override val end get() = origin.endOffset
    }

    /** Each file's [held] and [byPlace], by what holds what. At one place, [byPlace]'s entries are the inner ones. */
    private val sorted: Map<VirtualFile?, EnvIndex.Sorted<Written>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        (held.keys + byPlace.keys).associateWith { file ->
            EnvIndex.Sorted(listOf(held, byPlace).flatMap { it[file].orEmpty().map { (origin, entries) -> Written(origin, entries) } })
        }
    }

    /** Where each `quote` entered is written: what it holds runs where the quote's value is injected, not here. */
    private val quotes = HashSet<Place.Written>()

    /** Where each capture `&` entered is written: the call it captures, which it builds unentered, dispatches as it. */
    private val captures = HashSet<Place.Written>()

    /**
     * Where the `do` body of each call entered is written, by where the call is: where the call dispatched to a macro
     * that defines a module ([definesModule]), what the body holds runs in that module, not in the call's env.
     */
    private val bodies = HashMap<Place.Written, Place.Written>()

    /** The entry of each node entered, until [seal], so a dispatch reported after entering finds it. */
    private var byNode: IdentityHashMap<ElixirAst, Entry>? = IdentityHashMap()

    /** The entry of the capture [capturing] says dispatches next. */
    private var capture: Entry? = null

    /** The metadata and entry of the node entered last, where that node is a variable. */
    private var variable: Pair<Meta, Entry>? = null

    /**
     * [node], written at [place], entered in [env]. A call with no arguments on the very metadata of the variable entered
     * just before it is that variable expanded as a call, where an undefined variable is one, and takes its entry. Any
     * other entering is a run of its own, as of a quote or a macro argument expanded twice. [body] is where the call's
     * `do` body is written.
     */
    fun placed(node: ElixirAst, place: Place.Written, body: Place.Written?, env: Env) {
        val entry = variable?.takeIf { (meta, _) -> node is ElixirAst.Call && node.arguments?.isEmpty() == true && node.meta === meta }?.second
            ?: entry(node, env, entered = true).also { byPlace.at(place) += it }
        variable = if (isVariable(node)) node.meta to entry else null
        if (isNamedCall(node, "quote")) quotes += place
        if (isNamedCall(node, "&")) captures += place
        body?.let { bodies[place] = it }
        byNode?.put(node, entry)
    }

    private fun entry(node: ElixirAst, env: Env, entered: Boolean) =
        Entry(env.module, node.meta.origin, env.imports, env.aliasTable, env.function != null, aliasCounter(node), entered = entered)

    private fun HashMap<VirtualFile?, HashMap<TextRange, MutableList<Entry>>>.at(place: Place.Written): MutableList<Entry> =
        getOrPut(place.file) { HashMap() }.getOrPut(place.origin) { SmartList() }

    /** What a node raised before expanding, each part where [writtenAt] places it. */
    fun held(held: RaisedNode, writtenAt: (ElixirAst) -> Place.Written?) {
        held.eachPart { part, reading ->
            val place = writtenAt(part) ?: return@eachPart

            if (reading != RaisedNode.Reading.LEFT_OUT && (part is ElixirAst.Call || part is ElixirAst.Alias)) {
                this.held.at(place) += entry(part, held.env, entered = reading == RaisedNode.Reading.RUN)
            }
        }
    }

    /** [amp], an entered capture, dispatches next, on a node it builds or its argument call, neither entered. */
    fun capturing(amp: ElixirAst) {
        capture = byNode?.get(amp)
    }

    fun dispatched(node: ElixirAst, dispatch: Dispatch, called: NamedFunction) {
        (byNode?.get(node) ?: capture)?.takeIf { it.dispatch == null }?.let { entry ->
            entry.dispatch = dispatch
            entry.called = called
            // A capture's call, built from its argument, holds the qualifier the capture doesn't.
            if (entry.counter == null) entry.counter = aliasCounter(node)
        }
        capture = null
    }

    /**
     * Drops what only the run needs, and keeps one of the entries at a place that runs left alike, as a quote evaluated
     * once for each element of a list leaves them.
     */
    fun seal() {
        byNode = null
        capture = null
        variable = null
        for (entries in (byPlace.values + held.values).flatMap { it.values }) if (entries.size > 1) {
            val alike = HashSet<Entry>()
            entries.retainAll { alike.add(it) }
        }
    }

    /**
     * For each injection, the entries of the node written at [range] in [file], else of the innermost recorded or held
     * node holding it: a capture's, with their dispatches, as the call it captures; without them, as a node the expander
     * doesn't enter, a `@spec`'s head, is read in the module, imports and aliases of the one it is in, and is
     * [Entry.entered] only where [range] is the caret's offset and that node, itself entered, starts there; none where
     * that node is a `quote`, or a call that defines a module ([definesModule]) whose body holds [range], which the
     * call's env doesn't run.
     */
    fun placing(file: VirtualFile?, range: TextRange): List<Entry> {
        val sorted = sorted[file] ?: return emptyList()
        val answered = HashSet<TextRange>()

        return sorted.chain(sorted.innermost(range)).flatMap { written ->
            val entries = written.entries.filter { it.injectedAt !in answered }
            entries.mapTo(answered, Entry::injectedAt)

            if (written.origin == range) entries else around(file, written.origin, entries, range)
        }.toList()
    }

    /** Whether a node written at exactly [range] in [file] was entered; [placing] falls back to the node around it. */
    fun entered(file: VirtualFile?, range: TextRange): Boolean = byPlace[file]?.containsKey(range) == true

    /** What the [entries] of the node written at [origin] in [file] say of [range], in it. */
    private fun around(file: VirtualFile?, origin: TextRange, entries: List<Entry>, range: TextRange): List<Entry> {
        val place = Place.Written(file, origin)

        return when {
            place in quotes -> emptyList()
            bodies[place]?.let { it.file == file && it.origin.contains(range) } == true &&
                entries.any { definesModule(it.dispatch) } -> emptyList()
            place in captures -> entries
            else -> entries.map { it.around(range, origin) }
        }
    }

    /** This entry, of the node at [origin], as it stands for [range], in that node. */
    private fun Entry.around(range: TextRange, origin: TextRange): Entry =
        copy(dispatch = null, called = null, entered = entered && range.isEmpty && origin.startOffset == range.startOffset)
}

/**
 * The counter `quote` marked [node], an alias, a call's qualifier, a struct's alias or the module an `import` names,
 * with, where that is an alias; `null` for any other node.
 */
private fun aliasCounter(node: ElixirAst): Env.Counter? {
    // An `import` expands its module without entering it.
    if (isNamedCall(node, "import")) return (node as ElixirAst.Call).arguments?.firstOrNull()?.let(::aliasCounter)

    val alias = when {
        node !is ElixirAst.Call -> node
        isCall(node, "%", 2) -> node.arguments?.first()
        else -> dotArguments(node.callee)?.first()
    }

    return (alias as? ElixirAst.Alias)?.meta?.let(::counterOf)
}
