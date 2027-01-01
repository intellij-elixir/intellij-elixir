package org.elixir_lang.expander

import org.elixir_lang.NameArity
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFAULT_ARITY_STORED_WITH_CONTEXT
import org.elixir_lang.language_level.ElixirLanguageFeature.STORED_HEAD_SKIPS_GUARD
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta

/**
 * What a module defines, as `Module.definitions_in/2` lists it, on Elixir at [level].
 *
 * @property given what `super` reaches, for a table made of two others' entries; `null` where its own entries say it
 */
internal class DefinitionTable private constructor(private val level: ElixirLanguageLevel, private val given: Reached?) {
    constructor(level: ElixirLanguageLevel) : this(level, given = null)

    /** The four kinds Elixir's definition table holds. */
    enum class Kind {
        DEF,
        DEFP,
        DEFMACRO,
        DEFMACROP;

        val macro: Boolean get() = this == DEFMACRO || this == DEFMACROP
        val public: Boolean get() = this == DEF || this == DEFMACRO

        companion object {
            /** The kind `def`, `defp`, `defmacro` or `defmacrop`, as [keyword], defines. */
            fun of(keyword: String): Kind = valueOf(keyword.uppercase())
        }
    }

    /** Where a definition's clauses are in the module body, as far as the expander can say which of them run. */
    enum class Position {
        /** Each clause is at a statement of the module body. */
        STATEMENT,

        /** Some clause is at a statement, and some in code the expander didn't run. */
        CERTAIN,

        /** Each clause is in module-body code the expander didn't run, so none is known to be defined. */
        UNCHOSEN;

        /** The position of a definition whose clauses are at this and at [other]. */
        fun with(other: Position): Position = if (this == other) this else CERTAIN
    }

    /**
     * One definition.
     *
     * @property heads each head stored, in order; a compiled module's entry holds its first only
     * @property clauses the clauses stored, none for a bodiless head
     * @property defaults the most defaults any of its heads gave
     * @property default whether only a default arity of another definition stored it: a written head stored at that
     * arity makes it a definition of its own
     * @property position where its clauses are in the module body
     * @property checksClauses whether its last head is checked for clauses: one with no `unquote` and no `context`
     */
    data class Entry(
        val kind: Kind,
        val heads: List<Head>,
        val clauses: Int,
        val defaults: Int,
        val default: Boolean,
        val position: Position,
        val checksClauses: Boolean,
    ) {
        /** Whether each of its clauses was defined at a statement of the module body. */
        val ordered: Boolean get() = position == Position.STATEMENT

        /**
         * This and what a [later] store of the same definition adds: every head, the most defaults, and the last head's
         * [checksClauses]. The position is its clauses': a bodiless head, which stores none, leaves it to them.
         */
        fun with(later: Entry): Entry =
            copy(
                heads = heads + later.heads,
                clauses = clauses + later.clauses,
                defaults = maxOf(defaults, later.defaults),
                default = default && later.default,
                position = when {
                    later.clauses == 0 -> position
                    clauses == 0 -> later.position
                    else -> position.with(later.position)
                },
                checksClauses = later.checksClauses,
            )

        /** Its first head. */
        val at: ElixirAst get() = heads.first().at

        /** The line of its first head. */
        val line: Int get() = lineOf(at.meta)
    }

    /**
     * One head of a definition.
     *
     * @property at the `def*` call
     * @property stored the head as `store_definition/5` keeps it ([DefinitionTable.stored]), a default arity's with its `context`
     * @property delegation what the head calls, when a `defdelegate` defined it
     * @property injected how a macro's output injected it, when one did
     * @property call the name and parameters of [stored], as [named] gives them, when a macro's output injected it
     * @property file the file its `@file` names, absolute, where that isn't the one it is defined in
     */
    data class Head(
        val at: ElixirAst,
        val stored: ElixirAst,
        val delegation: Delegation?,
        val injected: Injected?,
        val call: ElixirAst.Call? = null,
        val file: String? = null,
    )

