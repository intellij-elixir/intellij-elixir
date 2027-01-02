package org.elixir_lang.model.psi.route

import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderWarmUp
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.edit
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.Sigil

/** Where Go to Declaration on a `~p` path lands, in the generated Phoenix project. */
class VerifiedRouteReferenceTest : RouteReferenceTestCase() {
    fun testAPathGoesToItsRoute() {
        goRouter() ?: return
        caller(
            """
            defmodule Go do
              use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter

              def root, do: ~p"/"
              def get, do: ~p"/about"
              def live, do: ~p"/books"
              def resources, do: ~p"/authors"
              def resource(author), do: ~p"/authors/#{author}"
              def dynamic(id), do: ~p"/users/#{id}"
              def pieces(id), do: ~p"/users/#{id}/edit?return_to=show"
              def glob, do: ~p"/files/a/b"
              def forward, do: ~p"/mailbox/1"
              def dynamic_first, do: ~p"/users/register"
              def static_first, do: ~p"/early/register"
              def apart, do: ~p"/apart"
              def half, do: ~p"/half"
              def named, do: ~p"/named/1"
              def deep, do: ~p"/deep/a"
            end
            """,
        )
        caller("defmodule NoEndpoint do\n  use Phoenix.VerifiedRoutes, router: DemoWeb.GoRouter\n\n  def get, do: ~p\"/about\"\nend\n", "lib/no_endpoint.ex")

        assertRows(
            """
            root, do: ~p"<caret>/": get "/"
            get, do: ~p"/ab<caret>out": get "/about"
            ~p"/bo<caret>oks": live "/books"
            resources, do: ~p"/auth<caret>ors": resources "/authors"
            ~p"/auth<caret>ors/#{author}": resources "/authors"
            dynamic(id), do: ~p"/us<caret>ers/#{id}": get "/users/:id"
            pieces(id), do: ~p"/us<caret>ers/#{id}: get "/users/:id/edit"
            ~p"/users/#{id}/ed<caret>it?: get "/users/:id/edit"
            ~p"/files/a/<caret>b": get "/files/*path"
            ~p"/mail<caret>box/1": forward "/mailbox"
            ~p"/users/reg<caret>ister": get "/users/:id"
            ~p"/early/reg<caret>ister": get "/early/register"
            ~p"/ap<caret>art": get "/apart", put "/apart"
            ~p"/ha<caret>lf": get "/half", post "/half"
            ~p"/na<caret>med/1": get "/named/:id", put "/named/:slug"
            ~p"/de<caret>ep/a": get "/deep/*rest"
            """,
        ) { routesAt(CALLER, it) }
        assertEquals("get \"/about\"", routesAt("lib/no_endpoint.ex", "~p\"/ab<caret>out\""))
    }

    fun testAPathInATemplateGoesToItsRoute() {
        goRouter() ?: return
        val links = "<.link href={~p\"/about\"}>x</.link>\n<.link href={~p\"/users/#{@id}\"}>x</.link>\n"
        demoTemplate("lib/go_html/page.html.heex", links)
        held(
            demoFile(
                "lib/go_html.ex",
                "defmodule GoHTML do\n  use Phoenix.Component\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter\n\n" +
                    "  embed_templates \"go_html/*\"\n\n" +
                    "  def link_to(assigns) do\n    ~H\"\"\"\n    ${links.replace("\n<", "\n    <").trimEnd()}\n    \"\"\"\n  end\nend\n",
            ),
        )

        val expected = """
            {~p"/ab<caret>out"}: get "/about"
            {~p"/us<caret>ers/#{@id}"}: get "/users/:id"
        """
        withWarmUpsInTheBackground { routesAt("lib/go_html.ex", "{~p\"/ab<caret>out\"}") }
        assertRows(expected) { routesAt("lib/go_html.ex", it) }
        assertRows(expected) { routesAt("lib/go_html/page.html.heex", it) }
    }

