package org.elixir_lang.model.psi.route

import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.model.psi.config.caret

/** What Quick Documentation shows at a Phoenix route's action. */
class RouteActionDocumentationTest : RouteReferenceTestCase() {
    fun testAnActionShowsTheDocumentationOfTheFunctionPhoenixCalls() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/home", ActionsController, :<caret>home: Docs of ActionsController.home.
            get "/quoted", ActionsController, :"<caret>home": Docs of ActionsController.home.
            get "/defaults", ActionsController, :<caret>defaults: Docs of ActionsController.defaults.
            get "/delegated", ActionsController, :<caret>delegated: Docs of Delegate.delegated.
            """
        ) { shownAt(router, it) }
    }

    /** What the controller has of the name isn't what Phoenix calls, so its documentation isn't the action's. */
    fun testAnActionPhoenixCannotCallHasNoDocumentation() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/one", ActionsController, :<caret>one: undocumented
            get "/private", ActionsController, :<caret>private: undocumented
            get "/macro", ActionsController, :<caret>macro: undocumented
            get "/contract", ActionsController, :<caret>contract: undocumented
            get "/missing", ActionsController, :<caret>missing: undocumented
            """
        ) { shownAt(router, it) }
    }

    fun testAnActionOfALiveViewHasNoDocumentation() {
        val router = actionsRouter() ?: return

        assertRows("""live "/live", ActionsLive, :<caret>edit: undocumented""") { shownAt(router, it) }
    }

    /** Each function the routes go to is shown, and one that several modules get from one macro once. */
    fun testAnActionOfRoutesMadeInALoopShowsEachFunction() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/both", Both, :<caret>index: Docs of OneWeb.Both.index., Docs of TwoWeb.Both.index.
            get "/half", Half, :<caret>index: Docs of OneWeb.Half.index.
            get "/injected", Injected, :<caret>act: Docs of Injects.act.
            for action <- [:<caret>show] do: Docs of Mixed.show.
            """
        ) { shownAt(router, it) }
    }

    private fun shownAt(router: VirtualFile, marked: String): String {
        myFixture.caret(router, marked)

        return shownDocumentation()
    }

    /** A router whose loops route one alias to a module of each scope, and one atom to a controller and a LiveView. */
    private fun actionsRouter(): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Delegate do\n  @doc \"Docs of Delegate.delegated.\"\n  def delegated(conn, _params), do: conn\nend", "lib/delegate.ex")
        caller(
            """
            defmodule ActionsController do
              @moduledoc "Docs of ActionsController."

              @doc "Docs of ActionsController.contract."
              @callback contract(term, term) :: term

              @doc "Docs of ActionsController.home."
              def home(conn, _params), do: private(conn, [])

              @doc "Docs of ActionsController.defaults."
              def defaults(conn, _params, _extra \\ nil), do: conn

              defdelegate delegated(conn, params), to: Delegate

              @doc "Docs of ActionsController.one."
              def one(conn), do: conn

              defp private(conn, _params), do: conn

              @doc "Docs of ActionsController.macro."
              defmacro macro(conn, _params), do: conn
            end
            """,
            "lib/actions.ex",
        )
        caller(
            "defmodule ActionsLive do\n  @doc \"Docs of ActionsLive.mount.\"\n  def mount(_params, _session, socket), do: {:ok, socket}\nend",
            "lib/actions_live.ex",
        )
        for (name in listOf("OneWeb.Both", "TwoWeb.Both", "OneWeb.Half", "Mixed")) {
            val action = if (name == "Mixed") "show" else "index"
            caller(
                "defmodule $name do\n  @doc \"Docs of $name.$action.\"\n  def $action(conn, _params), do: conn\nend",
                "lib/${name.lowercase().replace('.', '_')}.ex",
            )
        }
        caller("defmodule TwoWeb.Half do\n  @moduledoc \"Docs of TwoWeb.Half.\"\nend", "lib/twoweb_half.ex")
        caller(
            """
            defmodule Injects do
              defmacro __using__(_) do
                quote do
                  @doc "Docs of Injects.act."
                  def act(conn, _params), do: conn
                end
              end
            end
            """,
            "lib/injects.ex",
        )
        for (web in listOf("OneWeb", "TwoWeb")) {
            caller("defmodule $web.Injected do\n  use Injects\nend", "lib/${web.lowercase()}_injected.ex")
        }

        return caller(
            """
            defmodule ActionsRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              get "/home", ActionsController, :home
              get "/quoted", ActionsController, :"home"
              get "/defaults", ActionsController, :defaults
              get "/delegated", ActionsController, :delegated
              get "/one", ActionsController, :one
              get "/private", ActionsController, :private
              get "/macro", ActionsController, :macro
              get "/contract", ActionsController, :contract
              get "/missing", ActionsController, :missing
              live "/live", ActionsLive, :edit

              for web <- [OneWeb, TwoWeb] do
                scope "/", web do
                  get "/both", Both, :index
                  get "/half", Half, :index
                  get "/injected", Injected, :act
                end
              end

              for action <- [:show] do
                get "/mixed", Mixed, action
                live "/mixed-live", ActionsLive, action
              end
            end
            """
        ).virtualFile
    }
}