    /**
     * A head a macro's output injected.
     *
     * @property place where its `def*` call is written in the macro's file, `null` where no escaped quote placed it
     */
    class Injected(val call: ElixirAst.Call, val place: Place?)

    /** A `defdelegate`'s `to:` module and the function it calls there, as its `delegate_to` doc has them. */
    data class Delegation(val module: String, val function: String)

    /** Each named definition, in the order it was first stored. */
    val entries: Map<NameArity, Entry>
        field = LinkedHashMap()

    /**
     * A definition whose name isn't known.
     *
     * @property statement whether it was defined at a statement of the module body, so that only its name is unknown
     */
    data class Unnamed(val kind: Kind, val line: Int, val statement: Boolean)

    /** The definitions whose name isn't known, in the order they were defined. */
    val unnamed: List<Unnamed>
        field = mutableListOf()

    /** Whether every definition's name is known, so that a lookup by name finds each definition it may. */
    val everyNameKnown: Boolean get() = unnamed.isEmpty()

    /** Each named definition's kind. */
    val kinds: Map<NameArity, Kind> get() = entries.mapValues { it.value.kind }

    operator fun get(nameArity: NameArity): Entry? = entries[nameArity]

    /** The `{default, Name}` rows of the bag: each arity stored with defaults, and how many. */
    private val defaultRows = mutableMapOf<String, MutableList<Pair<Int, Int>>>()

    /** A head [define] stored at its own arity, as the [kind] with the [defaults] it was stored with. */
    data class Written(val kind: Kind, val defaults: Int, val head: Head)

    /** Each head [define] stored at its own arity, in order, kept when [remove] takes it. */
    private val written = mutableMapOf<NameArity, MutableList<Written>>()

    /**
     * What `super` reaches from the definitions whose every head a macro's output injected, by name and arity: from
     * each, down to the first with a head the caller wrote.
     *
     * @property declaring that first one
     * @property heads the heads of every one on the way to it, its own included
     */
    private class Reached(val declaring: Map<NameArity, Entry>, val heads: Map<NameArity, List<Head>>)

    /** Read only once the module's run has ended, as its entries change until then. */
    private val reached: Reached by lazy(LazyThreadSafetyMode.PUBLICATION) {
        given ?: entries.keys
            .associateWith(::reachedFrom)
            .filterValues(List<*>::isNotEmpty)
            .let { reached -> Reached(reached.mapValues { it.value.last() }, reached.mapValues { it.value.flatMap(Entry::heads) }) }
    }

    /**
     * The definitions `super` runs from [nameArity]'s, in order, down to the first with a head the caller wrote: none
     * where [nameArity]'s has one itself, or none of them has.
     */
    private fun reachedFrom(nameArity: NameArity): List<Entry> {
        val reached = mutableListOf<Entry>()
        var entry = entries.getValue(nameArity)

        while (entry.heads.all { it.injected != null }) {
            entry = overridden(nameArity, entry) ?: return emptyList()
            reached += entry
        }

        return reached
    }

    /**
     * The definition of [nameArity] that [entry] overrode and calls with `super`, which Elixir stores under a hidden
     * name: the entry that holds the head stored before [entry]'s. One nothing calls with `super` is in no entry.
     */
    private fun overridden(nameArity: NameArity, entry: Entry): Entry? {
        val heads = written[nameArity].orEmpty()
        val before = heads.getOrNull(heads.indexOfFirst { it.head === entry.heads.first() } - 1)?.head ?: return null

        return entries.values.firstOrNull { hidden -> hidden.heads.any { it === before } }
    }

    /**
     * The entry whose heads and defaults declare [nameArity]: its own, or, where macros' output redefined with `super`
     * a definition the caller wrote, the caller's.
     */
    fun declaring(nameArity: NameArity): Entry? = reached.declaring[nameArity] ?: entries[nameArity]

    /**
     * The heads [define] stored for [name] that are no part of its definition any more, by name and arity, in the order
     * it stored them: [taken], and not reached by `super` on the way to the one that [declares][declaring] it. Elixir
     * keeps the docs row they wrote (`Module.compile_doc`).
     */
    fun replaced(name: String): Map<NameArity, List<Written>> =
        written.keys.filter { it.name == name }.associateWith(::replaced).filterValues(List<*>::isNotEmpty)

