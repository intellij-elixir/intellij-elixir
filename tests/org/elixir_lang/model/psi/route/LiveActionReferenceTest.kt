package org.elixir_lang.model.psi.route

import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.intellij_elixir.Quoter
import kotlin.time.Duration.Companion.seconds

/** What the action atom of a `live` route leads to in the LiveView it goes to. */
class LiveActionReferenceTest : RouteReferenceTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testAGeneratedLiveViewsActionLeadsToTheClausesItIsPassedTo() {
        val router = router(POSTS_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            live "/posts/new", PostLive.Form, :<caret>new: form.ex:47, form.ex:81
            live "/posts/:id/edit", PostLive.Form, :<caret>edit: form.ex:38, form.ex:66
            """
        ) { destinations(router, it) }
    }

    fun testAnActionLeadsToTheClauseWhoseParameterTheReadReaches() {
        assertActions(
            "default" to """
                def page(socket), do: title(socket, socket.assigns.live_action)
                defp title(prefix \\ "", socket, action)
                defp title(_, socket, :edit), do: socket
                defp title(_, socket, :new), do: socket
            """,
            "assigns" to """
                def render(assigns), do: title(assigns.live_action)
                defp title(:edit), do: "Edit"
            """,
            "piped" to """
                def render(assigns), do: assigns.live_action |> title("x")
                defp title(:edit, _), do: "Edit"
                defp title(_, :edit), do: "Other"
            """,
            "elsewhere" to """
                def render(assigns), do: title(assigns.live_action, "x")
                defp title(_, :edit), do: "Other"
            """,
            "remote" to """
                def render(assigns), do: Titles.title(assigns.live_action)
                def title(:edit), do: "Edit"
            """,
            "no-body" to """
                def page(socket), do: title(socket.assigns.live_action)
                defp title(:edit)
            """,
            "set" to """
                def page(socket), do: assign(socket, live_action: :edit)
                defp assign(socket, _), do: socket
            """,
            expected = """
                default: default.ex:4
                assigns: assigns.ex:3
                piped: piped.ex:3
                elsewhere: show usages
                remote: show usages
                no-body: show usages
                set: show usages
            """,
        )
    }

    fun testAnActionOfAControllerAndALiveViewLeadsToBoth() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule PageController do\n  def edit(conn, _params), do: conn\nend", "lib/controller.ex")
        caller(
            """
            defmodule PageLive do
              def page(socket), do: title(socket.assigns.live_action)
              defp title(:edit), do: "Edit"
            end
            """,
            "lib/live.ex",
        )
        val router = caller(
            """
            defmodule BothRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              for action <- [:edit] do
                get "/page", PageController, action
                live "/live", PageLive, action
              end
            end
            """
        ).virtualFile

        assertEquals("controller.ex:2, live.ex:3", destinations(router, "[:<caret>edit]"))
    }

    fun testALiveViewsActionRunsNoExpansionOfTheLiveView() {
        val router = router(POSTS_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRunsNoExpansion(router, "PostLive.Form, :<caret>edit")
    }

    /** Each of [views], a path's last part and the body of the LiveView there, with where `:edit` leads in its route. */
    private fun assertActions(vararg views: Pair<String, String>, expected: String) {
        val router = liveRouter(views.map { (name, body) -> Triple("/$name", name, body) }) ?: return

        assertRows(expected) { name -> destinations(router, """live "/$name", ${module(name)}, :<caret>edit""") }
    }

    /** A router of a `live` route for each of [views]: its path, and the file and body of its LiveView. */
    private fun liveRouter(views: List<Triple<String, String, String>>): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)
        for ((_, name, body) in views) {
            caller("defmodule ${module(name)} do\n${body.trimIndent().prependIndent("  ").trim('\n')}\nend", "lib/$name.ex")
        }

        return caller(
            views.joinToString(
                "\n",
                "defmodule LiveRouter do\n  use Phoenix.Router, helpers: false\n  import Phoenix.LiveView.Router\n\n",
                "\nend",
            ) { (path, name) -> "  live \"$path\", ${module(name)}, :edit" },
        ).virtualFile
    }

    private fun module(name: String): String = name.split('-').joinToString("", postfix = "Live") { it.replaceFirstChar(Char::uppercase) }

    private companion object {
        const val POSTS_ROUTER = "routers/route_tie_posts_router.ex"
    }
}
