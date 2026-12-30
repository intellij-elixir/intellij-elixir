package org.elixir_lang.model.psi.route

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.GlobalSearchScope
import org.elixir_lang.annotator.line
import org.elixir_lang.code_insight.renameConflictsAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.model.psi.config.caret

/** Find Usages and Rename of what a Phoenix route names, where the expansion answers both. */
class RouteUsagesTest : RouteReferenceTestCase() {
    fun testFindUsagesOfAModuleListsTheRoutesToIt() {
        val router = demo() ?: return

        assertRows(
            """
            lib/demo_web/controllers/page_controller.ex, defmodule DemoWeb.<caret>PageController do: 23 PageController
            lib/demo_web/live/user_live/settings.ex, defmodule DemoWeb.UserLive.<caret>Settings do: 55 UserLive.Settings, 56 UserLive.Settings
            """
        ) { usagesIn(router, demoDeclaration(router, it)) }
    }

    fun testFindUsagesOfAFunctionListsTheRoutesThatCallIt() {
        val router = demo() ?: return

        assertRows("""lib/demo_web/controllers/page_controller.ex, def <caret>home(conn, _params) do: 23 home""") {
            usagesIn(router, demoDeclaration(router, it))
        }
    }

    fun testFindUsagesOfAPlugDoesNotListTheAtomThatNamesIt() {
        val router = demo() ?: return

        assertRows("""lib/demo_web/user_auth.ex, def <caret>fetch_current_scope_for_user(conn, _opts) do: none""") {
            usagesIn(router, demoDeclaration(router, it))
        }
    }

    /** An alias that several modules' routes are made of is a use of each. */
    fun testFindUsagesOfAModuleListsAnAliasSeveralRoutesAreMadeOf() {
        val router = loopRouter() ?: return

        assertRows(
            """
            lib/one.ex, defmodule OneWeb.<caret>Both do: 6 Both
            lib/two.ex, defmodule TwoWeb.<caret>Both do: 6 Both
            lib/both.ex, defmodule <caret>Both do: none
            """
        ) { usagesIn(router, callerDeclaration(it)) }
    }

    /** An atom that several functions' routes are made of is a use of each, whatever a `live` route made of it goes to. */
    fun testFindUsagesOfAFunctionListsAnAtomSeveralRoutesAreMadeOf() {
        val router = loopRouter() ?: return

        assertRows(
            """
            lib/one.ex, def <caret>index(conn, _params): 6 index
            lib/two.ex, def <caret>index(conn, _params): 6 index
            lib/mixed.ex, def <caret>show(conn, _params): 11 show
            lib/mixed.ex, def <caret>one(conn, _params): 15 one
            lib/mixed.ex, def <caret>two(conn, _params): 15 two
            """
        ) { usagesIn(router, callerDeclaration(it)) }
    }

    /** A rename of one of the modules or functions a node is routed to would change what its other routes go to. */
    fun testRenameLeavesWhatAnotherRouteReadsAsSomethingElse() {
        val router = loopRouter() ?: return

        assertRows(
            """
            lib/one.ex, defmodule OneWeb.<caret>Both do: left
            lib/two.ex, def <caret>index(conn, _params): left
            lib/mixed.ex, def <caret>show(conn, _params): left
            """
        ) {
            val before = text(router)
            val (file, marked) = callerDeclaration(it)
            val newName = if ("defmodule" in marked) "OneWeb.Renamed" else "renamed"
            myFixture.caret(file, marked)
            myFixture.renameTargetAtCaret(newName)
            FileDocumentManager.getInstance().saveAllDocuments()
            assertTrue("$it is renamed", newName in text(file))

            if (text(router) == before) "left" else "rewritten"
        }
    }

    fun testRenamingAModuleRewritesTheRoutesToIt() {
        demo() ?: return

        assertRenames(
            """
            scope "/", Web do get "/", PageController, :home | Web.HomeController | scope "/", Web do get "/", HomeController, :home
            scope "/", Web do get "/", PageController, :home | Elixir.Web.HomeController | scope "/", Web do get "/", HomeController, :home
            scope "/", Web do get "/", PageController, :home | Web.Admin.HomeController | scope "/", Web do get "/", Admin.HomeController, :home
            scope "/", Web do get "/", PageController, :home | Other.HomeController | scope "/", Web do get "/", PageController, :home
            scope "/" do get "/", Web.PageController, :home | Other.HomeController | scope "/" do get "/", Other.HomeController, :home
            scope "/", Web do get "/", Web.PageController, :home, alias: false | Other.HomeController | scope "/", Web do get "/", Other.HomeController, :home, alias: false
            alias Web.PageController; scope "/" do get "/", PageController, :home | Web.HomeController | alias Web.HomeController; scope "/" do get "/", HomeController, :home
            alias Web.PageController; scope "/" do get "/", PageController, :home | Other.HomeController | alias Other.HomeController; scope "/" do get "/", HomeController, :home
            """,
            declared = "PageController",
        )
    }

