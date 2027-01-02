package org.elixir_lang.code_insight.completion.contributor

import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderWarmUp
import org.elixir_lang.expander.ExpansionResult
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.PhoenixRouterFixture
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.psiLetGo
import org.elixir_lang.expander.utf8
import org.elixir_lang.model.psi.config.caret
import java.io.File

/**
 * Route paths offered inside `~p`, in the generated Phoenix project [PhoenixRouterFixture.demo]; on a leg other than its
 * lock's these tests assert nothing. `DemoWeb.RouteShapesRouter`, in its `routers/`, writes one route of each shape.
 */
class VerifiedRouteCompletionTest : LegSdkFixtureTestCase() {
    /** Every route of the generated router is offered at a `~p` of only `/`, each path once, as Elixir compiled them. */
    fun testTheGeneratedRoutersRoutesAreOffered() = assertTheGeneratedRoutersRoutesAreOfferedTo(":verified_routes")

    /** A LiveView reaches `Phoenix.VerifiedRoutes` through `html_helpers/0`, and is offered the router's routes as one that uses it directly is. */
    fun testALiveViewIsOfferedTheGeneratedRoutersRoutes() = assertTheGeneratedRoutersRoutesAreOfferedTo(":live_view")

    /** A LiveComponent is offered the generated router's routes. */
    fun testALiveComponentIsOfferedTheGeneratedRoutersRoutes() = assertTheGeneratedRoutersRoutesAreOfferedTo(":live_component")

    /** A controller is offered the generated router's routes. */
    fun testAControllerIsOfferedTheGeneratedRoutersRoutes() = assertTheGeneratedRoutersRoutesAreOfferedTo(":controller")

    /** The `~p` of a generated LiveView, in the demo's own file, is offered the router's routes under what precedes the caret. */
    fun testTheGeneratedLiveViewIsOfferedItsRoutes() {
        val compiled = demo() ?: return
        val row = Row("settings", "push_navigate(socket, to: ~p\"/users/<caret>settings\")", path = "$LIVE/settings.ex")

        assertEquals("settings: none\nsettings: offers ${userRoutes(compiled)}", coldThenWarm(row))
    }

    /** A `~p` in the `~H` of a generated LiveView is offered the router's routes under what precedes the caret. */
    fun testTheTildeHOfTheGeneratedLiveViewIsOfferedItsRoutes() {
        val compiled = demo() ?: return
        val row = Row("registration", "<.link navigate={~p\"/users/<caret>log-in\"}", path = "$LIVE/registration.ex")
        warm(row)

        assertEquals("registration: offers ${userRoutes(compiled)}", row(row))
    }

    /** A `~p` of only `/` in the `~H` of a written LiveView is offered every route of the generated router. */
    fun testATildePOfOnlyASlashInALiveViewsTildeHIsOfferedTheGeneratedRoutersRoutes() {
        val compiled = demo(
            "defmodule Caret do\n  use DemoWeb, :live_view\n  @debug_heex_annotations false\n\n  def render(assigns) do\n    ~H\"\"\"\n" +
                "    <.link navigate={~p\"/\"}>x</.link>\n    \"\"\"\n  end\nend\n",
        ) ?: return
        val row = Row("in ~H", "navigate={~p\"/<caret>\"}")
        warm(row)

        assertEquals("in ~H: offers ${routePaths(compiled).joinToString(" ")}", row(row))
    }

    /** What each place in and around a `~p` offers, and what accepting an offer leaves. */
    fun testEachPlaceOffersTheRoutesUnderItsPathSoFar() {
        demo() ?: return
        demoTemplate(HEEX, HEEX_CALLER)
        held(demoFile("lib/caller_html.ex", ownerText("CallerHTML", ROUTE_SHAPES_ROUTER, "caller.html")))
        warm(ROWS.first())

        val expected = """
            root: offers / /assets/css-:md5 /files/*path /mailbox /users/:id /users/:id/edit /users/:id/posts/:post_id /users/register
            under a segment: offers /users/:id /users/:id/edit /users/:id/posts/:post_id /users/register
            in a segment: inserted   def in_a_segment, do: ~p"/users/register<caret>"
            after an interpolation: offers /edit /posts/:post_id
            after an interpolation, static: accepted /edit   def after_interpolation(id), do: ~p"/users/#{id}/edit<caret>"
            after an interpolation, dynamic: accepted /posts/:post_id   def after_interpolation(id), do: ~p"/users/#{id}/posts/#{<caret>}"
            in a segment after an interpolation: inserted   def in_a_segment_after_interpolation(id), do: ~p"/users/#{id}/edit<caret>"
            inside an interpolation: inserted   def in_an_interpolation(user), do: ~p"/users/#{user<caret>}/"
            right after an interpolation: offers /edit /posts/:post_id
            a dynamic segment: accepted /users/:id   def under_a_segment, do: ~p"/users/#{<caret>}"
            a dynamic part of a segment: inserted   def dynamic_part, do: ~p"/assets/css-#{<caret>}"
            a glob: inserted   def glob, do: ~p"/files/#{<caret>}"
            a glob's whole route typed: none
            a forward: inserted   def forward, do: ~p"/mailbox<caret>"
            after a query: none
            single quotes: inserted   def single_quotes, do: ~p'/users/register<caret>'
            parentheses: inserted   def parentheses, do: ~p(/users/register<caret>)
            bars: inserted   def bars, do: ~p|/users/register<caret>|
            slashes, escaped: inserted   def slashes, do: ~p/\/users\/register<caret>/
            slashes, dynamic: accepted /posts/:post_id   def slashes_after_interpolation(id), do: ~p/\/users\/#{id}\/posts\/#{<caret>}/
            an escape of another delimiter's terminator: none
            after the sigil: none
            heredoc: inserted     /users/register<caret>
            heredoc, indented past its terminator: none
            another sigil: none
            a string: none
            in .heex, from the module that embeds it: offers /users/:id /users/:id/edit /users/:id/posts/:post_id /users/register
        """.trimIndent()
        val actual = ROWS.joinToString("\n", transform = ::row)

        assertEquals(expected, actual)
    }

    /** A `~p` whose closing delimiter isn't typed yet offers the routes too. */
    fun testAnUnfinishedSigil() {
        demo("defmodule Caret do\n  use Phoenix.VerifiedRoutes, router: DemoWeb.Router\n\n  def unfinished, do: ~p\"/users/re\nend\n") ?: return
        val row = Row("unfinished", "~p\"/users/re<caret>")
        warm(row)

        assertEquals("unfinished: inserted   def unfinished, do: ~p\"/users/register<caret>", row(row))
    }

