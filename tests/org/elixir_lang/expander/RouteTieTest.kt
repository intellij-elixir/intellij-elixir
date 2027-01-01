package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangMap
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.coverage.ExpanderProgress
import org.elixir_lang.expander.PhoenixRouterFixture.Compiled
import org.elixir_lang.expander.PhoenixRouterFixture.MANY_TIED_ROUTER
import org.elixir_lang.expander.PhoenixRouterFixture.MANY_TIED_ROUTES
import org.elixir_lang.expander.PhoenixRouterFixture.compiledByElixir
import org.elixir_lang.expander.PhoenixRouterFixture.ended
import org.elixir_lang.expander.PhoenixRouterFixture.routeTie
import org.elixir_lang.expander.PhoenixRouterFixture.routeTieCompileMode
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.lowering.inspect

/**
 * Each route of a router's `@phoenix_routes`, as [RouteReader] reads it, tied to the call written in the router whose
 * expansion wrote it, and to the nodes its module and action were made from.
 */
class RouteTieTest : HeavyTestCase() {
    private var corpus: PhoenixCorpus? = null

    override fun tearDown() {
        try {
            if (corpus != null) LegSdk.tearDown(module)
        } finally {
            corpus = null
            super.tearDown()
        }
    }

    fun testEachShapesCallUnderRuntimePlugInit() = assertTies(routeTie, SHAPES_ROUTER, SHAPES, ::call)

    fun testEachShapesCallUnderCompilePlugInit() = assertTies(routeTieCompileMode, SHAPES_ROUTER, SHAPES, ::call)

    fun testEachShapesArgumentsUnderRuntimePlugInit() = assertTies(routeTie, SHAPES_ROUTER, SHAPES, ::arguments)

    fun testEachShapesArgumentsUnderCompilePlugInit() = assertTies(routeTieCompileMode, SHAPES_ROUTER, SHAPES, ::arguments)

    fun testTheGeneratedRoutersCalls() = assertTies(routeTie, DEMO_ROUTER, DEMO, ::call)

    fun testTheGeneratedRoutersArguments() = assertTies(routeTie, DEMO_ROUTER, DEMO, ::arguments)

    fun testAPathsSegments() {
        val expected = """
            /: "", ""
            /users/settings/confirm-email/:token: "", "users", "settings", "confirm-email", "" token
            /a/:id/b/:tab: "", "a", "" id, "b", "" tab
            /a-:id: "", "a-" id
            /files/*rest: "", "files", "" *rest
            /f/pre*rest: "", "f", "pre" *rest
            /a\:b: "", "a:b"
            /a\*b: "", "a*b"
            /:_x: "", "" _x
            /:id/:id: "", "" id, "" id
        """.trimIndent()

        assertEquals(
            expected,
            expected.lines().joinToString("\n") { row ->
                val path = row.substringBefore(": ")

                "$path: " + RouteReader.segments(path).joinToString { segment ->
                    "\"${segment.literal}\"" + segment.name?.let { if (segment.glob) " *$it" else " $it" }.orEmpty()
                }
            },
        )
    }

    /** A router of many routes compiles, each route tied to its own call and its module and action to its arguments. */
    fun testEachOfManyRoutesIsTied() {
        val expected = (0 until MANY_TIED_ROUTES).joinToString("\n") { i ->
            val line = i + 3
            val module = 3 + "get \"/p$i/:id\", ".length

            "get /p$i/:id: call $line:3, module RouterFixture.C$i@$line:$module, action :index@$line:${module + "RouterFixture.C$i, ".length}"
        }

        assertTies(routeTie, MANY_TIED_ROUTER, expected) { it }
    }

