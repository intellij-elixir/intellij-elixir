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

    fun testAGeneratedLiveViewsActionLeadsToTheClausesItIsPassedToOrToItsMount() {
        val router = router(POSTS_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            live "/posts", PostLive.Index, :<caret>index: index.ex:45
            live "/posts/:id", PostLive.Show, :<caret>show: show.ex:31
            live "/posts/new", PostLive.Form, :<caret>new: form.ex:47, form.ex:81
            live "/posts/:id/edit", PostLive.Form, :<caret>edit: form.ex:38, form.ex:66
            """
        ) { destinations(router, it) }
    }

    fun testAnActionTheLiveViewDoesNotReadLeadsToTheMountTheRouteRuns() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            live "/users/settings", UserLive.Settings, :<caret>edit: settings.ex:86
            live "/users/settings/confirm-email/:token", UserLive.Settings, :<caret>confirm_email: settings.ex:73
            live "/users/register", UserLive.Registration, :<caret>new: registration.ex:46, registration.ex:51
            """
        ) { destinations(router, it) }
    }

    fun testTheMountThatRunsIsTheFirstTheRoutesParamsFill() {
        assertMounts(
            Triple("filled", "/:id", """
                def mount(%{"id" => id}, _session, socket), do: {:ok, assign(socket, id: id)}
                def mount(_params, _session, socket), do: {:ok, socket}
            """),
            Triple("may-one", "", """
                def mount(%{"id" => id}, _session, socket), do: {:ok, assign(socket, id: id)}
            """),
            Triple("may-two", "", """
                def mount(%{"id" => id}, _session, socket), do: {:ok, assign(socket, id: id)}
                def mount(%{"tab" => "x"}, _session, socket), do: {:ok, socket}
            """),
            Triple("literal", "/:id", """
                def mount(%{"id" => "new"}, _session, socket), do: {:ok, socket}
                def mount(%{"id" => id}, _session, socket), do: {:ok, assign(socket, id: id)}
            """),
            Triple("guard", "/:id", """
                def mount(%{"id" => id}, _session, socket) when id != "", do: {:ok, assign(socket, id: id)}
                def mount(_, _, socket), do: {:ok, socket}
            """),
            Triple("session", "/:page", """
                def mount(%{"page" => page} = params, %{"pages" => pages} = session, socket), do: {:ok, socket}
                def mount(_params, _session, socket), do: {:ok, socket}
            """),
            Triple("not-routed", "", """
                def mount(:not_mounted_at_router, _session, socket), do: {:ok, socket}
                def mount(_params, _session, socket), do: {:ok, socket}
            """),
            Triple("default", "", """
                def mount(params, session, socket, mode \\ :live)
                def mount(_params, _session, socket, :embedded), do: {:ok, socket}
                def mount(%{"tab" => tab}, _session, socket, :live), do: {:ok, assign(socket, tab: tab)}
            """),
            Triple("none", "", """
                def render(assigns), do: assigns
            """),
            Triple("private", "", """
                defp mount(_params, _session, socket), do: {:ok, socket}
            """),
            Triple("no-body", "", """
                def mount(_params, _session, _socket)
            """),
            Triple("helper", "", """
                def mount(_params, _session, socket), do: {:ok, title(socket, socket.assigns.live_action)}
                defp title(socket, action), do: assign(socket, title: action)
            """),
            Triple("template", "", """
                def mount(_params, _session, socket), do: {:ok, socket}
                def render(assigns), do: ~H"<%= case @live_action do %><% :edit -> %>Edit<% end %>"
            """),
            expected = """
                filled: filled.ex:2
                may-one: may-one.ex:2
                may-two: may-two.ex:2, may-two.ex:3
                literal: literal.ex:3
                guard: guard.ex:2, guard.ex:3
                session: session.ex:2, session.ex:3
                not-routed: not-routed.ex:3
                default: default.ex:4
                none: show usages
                private: show usages
                no-body: show usages
                helper: helper.ex:3
                template: template.ex:2
            """,
        )
    }

    /** One atom is the action of a route whose path fills the first clause's params and of one whose path doesn't. */
    fun testAnActionOfRoutesMadeInALoopLeadsToTheMountEachRuns() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        caller(
            """
            defmodule LoopLive do
              def mount(%{"id" => id}, _session, socket), do: {:ok, assign(socket, id: id)}
              def mount(_params, _session, socket), do: {:ok, socket}
            end
            """,
            "lib/loop.ex",
        )
        val router = caller(
            """
            defmodule LoopRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              for path <- ["/a", "/b/:id"] do
                live path, LoopLive, :edit
              end
            end
            """
        ).virtualFile

        assertEquals("loop.ex:2, loop.ex:3", destinations(router, "LoopLive, :<caret>edit"))
    }

    fun testAnActionLeadsToWhereEachCopyOfTheLiveViewReadsItOrToItsMount() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        caller(
            """
            if System.get_env("OLD") do
              defmodule CopiedLive do
                def mount(_params, _session, socket), do: {:ok, socket}
                def edit?(socket), do: socket.assigns.live_action == :edit
              end
            else
              defmodule CopiedLive do
                def mount(_params, _session, socket), do: {:ok, socket}
              end
            end
            """,
            "lib/copied.ex",
        )
        val router = caller(
            """
            defmodule CopiedRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              live "/copied", CopiedLive, :edit
            end
            """
        ).virtualFile

        assertEquals("copied.ex:4, copied.ex:8", destinations(router, "CopiedLive, :<caret>edit"))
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
                elsewhere: elsewhere.ex:3
                remote: show usages
                no-body: show usages
                set: show usages
            """,
        )
    }

    fun testAnActionPassedBesideASpliceLeadsToTheClausesOfTheLengthItGives() {
        assertActions(
            "written" to """
                def page(socket), do: title(socket, socket.assigns.live_action, unquote_splicing([1, 2]))
                defp title(_, :edit, _), do: "Three"
                defp title(_, :edit, _, _), do: "Four"
            """,
            "piped" to """
                def render(assigns), do: assigns.live_action |> title(unquote_splicing([1, 2]))
                defp title(:edit, _), do: "Two"
                defp title(:edit, _, _), do: "Three"
            """,
            "open" to """
                def page(socket), do: title(socket, socket.assigns.live_action, unquote_splicing(rest))
                defp title(_, :edit, _), do: "Three"
            """,
            "after" to """
                def page(socket), do: title(socket, unquote_splicing([1]), socket.assigns.live_action)
                defp title(_, _, :edit), do: "Three"
            """,
            expected = """
                written: written.ex:4
                piped: piped.ex:4
                open: show usages
                after: show usages
            """,
        )
    }

    fun testAnActionLeadsToWhatAReadIsComparedOrMatchedWith() {
        assertActions(
            "equal" to """
                def page(socket) do
                  if socket.assigns.live_action == :edit, do: 1
                  if :edit == socket.assigns.live_action, do: 2
                  if :edit == socket.assigns.other, do: 3
                end
            """,
            "unequal" to """
                def render(assigns), do: assigns.live_action != :edit
            """,
            "bound-read" to """
                def page(socket) do
                  case action = socket.assigns.live_action do
                    :edit -> action
                  end
                  :edit = action = socket.assigns.live_action
                  title(action = socket.assigns.live_action)
                end
                defp title(:edit), do: "Edit"
            """,
            "match" to """
                def page(socket) do
                  :edit = socket.assigns.live_action
                  :new = socket.assigns.live_action
                end
            """,
            "in" to """
                def page(socket) do
                  if socket.assigns.live_action in [:new, :edit], do: 1
                  if socket.assigns.live_action not in [:edit], do: 2
                  if :edit in [socket.assigns.live_action], do: 3
                  if socket.assigns.live_action in [:new, :edit | @more], do: 4
                end
            """,
            "case" to """
                def page(socket) do
                  case socket.assigns.live_action do
                    :new -> :edit
                    :edit -> 1
                    (:edit) -> 2
                    :edit when socket != nil -> 3
                    action when action != :edit -> 4
                    {:error, :edit} -> 5
                  end
                end
            """,
            "case-guard-in-parentheses" to """
                def page(socket) do
                  case socket.assigns.live_action do
                    ((:edit when socket != nil)) -> 1
                    ((:edit) when socket != nil) -> 2
                  end
                end
            """,
            "case-do-keyword" to """
                def page(socket) do
                  case socket.assigns.live_action, do: (:new -> 1; :edit -> 2)
                end
            """,
            "piped-case" to """
                def page(socket) do
                  socket.assigns.live_action
                  |> case do
                    :edit -> 1
                  end
                end
            """,
            "head" to """
                def render(%{live_action: :edit} = assigns), do: assigns
                def render(%{assigns: %{:live_action => :edit}}), do: 1
                def render(%{other: :edit}), do: 2
                def render(%{live_action: [:edit]}), do: 3
            """,
            "alias" to """
                def render(%{live_action: :edit = action}), do: action
                def render(%{live_action: action = :edit}), do: action
                def render(%{live_action: :new = action}), do: action
                def page(socket) do
                  case socket.assigns.live_action do
                    :edit = action -> action
                  end
                end
            """,
            "alias-parameter" to """
                def page(socket), do: title(socket.assigns.live_action)
                defp title(:edit = action), do: action
                defp title(action), do: action
            """,
            "map" to """
                def page(socket), do: assign(socket, %{live_action: :edit})
            """,
            "map-update" to """
                def page(assigns), do: %{assigns | live_action: :edit}
            """,
            "passed-and-compared" to """
                def page(socket), do: title(socket.assigns.live_action)
                defp title(:edit), do: "Edit"
                def edit?(socket), do: socket.assigns.live_action == :edit
            """,
            expected = """
                equal: equal.ex:3, equal.ex:4
                unequal: unequal.ex:2
                bound-read: bound-read.ex:4, bound-read.ex:6, bound-read.ex:9
                match: match.ex:3
                in: in.ex:3, in.ex:4, in.ex:6
                case: case.ex:5, case.ex:6, case.ex:7
                case-guard-in-parentheses: case-guard-in-parentheses.ex:4, case-guard-in-parentheses.ex:5
                case-do-keyword: case-do-keyword.ex:3
                piped-case: piped-case.ex:5
                head: head.ex:2, head.ex:3
                alias: alias.ex:2, alias.ex:3, alias.ex:7
                alias-parameter: alias-parameter.ex:3
                map: show usages
                map-update: show usages
                passed-and-compared: passed-and-compared.ex:3, passed-and-compared.ex:4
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
    private fun assertActions(vararg views: Pair<String, String>, expected: String) =
        assertMounts(*views.map { (name, body) -> Triple(name, "", body) }.toTypedArray(), expected = expected)

    /** [assertActions], each of [views] with what its route's path has after the LiveView's name. */
    private fun assertMounts(vararg views: Triple<String, String, String>, expected: String) {
        val router = liveRouter(views.toList()) ?: return

        assertRows(expected) { name -> destinations(router, "\", ${module(name)}, :<caret>edit") }
    }

    /** A router of a `live` route for each of [views]: the file of its LiveView, the end of its path, and the LiveView's body. */
    private fun liveRouter(views: List<Triple<String, String, String>>): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)
        for ((name, _, body) in views) {
            caller("defmodule ${module(name)} do\n${body.trimIndent().prependIndent("  ").trim('\n')}\nend", "lib/$name.ex")
        }

        return caller(
            views.joinToString(
                "\n",
                "defmodule LiveRouter do\n  use Phoenix.Router, helpers: false\n  import Phoenix.LiveView.Router\n\n",
                "\nend",
            ) { (name, path) -> "  live \"/$name$path\", ${module(name)}, :edit" },
        ).virtualFile
    }

    private fun module(name: String): String = name.split('-').joinToString("", postfix = "Live") { it.replaceFirstChar(Char::uppercase) }

    private companion object {
        const val POSTS_ROUTER = "routers/route_tie_posts_router.ex"
    }
}