    /** Modules that compile one template and have Phoenix check its paths with different `path_prefixes:` go to no route from it. */
    fun testAPathInATemplateOfTwoModules() {
        goRouter() ?: return
        val prefixed = ", path_prefixes: [{Atom, :to_string, [:en]}]"
        val options = mapOf(
            "prefixed" to (prefixed to prefixed),
            "prefixes" to ("" to prefixed),
            "statics" to ("" to ", statics: [\"images\"]"),
            "prefixed_statics" to (prefixed to "$prefixed, statics: [\"images\"]"),
            "shared_statics" to (", statics: [\"about\"]" to ", statics: [\"images\", \"about\"]"),
            "nested_statics" to (", statics: [\"ab\"]" to ", statics: [\"about\"]"),
            "unknown" to (", path_prefixes: [:en]" to prefixed),
        )
        for ((dir, both) in options) {
            demoTemplate("lib/$dir/page.html.heex", "<.link href={~p\"/about\"}>x</.link>\n")
            for ((index, given) in both.toList().withIndex()) {
                held(
                    demoFile(
                        "lib/${dir}_$index.ex",
                        "defmodule Owner.${dir.replaceFirstChar(Char::uppercase)}$index do\n  use Phoenix.Component\n" +
                            "  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter$given\n\n  embed_templates \"$dir/*\"\nend\n",
                    ),
                )
            }
        }
        withWarmUpsInTheBackground { routesAt("lib/prefixed/page.html.heex", "~p\"/ab<caret>out\"") }

        assertRows(
            """
            prefixed: get "/:locale/about"
            prefixes: none
            statics: get "/about"
            prefixed_statics: get "/:locale/about"
            shared_statics: none
            nested_statics: none
            unknown: get "/about"
            """,
        ) { routesAt("lib/$it/page.html.heex", "~p\"/ab<caret>out\"") }
    }

    fun testPathAndUrlWithARouterGoToThatRoutersRoute() {
        goRouter() ?: return
        demoFile(
            "lib/other_router.ex",
            "defmodule DemoWeb.OtherRouter do\n  use Phoenix.Router, helpers: false\n\n  post \"/about\", DemoWeb.PageController, :other\nend\n",
        )
        caller(
            """
            defmodule Go do
              use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter
              alias DemoWeb.OtherRouter

              def path3(conn), do: path(conn, OtherRouter, ~p"/about")
              def url3(conn), do: url(conn, DemoWeb.OtherRouter, ~p"/about")
              def piped(conn), do: conn |> path(OtherRouter, ~p"/about")
              def path2(conn), do: path(conn, ~p"/about")
            end
            """,
        )

        assertRows(
            """
            path(conn, OtherRouter, ~p"/ab<caret>out"): post "/about"
            url(conn, DemoWeb.OtherRouter, ~p"/ab<caret>out"): post "/about"
            conn |> path(OtherRouter, ~p"/ab<caret>out"): post "/about"
            path(conn, ~p"/ab<caret>out"): get "/about"
            """,
        ) { routesAt(CALLER, it) }
    }

    fun testNothingToGoTo() {
        goRouter() ?: return
        caller(
            """
            defmodule Go do
              use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter, statics: ["images"]

              def no_route, do: ~p"/nope"
              def warned, do: ~p"/warned"
              def static, do: ~p"/images/logo.png"
              def query(id) do
                ~p"/users/#{id}/edit?return_to=show"
              end
              def another_sigil, do: ~s"/about"
            end
            """,
        )
        demoTemplate("lib/bare/page.html.heex", "<.link href={~p\"/about\"}>x</.link>\n")
        held(demoFile("lib/bare.ex", "defmodule Bare do\n  use Phoenix.Component\n\n  embed_templates \"bare/*\"\nend\n"))

        assertRows(
            """
            ~p"/no<caret>pe": none
            ~p"/war<caret>ned": none
            ~p"/images/lo<caret>go.png": none
            ?return<caret>_to=show: none
            ~<caret>p"/users: none
            #{i<caret>d}/edit: def query(id) do
            ~s"/ab<caret>out": none
            """,
        ) { routesAt(CALLER, it) }
        assertEquals("none", routesAt("lib/bare/page.html.heex", "~p\"/ab<caret>out\""))
    }

