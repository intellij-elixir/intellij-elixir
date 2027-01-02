package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.expander.interpreter.NIL
import org.elixir_lang.expander.interpreter.TRUE
import org.elixir_lang.expander.interpreter.forEachPart
import org.elixir_lang.lowering.ElixirAst
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Where an attribute write came from.
 *
 * @property call the origin of the call written in the module's file whose expansion made the write
 * @property madeFrom each atom or binary the written value holds that a written node made, by identity, to that node's
 *   origin; one a macro built has none
 */
internal class Tie(val call: TextRange, val madeFrom: Map<OtpErlangObject, TextRange>)

/** An evaluation that reached a walked unit: the code it evaluates, the call it was in, if any, and how it had the unit. */
internal class Reaching(val code: ElixirAst, val inCall: ElixirAst?, val reachedAs: ReachedAs)

/**
 * The tie of a write at [at] of [held]. Its call is [at]'s own, unless the innermost evaluation reaching the unit
 * evaluates the code that built [at], as the `fn` that `use Phoenix.Router` binds and `resources` calls does. Then it is
 * the innermost call or code written elsewhere that an evaluation reaching the unit was in, else the [statement] running
 * now, unless [at] is written in that.
 */
internal fun tie(at: ElixirAst, held: OtpErlangObject, run: Run, statement: ElixirAst?): Tie {
    val innermost = run.reachedBy.lastOrNull()
    val call = if (innermost == null || !builtBy(at, innermost.code)) {
        at
    } else {
        // Compiled code, as `Enum`'s, is written nowhere.
        val reachedIn = run.reachedBy.asReversed().asSequence()
            .flatMap { sequenceOf(it.inCall, it.code) }
            .filterNotNull()
            .firstOrNull { !it.meta.origin.isEmpty && !builtBy(it, at) }
            ?: statement

        reachedIn?.takeUnless { it.meta.origin.contains(at.meta.origin) } ?: at
    }

    // The log keeps each write's tie as long as the result: no map is kept for a write that marks nothing.
    var madeFrom: IdentityHashMap<OtpErlangObject, TextRange>? = null
    run.marks.marked(held) { term, origin ->
        if (!run.origins.isExpanded(origin)) {
            (madeFrom ?: IdentityHashMap<OtpErlangObject, TextRange>().also { madeFrom = it })[term] = origin
        }
    }

    return Tie(call.meta.origin, madeFrom ?: emptyMap())
}

/**
 * The origin of the node each atom and binary of a run was made from: a literal atom, binary or alias node, or, for one
 * a native answers that isn't held in its arguments, the last of their marks.
 */
internal class Marks {
    private val madeFrom = IdentityHashMap<OtpErlangObject, TextRange>()

    /** Each term walked that holds parts, to the last mark it holds, or [NONE], so that each shared part is read once a run. */
    private val lastMarks = IdentityHashMap<OtpErlangObject, Any>()

    /** The atoms and binaries met in walked terms: a native answering one may have taken it from its arguments. */
    private val met: MutableSet<OtpErlangObject> = Collections.newSetFromMap(IdentityHashMap())

    /** [term], made from [node]: the first node a term is made from marks it. */
    fun made(term: OtpErlangObject, node: ElixirAst) {
        if (!node.meta.origin.isEmpty) madeFrom.putIfAbsent(term, node.meta.origin)
    }

    /**
     * [answer], a native's to [args], as a copy marked with the last of their marks where it is an atom or binary they
     * don't hold. The copy keeps the mark to this answer: the evaluator answers one shared term for the same atom.
     */
    fun answered(answer: OtpErlangObject, args: List<OtpErlangObject>): OtpErlangObject {
        if (!isLeaf(answer) || answer in madeFrom) return answer

        var mark: TextRange? = null
        for (arg in args) markOf(arg)?.let { mark = it }

        if (mark == null || answer in met) return answer

        val copy = answer.clone() as OtpErlangObject
        madeFrom[copy] = mark

        return copy
    }

    /** The mark of [leaf], where it has one. */
    fun of(leaf: OtpErlangObject): TextRange? = madeFrom[leaf]