    fun testRenamingAModuleWarnsOfARouteOnlyWhereItsNewTextNamesAnotherModule() {
        demo() ?: return
        caller("defmodule Web.PageController do\n  def home(conn, _params), do: conn\nend", "lib/declared.ex")
        caller(
            """
            defmodule Router do
              use Phoenix.Router, helpers: false
              alias Other.TakenController
              scope "/", Web do
                get "/", PageController, :home
              end
            end
            """,
            "lib/router.ex",
        )

        myFixture.caret("lib/declared.ex", "defmodule Web.<caret>PageController do")

        assertEquals(emptyList<String>(), myFixture.renameConflictsAtCaret("Web.HomeController"))
        assertEquals(
            listOf("router.ex:5:PageController: `TakenController` names Web.Other.TakenController here, through `alias Other.TakenController`"),
            myFixture.renameConflictsAtCaret("Web.TakenController"),
        )
    }

    /** What each route goes to once the alias or the route's name is rewritten, the scope's `Web` in front. */
    fun testRenamingAModuleWarnsOfTheRoutesItsAliasTakesOver() {
        demo() ?: return
        caller("defmodule Api.Admin do\nend", "lib/admin.ex")
        caller(
            """
            defmodule Router do
              use Phoenix.Router, helpers: false
              alias Api.Admin
              scope "/", Web do
                get "/board", Board, :home
                get "/itself", Api.Admin, :home
                get "/under", Admin.PageController, :home
              end
            end
            """,
            "lib/router.ex",
        )

        myFixture.caret("lib/admin.ex", "defmodule Api.<caret>Admin do")

        assertEquals(
            listOf("router.ex:3:Api.Admin: `Board` below would name Web.Api.Board"),
            myFixture.renameConflictsAtCaret("Api.Board"),
        )
        assertEquals(
            listOf(
                "router.ex:3:Api.Admin: `Api.Admin` below would name Web.X.Api.Admin",
                "router.ex:7:Admin.PageController: `Api.Admin.PageController` names Web.X.Api.Admin.PageController here, through `alias Api.Admin`",
            ),
            myFixture.renameConflictsAtCaret("X.Api"),
        )
    }

    fun testRenamingAModuleWarnsOfNoRouteItsNewTextReachesThroughAnAlias() {
        demo() ?: return
        caller("defmodule Web.Api.Admin.PageController do\n  def home(conn, _params), do: conn\nend", "lib/declared.ex")
        caller(
            """
            defmodule Router do
              use Phoenix.Router, helpers: false
              alias Api.Admin
              scope "/", Web do
                get "/", Admin.PageController, :home
              end
            end
            """,
            "lib/router.ex",
        )

        myFixture.caret("lib/declared.ex", "defmodule Web.Api.Admin.<caret>PageController do")

        assertEquals(emptyList<String>(), myFixture.renameConflictsAtCaret("Web.Api.Admin.HomeController"))
    }

    fun testRenamingAModuleNamedUnderAScopesAliasRewritesTheRoutesToIt() {
        demo() ?: return

        assertRenames(
            """
            scope "/", Web do get "/", Admin.PageController, :home | Web.Admin.HomeController | scope "/", Web do get "/", Admin.HomeController, :home
            scope "/", Web do get "/", Admin.PageController, :home | Web.HomeController | scope "/", Web do get "/", HomeController, :home
            scope "/", Web do get "/", Admin.PageController, :home | Other.HomeController | scope "/", Web do get "/", Admin.PageController, :home
            scope "/", Web.Admin do get "/", PageController, :home | Web.HomeController | scope "/", Web.Admin do get "/", PageController, :home
            alias Web.Admin; scope "/" do get "/", Admin.PageController, :home | Web.Admin.HomeController | alias Web.Admin; scope "/" do get "/", Admin.HomeController, :home
            """,
            declared = "Admin.PageController",
        )
    }