    /** Before the router's expansion is held, and after an unsaved edit to it, a path refers to nothing and expands nothing. */
    fun testARouterNotYetExpanded() {
        val router = goRouter() ?: return
        caller("defmodule Go do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter\n\n  def about, do: ~p\"/about\"\n  def added, do: ~p\"/added\"\nend\n")

        val cold = coldThenWarm("~p\"/ab<caret>out\"")
        edit(project, router, router.text.replace("  get \"/about\"", "  get \"/added\", DemoWeb.PageController, :added\n  get \"/about\""))

        assertEquals(
            "0 references, ran []; get \"/about\"\n0 references, ran []; get \"/added\"",
            "$cold\n${coldThenWarm("~p\"/ad<caret>ded\"")}",
        )
    }

    /** Completion asks the `~p` at the caret for its references in a copy of the file, whose module that would expand. */
    fun testAPathInACopyOfItsFileHasNoReference() {
        goRouter() ?: return
        caller("defmodule Go do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter\n\n  def about, do: ~p\"/about\"\nend\n")
        assertEquals("get \"/about\"", routesAt(CALLER, "~p\"/ab<caret>out\""))

        assertEquals("1 in the file, 0 in its copy", "${references()} in the file, ${references(myFixture.file.copy() as PsiFile)} in its copy")
    }

    fun testWithTheExpanderOff() {
        goRouter() ?: return
        disableExpander(myFixture.testRootDisposable)
        caller("defmodule Go do\n  use Phoenix.VerifiedRoutes, endpoint: DemoWeb.Endpoint, router: DemoWeb.GoRouter\n\n  def about, do: ~p\"/about\"\nend\n")
        myFixture.caret(CALLER, "~p\"/ab<caret>out\"")

        assertEquals(0, references())
    }

    /** The references of the `~p` [marked] marks, with what asking for them expands, then where it goes once warmed. */
    private fun coldThenWarm(marked: String): String {
        myFixture.caret(CALLER, marked)
        held(myFixture.file)
        val (found, runs) = withWarmUpsInTheBackground { ProjectModules.getInstance(project).runs { references() } }
        val warmed = ExpanderWarmUp.getInstance(project).asynchronous { routesAt(CALLER, marked) }

        return "$found references, ran $runs; $warmed"
    }

    /** How many references the sigil at the caret has in [file]. */
    @Suppress("UnstableApiUsage")
    private fun references(file: PsiFile = myFixture.file): Int = read {
        PsiSymbolReferenceService.getService()
            .getReferences(PsiTreeUtil.getParentOfType(file.findElementAt(myFixture.caretOffset), Sigil::class.java)!!).size
    }

    /** The route each target of Go to Declaration at [marked] in [path] writes, its call's name and path, or its whole line. */
    private fun routesAt(path: String, marked: String): String = destinations(file(path), marked, ::written)

    private fun written(element: PsiElement): String {
        val line = lineAt(element.containingFile, element.textRange.startOffset)

        return if (line.file.endsWith("_router.ex")) line.text.substringBefore(", ") else line.text
    }

    /** `DemoWeb.GoRouter`, in the demo; `null` on a leg other than its lock's. */
    private fun goRouter(): PsiFile? {
        phoenixDemo() ?: return null
        enableExpander(myFixture.testRootDisposable)

        return demoFile(
            "lib/go_router.ex",
            """
            defmodule DemoWeb.GoRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              get "/", DemoWeb.PageController, :home
              get "/about", DemoWeb.PageController, :about
              live "/books", DemoWeb.UserLive.Login, :index
              resources "/authors", DemoWeb.PageController
              get "/users/:id", DemoWeb.PageController, :show
              get "/users/register", DemoWeb.PageController, :register
              get "/early/register", DemoWeb.PageController, :register
              get "/early/:id", DemoWeb.PageController, :show
              get "/users/:id/edit", DemoWeb.PageController, :edit
              get "/files/*path", DemoWeb.PageController, :file
              forward "/mailbox", Plug.Swoosh.MailboxPreview
              get "/apart", DemoWeb.PageController, :show
              put "/apart", DemoWeb.PageController, :update
              get "/half", DemoWeb.PageController, :checked
              post "/half", DemoWeb.PageController, :warned, warn_on_verify: true
              get "/warned", DemoWeb.PageController, :warned, warn_on_verify: true
              get "/named/:id", DemoWeb.PageController, :show
              put "/named/:slug", DemoWeb.PageController, :update
              get "/deep/*rest", DemoWeb.PageController, :file
              forward "/deep", Plug.Logger
              get "/:locale/about", DemoWeb.PageController, :about
            end
            """,
        )
    }
}