    /** Each marked atom or binary [term] holds, with its mark. */
    fun marked(term: OtpErlangObject, each: (OtpErlangObject, TextRange) -> Unit) {
        if (markOf(term) == null) return
        if (isLeaf(term)) return each(term, madeFrom.getValue(term))

        val pending = ArrayDeque<OtpErlangObject>().apply { addLast(term) }
        val walked: MutableSet<OtpErlangObject> = Collections.newSetFromMap(IdentityHashMap())

        while (pending.isNotEmpty()) {
            ProgressManager.checkCanceled()

            val part = pending.removeLast()

            if (!walked.add(part)) continue

            madeFrom[part]?.let { each(part, it) }
            if (lastMarks[part] is TextRange) forEachPart(part) { pending.addLast(it) }
        }
    }

    /** The last mark [root] holds, its parts read after each other in order, each part shared with a walked term read once. */
    private fun markOf(root: OtpErlangObject): TextRange? {
        if (isLeaf(root)) return leafMark(root)
        lastMarks[root]?.let { return it as? TextRange }

        // A term to read, or a [Read] whose parts have been.
        val pending = ArrayDeque<Any>().apply { addLast(root) }

        while (pending.isNotEmpty()) {
            ProgressManager.checkCanceled()

            when (val next = pending.removeLast()) {
                is Read -> {
                    var last: TextRange? = null
                    for (part in next.parts) (if (isLeaf(part)) leafMark(part) else lastMarks[part] as? TextRange)?.let { last = it }
                    lastMarks[next.term] = last ?: NONE
                }
                else -> {
                    val term = next as OtpErlangObject
                    if (term in lastMarks) continue

                    val parts = ArrayList<OtpErlangObject>()
                    forEachPart(term) { parts += it }
                    if (parts.isEmpty()) continue

                    pending.addLast(Read(term, parts))
                    for (part in parts) if (!isLeaf(part) && part !in lastMarks) pending.addLast(part)
                }
            }
        }

        return lastMarks[root] as? TextRange
    }

    private fun leafMark(leaf: OtpErlangObject): TextRange? {
        met += leaf

        return madeFrom[leaf]
    }

    private class Read(val term: OtpErlangObject, val parts: List<OtpErlangObject>)

    private companion object {
        val NONE = Any()

        fun isLeaf(term: OtpErlangObject) = term is OtpErlangAtom || term is OtpErlangBinary
    }
}

/** The one reader of a Phoenix router's `@phoenix_routes`. */
internal object RouteReader {
    /**
     * @property term the route as `@phoenix_routes` holds it
     * @property path its path, `null` where it isn't a known binary
     * @property tie the tie of the logged write that holds it, `null` where none does
     * @property module the module it routes to: its plug, or a `live` route's LiveView
     * @property action its action, where it is an atom other than `nil`
     * @property live whether [module] is a `live` route's LiveView
     * @property forwards whether it is a `forward`, whose plug takes every path under its own
     * @property warnsOnVerify whether Phoenix warns of a `~p` that reaches it, as its `warn_on_verify: true` asks
     */
    class Route(
        val term: OtpErlangObject,
        val path: String?,
        val tie: Tie?,
        val module: Argument?,
        val action: Argument?,
        val live: Boolean,
        val forwards: Boolean,
        val warnsOnVerify: Boolean,
    ) {
        /** The origin of the call whose expansion wrote it, `null` where no logged write holds it. */
        val call: TextRange? get() = tie?.call

        /** The names of [path]'s dynamic parts, which are keys of the request's params; none where it isn't known. */
        val pathParams: Set<String> get() = path?.let(::segments).orEmpty().mapNotNullTo(HashSet(), Segment::name)
    }

    /** @property origin the origin of the node a written argument made it from */
    class Argument(val name: OtpErlangAtom, val origin: TextRange?)

