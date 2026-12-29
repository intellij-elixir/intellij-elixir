package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.lowering.inspect
import java.io.File

/**
 * Phoenix projects compiled by Mix, and Elixir's oracle's answer for each of their routers.
 *
 * [demo] is [FIXTURE], a generated Phoenix project, with `routers/`, which Mix doesn't compile; its lock resolved under
 * the one Elixir its `elixir-version` names, so it is compiled on that leg alone, once for the JVM.
 */
internal object PhoenixRouterFixture {
    val FIXTURE: File = File("testData/org/elixir_lang/expander/phoenix_router").absoluteFile
    val SHAPES: File = File(FIXTURE, "shapes")
    val ROUTE_TIE: File = File("testData/org/elixir_lang/expander/route_tie").absoluteFile

    /** A project compiled with its dependencies, and Elixir's oracle's map of its routers. */
    class Compiled(val project: File, val routers: OtpErlangMap)

    /** The generated project, `null` on a leg other than its lock's, kept with a failure for each test that asks. */
    val demo: Result<Compiled?> by lazy {
        runCatching {
            if (!onLockLeg()) return@runCatching null

            compile("phoenix-router-fixture", "phoenixRouterFixture") { layDemo(it) }
        }
    }

    /** Lays [demo]'s project, [FIXTURE] without [SHAPES], into [project]. */
    private fun layDemo(project: File) = FileUtil.copyDir(FIXTURE, project) { it != SHAPES }

    /** Whether the leg is the one [FIXTURE]'s lock resolved under. */
    private fun onLockLeg(): Boolean = File(FIXTURE, "elixir-version").readText().trim() == LegManifest.environment("ELIXIR_VERSION")

    /** [FIXTURE] with [ROUTE_TIE]'s routers and `lib/` and a router of [MANY_TIED_ROUTES] laid over it, compiled, `null` on a leg other than its lock's. */
    val routeTie: Result<Compiled?> by lazy {
        runCatching {
            if (!onLockLeg()) return@runCatching null

            compile("route-tie", "phoenixRouterFixture") { project ->
                layDemo(project)
                FileUtil.copyDir(ROUTE_TIE, project)
                File(project, MANY_TIED_ROUTER).writeText(router("RouteTie.Many$MANY_TIED_ROUTES", helpers = false, MANY_TIED_ROUTES))
            }
        }
    }

    /** [routeTie]'s project with `config/dev.exs` setting `plug_init_mode: :compile`, Phoenix's default. */
    val routeTieCompileMode: Result<Compiled?> by lazy {
        runCatching {
            val from = routeTie.getOrThrow()?.project ?: return@runCatching null

            compile("route-tie-compile", "phoenixRouterFixture") { project ->
                FileUtil.copyDir(from, project) { it != File(from, "_build") && it != File(from, "deps") }
                val dev = File(project, "config/dev.exs")
                val text = dev.readText()
                check(RUNTIME_INIT in text) { "${dev.path} no longer sets $RUNTIME_INIT" }
                dev.writeText(text.replace(RUNTIME_INIT, ":plug_init_mode, :compile"))
            }
        }
    }

    /** The routes of [routeTie]'s router of many routes, which has helpers off. */
    const val MANY_TIED_ROUTES = 400
    const val MANY_TIED_ROUTER = "routers/route_tie_many.ex"

    private const val RUNTIME_INIT = ":plug_init_mode, :runtime"

    /** A Mix project [lay] writes, with the dependencies Gradle's `test` names by [properties], compiled, and the oracle's map of its routers. */
    fun compile(name: String, properties: String, lay: (File) -> Unit): Compiled {
        val fixture = MixFixture(name, properties, "phoenix")

        lay(fixture.project)
        fixture.compile()
        fixture.runOracle("PHOENIX_ROUTER_ORACLE")

        return Compiled(fixture.project, etf(File(fixture.oracle, "routers.etf")) as OtpErlangMap)
    }

    /** A router of [routes] `get` routes, each with a dynamic segment, with helpers on or off. */
    fun router(name: String, helpers: Boolean, routes: Int): String =
        "defmodule $name do\n  use Phoenix.Router, helpers: $helpers\n" +
            (0 until routes).joinToString("") { "  get \"/p$it/:id\", RouterFixture.C$it, :index\n" } +
            "end\n"

    /** Elixir's entry for [router] in [routers]. */
    fun entry(routers: OtpErlangMap, router: String): OtpErlangMap =
        routers.get(OtpErlangBinary("Elixir.$router".toByteArray())) as? OtpErlangMap ?: error("Elixir compiled no router $router")

    /** The fields of a route that name it: its verb, path, plug and options, in the oracle's order. */
    val ROUTE_FIELDS = listOf("verb", "path", "plug", "plug_opts")

    fun field(routers: OtpErlangMap, router: String, key: String): OtpErlangObject = entry(routers, router).get(OtpErlangAtom(key))

    /** Elixir's `__routes__/0` of [router], each route's verb, path, plug and options. */
    fun routesOf(routers: OtpErlangMap, router: String): List<OtpErlangObject> = (field(routers, router, "routes") as OtpErlangList).elements().toList()

    /** [router] compiled, as Elixir's oracle gives it, in the form [ended] gives the expander's. */
    fun compiledByElixir(routers: OtpErlangMap, router: String): String =
        "$router compiled ${exported(entry(routers, router))}; routes: ${routesOf(routers, router).joinToString(", ", "[", "]", transform = ::inspect)}"

    /** How [result], [router]'s, ended: compiled, with what it stores and its routes, or the ending's site. */
    fun ended(router: String, result: ExpansionResult): String =
        if (result.ended == ExpansionResult.Ended.Compiled) "$router compiled ${stored(result)}; routes: ${routes(result)}" else "$router ${ending(result)}"

    /** The routes [result]'s `@phoenix_routes` holds once its body ends, oldest first, as [compiledByElixir] gives Elixir's. */
    private fun routes(result: ExpansionResult): String =
        when (val value = result.attributes.final["phoenix_routes"]) {
            is AttributeValue.Held -> (value.value as OtpErlangList).elements().reversed().joinToString(", ", "[", "]") { route ->
                val struct = route as OtpErlangMap

                inspect(OtpErlangTuple(ROUTE_FIELDS.map { struct.get(OtpErlangAtom(it)) }.toTypedArray()))
            }
            else -> "$value"
        }
}