    /** `Admin.PageController` in `scope "/", Web` is `Web.Admin`'s, which a rename of `Admin` doesn't move. */
    fun testRenamingAModuleRewritesTheRoutesToAModuleUnderItAlone() {
        demo() ?: return
        caller(
            """
            defmodule Admin do
              defmodule PageController do
                def home(conn, _params), do: conn
              end
            end
            """,
            "lib/admin.ex",
        )
        caller("defmodule Web.Admin.PageController do\n  def home(conn, _params), do: conn\nend", "lib/web_admin.ex")
        val router = caller(
            """
            defmodule Router do
              use Phoenix.Router, helpers: false
              scope "/", Web do
                get "/web", Admin.PageController, :home
              end
              scope "/" do
                get "/admin", Admin.PageController, :home
              end
              for web <- [nil, Web] do
                scope "/", web do
                  get "/both", Admin.PageController, :home
                end
              end
            end
            """,
            "lib/router.ex",
        ).virtualFile

        assertEquals(
            "7 Admin.PageController, 11 Admin.PageController",
            usagesIn(router, callerDeclaration("lib/admin.ex, defmodule <caret>PageController do")),
        )

        myFixture.caret("lib/admin.ex", "defmodule <caret>Admin do")
        myFixture.renameTargetAtCaret("Backoffice")

        assertEquals(
            """
            get "/web", Admin.PageController, :home
            get "/admin", Backoffice.PageController, :home
            get "/both", Admin.PageController, :home
            """.trimIndent(),
            text(router).lines().map(String::trim).filter { it.startsWith("get") }.joinToString("\n"),
        )
    }

    /** The scope puts `Web` in front of the `Web.Bar` that the alias makes of the name. */
    fun testRenamingAModuleRewritesTheRoutesToItThroughAnAlias() {
        demo() ?: return

        assertRenames(
            """
            alias Web.Bar; scope "/", Web do get "/", Bar.X, :home | Web.Web.Bar.Y | alias Web.Bar; scope "/", Web do get "/", Bar.Y, :home
            alias Web.Bar; scope "/", Web do get "/", Bar.X, :home | Web.Web.Other | alias Web.Bar; scope "/", Web do get "/", Web.Other, :home
            alias Web.Bar; scope "/", Web do get "/", Bar.X, :home | Other.Bar.Y | alias Web.Bar; scope "/", Web do get "/", Bar.X, :home
            alias Web.Bar, as: B; scope "/", Web do get "/", B.X, :home | Web.Web.Bar.Y | alias Web.Bar, as: B; scope "/", Web do get "/", B.Y, :home
            alias Web.Bar, as: Bar; scope "/", Web do get "/", Bar.X, :home | Web.Web.Other | alias Web.Bar, as: Bar; scope "/", Web do get "/", Web.Other, :home
            """,
            declared = "Web.Bar.X",
        )
    }

    /** `alias Live.Org.Settings` names a module only once a scope's alias is in front of it, so it stays as written. */
    fun testRenamingAModuleWritesTheRouteToItThatAnAliasOfPartOfItsNameMakes() {
        demo() ?: return

        assertRenames(
            """
            alias Live.Org.Settings; scope "/", Web do get "/", Settings, :home | Web.Live.Org.Preferences | alias Live.Org.Settings; scope "/", Web do get "/", Live.Org.Preferences, :home
            """,
            declared = "Live.Org.Settings",
        )
    }

    /** A route in `scope "/", Web` goes to a module of `Web`'s, which stays when the module its alias is of is renamed. */
    fun testRenamingAModuleARouteReadsAnAliasOfKeepsWhereTheRouteGoes() {
        demo() ?: return
        caller(
            """
            defmodule Api.Admin do
              defmodule PageController do
                def home(conn, _params), do: conn
              end
            end
            """,
            "lib/admin.ex",
        )
        for (name in listOf("Page", "Board")) {
            caller("defmodule Web.Api.Admin.${name}Controller do\n  def home(conn, _params), do: conn\nend", "lib/web_$name.ex")
        }
        fun router(name: String, alias: String, route: String, board: String) = caller(
            """
            defmodule $name do
              use Phoenix.Router, helpers: false
              alias $alias
              scope "/", Web do
                get "/web", $route, :home
                get "/board", $board, :home
              end
              scope "/" do
                get "/api", $route, :home
              end
            end
            """,
            "lib/${name.lowercase()}.ex",
        ).virtualFile
        val under = router("Under", "Api.Admin", "Admin.PageController", "Admin.BoardController")
        val itself = router("Itself", "Api.Admin.PageController", "PageController", "Api.Admin.BoardController")

        fun rename(declaration: String, newName: String) {
            myFixture.caret("lib/admin.ex", declaration)
            assertEquals(emptyList<String>(), myFixture.renameConflictsAtCaret(newName))
            myFixture.renameTargetAtCaret(newName)
            FileDocumentManager.getInstance().saveAllDocuments()
        }

        rename("defmodule <caret>PageController do", "HomeController")
        assertEquals(
            """
            alias Api.Admin.HomeController
            get "/web", Api.Admin.PageController, :home
            get "/board", Api.Admin.BoardController, :home
            get "/api", HomeController, :home
            """.trimIndent(),
            aliasAndRoutes(itself),
        )

        rename("defmodule Api.<caret>Admin do", "Backoffice.Admin")
        assertEquals(
            """
            alias Backoffice.Admin
            get "/web", Api.Admin.PageController, :home
            get "/board", Api.Admin.BoardController, :home
            get "/api", Admin.HomeController, :home
            """.trimIndent(),
            aliasAndRoutes(under),
        )
    }