    fun replaced(nameArity: NameArity): List<Written> =
        taken(nameArity).filter { one -> reached.heads[nameArity].orEmpty().none { it === one.head } }

    /**
     * The heads [define] stored for [nameArity] that its entry no longer holds, in the order it stored them:
     * `defoverridable` or `Module.delete_definition/2` took them and a later definition replaced them.
     */
    fun taken(nameArity: NameArity): List<Written> =
        entries[nameArity]?.heads?.let { held ->
            written[nameArity].orEmpty().filter { one -> held.none { it === one.head } }
        }.orEmpty()

    /**
     * [found], each declared by its entry in [declaring] where that has one, and past those this table's entries under
     * each other name and arity, as a table that says of the heads [taken] and [replaced] what this one does.
     */
    fun under(found: Map<NameArity, Entry>, declaring: Map<NameArity, Entry>): DefinitionTable {
        val merged = DefinitionTable(level, Reached(reached.declaring + declaring, reached.heads))
        merged.entries += found
        entries.forEach(merged.entries::putIfAbsent)
        merged.unnamed += unnamed
        for (nameArity in written.keys) merged.written[nameArity] = taken(nameArity).toMutableList()

        return merged
    }

    /**
     * The node of [head] whose metadata `elixir_def:store_definition/5` keeps: the head under a guard's `when`, as
     * `extract_guards` takes it, from [STORED_HEAD_SKIPS_GUARD]; the whole head before.
     */
    fun stored(head: ElixirAst): ElixirAst = if (STORED_HEAD_SKIPS_GUARD.isSufficient(level)) extractGuards(head).first else head

    /**
     * The node a default arity of the definition with [stored] keeps: from [DEFAULT_ARITY_STORED_WITH_CONTEXT], the
     * head with `context: :elixir_def` first in its metadata; before it, the head itself.
     */
    private fun storedDefault(stored: ElixirAst): ElixirAst {
        if (!DEFAULT_ARITY_STORED_WITH_CONTEXT.isSufficient(level) || stored !is ElixirAst.Call) return stored

        val context = Meta.Key.Entry("context", Meta.Value.Atom("elixir_def"))

        return ElixirAst.Call(stored.meta.ahead(context), stored.callee, stored.arguments, stored.context)
    }

    /**
     * The name and parameters of [stored], with an alias that says which struct a parameter is as the module it names
     * through [aliases]: `Module.simplify_arg/3` expands it, to name the parameter by.
     */
    private fun named(stored: ElixirAst, aliases: AliasTable): ElixirAst.Call? {
        fun named(parameter: ElixirAst): ElixirAst {
            val struct = isCall(parameter, "%", 2)
            if (!struct && !isCall(parameter, "\\\\", 2)) return parameter
            val call = parameter as ElixirAst.Call
            val (first, last) = call.arguments!!
            val named = if (struct) moduleOf(first, aliases, level)?.let { ElixirAst.Literal.Atom(first.meta, it) } ?: first else named(first)

            return ElixirAst.Call(call.meta, call.callee, listOf(named, last), call.context)
        }
        val call = extractGuards(stored).first as? ElixirAst.Call ?: return null

        return ElixirAst.Call(call.meta, call.callee, call.arguments?.map(::named), call.context)
    }

