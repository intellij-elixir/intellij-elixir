package org.elixir_lang.model.psi.route

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.LIBRARY_SOURCE
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.config.caret
import kotlin.time.Duration.Companion.seconds

/** What a Phoenix route's action atom refers to. */
class RouteActionReferenceTest : RouteReferenceTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testAControllerRoutesActionLeadsToEachClauseOfIt() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            get "/", PageController, :<caret>home: page_controller.ex:4
            post "/users/log-in", UserSessionController, :<caret>create: user_session_controller.ex:11, user_session_controller.ex:7
            delete "/users/log-out", UserSessionController, :<caret>delete: user_session_controller.ex:62
            live "/users/settings", UserLive.Settings, :<caret>edit: settings.ex:86
            pipe_through [:browser, :<caret>require_authenticated_user]: user_auth.ex:271
            """
        ) { destinations(router, it) }
    }

    fun testWithTheExpanderOffARoutesActionKeepsWhatAnyAtomHas() {
        val router = router(DEMO_ROUTER) ?: return
        disableExpander(myFixture.testRootDisposable)

        assertRows("""get "/", PageController, :<caret>home: show usages""") { destinations(router, it) }
    }

    /** Phoenix applies the controller to the action's name with a `conn` and its params, which reaches only a function. */
    fun testAnActionIsAFunctionTheControllerExportsWithTwoParameters() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/public", ActionsController, :<caret>public: actions_controller.ex:4
            get "/defaults", ActionsController, :<caret>defaults: actions_controller.ex:5
            get "/delegated", ActionsController, :<caret>delegated: delegate.ex:2
            get "/injected", ActionsController, :<caret>injected: injects.ex:10
            get "/unquoted", ActionsController, :<caret>unquoted: actions_controller.ex:2
            get "/quoted", ActionsController, :"<caret>public": actions_controller.ex:4
            get "/private", ActionsController, :<caret>private: show usages
            get "/one", ActionsController, :<caret>one: show usages
            get "/macro", ActionsController, :<caret>macro: show usages
            get "/contract", ActionsController, :<caret>contract: show usages
            get "/generated-contract", ActionsController, :<caret>generated_contract: show usages
            get "/missing", ActionsController, :<caret>missing: show usages
            """
        ) { destinations(router, it) }
    }

    /**
     * Go to Declaration runs no expansion of a controller nothing has expanded yet: the name index finds what the
     * controller writes, and once the warm-up the ask started has run, what a `use` defines in it is found too.
     */
    fun testAnActionOfAControllerNotYetExpandedLeadsToWhatTheControllerWrites() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        caller(
            """
            defmodule Injects do
              defmacro __using__(_) do
                quote do
                  def act(conn, _params), do: conn
                end
              end
            end
            """,
            "lib/injects.ex",
        )
        val rows = listOf(
            "def act(conn, _params), do: conn" to "controller0.ex:2, then controller0.ex:2",
            "def act(conn, _params, _extra \\\\ nil), do: conn" to "controller1.ex:2, then controller1.ex:2",
            "use Injects" to "show usages, then injects.ex:4",
            "defp act(conn, _params), do: conn" to "show usages, then show usages",
            "def act(conn), do: conn" to "show usages, then show usages",
            "defmacro act(conn, _params), do: conn" to "show usages, then show usages",
            "@callback act(term, term) :: term" to "show usages, then show usages",
        )
        for ((index, row) in rows.withIndex()) {
            caller("defmodule Controller$index do\n  ${row.first}\nend", "lib/controller$index.ex")
        }
        val router = caller(
            rows.indices.joinToString("\n", "defmodule ColdRouter do\n  use Phoenix.Router, helpers: false\n", "\nend") {
                "  get \"/$it\", Controller$it, :act"
            },
        ).virtualFile

        assertEquals(
            rows.joinToString("\n") { (body, expected) -> "$body: $expected" },
            rows.withIndex().joinToString("\n") { (index, row) ->
                val marked = "Controller$index, :<caret>act"
                val cold = withWarmUpsInTheBackground { destinations(router, marked) }

                "${row.first}: $cold, then ${destinations(router, marked)}"
            },
        )
    }

    fun testAnActionOfAControllerNotYetExpandedRunsNoExpansionOfIt() {
        val router = actionsRouter() ?: return

        assertRunsNoExpansion(router, "ActionsController, :<caret>public")
    }

    /** A controller declared twice, or two that one macro defines the action in, offers each place once. */
    fun testAnActionLeadsToEachPlaceItIsWrittenInOnce() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Twice do\n  def act(conn, _params), do: conn\nend", "lib/once.ex")
        caller("defmodule Twice do\n  def act(conn, _params), do: conn\nend", "lib/twice.ex")
        caller(
            """
            if System.get_env("LEFT") do
              defmodule Either do
                def act(conn, _params), do: conn
              end
            else
              defmodule Either do
                def act(conn, _params), do: conn
              end
            end
            """,
            "lib/either.ex",
        )
        caller(
            """
            defmodule Injects do
              defmacro __using__(_) do
                quote do
                  def act(conn, _params), do: conn
                end
              end
            end
            """,
            "lib/injects.ex",
        )
        for ((path, web) in listOf("one" to "OneWeb", "two" to "TwoWeb")) {
            caller("defmodule $web.Injected do\n  use Injects\nend", "lib/$path.ex")
        }
        val router = caller(
            """
            defmodule OnceRouter do
              use Phoenix.Router, helpers: false

              get "/twice", Twice, :act
              get "/either", Either, :act

              for web <- [OneWeb, TwoWeb] do
                scope "/", web do
                  get "/injected", Injected, :act
                end
              end
            end
            """
        ).virtualFile

        assertRows(
            """
            Twice, :<caret>act: once.ex:2, twice.ex:2, then once.ex:2, twice.ex:2
            Either, :<caret>act: either.ex:3, either.ex:7, then either.ex:3, either.ex:7
            """
        ) {
            val cold = withWarmUpsInTheBackground { destinations(router, it) }

            "$cold, then ${destinations(router, it)}"
        }
        assertRows("Injected, :<caret>act: injects.ex:4") { destinations(router, it) }
    }

    fun testAnActionOfACompiledControllerLeadsToItsAttachedSource() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        myFixture.addCompiledSource("defmodule Library.Controller do\n  def act(conn, _params), do: conn\nend\n")
        val router = caller(
            """
            defmodule LibraryRouter do
              use Phoenix.Router, helpers: false

              get "/", Library.Controller, :act
            end
            """
        ).virtualFile

        assertEquals("$LIBRARY_SOURCE:2", destinations(router, "Library.Controller, :<caret>act"))
    }

    /** Each function the routes go to is certain, so each is offered. */
    fun testAnActionOfRoutesMadeInALoopLeadsToEachModulesFunction() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/both", Both, :<caret>index: one.ex:2, two.ex:2
            for name <- [:<caret>public, :defaults] do: actions_controller.ex:4
            """
        ) { destinations(router, it) }
    }

    /** No usage search lists a route's action, so a rename from it would leave it as it was. */
    fun testAnActionStartsNeitherFindUsagesNorRename() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        myFixture.caret(router, """get "/", PageController, :<caret>home""")

        assertEquals(0, myFixture.searchTargetCountAtCaret())
        assertEmpty(myFixture.renameTargetsAtCaret())
    }

    /** An atom of the function's name is read as written, so no file that holds one waits for its expansion. */
    @Suppress("UnstableApiUsage")
    fun testFindUsagesOfAFunctionExpandsNoFileThatHoldsItsNameAsAnAtom() {
        enableExpander(myFixture.testRootDisposable)
        val used = caller("defmodule Used do\n  def f(x), do: x\nend", "lib/used.ex")
        val atoms = listOf(
            "@x :f" to "missed",
            "@x {Used, :f, 1}" to "found",
            "@x {Used, :\"f\", 1}" to "found",
        ).mapIndexed { index, (attribute, found) ->
            Triple(attribute, found, caller("defmodule Holder$index do\n  $attribute\nend", "lib/holder$index.ex"))
        }
        myFixture.caret(used.virtualFile, "def <caret>f(x)")

        val usages = myFixture.singleTargetPsiUsagesAtCaret(project)

        assertEquals(
            atoms.joinToString("\n") { (attribute, found) -> "$attribute: $found" },
            atoms.joinToString("\n") { (attribute, _, file) ->
                val found = usages.filter { it.file.virtualFile == file.virtualFile }.map { it.range.substring(it.file.text) }

                "$attribute: ${if (found == listOf("f")) "found" else if (found.isEmpty()) "missed" else "$found"}" +
                    if (expanded(file)) ", expanded" else ""
            },
        )
    }

    /** One `quote`, called for two modules, writes each, and each uses another module's action. */
    fun testAnActionOfAModuleAQuoteWritesLeadsToItsOwnModules() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        for (name in listOf("A", "B")) {
            caller(
                "defmodule ${name}Actions do\n  defmacro __using__(_) do\n    quote do\n      def index(conn, _params), do: conn\n    end\n  end\nend",
                "lib/${name.lowercase()}_actions.ex",
            )
        }
        caller(
            "defmodule Gen do\n  defmacro gen(name, actions) do\n    quote do\n      defmodule unquote(name) do\n        use unquote(actions)\n      end\n    end\n  end\nend",
            "lib/gen.ex",
        )
        caller(
            """
            defmodule Top do
            end

            require Gen
            Gen.gen(Top.A, AActions)
            Gen.gen(Top.B, BActions)
            """,
            "lib/top.ex",
        )
        val router = caller("defmodule TopRouter do\n  use Phoenix.Router, helpers: false\n\n  get \"/a\", Top.A, :index\n  get \"/b\", Top.B, :index\nend").virtualFile

        assertRows(
            """
            get "/a", Top.A, :<caret>index: a_actions.ex:4
            get "/b", Top.B, :<caret>index: b_actions.ex:4
            """
        ) { destinations(router, it) }
    }

    /** Completion asks the atom at the caret for its references in a copy of the file it fills a list for. */
    fun testAnActionInACopyOfItsRouterHasNoReference() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        myFixture.caret(router, """get "/", PageController, :<caret>home""")
        val file = myFixture.file
        val offset = myFixture.caretOffset

        assertEquals(1, read { references(file, offset) }.size)
        assertEmpty(read { references(file.copy() as PsiFile, offset) })
    }

    /** A route is made where a module's body runs, so an atom elsewhere is asked for none, which would expand its file. */
    fun testAnAtomOutsideAModulesBodyExpandsNoFile() {
        enableExpander(myFixture.testRootDisposable)
        val body = caller("defmodule Body do\n  def f, do: :home\nend", "lib/body.ex")
        val config = caller("import Config\n\nconfig :demo, :home", "config/home.exs")

        assertEmpty(read { references(body, body.text.indexOf("home")) })
        assertEmpty(read { references(config, config.text.indexOf("home")) })
        assertEquals("body: false, config: false", "body: ${expanded(body)}, config: ${expanded(config)}")
    }

    /** A router of [ACTIONS], beside a loop whose scopes' modules each have an `index/2`. */
    private fun actionsRouter(): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)
        caller(
            """
            defmodule Injects do
              defmacro contract(name) do
                term = {:term, [], []}

                {:@, [], [{:callback, [], [{:"::", [], [{name, [], [term, term]}, term]}]}]}
              end

              defmacro __using__(names) do
                quote bind_quoted: [names: names] do
                  def injected(conn, _params), do: conn

                  for name <- names do
                    def unquote(name)(conn, _params), do: conn
                  end
                end
              end
            end
            """,
            "lib/injects.ex",
        )
        caller("defmodule Delegate do\n  def delegated(conn, _params), do: conn\nend", "lib/delegate.ex")
        caller(ACTIONS, "lib/actions_controller.ex")
        for ((path, web) in listOf("one" to "OneWeb", "two" to "TwoWeb")) {
            caller("defmodule $web.Both do\n  def index(conn, _params), do: conn\nend", "lib/$path.ex")
        }

        return caller(
            """
            defmodule ActionsRouter do
              use Phoenix.Router, helpers: false

              get "/public", ActionsController, :public
              get "/defaults", ActionsController, :defaults
              get "/delegated", ActionsController, :delegated
              get "/injected", ActionsController, :injected
              get "/unquoted", ActionsController, :unquoted
              get "/quoted", ActionsController, :"public"
              get "/private", ActionsController, :private
              get "/one", ActionsController, :one
              get "/macro", ActionsController, :macro
              get "/contract", ActionsController, :contract
              get "/generated-contract", ActionsController, :generated_contract
              get "/missing", ActionsController, :missing

              for name <- [:public, :defaults] do
                get "/loop/#{name}", ActionsController, name
              end

              for web <- [OneWeb, TwoWeb] do
                scope "/", web do
                  get "/both", Both, :index
                end
              end
            end
            """
        ).virtualFile
    }

    private companion object {
        const val ACTIONS = """defmodule ActionsController do
  use Injects, [:unquoted]
  @callback contract(term, term) :: term
  def public(conn, _params), do: conn
  def defaults(conn, _params, _extra \\ nil), do: conn
  defdelegate delegated(conn, params), to: Delegate
  def one(conn), do: private(conn, [])
  defp private(conn, _params), do: conn
  defmacro macro(conn, _params), do: conn
  Injects.contract(:generated_contract)
end"""
    }
}
