package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.util.TextRange
import org.elixir_lang.lowering.ElixirAst
import java.util.IdentityHashMap

/**
 * Where an attribute write came from.
 *
 * @property call the origin of the call written in the module's file whose expansion made the write
 */
internal class Tie(val call: TextRange)

/** An evaluation that reached a walked unit: the code it evaluates, the call it was in, if any, and how it had the unit. */
internal class Reaching(val code: ElixirAst, val inCall: ElixirAst?, val reachedAs: ReachedAs)

/**
 * The tie of a write at [at]: its call is the call the outermost evaluation reaching the unit was in, then each
 * call an inner one was in while that one evaluates code the call before built; with none, [at]'s own.
 */
internal fun tie(at: ElixirAst, run: Run): Tie {
    val reachedBy = run.reachedBy
    var call = reachedBy.firstOrNull()?.inCall ?: at

    for (index in 1 until reachedBy.size) {
        val frame = reachedBy[index]
        if (!builtBy(frame.code, call)) break
        call = frame.inCall ?: break
    }

    return Tie(call.meta.origin)
}

/** The one reader of a Phoenix router's `@phoenix_routes`. */
internal object RouteReader {
    /**
     * @property term the route as `@phoenix_routes` holds it
     * @property path its path, `null` where it isn't a known binary
     * @property call the origin of the call whose expansion wrote it, `null` where no logged write holds it
     */
    class Route(val term: OtpErlangObject, val path: String?, val call: TextRange?)

    /** The routes [result]'s `@phoenix_routes` holds when its body ends, newest first, `null` where it isn't known. */
    fun routes(result: ExpansionResult): List<Route>? {
        val routes = (result.attributes.final[ROUTES] as? AttributeValue.Held)?.value as? OtpErlangList ?: return null
        val ties = IdentityHashMap<OtpErlangObject, Tie>()
        for (logged in result.attributes.effects) {
            val held = (logged.effect as? Effect.Write)?.takeIf { it.name == ROUTES }?.held ?: continue
            logged.tie?.let { ties[held] = it }
        }

        return routes.elements().map { route ->
            val map = route as? OtpErlangMap

            Route(route, (map?.get(PATH) as? OtpErlangBinary)?.binaryValue()?.let(::decodeUtf8), ties[route]?.call)
        }
    }

    private const val ROUTES = "phoenix_routes"
    private val PATH = OtpErlangAtom("path")
}
