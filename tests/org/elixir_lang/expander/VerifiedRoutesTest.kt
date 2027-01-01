package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.lowering.inspect
import org.elixir_lang.psi.Sigil
import java.net.URI

/** What a `~p` path reaches, as Phoenix's own check of it says. */
class VerifiedRoutesTest : LegSdkFixtureTestCase() {
    /** The path and the router Phoenix records for each `~p` of `routes/`, where its compile records one. */
    fun testEachFormReadsAsPhoenixsTestPath() {
        val compiled = PhoenixComponentFixture.compiled ?: return
        val corpus = openMixProject(compiled.project)
        enableExpander(myFixture.testRootDisposable)
        val recorded = PhoenixComponentFixture.forms(compiled).mapNotNull { (form, outcome) ->
            val routes = outcome.get(OtpErlangAtom("routes")) as? OtpErlangList

            routes?.elements()?.takeIf { it.isNotEmpty() }?.let { form to it.map(::recorded) }
        }

        val expected = recorded.map { (form, routes) -> "$form ${routes.joinToString()}" }
        val actual = recorded.map { (form) ->
            val file = corpus.psi(compiled.project, "routes/$form.ex")

            "$form ${read { paths(file).joinToString { sigil -> VerifiedRoutes.testPath(sigil)?.let { (path, router) -> "$path in $router" } ?: "not known" } }}"
        }

        assertTrue("Phoenix records more than one form", recorded.size > 1)
        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))
    }

    /**
     * Each path of the oracle's, in each router: no route where Phoenix warns of it, and otherwise routes of which the
     * first of each verb is the one that verb takes, for each verb the first matching pattern has. None is certain only
     * where the router's run assumes nothing: Phoenix reads `:plug_init_mode` for a plug, and a `forward`'s own routes
     * aren't known here.
     */
    fun testEachPathReachesWhatTheCompiledRouterVerifies() {
        val compiled = demoWithRouters() ?: return
        val checked = ROUTERS.associateWith { router ->
            (PhoenixRouterFixture.field(compiled.routers, router, "paths") as OtpErlangList).elements().map { Checked(it as OtpErlangTuple) }
        }
        val file = demoFile(
            "lib/paths.ex",
            checked.entries.withIndex().joinToString("\n") { (index, entry) ->
                "defmodule Paths$index do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: ${entry.key}\n\n" +
                    entry.value.withIndex().joinToString("") { (at, path) -> "  def path$at, do: ~p\"${path.path}\"\n" } + "end\n"
            },
        )
        val asked = checked.flatMap { (router, paths) -> paths.map { router to it } }
        val written = ROUTERS.associateWith { PhoenixRouterFixture.routesOf(compiled.routers, it) }
        val reached = read { paths(file).map(VerifiedRoutes::reached) }

        assertEquals(asked.size, reached.size)
        val expected = asked.map { (router, path) ->
            "$router ${path.path} " + when {
                path.warned -> if (router == CERTAIN) "none" else "not known"
                else -> "routes" + path.takenByTheFirst(written.getValue(router)).entries.joinToString("") { (verb, route) -> ", $verb $route" }
            }
        }
        val actual = asked.zip(reached) { (router, path), found ->
            "$router ${path.path} ${named(found)}" + firsts(found).toSortedMap().entries.joinToString("") { (verb, route) -> ", $verb $route" }
        }

        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))
        assertTrue("some path is under a forward", reached.any { found -> found is VerifiedRoutes.Reached.Routes && found.routes.any { it.forwards } })
    }

    /** What a path the router has a route for, and one it has none for, reach in each case. */
    fun testCertainlyNoneNeedsEverythingKnown() {
        phoenixDemo() ?: return
        enableExpander(myFixture.testRootDisposable)
        router("Known", "$FIRST\n  get \"/first/:id\", DemoWeb.PageController, :one")
        router("Unwritten", "")
        router("Assumed", "$FIRST\n  @assumed System.get_env(\"ROUTES\") and true")
        router("Stopped", "$FIRST\n  for {_, _} <- Map.new(1..40, &{&1, &1}), do: send(self(), :ok)")
        router("Raises", "$FIRST\n  raise \"no\"")
        router("UnknownPath", "$FIRST\n  get System.get_env(\"ROUTE\") || \"/b\", DemoWeb.PageController, :b")
        router("Twice", FIRST, "lib/twice_a.ex")
        router("Twice", FIRST, "lib/twice_b.ex")
        val edited = router("Edited", FIRST)
        held(edited)
        edit(project, edited, routerText("Edited", "$FIRST\n  raise \"no\""))

        val unknown = "System.get_env(\"UNKNOWN\")"
        val cases = listOf(
            Case("everything known", used("Known")),
            Case("url/1, its modifier ignored", used("Known"), "url(~p\"/first\"a)", "url(~p\"/nope\"a)"),
            Case("a modifier", used("Known"), "~p\"/first\"a", "~p\"/nope\"a"),
            Case("two ?", used("Known"), "~p\"/first??\"", "~p\"/nope??\""),
            Case("two ? after an interpolation", used("Known"), "~p\"/first/#{id}?a?\"", "~p\"/nope/#{id}?a?\""),
            Case("text after an interpolation", used("Known"), "~p\"/first/#{id}a\"", "~p\"/nope/#{id}a\""),
            Case("the router's run assumed", used("Assumed")),
            Case("the router's run stopped", used("Stopped")),
            Case("the router raises", used("Raises")),
            Case("the router's last complete run", used("Edited")),
            Case("a route's path unknown", used("UnknownPath")),
            Case("an empty router", used("Unwritten")),
            Case("two copies of the router", used("Twice")),
            Case("the router only a .beam", "use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: :lists"),
            Case("no configuration", "import Phoenix.VerifiedRoutes\n  @endpoint DemoWeb.Endpoint\n  @router DemoWeb.KnownRouter"),
            Case("no endpoint", "use Phoenix.VerifiedRoutes, router: DemoWeb.KnownRouter"),
            Case("the module raises", used("Known") + "\n  raise \"no\""),
            Case("the statics unknown", used("Known", ", statics: $unknown")),
            Case("the prefixes unknown", used("Known", ", path_prefixes: $unknown")),
            Case("a prefix unknown", used("Known", ", path_prefixes: [{Atom, :to_string, $unknown}]")),
            Case("a prefix that is no call", used("Known", ", path_prefixes: [:en]")),
            Case("@router no atom", used("Known") + "\n  @router \"Known\""),
            Case("two routers", used("Edited") + "\n  @router DemoWeb.KnownRouter"),
            Case("one router twice", used("Known") + "\n  @router DemoWeb.KnownRouter"),
            Case("an unknown router, then a known", "@router $unknown\n  " + used("Known")),
            Case("the router deleted, then written", used("Known") + "\n  Module.delete_attribute(__MODULE__, :router)\n  @router DemoWeb.KnownRouter"),
            Case("two configurations", "$CONFIG %{statics: [\"a\"], path_prefixes: []}\n  " + used("Known")),
            Case("two configurations, one unknown", "$CONFIG $unknown\n  " + used("Known")),
            Case("the configuration deleted, then written", used("Known") + "\n  Module.delete_attribute(__MODULE__, :phoenix_verified_config)\n  $CONFIG %{statics: [], path_prefixes: []}"),
        )

        assertEquals(
            """
            everything known: routes, none
            url/1, its modifier ignored: routes, none
            a modifier: not known, not known
            two ?: not known, not known
            two ? after an interpolation: routes, none
            text after an interpolation: not known, not known
            the router's run assumed: routes, not known
            the router's run stopped: not known, not known
            the router raises: routes, not known
            the router's last complete run: routes, not known
            a route's path unknown: not known, not known
            an empty router: not known, not known
            two copies of the router: not known, not known
            the router only a .beam: not known, not known
            no configuration: routes, not known
            no endpoint: routes, not known
            the module raises: routes, not known
            the statics unknown: not known, not known
            the prefixes unknown: not known, not known
            a prefix unknown: not known, not known
            a prefix that is no call: routes, not known
            @router no atom: not known, not known
            two routers: not known, not known
            one router twice: routes, none
            an unknown router, then a known: not known, not known
            the router deleted, then written: not known, not known
            two configurations: routes, not known
            two configurations, one unknown: routes, not known
            the configuration deleted, then written: routes, not known
            """.trimIndent(),
            cases.withIndex().joinToString("\n") { (index, case) -> row(index, case) },
        )
    }

    /** Phoenix URI-encodes a path before it compares it with `statics:`, which it takes as they are written. */
    fun testStaticsAreComparedWithTheEncodedPath() {
        phoenixDemo() ?: return
        enableExpander(myFixture.testRootDisposable)
        router("Encoded", "get \"/café\", DemoWeb.PageController, :a\n  get \"/a b\", DemoWeb.PageController, :b\n  get \"/:locale/café\", DemoWeb.PageController, :c")
        val statics = ", statics: [\"café\", \"a%20b\", \"[x\"]"
        val paths = arrayOf("~p\"/café\"", "~p\"/a b\"", "~p\"/[x]/é\"")

        assertEquals(
            """
            no prefix: /café, static, static
            a prefix: /:locale/café, static, static
            """.trimIndent(),
            listOf(
                Case("no prefix", used("Encoded", statics), *paths),
                Case("a prefix", used("Encoded", "$statics, path_prefixes: [{Atom, :to_string, [:en]}]"), *paths),
            ).withIndex().joinToString("\n") { (index, case) ->
                row(index, case) { reached -> (reached as? VerifiedRoutes.Reached.Routes)?.routes?.joinToString { it.path.orEmpty() } ?: named(reached) }
            },
        )
    }

    private class Case(val name: String, val body: String, vararg val paths: String = arrayOf("~p\"/first\"", "~p\"/nope\""))

    /** What each of [case]'s paths reaches, as [named] names it, in a module of its own. */
    private fun row(index: Int, case: Case, named: (VerifiedRoutes.Reached) -> String = ::named): String {
        val file = demoFile(
            "lib/case$index.ex",
            "defmodule Case$index do\n  ${case.body}\n\n" +
                case.paths.withIndex().joinToString("") { (at, path) -> "  def path$at(id), do: {id, $path}\n" } + "end\n",
        )

        return "${case.name}: " + read { paths(file).joinToString { named(VerifiedRoutes.reached(it)) } }
    }

    private fun named(reached: VerifiedRoutes.Reached): String =
        when (reached) {
            is VerifiedRoutes.Reached.Routes -> "routes"
            VerifiedRoutes.Reached.Static -> "static"
            VerifiedRoutes.Reached.None -> "none"
            VerifiedRoutes.Reached.Unknown -> "not known"
        }

    private fun used(router: String, options: String = ""): String =
        "use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.${router}Router$options"

    private fun router(name: String, body: String, path: String = "lib/${name.lowercase()}_router.ex"): PsiFile = demoFile(path, routerText(name, body))

    private fun routerText(name: String, body: String): String = "defmodule DemoWeb.${name}Router do\n  use Phoenix.Router, helpers: false\n\n  $body\nend\n"

    /** The `~p`s of [file], in order. */
    private fun paths(file: PsiFile): List<Sigil> = PsiTreeUtil.findChildrenOfType(file, Sigil::class.java).filter { it.sigilName() == "p" }

    /** The path, plug and options of the first route of each verb [reached] holds. */
    private fun firsts(reached: VerifiedRoutes.Reached): Map<String, String> =
        (reached as? VerifiedRoutes.Reached.Routes)?.routes.orEmpty()
            .map { it.term as OtpErlangMap }
            .groupBy { inspect(it.get(OtpErlangAtom("verb"))) }
            .mapValues { (_, routes) -> described(PhoenixRouterFixture.ROUTE_FIELDS.drop(1).map { routes.first().get(OtpErlangAtom(it)) }) }

    /** A path the oracle had Phoenix check: whether it warned, and the route each verb takes for it. */
    private class Checked(answer: OtpErlangTuple) {
        val path: String = utf8(answer.elementAt(0))
        val warned: Boolean = answer.elementAt(1) == OtpErlangAtom("true")
        private val taken: List<OtpErlangObject> = (answer.elementAt(2) as OtpErlangList).elements().asList()

        /** The route each verb takes of the first pattern that matches, of [written], the router's routes in order. */
        fun takenByTheFirst(written: List<OtpErlangObject>): Map<String, String> {
            val routes = written.filter(taken::contains).map { (it as OtpErlangTuple).elements().asList() }

            return routes.filter { pattern(it) == pattern(routes.first()) }
                .associate { inspect(it.first()) to described(it.drop(1)) }.toSortedMap()
        }

        /** The path of [route] with no dynamic part named: two patterns that differ in names alone are one to Phoenix. */
        private fun pattern(route: List<OtpErlangObject>): String = utf8(route[1]).replace(Regex("""(?<!\\)([:*])\w+"""), "$1")
    }

    private companion object {
        /** The one router of [ROUTERS] with no plug. */
        const val CERTAIN = "DemoWeb.RouteMatchesRouter"
        val ROUTERS = listOf("DemoWeb.Router", "DemoWeb.RouteShapesRouter", "DemoWeb.RouteGlobsRouter", CERTAIN)
        const val FIRST = "get \"/first\", DemoWeb.PageController, :first"
        const val CONFIG = "@phoenix_verified_config"

        fun described(route: List<OtpErlangObject>): String = route.joinToString(" ", transform = ::inspect)

        /** The path and router [route], Phoenix's record of a `~p`, holds; Phoenix 1.8 records the path URI-encoded. */
        fun recorded(route: OtpErlangObject): String {
            val map = route as OtpErlangMap

            return "${URI(utf8(map.get(OtpErlangAtom("test_path")))).path} in ${(map.get(OtpErlangAtom("router")) as OtpErlangAtom).atomValue()}"
        }
    }
}