    fun testRenamingAFunctionRewritesTheRoutesThatCallIt() {
        val router = actionsRouter() ?: return

        myFixture.caret("lib/actions.ex", "def <caret>home(conn, _params)")
        myFixture.renameTargetAtCaret("index")

        assertEquals(
            """
            get "/", ActionsController, :index
            get "/quoted", ActionsController, :"index"
            for action <- [:index, :other] do
            """.trimIndent(),
            text(router).lines().map(String::trim).filter { "index" in it || "home" in it }.joinToString("\n"),
        )
    }

    /** What an atom names is what Find Usages and Rename start from, and only a controller's function is found from its atom. */
    fun testAnActionStartsFindUsagesAndRenameOfEachFunctionItNames() {
        val router = actionsRouter() ?: return

        assertRows(
            """
            get "/", ActionsController, :<caret>home: 1 search, 1 rename
            get "/missing", ActionsController, :<caret>missing: 0 search, 0 rename
            get "/one", ActionsController, :<caret>one: 0 search, 0 rename
            live "/live", ActionsLive, :<caret>edit: 0 search, 0 rename
            plug :<caret>local: 0 search, 0 rename
            """
        ) {
            myFixture.caret(router, it)

            "${myFixture.searchTargetCountAtCaret()} search, ${myFixture.renameTargetsAtCaret().size} rename"
        }
    }

    fun testRenamingAFunctionFromAnActionThatNamesItRewritesBoth() {
        val router = actionsRouter() ?: return

        myFixture.caret(router, """get "/", ActionsController, :<caret>home""")
        myFixture.renameTargetAtCaret("index")

        assertTrue(text(router), """get "/", ActionsController, :index""" in text(router))
        assertTrue("def index(conn, _params), do: conn" in text(myFixture.findFileInTempDir("lib/actions.ex")))
    }

    /** The demo's router, the expansion answering every feature; `null` on a leg other than its lock's. */
    private fun demo(): VirtualFile? =
        router(DEMO_ROUTER)?.also {
            expanderSwitch(true, myFixture.testRootDisposable)
            HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        }

    /** Routes whose module, or whose action, differs from one route to the next made of the same code. */
    private fun loopRouter(): VirtualFile? {
        demo() ?: return null
        for ((path, name) in listOf("both" to "Both", "one" to "OneWeb.Both", "two" to "TwoWeb.Both")) {
            caller("defmodule $name do\n  def index(conn, _params), do: conn\nend", "lib/$path.ex")
        }
        caller(
            """
            defmodule Mixed do
              def show(conn, _params), do: conn
              def one(conn, _params), do: conn
              def two(conn, _params), do: conn
            end
            """,
            "lib/mixed.ex",
        )
        caller("defmodule MixedLive do\n  def mount(_params, _session, socket), do: {:ok, socket}\nend", "lib/mixed_live.ex")

        return caller(
            """
            defmodule LoopRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router
              for web <- [OneWeb, TwoWeb] do
                scope "/", web do
                  get "/both", Both, :index
                end
              end

              for action <-
                    [:show] do
                get "/mixed", Mixed, action
                live "/live", MixedLive, action
              end
              for action <- [:one, :two] do
                get "/#{action}", Mixed, action
              end
            end
            """
        ).virtualFile
    }