    /**
     * A term a native makes, here the `true` of `is_atom/1`, ties to nothing outside its own route's call, though each
     * route's call makes one.
     */
    fun testATermANativeMakesTiesOnlyInsideItsRoutesCall() = assertCarry("/p1", "/p2") {
        """
            get /p1: call 6:3, module RouteTie.CarryController@6:14, action :p1@6:40; ties outside the call: none
            get /p2: call 7:3, module RouteTie.CarryController@7:14, action :p2@7:40; ties outside the call: none
        """
    }

    /**
     * A term a native answers that it didn't make keeps its own mark: `hd/1`'s answer that of `__MODULE__`, beside a
     * marked `:x`; and `Module.get_attribute/2`'s answer that of the node `Module.put_attribute/3` stored.
     */
    fun testATermANativePassesOnKeepsItsOwnMark() = assertCarry("/p3", "/p4") {
        """
            get /p3: call 8:3, module RouteTie.CarryController@8:14, action RouteTie.CarryRouter@8:44; ties outside the call: none
            get /p4: call 10:3, module RouteTie.CarryController@10:14, action :p4@9:49; ties outside the call: 9:49
        """
    }

    /** A term another file's code made ties to nothing in the router: `RouteTie.Action.p5/0`'s `:p5` is written there. */
    fun testATermAnotherFilesCodeMadeTiesToNothing() = assertCarry("/p5") {
        """
            get /p5: call 11:3, module RouteTie.CarryController@11:14, action :p5@none; ties outside the call: none
        """
    }

    /** Each term an accumulating attribute holds keeps the mark of the node its write stored. */
    fun testAnAccumulatedTermKeepsItsOwnMark() = assertCarry("/p6") {
        """
            get /p6: call 14:3, module RouteTie.CarryController@14:14, action :p6@13:16; ties outside the call: 13:16
        """
    }

    /** So does one beside a value a term can't hold, here a map with a float. */
    fun testAnAccumulatedTermBesideAHeldOneKeepsItsOwnMark() = assertCarry("/p8") {
        """
            get /p8: call 19:3, module RouteTie.CarryController@19:14, action :p8@18:16; ties outside the call: 18:16
        """
    }

    /** A route copied into another attribute keeps the call that wrote it to `@phoenix_routes`. */
    fun testARouteCopiedElsewhereKeepsItsCall() = assertCarry("/p7") {
        """
            get /p7: call 15:3, module RouteTie.CarryController@15:14, action :p7@15:40; ties outside the call: none
        """
    }

    /** A print in a router's body, before its `use` or in a macro it calls leaves every route known. */
    fun testARouterThatPrintsEndsAsElixirsCompileDoes() = assertEndsAsElixirsCompileDoes("routers/route_tie_printing_routers.ex")

    /**
     * Past a declined statement, the body of Phoenix's `add_resources`, an `fn` its `use` binds, runs with its `resource`
     * unknown, as no call has given it one, so a module that Elixir compiles stops there.
     */
    fun testAnFnAfterADeclinedStatementRunsWithUnknownParameters() {
        val compiled = routeTie.getOrThrow() ?: return
        val corpus = ExpanderProgress.setUp(project, module, testRootDisposable, compiled.project).also { corpus = it }
        val psi = corpus.psi(compiled.project, "routers/route_tie_declined_router.ex")

        assertEquals("an unknown value in #Unknown.singleton", expansion(ProjectModules(project), psi).modules.single().written?.declined)
    }

    /** Phoenix unquotes a pipeline's plugs, with their options, into the body of the function it defines for it. */
    fun testARouterWithAPlugOptionReadAtRunTimeEndsAsElixirsCompileDoes() =
        assertEndsAsElixirsCompileDoes("routers/route_tie_run_time_option_routers.ex")

    private fun assertEndsAsElixirsCompileDoes(path: String) {
        val compiled = routeTie.getOrThrow() ?: return
        val corpus = ExpanderProgress.setUp(project, module, testRootDisposable, compiled.project).also { corpus = it }
        val psi = corpus.psi(compiled.project, path)
        val routers = Regex("(?m)^defmodule (\\S+) do").findAll(corpus.read { psi.text }).map { it.groupValues[1] }.toList()
        val results = expansion(ProjectModules(project), psi).modules.associateBy { it.module }

        assertEquals(
            routers.joinToString("\n") { compiledByElixir(compiled.routers, it) },
            routers.joinToString("\n") { router -> results["Elixir.$router"]?.let { ended(router, it) } ?: "$router: no module" },
        )
    }

