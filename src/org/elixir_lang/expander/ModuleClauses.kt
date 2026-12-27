package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangBitstr
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.NameArity
import org.elixir_lang.expander.interpreter.anyHeld
import org.elixir_lang.lowering.ElixirAst
import java.math.BigInteger
import java.util.Collections
import org.elixir_lang.psi.Import.Term
import java.util.IdentityHashMap

/**
 * A module's definitions' clauses, as the module loads with them.
 *
 * @property definitions each definition the module's table holds, in its order
 * @property records what the evaluator reads of a source clause beside its tree
 * @property file the file the clauses are read from, as [ProjectModules] holds it: the source file, or the `.beam`
 */
internal class ModuleClauses(
    val module: String,
    val definitions: Map<NameArity, Definition>,
    val source: Source,
    private val records: Records,
    val file: VirtualFile?,
) {
    val dispatches get() = records.dispatches
    val places get() = records.places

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
     * records hold and each term in one, each variable's version, each place, and the bytes of each binary those hold, once
     * for each array.
     */
    fun weight(): Long {
        val clauses = definitions.values.flatMap { it.clauses.orEmpty() }
        val roots = buildList {
            for (clause in clauses) {
                addAll(clause.args)
                addAll(clause.guards)
                clause.body?.let(::add)
            }
            addAll(dispatches.nodes)
            addAll(places.nodes)
        }

        val unread = definitions.values.count { it.clauses == null }

        return BYTES_PER_NODE * (clauses.size + unread + dispatches.versions + places.nodes.size) + weigh(roots)
    }

    /** What the evaluator reads beside an [ExpandedTree], by its nodes. */
    class Records(val dispatches: Dispatches<Dispatched.Target> = Dispatches(), val places: Places = Places())

    /**
     * Where each 3-tuple node of a module's code, quotes and dispatch records was written, by identity, as the run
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
    class Dispatches<D : Dispatched> {
        private val byNode = IdentityHashMap<ElixirAst, D>()

        /** Told of each node recorded. */
        var recorded: (ElixirAst) -> Unit = {}

        fun put(node: ElixirAst, dispatched: D) {
            byNode[node] = dispatched
            recorded(node)
        }

        fun of(node: ElixirAst): D? = byNode[node]

        /** Each bitstring segment's spec, kept apart: a bare segment's node can be a call or an attribute. */
        private val segmentByNode = IdentityHashMap<ElixirAst, Segment>()

        fun putSegment(node: ElixirAst, segment: Segment) {
            segmentByNode[node] = segment
            recorded(node)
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
                segmentByNode.values.mapNotNullTo(this, Segment::size)
            }

        /** The version each variable was bound or read at, kept apart: a bitstring segment's node can be its variable. */
        private val versionByNode = IdentityHashMap<ElixirAst, Int>()

        fun putVersion(node: ElixirAst, version: Int) {
            versionByNode[node] = version
            recorded(node)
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
                is Target, is Value -> null
            }

        /** What a call calls, all the evaluator reads of what it expanded as. */
        sealed interface Target : Dispatched

        /** A call of [module]'s function [name], after `inline/3`. */
        data class Remote(val module: String, val name: String) : Target

        /** A call of a function of the clause's own module. */
        data object Local : Target

        /** `super`, a call of the definition stored as [name], of [kind], for the one being defined. */
        data class Super(val kind: DefinitionTable.Kind, val name: String) : Target

        /** A remote call whose receiver is known only at run time. */
        data object Apply : Target

        /**
         * A call whose [output] was expanded in its place: a macro's, its output linified, `System.stacktrace()`, a
         * signed float's literal, `__ENV__`'s value, or `__ENV__.key`'s where a [Term] can't hold it.
         */
        class Macro(val output: ElixirAst) : Dispatched

        /** A capture `capture_expr/6` rewrote to [fn], which was expanded where the capture is. */
        class Fn(val fn: ElixirAst) : Dispatched

        /** A `case` whose clauses `rewrite_case_clauses/1` rewrote, to [options]. */
        class Clauses(val options: ElixirAst) : Dispatched

        /**
         * A form that expands to [value], which `translate/3` receives in its place: `@name` in a function, `alias`,
         * `import` and `require`, an alias, `__MODULE__`, `__DIR__`, `__ENV__.key` and a signed integer.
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
    ) {
        fun withSize(size: ElixirAst?) =
            if (size === this.size) this else Segment(type, size, unit, signed, endianness, pinned, spliced)
    }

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

        /** The nodes under [roots] and the terms they hold, each once, and the bytes of each binary, once for each array. */
        private fun weigh(roots: List<ElixirAst>): Long {
            val arrays = Collections.newSetFromMap(IdentityHashMap<ByteArray, Boolean>())
            var count = 0L
            var bytes = 0L
            val add = { array: ByteArray -> if (arrays.add(array)) bytes += array.size }
            val terms = ArrayList<OtpErlangObject>()

            eachNodeOnce(roots) { node ->
                count++
                when (node) {
                    is ElixirAst.Literal.Binary -> add(node.bytes)
                    is ElixirAst.Value -> terms += node.term
                    else -> {}
                }
            }
            anyHeld(terms) { term ->
                count++
                if (term is OtpErlangBitstr) add(term.binaryValue())
                false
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
                compiling.records,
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
                        clauses.mapIndexed { index, clause -> dbgiClause(clause, CompiledClause(beam, stamp, key, index, clauses.size)) },
                    )
                }.also { compiled.unread.mapValuesTo(it) { (_, kind) -> Definition(kind, null) } },
                compiled.source,
                Records(),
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