    private fun actionsRouter(): VirtualFile? {
        demo() ?: return null
        caller(
            """
            defmodule ActionsController do
              def home(conn, _params), do: conn
              def other(conn, _params), do: conn
              def one(conn), do: conn
            end
            """,
            "lib/actions.ex",
        )
        caller("defmodule ActionsLive do\n  def mount(_params, _session, socket), do: {:ok, socket}\nend", "lib/actions_live.ex")

        return caller(
            """
            defmodule ActionsRouter do
              use Phoenix.Router, helpers: false
              import Phoenix.LiveView.Router

              pipeline :browser do
                plug :local
              end

              get "/", ActionsController, :home
              get "/quoted", ActionsController, :"home"
              get "/missing", ActionsController, :missing
              get "/one", ActionsController, :one
              live "/live", ActionsLive, :edit

              for action <- [:home, :other] do
                get "/#{action}", ActionsController, action
              end

              def local(conn, _opts), do: conn
            end
            """
        ).virtualFile
    }

    /**
     * Each row of [expected] is the body of a router, the new name of the module `Web.`[declared], and what the rename makes
     * of the body; a `; ` ends a line of a body, and a `do` starts a block. Each row's `Web` is its own.
     */
    private fun assertRenames(expected: String, declared: String) {
        val rows = expected.trimIndent().lines().map { it.split(" | ") }
        val routers = rows.mapIndexed { index, (body) ->
            fun own(text: String) = text.replace(WEB, "Web$index")
            caller("defmodule ${own("Web.$declared")} do\n  def home(conn, _params), do: conn\nend", "lib/declared$index.ex")

            caller(
                own("defmodule Router$index do\n  use Phoenix.Router, helpers: false\n  $OPEN${written(body)}$CLOSE\nend"),
                "lib/router$index.ex",
            ).virtualFile
        }

        assertEquals(
            rows.joinToString("\n") { (body, newName, renamed) -> "$body | $newName | $renamed" },
            rows.withIndex().joinToString("\n") { (index, row) ->
                val (body, newName) = row
                val name = "Web.$declared".replace(WEB, "Web$index")
                myFixture.caret("lib/declared$index.ex", "defmodule ${name.substringBeforeLast('.')}.<caret>${name.substringAfterLast('.')} do")
                myFixture.renameTargetAtCaret(newName.replace(WEB, "Web$index"))
                FileDocumentManager.getInstance().saveAllDocuments()

                "$body | $newName | ${read(text(routers[index]), index)}"
            },
        )
    }

    /** [body], a row's, as a router writes it. */
    private fun written(body: String): String =
        body.replace("; ", "\n  ").replace(" do ", " do\n    ") + "\n  end"

    /** The row that [written] makes the body of [router]. */
    private fun read(router: String, index: Int): String =
        router.substringAfter(OPEN).substringBefore(CLOSE)
            .removeSuffix("\n  end")
            .replace(" do\n    ", " do ")
            .replace("\n  ", "; ")
            .replace("Web$index", "Web")

    /** A row's file, one of the demo's, and the place marked in it. */
    private fun demoDeclaration(router: VirtualFile, row: String): Pair<VirtualFile, String> =
        row.split(", ", limit = 2).let { (path, marked) -> router.parent.parent.parent.findFileByRelativePath(path)!! to marked }

    private fun callerDeclaration(row: String): Pair<VirtualFile, String> =
        row.split(", ", limit = 2).let { (path, marked) -> myFixture.findFileInTempDir(path) to marked }

    /** The line and the text of each usage in [router] of what is declared at [declaration]'s marked place. */
    @Suppress("UnstableApiUsage")
    private fun usagesIn(router: VirtualFile, declaration: Pair<VirtualFile, String>): String {
        myFixture.caret(declaration.first, declaration.second)

        return myFixture.singleTargetPsiUsagesAtCaretInScope(project, GlobalSearchScope.projectScope(project))
            .filter { it.file.virtualFile == router }
            .sortedBy { it.range.startOffset }
            .joinToString { "${line(it.file.text, it.range.startOffset)} ${it.range.substring(it.file.text)}" }
            .ifEmpty { "none" }
    }

    private fun aliasAndRoutes(router: VirtualFile): String =
        text(router).lines().map(String::trim).filter { it.startsWith("alias") || it.startsWith("get") }.joinToString("\n")

    private fun text(file: VirtualFile): String {
        myFixture.configureFromExistingVirtualFile(file)

        return myFixture.file.text
    }

    private companion object {
        val WEB = Regex("""\bWeb\b""")
        const val OPEN = "# open\n  "
        const val CLOSE = "\n  # close"
    }
}