    /**
     * `elixir_def:store_definition/10`: a head of [name] and [arity], or of no known name when [name] is `null`, with
     * [clauses] clauses and [defaults] defaults, then a clause for each default arity: the kind of the error the store
     * raises, if it raises, in which case nothing more is stored. [at] is the `def*` call and [head] the head it stores.
     * [delegation] is the head's, not its default arities'. [injected] is how a macro's output injected the head and its
     * default arities, and [aliases] those they are defined under. [file] is theirs too, as [Head.file] is.
     */
    fun define(
        name: String?,
        arity: Int,
        kind: Kind,
        at: ElixirAst,
        head: ElixirAst,
        clauses: Int,
        defaults: Int,
        position: Position,
        checksClauses: Boolean,
        delegation: Delegation? = null,
        injected: Injected? = null,
        aliases: AliasTable = AliasTable.EMPTY,
        file: String? = null,
    ): String? {
        if (name == null) {
            unnamed += Unnamed(kind, lineOf(at.meta), position == Position.STATEMENT)

            return null
        }

        if (conflictsWithPreviousDefaults(name, arity, defaults)) return "defs_with_defaults"

        val stored = stored(head)

        val nameArity = NameArity(name, arity)
        val defined = Head(at, stored, delegation, injected, injected?.let { named(stored, aliases) }, file)

        store(nameArity, kind, listOf(defined), clauses, defaults, default = false, position, checksClauses)?.let { return it }
        written.getOrPut(nameArity) { mutableListOf() } += Written(kind, defaults, defined)

        val storedDefault = storedDefault(stored)

        for (defaultArity in defaultArities(arity, defaults)) {
            store(NameArity(name, defaultArity), kind, listOf(Head(at, storedDefault, null, injected, defined.call, file)), 1, 0, default = true, position, checksClauses = false)
                ?.let { return it }
        }

        return null
    }

    /**
     * `check_previous_defaults/7`: whether another arity of [name] stored with defaults has [arity] among its default
     * arities, or has an arity among this definition's.
     */
    private fun conflictsWithPreviousDefaults(name: String, arity: Int, defaults: Int): Boolean =
        defaultRows[name].orEmpty().any { (storedArity, storedDefaults) ->
            storedArity != arity &&
                storedDefaults != 0 &&
                (arity in defaultArities(storedArity, storedDefaults) || storedArity in defaultArities(arity, defaults))
        }

    /**
     * `elixir_def:store_definition/9`, as `elixir_overridable` stores a definition `Module.make_overridable/2` took: the
     * definition as it was, with no check against the defaults of another arity and no clause for its default arities,
     * which were never taken. The kind of the error the store raises, if it raises.
     */
    fun restore(name: String, arity: Int, kind: Kind, heads: List<Head>, clauses: Int, defaults: Int, position: Position): String? =
        store(NameArity(name, arity), kind, heads, clauses, defaults, default = false, position, checksClauses = false)

    /** [entry] as a compiled module holds [nameArity], with none of a definition's checks, which its compile passed. */
    fun put(nameArity: NameArity, entry: Entry) {
        entries[nameArity] = entry
    }

    /** `elixir_def:take_definition/2`: [nameArity]'s entry, taken out of the table with its `{default, Name}` row. */
    fun remove(nameArity: NameArity): Entry? =
        entries.remove(nameArity)?.also { removed ->
            defaultRows[nameArity.name]?.removeAll { it == nameArity.arity to removed.defaults }
        }

    /**
     * `elixir_def:store_definition/11`: a store of another kind raises `changed_kind`, and a second with defaults
     * `duplicate_defaults`; any other goes [with][Entry.with] what is stored.
     */
    private fun store(
        nameArity: NameArity,
        kind: Kind,
        heads: List<Head>,
        clauses: Int,
        defaults: Int,
        default: Boolean,
        position: Position,
        checksClauses: Boolean,
    ): String? {
        if (defaults > 0) defaultRows.getOrPut(nameArity.name) { mutableListOf() } += nameArity.arity to defaults

        val stored = entries[nameArity]

        entries[nameArity] =
            if (stored == null) {
                Entry(kind, heads, clauses, defaults, default, position, checksClauses)
            } else {
                if (stored.kind != kind) return "changed_kind"
                if (defaults > 0 && stored.defaults > 0) return "duplicate_defaults"

                stored.with(Entry(kind, heads, clauses, defaults, default, position, checksClauses))
            }

        return null
    }

    companion object {
        /** The arities below [arity] a definition with [defaults] default arguments answers to. */
        fun defaultArities(arity: Int, defaults: Int): IntRange = arity - defaults until arity
    }
}