    /** A term a native makes ties to nothing outside the write that holds it, in a module whose code hasn't met it before. */
    fun testATermANativeMakesTiesOnlyInsideItsWrite() {
        val compiled = routeTie.getOrThrow() ?: return
        val (text, result) = expanded(compiled, CARRY_MODULE)

        val actual = result.attributes.effects.mapNotNull { logged ->
            val write = (logged.effect as? Effect.Write)?.takeIf { it.name in setOf("a", "b") } ?: return@mapNotNull null
            val tie = logged.tie!!

            "@${write.name}: call ${position(text, tie.call)}; ties outside the call: ${outside(tie, tie.call, text)}"
        }

        assertEquals(listOf("@a: call 4:3; ties outside the call: none", "@b: call 5:3; ties outside the call: none"), actual)
    }

    private fun assertCarry(vararg paths: String, expected: () -> String) {
        val compiled = routeTie.getOrThrow() ?: return
        val (text, result) = expanded(compiled, CARRY_ROUTER)

        val actual = RouteReader.routes(result)!!.reversed().filter { it.path in paths }.joinToString("\n") { route ->
            val tie = route.tie!!

            "${row(route, text)}; ties outside the call: ${outside(tie, tie.call, text)}"
        }

        assertEquals(expected().trimIndent(), actual)
    }

    /** [compiled]'s router at [path] read as [expected] holds it, each row as [projection] gives it. */
    private fun assertTies(compiled: Result<Compiled?>, path: String, expected: String, projection: (String) -> String) {
        val project = compiled.getOrThrow() ?: return
        val (text, result) = expanded(project, path)

        val actual = RouteReader.routes(result)!!.reversed().joinToString("\n") { projection(row(it, text)) }

        assertEquals(expected.trimIndent().lines().joinToString("\n", transform = projection), actual)
    }

    /** A [row]'s route and call. */
    private fun call(row: String): String = row.substringBefore(", module")

    /** A [row]'s route, module and action. */
    private fun arguments(row: String): String = row.substringBefore(": call") + ": " + row.substringAfter(", ")

    /** The text of the router at [path] in [compiled] and its module's expansion, which ends `Compiled`. */
    private fun expanded(compiled: Compiled, path: String): Pair<String, ExpansionResult> {
        val corpus = ExpanderProgress.setUp(project, module, testRootDisposable, compiled.project).also { corpus = it }
        val psi = corpus.psi(compiled.project, path)
        val result = expansion(ProjectModules(project), psi).modules.single()
        assertEquals(ExpansionResult.Ended.Compiled, result.ended)

        return corpus.read { psi.text } to result
    }

    private fun row(route: RouteReader.Route, text: String): String {
        val map = route.term as OtpErlangMap
        val verb = (map.get(OtpErlangAtom("verb")) as OtpErlangAtom).atomValue()

        return "$verb ${route.path}: call ${route.call?.let { position(text, it) } ?: "none"}, " +
            "module ${argument(route.module, text)}, action ${argument(route.action, text)}"
    }

    private fun argument(argument: RouteReader.Argument?, text: String): String =
        argument?.let { "${inspect(it.name)}@${it.origin?.let { origin -> position(text, origin) } ?: "none"}" } ?: "none"

    /** The origins of [tie]'s terms that lie outside [call], which no macro built. */
    private fun outside(tie: Tie, call: TextRange, text: String): String =
        tie.madeFrom.values
            .filter { !call.contains(it) }
            .map { position(text, it) }
            .distinct()
            .joinToString(" ")
            .ifEmpty { "none" }

