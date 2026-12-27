package org.elixir_lang.model.psi.route

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestUtil
import org.elixir_lang.code_insight.recordedIn
import org.elixir_lang.code_insight.renameUsageRangesAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.quickDocumentationsAtCaret
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.PhoenixRouterFixture
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.inspection.References
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.impl.outermostEndingHere
import org.elixir_lang.psi.outerMostQualifiableAlias
import org.elixir_lang.structure_view.Model
import java.io.File

/**
 * What a Phoenix route's module, written in its router, refers to, in the generated project
 * [PhoenixRouterFixture.routeTie]; on a leg other than its lock's the tests of that project assert nothing.
 */
class RouteModuleReferenceTest : LegSdkFixtureTestCase() {
    fun testARoutesModuleIsTheOnePhoenixRoutesTo() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            get "/", <caret>PageController: DemoWeb.PageController
            post "/users/update-password", <caret>UserSessionController: DemoWeb.UserSessionController
            live "/users/settings", UserLive.<caret>Settings: DemoWeb.UserLive.Settings
            live "/users/settings", <caret>UserLive.Settings: none
            forward "/mailbox", Plug.Swoosh.<caret>MailboxPreview: Plug.Swoosh.MailboxPreview
            """
        ) { symbols(router, it) }
    }

    fun testWithTheExpanderOffARoutesModuleIsReadAsWritten() {
        val router = router(DEMO_ROUTER) ?: return
        disableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            get "/", <caret>PageController: none
            post "/users/update-password", <caret>UserSessionController: none
            live "/users/settings", UserLive.<caret>Settings: none
            live "/users/settings", <caret>UserLive.Settings: none
            forward "/mailbox", Plug.Swoosh.<caret>MailboxPreview: Plug.Swoosh.MailboxPreview
            """
        ) { symbols(router, it) }
    }

    fun testGoToDeclarationOnARoutesModuleLandsOnIt() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            get "/", <caret>PageController: page_controller.ex:1
            live "/users/settings", UserLive.<caret>Settings: settings.ex:1
            """
        ) {
            myFixture.caret(router, it)
            destinationsAtCaret(::locationOf)
        }
    }

    fun testThePsiReferenceOfARoutesModuleResolvesToIt() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertRows(
            """
            get "/", <caret>PageController: page_controller.ex:1
            live "/users/settings", UserLive.<caret>Settings: settings.ex:1
            """
        ) { marked ->
            myFixture.caret(router, marked)

            read { (aliasAtCaret().reference as PsiPolyVariantReference).multiResolve(false).map { locationOf(it.element!!) } }
                .joinToString()
        }
    }

    fun testTheReferencesInspectionReportsNoRoutedModule() {
        val router = router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)

        assertEquals(emptyList<String>(), reported(router))
    }

    fun testEachArgumentOfARouteIsAnsweredWithTheModuleAndActionPhoenixRoutesTo() {
        val router = router(SHAPES_ROUTER) ?: return

        assertRows(
            """
            resources "/users", <caret>UserController: module RouteTie.UserController
            get "/verb", <caret>PageController: module RouteTie.PageController
            get "/verb", PageController, <caret>:verb: action verb of RouteTie.PageController
            live "/x", X.<caret>Index: live module RouteTie.X.Index
            live "/x", <caret>X.Index: none
            live "/x", X.Index, <caret>:index: live action index of RouteTie.X.Index
            get "/c", <caret>C: module A.B.C
            get "/noalias", NoAlias.<caret>Controller: module NoAlias.Controller
            "/for/#{name}", RouteTie.<caret>ForController: module RouteTie.ForController
            for name <- [<caret>:one: action one of RouteTie.ForController
            import Phoenix.LiveView.<caret>Router: none
            live_session <caret>:tie: none
            """
        ) { marked ->
            myFixture.caret(router, marked)
            val node = read {
                PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), ElixirAtom::class.java)
                    ?: aliasAtCaret()
            }

            read { ExpanderSource.routeArguments(node) }.map(::shown).sorted().joinToString().ifEmpty { "none" }
        }
    }

    /** `get`'s options may be any term, so an alias there names the module it says and not the one routed to. */
    fun testAnAliasThatIsARoutesOptionsKeepsItsOwnModule() {
        val router = callerRouter() ?: return

        assertRows("""get "/options", PageController, DemoWeb.<caret>PageHTML: DemoWeb.PageHTML""") { symbols(router, it) }
    }

    /** One alias in a loop that Phoenix routes to a module of each scope isn't missing where one of them is. */
    fun testAnAliasRoutedToSeveralModulesIsNotReportedMissing() {
        val router = callerRouter() ?: return

        assertRows("""get "/each", <caret>UserSessionController: DemoWeb.UserSessionController""") { symbols(router, it) }
        assertEquals(listOf("MissingController", "OtherWeb", "MissingOptions"), reported(router))
    }

    /** Each module the routes go to is certain, so each is offered, and never the module of the name as written. */
    fun testAnAliasRoutedToSeveralModulesLeadsToEach() {
        val router = loopRouter() ?: return

        assertRows(
            """
            get "/both", <caret>Both: one.ex:1, two.ex:1
            get "/twice", <caret>Twice: one_twice.ex:1, two_twice.ex:1
            get "/neither", <caret>Neither: none
            """
        ) {
            myFixture.caret(router, it)
            destinationsAtCaret(::locationOf).replace("\n", ", ")
        }
    }

    fun testQuickDocumentationOnAnAliasRoutedToSeveralModulesOffersEach() {
        val router = loopRouter() ?: return

        assertRows(
            """
            get "/both", <caret>Both: Docs of OneWeb.Both., Docs of TwoWeb.Both.
            get "/twice", <caret>Twice: Docs of OneWeb.Twice., Docs of OneWeb.Twice., Docs of TwoWeb.Twice.
            get "/neither", <caret>Neither: undocumented
            """
        ) {
            myFixture.caret(router, it)
            shownDocumentation()
        }
    }

    fun testQuickDocumentationOnAnAliasRoutedToOneModuleOffersEachOfItsDeclarations() {
        val router = loopRouter() ?: return

        assertRows("""get "/one-twice", <caret>Twice: Docs of OneWeb.Twice., Docs of OneWeb.Twice.""") {
            myFixture.caret(router, it)
            shownDocumentation()
        }
    }

    /** The name an `as:` gives has no route to read, so finding what documents it waits for no file's expansion. */
    fun testQuickDocumentationOnTheNameAnAliasGivesExpandsNoFile() {
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Used do\n  @moduledoc \"Docs of Used.\"\nend", "lib/used.ex")
        val file = caller("defmodule Named do\n  alias Used, as: U\n  def f, do: U\nend", "lib/named.ex")
        myFixture.caret(file.virtualFile, "alias Used, as: <caret>U")

        assertEquals("Docs of Used.", shownDocumentation())
        assertFalse(expanded(file))
    }

    /** An alias that other routes read as another module isn't one module's to rename. */
    fun testRenamingOneOfTheModulesAnAliasIsRoutedToLeavesTheAlias() {
        loopRouter() ?: return

        myFixture.caret("lib/one.ex", "defmodule OneWeb.<caret>Both do")

        assertEquals(listOf("one.ex"), myFixture.renameUsageRangesAtCaret().map { (file) -> file.name })
    }

    /** Go To Implementation at a routed protocol asks for the protocol Phoenix routes to, from its alias too. */
    fun testGoToImplementationOnARoutesModuleListsItsImplementations() {
        router(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        caller(
            """
            defprotocol DemoWeb.Described do
              def describe(term)
            end

            defimpl DemoWeb.Described, for: Atom do
              def describe(atom), do: atom
            end
            """,
            "lib/described.ex",
        )
        val router = caller(
            """
            defmodule ProtocolRouter do
              use Phoenix.Router, helpers: false

              scope "/", DemoWeb do
                get "/described", Described, :index
              end
            end
            """
        ).virtualFile

        myFixture.caret(router, """get "/described", <caret>Described""")

        assertEquals(
            listOf("described.ex:5"),
            CodeInsightTestUtil.gotoImplementation(myFixture.editor, myFixture.file).targets.map(::locationOf),
        )
        assertEquals(
            listOf("described.ex:5"),
            read { DefinitionsScopedSearch.search(aliasAtCaret()).findAll().map(::locationOf) },
        )
    }

    /** Find Usages reads each file it finds a usage in as written, so it waits for no file's expansion. */
    @Suppress("UnstableApiUsage")
    fun testFindUsagesExpandsNoFileItFindsAUsageIn() {
        enableExpander(myFixture.testRootDisposable)
        val used = caller(
            """
            defmodule Used do
              defmacro __using__(_) do
                quote do
                  import Used
                end
              end

              def f(x), do: x
            end
            """,
            "lib/used.ex",
        )
        val callers = listOf(
            "import Used" to "f(1)",
            "use Used" to "f(1)",
            "alias Used, as: U" to "U.f(1)",
            "require Used, as: U" to "U.f(1)",
            "@moduledoc false" to "Used.f(1)",
        ).mapIndexed { index, (directive, call) ->
            directive to caller("defmodule Caller$index do\n  $directive\n  def g, do: $call\nend", "lib/caller$index.ex")
        }

        for (target in listOf("defmodule <caret>Used do", "def <caret>f(x)")) {
            myFixture.caret(used.virtualFile, target)
            val usages = myFixture.singleTargetPsiUsagesAtCaret(project)

            assertEquals(
                callers.joinToString("\n") { (directive) -> "$target, $directive: found" },
                callers.joinToString("\n") { (directive, caller) ->
                    val found = if (usages.any { it.file.virtualFile == caller.virtualFile }) "found" else "missed"

                    "$target, $directive: $found${if (expanded(caller)) ", expanded" else ""}"
                },
            )
        }
    }

    /** The structure view looks for the macros each `use` injects, and waits for no file's expansion to do it. */
    fun testTheStructureViewExpandsNoFileWithAUse() {
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Used do\n  defmacro __using__(_), do: nil\nend", "lib/used.ex")
        val file = caller("defmodule Shown do\n  use Used\n  def f, do: 1\nend", "lib/shown.ex")

        read { Model(file as ElixirFile, null).root.children.single().children }

        assertFalse(expanded(file))
    }

    /** A signature names a struct parameter after its module as written. */
    fun testASignatureOfAStructParameterExpandsNoFile() {
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule Used.Person do\n  defstruct [:name]\nend", "lib/used.ex")
        val file = caller("defmodule Signed do\n  alias Used.Person\n  def f(%Person{}), do: 1\nend", "lib/signed.ex")

        assertEquals("f(person)", recordedIn(file, "Signed", "f/1"))
        assertFalse(expanded(file))
    }

    /** The `Docs of` sentence of each target Quick Documentation offers at the caret, or all it shows without one. */
    private fun shownDocumentation(): String =
        myFixture.quickDocumentationsAtCaret(project)
            .map { html -> html?.let { Regex("""Docs of [\w.]+""").find(it)?.value ?: it } ?: "undocumented" }
            .sorted()
            .joinToString()
            .ifEmpty { "none" }

    /** Whether [file]'s expansion is held, as it is once anything has asked for it. */
    private fun expanded(file: PsiFile): Boolean =
        read { ProjectModules.getInstance(project).indexedHeld(file as ElixirFile, inputs(file)) } != null

    /**
     * A router whose loop routes one alias to a module of each scope, beside a top-level module of the alias's own name;
     * two files declare `OneWeb.Twice`.
     */
    private fun loopRouter(): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)
        for ((path, name) in listOf(
            "both" to "Both",
            "neither" to "Neither",
            "one" to "OneWeb.Both",
            "two" to "TwoWeb.Both",
            "one_twice" to "OneWeb.Twice",
            "one_twice_again" to "OneWeb.Twice",
            "two_twice" to "TwoWeb.Twice",
        )) {
            caller("defmodule $name do\n  @moduledoc \"Docs of $name.\"\nend", "lib/$path.ex")
        }

        return caller(
            """
            defmodule LoopRouter do
              use Phoenix.Router, helpers: false

              for web <- [OneWeb, TwoWeb] do
                scope "/", web do
                  get "/both", Both, :index
                  get "/neither", Neither, :index
                  get "/twice", Twice, :index
                end
              end

              scope "/", OneWeb do
                get "/one-twice", Twice, :index
              end
            end
            """
        ).virtualFile
    }

    private fun callerRouter(): VirtualFile? {
        router(DEMO_ROUTER) ?: return null
        enableExpander(myFixture.testRootDisposable)

        return caller(
            """
            defmodule CallerRouter do
              use Phoenix.Router, helpers: false

              scope "/", DemoWeb do
                get "/options", PageController, DemoWeb.PageHTML
                get "/missing", MissingController, :index
              end

              for web <- [DemoWeb, OtherWeb] do
                scope "/", web do
                  get "/each", UserSessionController, :create
                  get "/each-options", UserSessionController, MissingOptions
                end
              end
            end
            """
        ).virtualFile
    }

    /** The project's router at [path], its files the module's; `null` on a leg other than its lock's. */
    private fun router(path: String): VirtualFile? {
        val compiled = phoenixDemo(PhoenixRouterFixture.routeTie) ?: return null
        // The project's `mix.exs` starts a sync, whose libraries would otherwise be added while a file is highlighted.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return LocalFileSystem.getInstance().findFileByIoFile(File(compiled.project, path))!!
    }

    /** Each row of [expected], a marked place and what [answer] gives there. */
    private fun assertRows(expected: String, answer: (String) -> String) {
        val rows = expected.trimIndent()

        assertEquals(rows, rows.lines().joinToString("\n") { row -> row.substringBeforeLast(": ").let { "$it: ${answer(it)}" } })
    }

    @Suppress("UnstableApiUsage")
    private fun symbols(file: VirtualFile, marked: String): String {
        myFixture.caret(file, marked)

        return read {
            // The outermost alias hosts the reference of each of its segments.
            val host = aliasAtCaret().outerMostQualifiableAlias()

            PsiSymbolReferenceService.getService().getReferences(host)
                .filter { it.absoluteRange.contains(myFixture.caretOffset) }
                .flatMap { it.resolveReference() }
                .map { (it as? ModuleSymbol)?.moduleName ?: "$it" }
        }
            .joinToString()
            .ifEmpty { "none" }
    }

    /** The alias ending at the segment the caret is in. Run in a read action. */
    private fun aliasAtCaret(): QualifiableAlias =
        PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), QualifiableAlias::class.java)!!
            .outermostEndingHere()

    /** The text of each node of [file] the References inspection reports. */
    private fun reported(file: VirtualFile): List<String> {
        myFixture.enableInspections(References::class.java)
        myFixture.configureFromExistingVirtualFile(file)

        return myFixture.doHighlighting(HighlightSeverity.ERROR)
            .filter { it.inspectionToolId == "ElixirReferences" }
            .map { it.text }
    }

    private fun shown(argument: RouteArgument): String =
        (if (argument.live) "live " else "") +
            (argument.action?.let { "action $it of " } ?: "module ") +
            argument.module.removePrefix("Elixir.")

    private companion object {
        const val DEMO_ROUTER = "lib/demo_web/router.ex"
        const val SHAPES_ROUTER = "routers/route_tie_shapes_router.ex"
    }
}
