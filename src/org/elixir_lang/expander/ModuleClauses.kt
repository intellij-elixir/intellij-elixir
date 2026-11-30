package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.NameArity
import org.elixir_lang.lowering.ElixirAst
import java.math.BigInteger
import java.util.Collections
import org.elixir_lang.psi.Import.Term
import java.util.IdentityHashMap

/**
 * A module's definitions' clauses, as the module loads with them.
 *
 * @property definitions each definition the module's table holds, in its order
 * @property quotes the escaped block of each `quote` a source clause holds, built when its definition expanded
 * @property dispatches what each call and bitstring segment of a source clause expanded as, recorded when its
 *   definition expanded
 * @property places where the code of each tuple a source clause, quote or dispatch record holds was written, where a
 *   macro's output or a quote of it built the tuple
 * @property file the file the clauses are read from, as [ProjectModules] holds it: the source file, or the `.beam`
 */
internal class ModuleClauses(
    val module: String,
    val definitions: Map<NameArity, Definition>,
    val source: Source,
    val quotes: Quotes,
    val dispatches: Dispatches,
    val places: Places,
    val file: VirtualFile?,
) {
    /** What the clauses are read from: the source the run compiles, `elixir_erl` debug info, or an Erlang module's abstract code. */
    enum class Source { SOURCE, DBGI, ERL }

    /** The clauses of a module the run doesn't compile; `null` where they can't be read. */
    fun interface Lookup {
        fun of(module: String): ModuleClauses?

        companion object {
            val NONE = Lookup { null }
        }
    }

    /**
     * The bytes these clauses retain: each clause, each definition with none, each node its arguments, guards, body and
     * quotes hold, each node and term its dispatch records hold, each variable's version, each place, and the bytes of
     * each binary those hold, once for each array.
     */
    fun weight(): Long {
        val clauses = definitions.values.flatMap { it.clauses.orEmpty() }
        val roots = buildList {
            for (clause in clauses) {
                addAll(clause.args)
                addAll(clause.guards)
                clause.body?.let(::add)
            }
            addAll(quotes.blocks)
            addAll(dispatches.nodes)
            addAll(places.nodes)
        }

        val arrays = Collections.newSetFromMap(IdentityHashMap<ByteArray, Boolean>())

        val unread = definitions.values.count { it.clauses == null }

        return BYTES_PER_NODE * (clauses.size + unread + dispatches.versions + places.nodes.size) + weigh(roots, arrays) +
            dispatches.terms.sumOf { weigh(it, arrays) }
    }

    /** Each `quote` a module's definitions hold, as the escaped block its expansion built. */
    class Quotes {
        private val byNode = IdentityHashMap<ElixirAst, ElixirAst>()

        fun put(call: ElixirAst, block: ElixirAst) {
            byNode[call] = block
        }

        fun of(call: ElixirAst): ElixirAst? = byNode[call]

        val blocks: Collection<ElixirAst> get() = byNode.values
    }

    /**
     * Where each 3-tuple node of a module's clauses, quotes and dispatch records was written, by identity, as the run
     * that recorded them placed it ([Run.placedAt]), so an evaluation of the node places what it builds there.
     */
    class Places {
        private val byNode = IdentityHashMap<ElixirAst, Place>()

        fun put(node: ElixirAst, place: Place) {
            byNode[node] = place
        }

        fun of(node: ElixirAst): Place? = byNode[node]

        /** Each node placed, which a clause overridden without `super` retains only through this. */
        val nodes: Collection<ElixirAst> get() = byNode.keys
    }

    /**
     * What each call and bitstring segment of a source clause expanded as, and the version of each variable, by its node,
     * as Elixir compiles the clause once, when its module compiles. A call with no record wasn't reached.
     */
    class Dispatches {
        private val byNode = IdentityHashMap<ElixirAst, Dispatched>()

        fun put(node: ElixirAst, dispatched: Dispatched) {
            byNode[node] = dispatched
        }

        fun of(node: ElixirAst): Dispatched? = byNode[node]

        /** Each bitstring segment's spec, kept apart: a bare segment's node can be a call or an attribute. */
        private val segmentByNode = IdentityHashMap<ElixirAst, Segment>()

        fun putSegment(node: ElixirAst, segment: Segment) {
            segmentByNode[node] = segment
        }

        fun segmentOf(node: ElixirAst): Segment? = segmentByNode[node]

        /**
         * Each node the records hold, which the clauses retain beside their own: their keys too, which are a clause's
         * nodes, so a clause overridden without `super` is retained through them.
         */
        val nodes: List<ElixirAst>
            get() = buildList {
                addAll(byNode.keys)
                addAll(segmentByNode.keys)
                addAll(versionByNode.keys)
                byNode.values.mapNotNullTo(this, Dispatched::evaluated)
                segmentByNode.values.mapNotNullTo(this, Segment::size)
            }

        /** Each term the records hold. */
        val terms: List<Term> get() = byNode.values.mapNotNull { (it as? Dispatched.Value)?.value }

        /** The version each variable was bound or read at, kept apart: a bitstring segment's node can be its variable. */
        private val versionByNode = IdentityHashMap<ElixirAst, Int>()

        fun putVersion(node: ElixirAst, version: Int) {
            versionByNode[node] = version
        }

        fun versionOf(node: ElixirAst): Int? = versionByNode[node]

        /** How many variables have a version. */
        val versions: Int get() = versionByNode.size
    }

    /** What a node of a source clause expanded as. */
    sealed interface Dispatched {
        /** The code the node expanded to, which is evaluated in its place; `null` where it expanded to no code. */
        val evaluated: ElixirAst?
            get() = when (this) {
                is Macro -> output
                is Fn -> fn
                is Clauses -> options
                is Remote, Local, is Super, Apply, is Value -> null
            }

        /** A call of [module]'s function [name], after `inline/3`. */
        data class Remote(val module: String, val name: String) : Dispatched

        /** A call of a function of the clause's own module. */
        data object Local : Dispatched

        /** `super`, a call of the definition stored as [name], of [kind], for the one being defined. */
        data class Super(val kind: DefinitionTable.Kind, val name: String) : Dispatched

        /** A remote call whose receiver is known only at run time. */
        data object Apply : Dispatched

        /**
         * A call whose [output] was expanded in its place: a macro's, its output linified, `System.stacktrace()`, a
         * signed float's literal, or `__ENV__.key`'s value where a [Term] can't hold it.
         */
        class Macro(val output: ElixirAst) : Dispatched

        /** A capture `capture_expr/6` rewrote to [fn], which was expanded where the capture is. */
        class Fn(val fn: ElixirAst) : Dispatched

        /** A `case` whose clauses `rewrite_case_clauses/1` rewrote, to [options]. */
        class Clauses(val options: ElixirAst) : Dispatched

        /**
         * A form that expands to [value], which `translate/3` receives in its place: `@name` in a function, `alias`,
         * `import` and `require`, an alias, `__DIR__`, `__ENV__`, `__ENV__.key` and a signed integer.
         */
        class Value(val value: Term) : Dispatched
    }

    /**
     * A bitstring segment, with its spec built out as `expand_specs/7` builds it.
     *
     * @property type the type the segment's value and its type spec merge to
     * @property size the size spec's argument, if it has one
     * @property unit the unit spec's, if it has one
     * @property endianness `big`, `little` or `native`
     * @property pinned whether its size is its pinned value's, which `expand_specs/7` infers for a pin in a pattern
     * @property spliced whether its value, a nested bitstring, is spliced into the bitstring it is in, as
     *   `concat_or_prepend_bitstring/6` splices one
     */
    class Segment(
        val type: String,
        val size: ElixirAst?,
        val unit: BigInteger?,
        val signed: Boolean,
        val endianness: String,
        val pinned: Boolean,
        val spliced: Boolean,
    )

    /** @property clauses `null` where they aren't known */
    class Definition(val kind: DefinitionTable.Kind, val clauses: List<Clause>?)

    /**
     * One clause, as `def_to_clauses/6` gives it.
     *
     * @property args without their defaults
     * @property guards each of the head's `when`s
     * @property body `null` where the clause stopped expanding, so whether a call matches it isn't known
     * @property compiled which debug info clause it is; `null` for a source clause
     */
    class Clause(val args: List<ElixirAst>, val guards: List<ElixirAst>, val body: ElixirAst?, val compiled: CompiledClause? = null)

    companion object {
        /** As measured over the clauses of the Elixir 1.20.4 apps' `.beam`s, with their mirrors released. */
        const val BYTES_PER_NODE = 192L

        /** The terms [term] is built of, itself included, and the bytes of each binary whose array isn't in [arrays]. */
        private fun weigh(term: Term, arrays: MutableSet<ByteArray>): Long {
            ProgressManager.checkCanceled()

            return BYTES_PER_NODE + when (term) {
                is Term.List -> term.elements.sumOf { weigh(it, arrays) } + (term.tail?.let { weigh(it, arrays) } ?: 0)
                is Term.Pair -> weigh(term.first, arrays) + weigh(term.second, arrays)
                is Term.Tuple -> term.elements.sumOf { weigh(it, arrays) }
                is Term.Binary -> term.bytes?.takeIf(arrays::add)?.size?.toLong() ?: 0
                is Term.Atom, is Term.Integer, is Term.Node, Term.NonTuple, Term.Unexpanded -> 0
            }
        }

        /** The nodes under [roots], each once, and the bytes of each binary whose array isn't in [arrays]. */
        private fun weigh(roots: List<ElixirAst>, arrays: MutableSet<ByteArray>): Long {
            var count = 0L
            var bytes = 0L

            eachNodeOnce(roots) { node ->
                count++
                if (node is ElixirAst.Literal.Binary && arrays.add(node.bytes)) bytes += node.bytes.size
            }

            return BYTES_PER_NODE * count + bytes
        }

        /**
         * The clauses [module], which [compiling] compiled from [file], loads with. A definition's aren't known where
         * Elixir may not hold it, where a definition's name isn't known, or where it is a default arity whose defaults
         * weren't all expanded.
         */
        fun of(module: String, compiling: Compiling, file: VirtualFile?): ModuleClauses =
            ModuleClauses(
                module,
                compiling.table.entries.mapValues { (nameArity, entry) ->
                    val clauses = compiling.clauses[nameArity].orEmpty()

                    Definition(
                        entry.kind,
                        clauses.takeIf { compiling.table.everyNameKnown && entry.ordered && !(entry.default && it.isEmpty()) },
                    )
                },
                Source.SOURCE,
                compiling.quotes,
                compiling.dispatches,
                compiling.places,
                file,
            )

        /** [compiled]'s clauses, read from [beam] at [stamp]; those of its [unread][CompiledModule.unread] functions aren't known. */
        fun of(compiled: CompiledModule, beam: VirtualFile, stamp: Long): ModuleClauses {
            val kinds = compiled.table.kinds

            return ModuleClauses(
                compiled.module,
                compiled.clauses.entries.associateTo(LinkedHashMap()) { (key, clauses) ->
                    val nameArity = key.toNameArity()

                    nameArity to Definition(
                        kinds.getValue(nameArity),
                        clauses.mapIndexed { index, clause -> dbgiClause(clause, CompiledClause(beam, stamp, key, index)) },
                    )
                }.also { compiled.unread.mapValuesTo(it) { (_, kind) -> Definition(kind, null) } },
                compiled.source,
                Quotes(),
                Dispatches(),
                Places(),
                beam,
            )
        }

        /** The `fn` clause [arrow], debug info's [compiled], as `elixir_utils:extract_splat_guards/1` reads it. */
        private fun dbgiClause(arrow: ElixirAst, compiled: CompiledClause): Clause {
            val (head, body) = (arrow as ElixirAst.Call).arguments!!
            val args = (head as ElixirAst.ListNode).elements
            val splat = args.singleOrNull()?.let(::whenArguments)

            return if (splat != null) {
                Clause(splat.dropLast(1), orGuards(splat.last()), body, compiled)
            } else {
                Clause(args, emptyList(), body, compiled)
            }
        }
    }
}