    /** The routes [result]'s `@phoenix_routes` holds when its body ends, newest first, `null` where it isn't known. */
    fun routes(result: ExpansionResult): List<Route>? {
        val routes = (result.attributes.final[ROUTES] as? AttributeValue.Held)?.value as? OtpErlangList ?: return null
        val ties = IdentityHashMap<OtpErlangObject, Tie>()
        for ((effect, _, _, tie) in result.attributes.effects) {
            val held = (effect as? Effect.Write)?.takeIf { it.name == ROUTES }?.held ?: continue
            tie?.let { ties[held] = it }
        }

        return routes.elements().map { route ->
            val map = route as? OtpErlangMap
            val tie = ties[route]
            val liveView = liveView(map)
            val argument = { term: OtpErlangObject? ->
                (term as? OtpErlangAtom)?.takeIf { it != NIL }?.let { atom ->
                    Argument(atom, tie?.madeFrom?.get(atom))
                }
            }

            Route(
                route,
                (map?.get(PATH) as? OtpErlangBinary)?.binaryValue()?.let(::decodeUtf8),
                tie,
                argument(liveView ?: map?.get(PLUG)),
                argument(map?.get(PLUG_OPTS)),
                live = liveView != null,
                forwards = map?.get(KIND) == FORWARD,
                warnsOnVerify = map?.get(WARN_ON_VERIFY) == TRUE,
            )
        }
    }

    /**
     * The functions each atom of the `pipe_through` lists of [routes], one module's, names, by the atom's origin: Phoenix
     * makes one function of all a module's equal lists, from the first, so [names] ties what it calls to the first's
     * atoms alone.
     */
    fun piped(routes: List<Route>, names: NameTies): Map<TextRange, Set<NamedFunction>> {
        val piped = HashMap<TextRange, MutableSet<NamedFunction>>()

        for ((listed, equal) in routes.groupBy(::pipes)) {
            for (index in listed.indices) {
                ProgressManager.checkCanceled()

                val origins = equal.mapNotNullTo(HashSet()) { it.tie?.madeFrom?.get(pipes(it)[index]) }
                val functions = origins.flatMap(names::at)

                for (origin in origins) piped.getOrPut(origin, ::LinkedHashSet) += functions
            }
        }

        return piped
    }

    private fun pipes(route: Route): List<OtpErlangObject> =
        ((route.term as? OtpErlangMap)?.get(PIPE_THROUGH) as? OtpErlangList)?.elements()?.asList().orEmpty()

    /**
     * A part of a path between its `/`s: [literal], then what the dynamic part [name] matches where it has one, which for
     * a [glob] is every segment after it too. [written] is the part as the path writes it.
     */
    data class Segment(val literal: String, val name: String?, val glob: Boolean, val written: String)

    /**
     * [path]'s segments, as `Plug.Router.Utils` reads them: each has at most one `:` or `*`, a dynamic part's name after it
     * to the segment's end, or an escaped one.
     */
    fun segments(path: String): List<Segment> =
        path.split('/').map { segment ->
            val at = segment.indexOfFirst { it == ':' || it == '*' }

            when {
                at < 0 -> Segment(segment, null, glob = false, segment)
                at > 0 && segment[at - 1] == '\\' -> Segment(segment.removeRange(at - 1, at), null, glob = false, segment)
                else -> Segment(segment.substring(0, at), segment.substring(at + 1), glob = segment[at] == '*', segment)
            }
        }

    /** A `live` route's LiveView, the first element of its `metadata.phoenix_live_view`. */
    private fun liveView(route: OtpErlangMap?): OtpErlangObject? =
        ((route?.get(METADATA) as? OtpErlangMap)?.get(PHOENIX_LIVE_VIEW) as? OtpErlangTuple)?.takeIf { it.arity() > 0 }?.elementAt(0)

    private const val ROUTES = "phoenix_routes"
    private val KIND = OtpErlangAtom("kind")
    private val FORWARD = OtpErlangAtom("forward")
    private val WARN_ON_VERIFY = OtpErlangAtom("warn_on_verify?")
    private val PATH = OtpErlangAtom("path")
    private val PLUG = OtpErlangAtom("plug")
    private val PLUG_OPTS = OtpErlangAtom("plug_opts")
    private val PIPE_THROUGH = OtpErlangAtom("pipe_through")
    private val METADATA = OtpErlangAtom("metadata")
    private val PHOENIX_LIVE_VIEW = OtpErlangAtom("phoenix_live_view")
}