    /** An escaped `:` is written as the character it stands for, and a glob after a prefix as both. */
    fun testAnEscapedColonAndAGlobAfterAPrefixAreWrittenAsTheyMatch() {
        demo("defmodule Caret do\n  use Phoenix.VerifiedRoutes, router: DemoWeb.EscapedRouter\n\n  def colon, do: ~p\"/a\"\n  def glob, do: ~p\"/f\"\nend\n")
            ?: return
        demoFile(
            "lib/escaped_router.ex",
            "defmodule DemoWeb.EscapedRouter do\n  use Phoenix.Router, helpers: false\n\n" +
                "  get \"/a\\\\:b\", DemoWeb.PageController, :a\n  get \"/f/pre*rest\", DemoWeb.PageController, :f\nend\n",
        )
        val colon = Row("an escaped colon", "~p\"/a<caret>\"")
        warm(colon)

        assertEquals(
            "an escaped colon: inserted   def colon, do: ~p\"/a:b<caret>\"\na glob after a prefix: inserted   def glob, do: ~p\"/f/pre#{<caret>}\"",
            "${row(colon)}\n${row(Row("a glob after a prefix", "~p\"/f<caret>\""))}",
        )
    }

    /**
     * A completion before the router's expansion is held offers nothing, so it runs no expansion of the router itself:
     * it warms the router in a read of its own, and the completion after that offers the routes.
     */
    fun testACompletionBeforeTheRouterIsHeldOffersNothingAndTheNextOffersItsRoutes() {
        demo() ?: return

        assertEquals("under a segment: none\nunder a segment: $SHAPES_ROUTES", coldThenWarm(ROWS[1]))
    }

    /** A router's routes, once warmed, are still offered after its PSI, which no editor shows, is collected. */
    fun testAWarmedRoutersRoutesAreOfferedAfterAGarbageCollection() {
        val compiled = demo() ?: return
        val row = ROWS[1]
        warm(row)

        assertTrue("the router's PSI is let go", psiLetGo(project, routerFile(compiled)))
        assertEquals("under a segment: $SHAPES_ROUTES", rowHeld(row))
    }

    /** A `~p` inside `~H` offers the routes of the router of the module holding the `~H`. */
    fun testATildePInsideTildeHOffersItsModulesRoutes() {
        demo() ?: return
        warm(ROWS[1])

        assertEquals("in ~H: $SHAPES_ROUTES", row(INJECTED))
    }

    /** A `~p` in an `<%= %>` tag inside `~H` offers its module's routes. */
    fun testATildePInATagInsideTildeHOffersItsModulesRoutes() {
        demo(inH(P_TAG)) ?: return
        val row = Row("in a tag in ~H", IN_P_TAG)
        warm(row)

        assertEquals("in a tag in ~H: $SHAPES_ROUTES", row(row))
    }

    /** A `~p` inside `~H` beside a tag whose text holds an operator offers its module's routes. */
    fun testATildePInsideTildeHBesideATagHoldingAnOperatorOffersItsModulesRoutes() {
        demo(inH(OPERATOR_TAG, LINK)) ?: return
        val row = Row("beside a tag in ~H", IN_LINK)
        warm(row)

        assertEquals("beside a tag in ~H: $SHAPES_ROUTES", row(row))
    }

    /** Inside `~H`, a completion before the router is held offers nothing and warms it, and the next offers its routes. */
    fun testATildePInsideTildeHBeforeTheRouterIsHeldOffersNothingAndTheNextOffersItsRoutes() {
        demo() ?: return

        assertEquals("in ~H: none\nin ~H: $SHAPES_ROUTES", coldThenWarm(INJECTED))
    }

    /** A `~H` outside any module has no module whose router a `~p` in it reads. */
    fun testATildePInsideTildeHOutsideAnyModuleOffersNothing() {
        demo() ?: return
        caller("import Phoenix.Component\n\n~H\"\"\"\n$IN_H_LINK\n\"\"\"\n", LOOSE)
        warm(ROWS[1])

        assertEquals("outside any module: none", row(Row("outside any module", IN_P, path = LOOSE)))
    }

    /** A documentation example is not compiled in the module whose `@doc` holds it, so a `~p` in it offers nothing. */
    fun testATildePInADocumentationExampleOffersNothing() {
        demo() ?: return
        caller(
            "defmodule Documented do\n  use Phoenix.VerifiedRoutes, router: $ROUTE_SHAPES_ROUTER, endpoint: DemoWeb.Endpoint\n\n" +
                "  @doc \"\"\"\n  An example:\n\n      ~p\"/users/h\"\n  \"\"\"\n  def documented, do: :ok\nend\n",
            LOOSE,
        )
        warm(ROWS[1])

        assertEquals("in a documentation example: none", row(Row("in a documentation example", IN_P, path = LOOSE)))
    }

    /**
     * A template whose owner was evaluated only as another file's dependency: the first completion offers nothing, and
     * expands nothing on its own thread, and the next offers the routes.
     */
    fun testATemplateWhoseOwnerIsColdOffersNothingAndTheNextOffersItsOwnersRoutes() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        owner("Owner", ROUTE_SHAPES_ROUTER, "owner")
        heldUser("Owner")

        val (cold, runs) = ProjectModules.getInstance(project).runs { warm(row) }
        val warm = row(row)

        assertEquals("$NAME: none\n$NAME: $SHAPES_ROUTES\nran: []", "$cold\n$warm\nran: $runs")
    }

    /** With the owner and its router both cold, one warm-up warms both, so the second completion offers the routes. */
    fun testATemplateWhoseOwnerAndRouterAreColdOffersItsRoutesSecond() = assertAnOwnedTemplateOffersItsRoutesSecond()

    /** A `~p` in an `<%= %>` tag of a template offers the routes of its owner's router, which compiles the tag. */
    fun testATildePInATagOfATemplateOffersItsOwnersRoutes() = assertAnOwnedTemplateOffersItsRoutesSecond("$P_TAG\n", IN_P_TAG)

    /** A `~p` in a template beside a tag whose text holds an operator offers the routes of its owner's router. */
    fun testATildePInATemplateBesideATagHoldingAnOperatorOffersItsOwnersRoutes() =
        assertAnOwnedTemplateOffersItsRoutesSecond("$OPERATOR_TAG\n$LINK\n", IN_LINK)

    /** Two templates whose owners share one cold router: the second warm-up finds the router held and expands it no more. */
    fun testTwoTemplatesWhoseOwnersShareAColdRouterExpandItOnce() {
        demo() ?: return
        val a = template("a")
        val b = template("b")
        owner("OwnerA", ROUTE_SHAPES_ROUTER, "a")
        owner("OwnerB", ROUTE_SHAPES_ROUTER, "b")
        heldUser("OwnerA", "OwnerB")

        warm(a)
        val first = routerHeld(b.path)
        warm(b)

        assertEquals("$NAME: $SHAPES_ROUTES\nthe router expanded once: true", "${row(b)}\nthe router expanded once: ${first != null && first === routerHeld(b.path)}")
    }

    /** An owner closed and its PSI let go has lost its expansion: the first completion warms it, and the next offers its routes. */
    fun testATemplateWhoseOwnersPsiIsLetGoOffersItsRoutesOnceWarmed() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        held(owner("Owner", ROUTE_SHAPES_ROUTER, "owner"))

        assertTrue("the owner's PSI is let go", letGo(file("lib/owner.ex")))

        assertEquals("$NAME: none\n$NAME: $SHAPES_ROUTES", coldThenWarm(row))
    }

    /** A template embedded by a module nested in another, each with its own `@router`, offers the inner one's routes. */
    fun testATemplateOfANestedModuleOffersTheInnerModulesRoutes() {
        demo() ?: return
        val row = template("inner")
        warm(ROWS[1])
        held(
            demoFile(
                "lib/outer.ex",
                """
                defmodule Outer do
                  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.Router

                  defmodule Inner do
                    use Phoenix.Component
                    use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: $ROUTE_SHAPES_ROUTER

                    embed_templates "inner/*"
                  end
                end
                """,
            )
        )

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    /** A template the first of a module's two definitions compiles, each with its own `@router`, offers the first one's routes. */
    fun testATemplateOfAModuleDefinedTwice() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        val second = "defmodule Owner do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.Router\nend\n"
        held(demoFile("lib/owner.ex", ownerText("Owner", ROUTE_SHAPES_ROUTER, "owner/*") + "\n" + second))

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    fun testATemplateTheFirstOfAModulesDefinitionsReadsOffersItsRoutes() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        val reads = listOf(ROUTE_SHAPES_ROUTER to "  @digest File.read!(Path.expand(\"owner/page.html.heex\", __DIR__))\n", "DemoWeb.Router" to "")
        val definitions = reads.joinToString("\n") { (router, read) ->
            "defmodule Owner do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: $router\n${read}end\n"
        }
        held(demoFile("lib/owner.ex", definitions))

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    /** The template was compiled, and its other names are read in that module's run. */
    fun testATemplateWhoseOwnersBodyRaisesBelowItOffersItsRoutes() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        held(demoFile("lib/owner.ex", ownerText("Owner", ROUTE_SHAPES_ROUTER, "owner/*").removeSuffix("end\n") + "  raise \"no\"\nend\n"))

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    /** A LiveView with no `render/1` compiles the template beside it, wherever in its file the LiveView is. */
    fun testALiveViewsOwnTemplateOffersItsRoutes() {
        val compiled = demo() ?: return
        val offered = listOf("" to "", "require Logger\n\n" to "", "defmodule Around do\n" to "end\n").mapIndexed { index, (before, after) ->
            val path = "lib/own$index.html.heex"
            demoTemplate(path, HEEX_CALLER)
            held(demoFile("lib/own$index.ex", "${before}defmodule Own$index do\n  use DemoWeb, :live_view\nend\n$after"))
            val row = Row(NAME, IN_P, path = path)
            withWarmUpsInTheBackground { row(row) }
            rowHeld(row)
        }

        assertEquals(List(3) { "$NAME: offers ${userRoutes(compiled)}" }, offered)
    }

    /**
     * An owner edited elsewhere: the first completion after the edit offers nothing and warms it again, and the next
     * offers the routes; once edited to embed the template no more, none.
     */
    fun testATemplateWhoseOwnerIsEditedIsWarmedAgain() {
        demo() ?: return
        val row = template("owner")
        warm(ROWS[1])
        held(owner("Owner", ROUTE_SHAPES_ROUTER, "owner"))
        val before = row(row)

        editOwner(ownerText("Owner", ROUTE_SHAPES_ROUTER, "owner/*") + "# edited\n")
        val edited = coldThenWarm(row)
        editOwner("defmodule Owner do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: $ROUTE_SHAPES_ROUTER\nend\n")
        val dropped = coldThenWarm(row)

        assertEquals(
            "$NAME: $SHAPES_ROUTES\n$NAME: none\n$NAME: $SHAPES_ROUTES\n$NAME: none\n$NAME: none",
            "$before\n$edited\n$dropped",
        )
    }

    /** A template no module compiles has no owner, so it offers nothing, and once that is known warms nothing. */
    fun testATemplateNoModuleCompilesOffersNothingAndWarmsNothing() {
        demo() ?: return
        val row = template("orphan")
        warm(ROWS[1])
        val searched = row(row)
        val warmUp = ExpanderWarmUp.getInstance(project)
        val pending = warmUp.pending

        val offered = rowHeld(row)

        assertEquals("$NAME: none\n$NAME: none\nwarmed: false", "$searched\n$offered\nwarmed: ${warmUp.pending !== pending}")
    }

    /** A template two modules embed, whose routers differ, offers neither's routes. */
    fun testATemplateTwoOwnersWithDifferentRoutersEmbedOffersNothing() {
        demo() ?: return
        val row = template("shared")
        warm(ROWS[1])
        held(owner("OwnerA", ROUTE_SHAPES_ROUTER, "shared"))
        held(owner("OwnerB", "DemoWeb.Router", "shared"))

        assertEquals("$NAME: none", row(row))
    }

    /** A module that only reads a template's text, whose router differs from its owner's, doesn't take the owner's routes away. */
    fun testATemplateAnotherModuleReadsOffersItsOwnersRoutes() {
        demo() ?: return
        val row = template("digested")
        warm(ROWS[1])
        held(owner("Digested", ROUTE_SHAPES_ROUTER, "digested"))
        held(
            demoFile(
                "lib/assets.ex",
                "defmodule Assets do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.Router\n\n" +
                    "  @digest File.read!(Path.expand(\"digested/page.html.heex\", __DIR__))\nend\n",
            )
        )

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    /** A template whose owner has no `@router` offers nothing. */
    fun testATemplateWhoseOwnerHasNoRouterOffersNothing() {
        demo() ?: return
        val row = template("bare")
        warm(ROWS[1])
        held(demoFile("lib/bare.ex", "defmodule Bare do\n  use Phoenix.Component\n\n  embed_templates \"bare/*\"\nend\n"))

        assertEquals("$NAME: none", row(row))
    }

    /** A template's owner and router, once warmed, still offer the routes after their PSI is collected. */
    fun testATemplatesWarmedOwnerOffersItsRoutesAfterAGarbageCollection() {
        val compiled = demo() ?: return
        val row = template("owner")
        owner("Owner", ROUTE_SHAPES_ROUTER, "owner")
        heldUser("Owner")
        warm(row)

        assertTrue("the owner's PSI is let go", psiLetGo(project, file("lib/owner.ex")))
        assertTrue("the router's PSI is let go", psiLetGo(project, routerFile(compiled)))
        assertEquals("$NAME: $SHAPES_ROUTES", rowHeld(row))
    }

    /** A route only a router's last complete run wrote, the raise since stopping before it, is not offered. */
    fun testARouteARaisedRouterNoLongerReachesIsNotOffered() {
        demo(SHAPES_CALLER.replace(ROUTE_SHAPES_ROUTER, "DemoWeb.EditedRouter")) ?: return
        val router = demoFile("lib/edited_router.ex", editedRouter(""))
        val row = ROWS[1]
        val complete = coldThenWarm(row)

        replace(FileDocumentManager.getInstance().getDocument(router.virtualFile)!!, editedRouter("  defoverridable nope: 0\n"))

        assertEquals(
            "under a segment: none\nunder a segment: offers /users/first /users/last /users/second\n" +
                "under a segment: none\nunder a segment: offers /users/first /users/second",
            "$complete\n${coldThenWarm(row)}",
        )
    }

    /** Phoenix unquotes a pipeline's plugs, with their options, into the function it defines for it: one not known leaves the routes known. */
    fun testARouterWithAPlugOptionReadAtRunTimeOffersItsRoutes() =
        assertEditedRoutersRoutesAreOffered(
            "  pipeline :browser do\n    plug Plug.RequestId, http_header: System.get_env(\"REQUEST_ID_HEADER\") || \"x-request-id\"\n  end\n\n",
        )

    fun testARouterThatPrintsOffersItsRoutes() = assertEditedRoutersRoutesAreOffered("  IO.puts(\"x\")\n")

    /** `DemoWeb.EditedRouter`, with [statement] before the last of its routes, offers each of them. */
    private fun assertEditedRoutersRoutesAreOffered(statement: String) {
        demo(SHAPES_CALLER.replace(ROUTE_SHAPES_ROUTER, "DemoWeb.EditedRouter")) ?: return
        demoFile("lib/edited_router.ex", editedRouter(statement))
        val root = ROWS.first()
        warm(root)

        assertEquals("root: offers /users/first /users/last /users/second", row(root))
    }

    /** With the expander off nothing is offered, as the route list is the expander's. */
    fun testWithTheExpanderOffNothingIsOffered() {
        demo(expander = false) ?: return

        assertEquals("root: none", row(ROWS.first()))
    }

    /**
     * In `path/3` and `url/3`, the routes are those of the router the call is given, and none where that isn't known; in
     * `path/2`, those of the module's `@router`.
     */
    fun testPathAndUrlOfferTheirOwnRoutersRoutes() {
        val compiled = demo() ?: return
        demoFile(GIVEN, GIVEN_ROUTER_CALLER)
        demoFile(RAISING, RAISING_CALLER)
        demoTemplate("lib/owner/page.html.heex", "<.link href={path(@conn, $ROUTE_SHAPES_ROUTER, ~p\"/users/h\")}>x</.link>\n")
        held(owner("Owner", "DemoWeb.Router", "owner"))
        val rows = listOf(
            Row("path/3", "path3(conn), do: path(conn, $ROUTE_SHAPES_ROUTER, ~p\"/users/<caret>\")", path = GIVEN),
            Row("path/2", "path(conn, ~p\"/users/<caret>\")", path = GIVEN),
            Row("url/3, an alias", "url(conn, Shapes, ~p\"/users/<caret>\")", path = GIVEN),
            Row("path/3, piped into", "conn |> path(Shapes, ~p\"/users/<caret>\")", path = GIVEN),
            Row("path/3, qualified", "VerifiedRoutes.path(conn, Shapes, ~p\"/users/<caret>\")", path = GIVEN),
            Row("another path/3", "Other.path(conn, Shapes, ~p\"/users/<caret>\")", path = GIVEN),
            Row("path/2 in a module that raises", "path(conn, ~p\"/users/<caret>\")", path = RAISING),
            Row("path/3, a variable", "path(conn, router, ~p\"/users/<caret>\")", path = RAISING),
            Row("path/3, below where the module's run ended", "path(conn, $ROUTE_SHAPES_ROUTER, ~p\"/users/<caret>\")", path = RAISING),
            Row("path/3 in ~H", "href={path(@conn, Shapes, ~p\"/users/<caret>h\")}", path = GIVEN),
            Row("path/3 in .heex", "~p\"/users/<caret>h\"", path = "lib/owner/page.html.heex"),
        )
        rows.take(2).forEach { withWarmUpsInTheBackground { row(it) } }

        val own = "offers ${userRoutes(compiled)}"
        assertEquals(
            """
            path/3: $SHAPES_ROUTES
            path/2: $own
            url/3, an alias: $SHAPES_ROUTES
            path/3, piped into: $SHAPES_ROUTES
            path/3, qualified: $SHAPES_ROUTES
            another path/3: $own
            path/2 in a module that raises: $own
            path/3, a variable: none
            path/3, below where the module's run ended: $SHAPES_ROUTES
            path/3 in ~H: $SHAPES_ROUTES
            path/3 in .heex: $SHAPES_ROUTES
            """.trimIndent(),
            rows.joinToString("\n", transform = ::row),
        )
    }

    /** A written segment stands for a dynamic part, as Phoenix matches it, and an offer after it keeps it. */
    fun testATypedSegmentStandsForADynamicOne() = assertOffered(
        """
        under a typed segment: offers /events/1/edit /events/1/guests/:guest_id
        in a segment under it: inserted   def path1, do: ~p"/events/1/edit<caret>"
        in a typed segment: none
        under one a written segment takes too: offers /events/new/done /events/new/edit /events/new/guests/:guest_id
        """,
        "under a typed segment" to "/events/1/<caret>",
        "in a segment under it" to "/events/1/ed<caret>",
        "in a typed segment" to "/events/1<caret>",
        "under one a written segment takes too" to "/events/new/<caret>",
    )

    /** Phoenix warns about an interpolation where a route writes a segment, so nothing under that segment is offered. */
    fun testAnInterpolationStandsForNoWrittenSegment() = assertOffered(
        "after an interpolation: offers /edit /guests/:guest_id",
        "after an interpolation" to "/events/#{id}/<caret>",
    )

    /** Each of `path_prefixes:` stands for the first segment of a route that isn't typed. */
    fun testPathPrefixesStandForTheFirstSegments() = assertOffered(
        """
        root: offers / /rooms /rooms/:id
        under a segment: inserted   def path1, do: ~p"/rooms/#{<caret>}"
        """,
        "root" to "/<caret>",
        "under a segment" to "/rooms/<caret>",
        options = ", path_prefixes: [{Atom, :to_string, [:en]}]",
        router = LOCALE_ROUTER,
    )

    /** What was typed before the caret's segment stays as it is written, its escapes included. */
    fun testATypedSegmentIsKeptAsWritten() = assertOffered(
        """
        a typed colon: accepted /events/a:b/edit   def path0, do: ~p"/events/a:b/edit<caret>"
        escaped slashes: accepted /events/a:b/edit   def path1, do: ~p/\/events\/a:b\/edit<caret>/
        right after an interpolation: accepted /edit   def path2(id), do: ~p"/events/#{id}/edit<caret>"
        a new slash to escape: accepted /edit   def path3(id), do: ~p/\/events\/#{id}\/edit<caret>/
        nothing typed between slashes: accepted /events/new/done   def path4, do: ~p/\/events\/new\/done<caret>/
        """,
        "a typed colon" to "/events/a:b/<caret>",
        "escaped slashes" to "~p/\\/events\\/a:b\\/<caret>/",
        "right after an interpolation" to "/events/#{id}<caret>",
        "a new slash to escape" to "~p/\\/events\\/#{id}<caret>/",
        "nothing typed between slashes" to "~p/<caret>/",
        accept = listOf("/events/a:b/edit", "/events/a:b/edit", "/edit", "/edit", "/events/new/done"),
    )

    fun testATypedSegmentHoldingAnEscapeIsReplacedWhole() = assertOffered(
        """an escaped end: inserted   def path0, do: ~p{/a/{c\}d<caret>}""",
        "an escaped end" to "~p{/a/{c\\}<caret>}",
        router = """
            defmodule DemoWeb.EventsRouter do
              use Phoenix.Router, helpers: false

              get "/a/{c}d", DemoWeb.PageController, :c
            end
        """,
    )

    /** Each caret's path keeps the segments before the caret's, as it writes them. */
    fun testAnOfferIsWrittenAtEachCaret() = assertAcceptedAtEachCaret(
        listOf("~p\"/events/1/ed\"", "~p\"/events/20/ed\"", "~p/\\/events\\/3\\/ed/", "~p\"/events/#{id}/ed\""),
        listOf("~p/\\/events\\/4\\/ed/", "~p/\\/events\\/50\\/ed/", "~p\"/events/6/ed\""),
    ) { it.replace("ed", "edit") }

    /** What is typed next goes in each path's own interpolation. */
    fun testAnOfferIsEscapedForEachCaretsSigil() = assertAcceptedAtEachCaret(
        listOf("~p\"/events/1/gu\"", "~p/\\/events\\/2\\/gu/", "~p/\\/events\\/#{id}\\/gu/"),
        listOf("~p/\\/events\\/3\\/gu/", "~p\"/events/4/gu\"", "~p|/events/5/gu|"),
        typed = "id",
    ) { it.replace("gu", if (it.startsWith("~p/")) "guests\\/#{id}" else "guests/#{id}") }

    /**
     * With a caret at the end of each path of a group, the first group's first being `~p"/events/1/..."`, the one offer is
     * accepted, then [typed] is typed: each path then reads as [accepted] gives it.
     */
    private fun assertAcceptedAtEachCaret(vararg groups: List<String>, typed: String = "", accepted: (String) -> String) {
        phoenixDemo() ?: return
        enableExpander(myFixture.testRootDisposable)
        var expected =
            "defmodule Caret do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.EventsRouter\n\n" +
                "  def paths(id), do: [${groups.asList().flatten().joinToString()}]\nend\n"
        caller(expected)
        demoFile("lib/events_router.ex", EVENTS_ROUTER)
        warm(Row("the first", "[${groups.first().first().dropLast(1)}<caret>\""))

        myFixture.openFileInEditor(file(CALLER))
        val editor = myFixture.editor
        for (group in groups) {
            val carets = group.map { editor.document.text.indexOf(it) + it.length - 1 }
            editor.caretModel.moveToOffset(carets.first())
            carets.drop(1).forEach { editor.caretModel.addCaret(editor.offsetToVisualPosition(it), false) }
            assertEquals(group.size, editor.caretModel.caretCount)
            assertNull("the one offer is inserted", myFixture.completeBasic())
            if (typed.isNotEmpty()) myFixture.type(typed)
            editor.caretModel.removeSecondaryCarets()

            expected = group.fold(expected) { text, sigil -> text.replace(sigil, accepted(sigil)) }
            assertEquals(expected.trimEnd(), editor.document.text.trimEnd())
        }
    }

    fun testARouteThatWarnsIsLeftOut() =
        assertOffered("under a segment: inserted   def path0, do: ~p\"/old/half<caret>\"", "under a segment" to "/old/<caret>")

    fun testAnEarlierRouteDecidesWhetherAPathWarns() = assertOffered(
        """
        an earlier route warns: none
        a later route warns: offers /new/:id /new/now
        """,
        "an earlier route warns" to "/old/<caret>",
        "a later route warns" to "/new/<caret>",
        router = """
            defmodule DemoWeb.EventsRouter do
              use Phoenix.Router, helpers: false

              get "/old/:id", DemoWeb.PageController, :warned, warn_on_verify: true
              get "/old/now", DemoWeb.PageController, :checked
              get "/new/:id", DemoWeb.PageController, :checked
              get "/new/now", DemoWeb.PageController, :warned, warn_on_verify: true
            end
        """,
    )

    /** Phoenix checks a `~p`'s path up to its first `#` or `?`, and `#{` opens an interpolation there. */
    fun testAPathHoldingAHashOrAQuestionMarkIsLeftOut() = assertOffered(
        "root: offers /a /a/b /a/{c}",
        "root" to "/<caret>",
        router = """
            defmodule DemoWeb.EventsRouter do
              use Phoenix.Router, helpers: false

              get "/a/b", DemoWeb.PageController, :b
              get "/a/{c}", DemoWeb.PageController, :c
              get "/a", DemoWeb.PageController, :a
              get "/a#f", DemoWeb.PageController, :f
              get "/g?h", DemoWeb.PageController, :h
              get "/a\#{d", DemoWeb.PageController, :d
              get "/a\#{d}/e", DemoWeb.PageController, :e
            end
        """,
    )

    /** A template two modules with one router embed is offered its routes, though their `path_prefixes:` differ. */
    fun testATemplateOfTwoModulesWithDifferentPrefixes() {
        demo() ?: return
        val row = template("shared")
        warm(ROWS[1])
        held(owner("OwnerA", ROUTE_SHAPES_ROUTER, "shared"))
        held(owner("OwnerB", "$ROUTE_SHAPES_ROUTER, path_prefixes: [{Atom, :to_string, [:en]}]", "shared"))

        assertEquals("$NAME: $SHAPES_ROUTES", row(row))
    }

    /** Whose `path/3` a template calls isn't known where two modules compile it, so neither is the router it gives. */
    fun testPathWithARouterInATemplateOfTwoModules() {
        demo() ?: return
        val calls = listOf("{path", "VerifiedRoutes.path")
        demoTemplate(
            "lib/shared/page.html.heex",
            "<.link href={path(@conn, DemoWeb.Router, ~p\"/users/h\")}>x</.link>\n" +
                "<.link href={VerifiedRoutes.path(@conn, DemoWeb.Router, ~p\"/users/h\")}>x</.link>\n",
        )
        warm(ROWS[1])
        for (name in listOf("OwnerA", "OwnerB")) {
            val owner = ownerText(name, ROUTE_SHAPES_ROUTER, "shared/*").replace("  embed", "  alias Phoenix.VerifiedRoutes\n  embed")
            held(demoFile("lib/${name.lowercase()}.ex", owner))
        }

        assertEquals(
            calls.joinToString("\n") { "$it: none" },
            calls.joinToString("\n") { row(Row(it, "$it(@conn, DemoWeb.Router, ~p\"/users/<caret>h\"", path = "lib/shared/page.html.heex")) },
        )
    }

    /** What each of [places], a name and a path with the caret marked, offers in a module of `DemoWeb.EventsRouter`'s, or leaves once [accept]'s is accepted. */
    private fun assertOffered(expected: String, vararg places: Pair<String, String>, options: String = "", router: String = EVENTS_ROUTER, accept: List<String> = emptyList()) {
        val sigils = places.map { (_, path) -> if (path.startsWith("~p")) path else "~p\"$path\"" }
        val paths = sigils.withIndex().joinToString("") { (index, sigil) ->
            "  def path$index${if ("#{id}" in sigil) "(id)" else ""}, do: ${sigil.replace("<caret>", "")}\n"
        }
        phoenixDemo() ?: return
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Caret do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.EventsRouter$options\n\n${paths}end\n")
        demoFile("lib/events_router.ex", router)
        val rows = places.withIndex().map { (index, place) -> Row(place.first, "do: ${sigils[index]}", accept.getOrNull(index)) }
        warm(rows.first())

        assertEquals(expected.trimIndent(), rows.joinToString("\n", transform = ::row))
    }

    /** What [row] offers before what it asks is held, once the warm-up this completion starts has finished, and the re-read it queued. */
    private fun warm(row: Row): String {
        val warmUp = ExpanderWarmUp.getInstance(project)
        val before = warmUp.pending

        return withWarmUpsInTheBackground { row(row) }.also { assertNotSame("no completion started a warm-up", before, warmUp.pending) }
    }

    /** The caller, a module with `use DemoWeb, [use]`, is offered every route of the generated router at a `~p` of only `/`. */
    private fun assertTheGeneratedRoutersRoutesAreOfferedTo(use: String) {
        val compiled = demo("defmodule Caret do\n  use DemoWeb, $use\n\n  def root, do: ~p\"/\"\nend\n") ?: return
        val root = ROWS.first()
        warm(root)

        assertEquals("root: offers ${routePaths(compiled).joinToString(" ")}", row(root))
    }

    /** The paths of the generated router's routes, each once, sorted, as Elixir compiled them. */
    private fun routePaths(compiled: PhoenixRouterFixture.Compiled): List<String> =
        PhoenixRouterFixture.routesOf(compiled.routers, "DemoWeb.Router")
            .map { utf8((it as OtpErlangTuple).elementAt(1)) }
            .distinct()
            .sorted()

    private fun userRoutes(compiled: PhoenixRouterFixture.Compiled): String =
        routePaths(compiled).filter { it.startsWith("/users/") }.joinToString(" ")

    /** [demoWithRouters], [text] as the [CALLER]. */
    private fun demo(text: String = SHAPES_CALLER, expander: Boolean = true): PhoenixRouterFixture.Compiled? =
        demoWithRouters(expander)?.also { caller(text) }

    /**
     * A place in the [CALLER], marked by [Row.marked]: what completion offers there, sorted, or the line it leaves once it
     * inserted its one offer or [Row.accept], with the caret marked. The file is put back, and saved, after.
     */
    private fun row(row: Row): String {
        myFixture.caret(file(row.path), row.marked)
        val document = myFixture.editor.document
        val original = document.text

        try {
            val items = myFixture.completeBasic()
            val accepted = items?.firstOrNull { shown(it) == row.accept }

            return "${row.name}: " + when {
                items == null -> "inserted ${caretLine()}"
                accepted != null -> {
                    myFixture.lookup.currentItem = accepted
                    myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
                    "accepted ${row.accept} ${caretLine()}"
                }
                items.isEmpty() -> "none"
                else -> "offers ${items.mapNotNull(::shown).sorted().joinToString(" ")}"
            }
        } finally {
            LookupManager.hideActiveLookup(project)
            replace(document, original)
        }
    }

    /** The text the list shows for [item]. */
    private fun shown(item: LookupElement): String? = LookupElementPresentation.renderElement(item).itemText

    /** [SHAPES_CALLER] with [lines] after the link in `in_h`'s `~H`. */
    private fun inH(vararg lines: String): String =
        SHAPES_CALLER.replace(IN_H_LINK, (listOf(IN_H_LINK) + lines).joinToString("\n                "))

    /** [marked] in `lib/owner/page.html.heex` holding [text], whose owner and router are cold, offers its routes second. */
    private fun assertAnOwnedTemplateOffersItsRoutesSecond(text: String = HEEX_CALLER, marked: String = IN_P) {
        demo() ?: return
        val row = template("owner", text, marked)
        owner("Owner", ROUTE_SHAPES_ROUTER, "owner")
        heldUser("Owner")

        assertEquals("$NAME: none\n$NAME: $SHAPES_ROUTES", coldThenWarm(row))
    }

    private fun owner(name: String, router: String, dir: String): PsiFile = demoFile("lib/${name.lowercase()}.ex", ownerText(name, router, "$dir/*"))

    /** Module [name], naming [router] in `@router`, which embeds the templates [templates] matches. */
    private fun ownerText(name: String, router: String, templates: String): String =
        "defmodule $name do\n  use Phoenix.Component\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: $router\n\n  embed_templates \"$templates\"\nend\n"

    /** `DemoWeb.EditedRouter`, with [statement] before the last of its routes. */
    private fun editedRouter(statement: String): String =
        "defmodule DemoWeb.EditedRouter do\n  use Phoenix.Router, helpers: false\n\n" +
            "  get \"/users/first\", DemoWeb.PageController, :first\n  get \"/users/second\", DemoWeb.PageController, :second\n" +
            "$statement  get \"/users/last\", DemoWeb.PageController, :last\nend\n"

    /** `lib/owner_user.ex`'s `OwnerUser`, held, requiring each of [required], which its run evaluates as dependencies. */
    private fun heldUser(vararg required: String) {
        held(demoFile("lib/owner_user.ex", "defmodule OwnerUser do\n${required.joinToString("") { "  require $it\n" }}end\n"))
    }

    /**
     * What [row] offers before what it asks is held, as [warm] gives it, and then once warmed. The warm-up [warm] starts
     * can end while completion is still asking, so a first offer equal to the warmed one reads as none.
     */
    private fun coldThenWarm(row: Row): String {
        val cold = warm(row)
        val warmed = rowHeld(row)

        return "${if (cold == warmed) "${row.name}: none" else cold}\n$warmed"
    }

    /** What [row] offers from what is held, with any warm-up it starts left to the background rather than run inline. */
    private fun rowHeld(row: Row): String = ExpanderWarmUp.getInstance(project).asynchronous { row(row) }

    private fun routerFile(compiled: PhoenixRouterFixture.Compiled): VirtualFile =
        LocalFileSystem.getInstance().findFileByIoFile(File(compiled.project, "routers/route_shapes_router.ex"))!!

    /** The row of [marked] in `lib/[dir]/page.html.heex`, which this adds holding [text]. */
    private fun template(dir: String, text: String = HEEX_CALLER, marked: String = IN_P): Row {
        val path = "lib/$dir/page.html.heex"
        demoTemplate(path, text)

        return Row(NAME, marked, path = path)
    }

    /** `lib/owner.ex`'s text replaced by [text], committed and saved, as an edit in another editor leaves it. */
    private fun editOwner(text: String) {
        replace(FileDocumentManager.getInstance().getDocument(file("lib/owner.ex"))!!, text)
    }

    /** [document]'s text replaced by [text], committed and saved. */
    private fun replace(document: Document, text: String) {
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        FileDocumentManager.getInstance().saveDocument(document)
    }

    /** `DemoWeb.RouteShapesRouter`'s expansion as it is held for the file at [path], `null` where it isn't. */
    private fun routerHeld(path: String): ExpansionResult? =
        read {
            val psi = PsiManager.getInstance(project)
            val asker = psi.findFile(file(path))!!

            (ProjectModules.getInstance(project).locateHeld(asker, "Elixir.$ROUTE_SHAPES_ROUTER", inputs(psi.findFile(file(CALLER))!!)) as? ProjectModules.Located.Source)?.result
        }

    /** The caret's line, with `<caret>` where the caret is. */
    private fun caretLine(): String {
        val document = myFixture.editor.document
        val offset = myFixture.editor.caretModel.offset
        val line = document.getLineNumber(offset)
        val start = document.getLineStartOffset(line)
        val text = document.getText(TextRange(start, document.getLineEndOffset(line)))

        return text.substring(0, offset - start) + "<caret>" + text.substring(offset - start)
    }

    /**
     * @property accept the offer to accept, `null` to show what is offered
     * @property path the file [marked] is in
     */
    private class Row(val name: String, val marked: String, val accept: String? = null, val path: String = CALLER)

    private companion object {
        const val HEEX = "lib/caller.html.heex"
        const val IN_H_LINK = "<.link href={~p\"/users/h\"}>x</.link>"
        const val HEEX_CALLER = "$IN_H_LINK\n"
        const val IN_P = "~p\"/users/<caret>h\""
        const val P_TAG = "<%= ~p\"/users/\" %>"
        const val IN_P_TAG = "<%= ~p\"/users/<caret>\" %>"
        const val OPERATOR_TAG = "<%= if @a && @b do %>x<% end %>"
        const val LINK = "<.link href={~p\"/users/\"}>x</.link>"
        const val IN_LINK = "{~p\"/users/<caret>\"}"
        const val LOOSE = "lib/loose.ex"
        const val GIVEN = "lib/given.ex"
        const val RAISING = "lib/raising.ex"
        const val LIVE = "lib/demo_web/live/user_live"
        const val NAME = "in .heex"
        const val ROUTE_SHAPES_ROUTER = "DemoWeb.RouteShapesRouter"
        const val SHAPES_ROUTES = "offers /users/:id /users/:id/edit /users/:id/posts/:post_id /users/register"
        val INJECTED = Row("in ~H", IN_P)

        const val SHAPES_CALLER = """
            defmodule Caret do
              use Phoenix.VerifiedRoutes, router: DemoWeb.RouteShapesRouter
              import Phoenix.Component

              def root, do: ~p"/"
              def under_a_segment, do: ~p"/users/"
              def in_a_segment, do: ~p"/users/re"
              def after_interpolation(id), do: ~p"/users/#{id}/"
              def in_a_segment_after_interpolation(id), do: ~p"/users/#{id}/ed"
              def in_an_interpolation(user), do: ~p"/users/#{user}/"
              def right_after_interpolation(id), do: ~p"/users/#{id}"
              def dynamic_part, do: ~p"/assets/c"
              def glob, do: ~p"/fi"
              def whole_glob(path), do: ~p"/files/#{path}"
              def forward, do: ~p"/ma"
              def after_a_query, do: ~p"/users?"
              def single_quotes, do: ~p'/users/re'
              def parentheses, do: ~p(/users/re)
              def bars, do: ~p|/users/re|
              def slashes, do: ~p/\/users\/re/
              def slashes_after_interpolation(id), do: ~p/\/users\/#{id}\//
              def escaped_slash, do: ~p"/users\/re"
              def after_the_sigil, do: ~p"/users/re"

              def heredoc do
                ~p""${'"'}
                /users/re
                ""${'"'}
              end

              def heredoc_indented do
                ~p""${'"'}
                  /users/re
                ""${'"'}
              end

              def another_sigil, do: ~s"/users/"
              def a_string, do: "/users/x"

              def in_h(assigns) do
                ~H""${'"'}
                $IN_H_LINK
                ""${'"'}
              end
            end
        """

        const val GIVEN_ROUTER_CALLER = """
            defmodule Other do
              def path(_conn, _router, path), do: path
            end

            defmodule Given do
              use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.Router
              import Phoenix.Component
              alias DemoWeb.RouteShapesRouter, as: Shapes

              def path3(conn), do: path(conn, DemoWeb.RouteShapesRouter, ~p"/users/")
              def path2(conn), do: path(conn, ~p"/users/")
              def url3(conn), do: url(conn, Shapes, ~p"/users/")
              def piped(conn), do: conn |> path(Shapes, ~p"/users/")
              def qualified(conn), do: Phoenix.VerifiedRoutes.path(conn, Shapes, ~p"/users/")
              def another(conn), do: Other.path(conn, Shapes, ~p"/users/")

              def in_h(assigns) do
                ~H""${'"'}
                <.link href={path(@conn, Shapes, ~p"/users/h")}>x</.link>
                ""${'"'}
              end
            end
        """

        const val RAISING_CALLER = """
            defmodule Raising do
              use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.Router

              def above(conn), do: path(conn, ~p"/users/")
              def variable(conn, router), do: path(conn, router, ~p"/users/")
              raise "no"
              def below(conn), do: path(conn, DemoWeb.RouteShapesRouter, ~p"/users/")
            end
        """

        const val EVENTS_ROUTER = """
            defmodule DemoWeb.EventsRouter do
              use Phoenix.Router, helpers: false

              get "/events/new/done", DemoWeb.PageController, :done
              get "/events/:id/edit", DemoWeb.PageController, :edit
              get "/events/:id/guests/:guest_id", DemoWeb.PageController, :guest
              get "/old/warned", DemoWeb.PageController, :warned, warn_on_verify: true
              get "/old/half", DemoWeb.PageController, :checked
              post "/old/half", DemoWeb.PageController, :warned, warn_on_verify: true
            end
        """

        /** Each route under a locale, which `path_prefixes:` writes. */
        const val LOCALE_ROUTER = """
            defmodule DemoWeb.EventsRouter do
              use Phoenix.Router, helpers: false

              get "/:locale", DemoWeb.PageController, :home
              get "/:locale/rooms", DemoWeb.PageController, :rooms
              get "/:locale/rooms/:id", DemoWeb.PageController, :room
            end
        """

        val ROWS = listOf(
            Row("root", "root, do: ~p\"/<caret>\""),
            Row("under a segment", "under_a_segment, do: ~p\"/users/<caret>\""),
            Row("in a segment", "in_a_segment, do: ~p\"/users/re<caret>\""),
            Row("after an interpolation", "after_interpolation(id), do: ~p\"/users/#{id}/<caret>\""),
            Row("after an interpolation, static", "after_interpolation(id), do: ~p\"/users/#{id}/<caret>\"", "/edit"),
            Row("after an interpolation, dynamic", "after_interpolation(id), do: ~p\"/users/#{id}/<caret>\"", "/posts/:post_id"),
            Row("in a segment after an interpolation", "do: ~p\"/users/#{id}/ed<caret>\""),
            Row("inside an interpolation", "~p\"/users/#{user<caret>}/\""),
            Row("right after an interpolation", "~p\"/users/#{id}<caret>\""),
            Row("a dynamic segment", "under_a_segment, do: ~p\"/users/<caret>\"", "/users/:id"),
            Row("a dynamic part of a segment", "~p\"/assets/c<caret>\""),
            Row("a glob", "~p\"/fi<caret>\""),
            Row("a glob's whole route typed", "~p\"/files/#{path}<caret>\""),
            Row("a forward", "~p\"/ma<caret>\""),
            Row("after a query", "~p\"/users?<caret>\""),
            Row("single quotes", "~p'/users/re<caret>'"),
            Row("parentheses", "~p(/users/re<caret>)"),
            Row("bars", "~p|/users/re<caret>|"),
            Row("slashes, escaped", "~p/\\/users\\/re<caret>/"),
            Row("slashes, dynamic", "~p/\\/users\\/#{id}\\/<caret>/", "/posts/:post_id"),
            Row("an escape of another delimiter's terminator", "~p\"/users\\/re<caret>\""),
            Row("after the sigil", "after_the_sigil, do: ~p\"/users/re\"<caret>"),
            Row("heredoc", "\n    /users/re<caret>\n"),
            Row("heredoc, indented past its terminator", "      /users/re<caret>\n"),
            Row("another sigil", "~s\"/users/<caret>\""),
            Row("a string", "\"/users/<caret>x\""),
            Row("in .heex, from the module that embeds it", IN_P, path = HEEX),
        )
    }
}