    private fun position(text: String, range: TextRange): String =
        StringUtil.offsetToLineColumn(text, range.startOffset).let { "${it.line + 1}:${it.column + 1}" }

    private companion object {
        const val SHAPES_ROUTER = "routers/route_tie_shapes_router.ex"
        const val CARRY_ROUTER = "routers/route_tie_carry_router.ex"
        const val CARRY_MODULE = "lib/route_tie/carry.ex"
        const val DEMO_ROUTER = "lib/demo_web/router.ex"

        /** Each shape's route: its module and action at the nodes written in the router, none where a macro built them. */
        const val SHAPES = """
            get /verb: call 10:5, module RouteTie.PageController@10:18, action :verb@10:34
            * /any: call 11:5, module RouteTie.AnyController@11:23, action :any@11:38
            get /x: call 12:5, module RouteTie.X.Index@12:16, action :index@12:25
            get /: call 13:5, module RouteTie.HomeLive@13:15, action none
            get /users: call 14:5, module RouteTie.UserController@14:25, action :index@none
            get /users/:id/edit: call 14:5, module RouteTie.UserController@14:25, action :edit@none
            get /users/new: call 14:5, module RouteTie.UserController@14:25, action :new@none
            get /users/:id: call 14:5, module RouteTie.UserController@14:25, action :show@none
            post /users: call 14:5, module RouteTie.UserController@14:25, action :create@none
            patch /users/:id: call 14:5, module RouteTie.UserController@14:25, action :update@none
            put /users/:id: call 14:5, module RouteTie.UserController@14:25, action :update@none
            delete /users/:id: call 14:5, module RouteTie.UserController@14:25, action :delete@none
            get /items: call 15:5, module RouteTie.ItemController@15:25, action :index@none
            get /items/:id: call 15:5, module RouteTie.ItemController@15:25, action :show@none
            post /items: call 15:5, module RouteTie.ItemController@15:25, action :create@none
            patch /items/:id: call 15:5, module RouteTie.ItemController@15:25, action :update@none
            put /items/:id: call 15:5, module RouteTie.ItemController@15:25, action :update@none
            delete /items/:id: call 15:5, module RouteTie.ItemController@15:25, action :delete@none
            get /things: call 16:5, module RouteTie.ThingController@16:26, action :index@none
            get /things/:id: call 16:5, module RouteTie.ThingController@16:26, action :show@none
            get /account/edit: call 17:5, module RouteTie.AccountController@17:27, action :edit@none
            get /account/new: call 17:5, module RouteTie.AccountController@17:27, action :new@none
            get /account: call 17:5, module RouteTie.AccountController@17:27, action :show@none
            post /account: call 17:5, module RouteTie.AccountController@17:27, action :create@none
            patch /account: call 17:5, module RouteTie.AccountController@17:27, action :update@none
            put /account: call 17:5, module RouteTie.AccountController@17:27, action :update@none
            delete /account: call 17:5, module RouteTie.AccountController@17:27, action :delete@none
            get /authors/:id: call 19:5, module RouteTie.AuthorController@19:27, action :show@none
            get /authors/:author_id/posts: call 20:7, module RouteTie.PostController@20:27, action :index@none
            * /fwd: call 24:3, module Plug.Logger@24:19, action none
            get /b/c: call 28:7, module A.B.C@28:17, action :i@28:20
            get /kw/kw: call 33:5, module Kw.KwController@33:16, action :kw@33:30
            get /as/as: call 37:5, module As.AsController@37:16, action :as@37:30
            get /as/noalias: call 38:5, module NoAlias.Controller@38:21, action :noalias@38:41
            get /dev: call 42:5, module RouteTie.DevController@42:17, action :dev@42:41
            get /session: call 46:5, module RouteTie.SessionLive@46:22, action :show@46:44
            get /dashboard/css-:md5: call 49:3, module Phoenix.LiveDashboard.Assets@none, action :css@none
            get /dashboard/js-:md5: call 49:3, module Phoenix.LiveDashboard.Assets@none, action :js@none
            get /dashboard: call 49:3, module Phoenix.LiveDashboard.PageLive@none, action :home@none
            get /dashboard/:page: call 49:3, module Phoenix.LiveDashboard.PageLive@none, action :page@none
            get /dashboard/:node/:page: call 49:3, module Phoenix.LiveDashboard.PageLive@none, action :page@none
            get /a13: call 51:3, module RouteTie.C13@51:15, action :a@51:29
            get /b13: call 51:33, module RouteTie.C13@51:45, action :b@51:59
            get /for/one: call 54:5, module RouteTie.ForController@54:25, action :one@53:16
            get /for/two: call 54:5, module RouteTie.ForController@54:25, action :two@53:22
            get /lib/lib: call 57:3, module RouteTie.LibController@none, action :lib@none
            get /fn: call 59:13, module RouteTie.FnController@59:24, action :fn@59:47
            get /each: call 62:35, module RouteTie.EachController@62:45, action :each@62:70
            get /tops: call 64:3, module RouteTie.TopController@64:22, action :index@none
            get /outers: call 66:3, module RouteTie.OuterController@66:24, action :index@none
            get /outers/:outer_id/inners: call 67:5, module RouteTie.InnerController@67:26, action :index@none
            get /outers/:outer_id/inner: call 68:5, module RouteTie.InnerController@68:19, action :inner@68:45
            get /loops: call 73:7, module RouteTie.LoopController@73:23, action :index@none
            get /eaches: call 76:39, module RouteTie.EachesController@76:55, action :index@none
            get /blocked: call 79:8, module RouteTie.BlockedController@79:24, action :blocked@79:52
            get /deep: call 82:42, module RouteTie.DeepController@82:52, action :deep@82:68
            get /deeps: call 83:43, module RouteTie.DeepsController@83:59, action :index@none
            get /kept: call 86:21, module RouteTie.KeptController@86:34, action :kept@86:59
        """

        /** The generated router's routes, `live_dashboard`'s built inside its macro. */
        const val DEMO = """
            get /: call 23:5, module DemoWeb.PageController@23:14, action :home@23:30
            get /dev/dashboard/css-:md5: call 43:7, module Phoenix.LiveDashboard.Assets@none, action :css@none
            get /dev/dashboard/js-:md5: call 43:7, module Phoenix.LiveDashboard.Assets@none, action :js@none
            get /dev/dashboard: call 43:7, module Phoenix.LiveDashboard.PageLive@none, action :home@none
            get /dev/dashboard/:page: call 43:7, module Phoenix.LiveDashboard.PageLive@none, action :page@none
            get /dev/dashboard/:node/:page: call 43:7, module Phoenix.LiveDashboard.PageLive@none, action :page@none
            * /dev/mailbox: call 44:7, module Plug.Swoosh.MailboxPreview@44:27, action none
            get /users/settings: call 55:7, module DemoWeb.UserLive.Settings@55:31, action :edit@55:50
            get /users/settings/confirm-email/:token: call 56:7, module DemoWeb.UserLive.Settings@56:52, action :confirm_email@56:71
            post /users/update-password: call 59:5, module DemoWeb.UserSessionController@59:36, action :update_password@59:59
            get /users/register: call 67:7, module DemoWeb.UserLive.Registration@67:31, action :new@67:54
            get /users/log-in: call 68:7, module DemoWeb.UserLive.Login@68:29, action :new@68:45
            get /users/log-in/:token: call 69:7, module DemoWeb.UserLive.Confirmation@69:36, action :new@69:59
            post /users/log-in: call 72:5, module DemoWeb.UserSessionController@72:27, action :create@72:50
            delete /users/log-out: call 73:5, module DemoWeb.UserSessionController@73:30, action :delete@73:53
        """
    }
}
