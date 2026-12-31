package org.elixir_lang.heex.reference

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.junit.read
import org.elixir_lang.model.psi.describeRange

/** A test over a project written anew for each value of "Run the expander" it is asked with. */
abstract class TemplateModuleTestCase : HeexHostTestCase() {
    /**
     * [ask]'s answer with "Run the expander" off, then on, with [files], each path's text, opened at the `<caret>` one of
     * them holds. The leg's SDK is the module's unless [sdk] is `false`.
     */
    protected fun <T> offAndOn(files: Map<String, String>, sdk: Boolean = true, ask: () -> T): List<T> {
        val answers = mutableListOf<T>()
        val answer = {
            answers += asked(files, ask)
        }
        if (sdk) eachExpander(module, testRootDisposable, answer) else eachExpanderSetting(testRootDisposable) { answer() }

        return answers
    }

    private fun <T> asked(files: Map<String, String>, ask: () -> T): T {
        val opened = files.entries.single { CARET in it.value }.key
        for ((path, text) in files) myFixture.addFileToProject(path, text)
        try {
            myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir(opened))

            return ask()
        } finally {
            val editors = FileEditorManager.getInstance(project)
            editors.openFiles.forEach(editors::closeFile)
            WriteAction.runAndWait<Throwable> { files.keys.forEach { path -> myFixture.findFileInTempDir(path).delete(this) } }
        }
    }

    /** Rename from the caret in [files] to [newName] leaves the files as in [expected], whatever "Run the expander" is. */
    protected fun assertRename(files: Map<String, String>, newName: String, expected: Map<String, String>) {
        val written = offAndOn(files) {
            myFixture.renameTargetAtCaret(newName)

            files.keys.map { path -> "$path\n${documentText(path)}" }
        }

        val whole = files.keys.map { path -> "$path\n${expected.getValue(path).replace(CARET, "")}" }
        assertEquals(listOf(whole, whole).joinToString("\n") { it.joinToString("\n") }, written.joinToString("\n") { it.joinToString("\n") })
    }

    private fun documentText(path: String): String =
        read { FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text }

    protected companion object {
        const val CARET = "<caret>"
        const val PAGE_EX = "lib/page_live.ex"
        const val PAGE_HEEX = "lib/page_live.html.heex"
        const val WEB_EX = "lib/web.ex"

        /** `use MyAppWeb, :live_view`'s module. */
        val WEB = mapOf(
            WEB_EX to
                """
                defmodule MyAppWeb do
                  def live_view do
                    quote do
                      use Phoenix.LiveView
                    end
                  end

                  defmacro __using__(which) when is_atom(which) do
                    apply(__MODULE__, which, [])
                  end
                end
                """.trimIndent() + "\n"
        )

        /** The text of a module [name] with the function `all/0`. */
        fun defining(name: String): String = "defmodule $name do\n  def all, do: [1, 2, 3]\nend\n"

        /** The text of a module [name] with the component `show/1`. */
        fun component(name: String): String =
            "defmodule $name do\n  use Phoenix.Component\n\n  def show(assigns), do: ~H\"<b>{render_slot(@inner_block)}</b>\"\nend\n"

        /** The LiveView `MyAppWeb.PageLive`, with [head] in its body, a `~H` of [template] and a template file of it, then [tail]. */
        fun page(head: String, template: String, tail: String = ""): Map<String, String> {
            val body = head.lines().joinToString("\n") { if (it.isEmpty()) it else "  $it" }

            return mapOf(
                PAGE_EX to "defmodule MyAppWeb.PageLive do\n$body\n  def count(assigns), do: ~H\"$template\"\n${tail}end\n",
                PAGE_HEEX to "$template\n",
            )
        }

        /** [this] with the caret in the file at [path] where [marked] has it, in the first place it is written there. */
        fun Map<String, String>.at(path: String, marked: String): Map<String, String> =
            changed(path) {
                check(marked.replace(CARET, "") in it) { "no $marked in $path" }
                it.replaceFirst(marked.replace(CARET, ""), marked)
            }

        /** [this] with the text of the file at [path] as [change] gives it. */
        fun Map<String, String>.changed(path: String, change: (String) -> String): Map<String, String> =
            this + (path to change(getValue(path)))
    }
}

/** A module's uses, and an `as:` name's, in a `~H` and in a template, as Find Usages lists them and Rename rewrites them. */
class TemplateModuleUsagesTest : TemplateModuleTestCase() {
    fun testModuleInSigilAndTemplate() {
        val files = PAGE.at(REPO_EX, "MyApp.Re<caret>po")

        assertUsages(
            files,
            "page_live.ex:5:MyApp.Repo", "page_live.ex:6:MyApp.Repo", "page_live.ex:8:Repo", "page_live.html.heex:1:Repo"
        )
        assertRename(
            files,
            "Storage",
            PAGE.changed(REPO_EX) { it.replace("MyApp.Repo", "Storage") }
                .changed(PAGE_EX) { it.replace("MyApp.Repo", "Storage").replace("Repo.all()", "Storage.all()") }
                .changed(PAGE_HEEX) { it.replace("Repo.all()", "Storage.all()") }
        )
    }

    fun testComponentModuleInTags() {
        val files = PAGE.at(BADGE_EX, "MyApp.Bad<caret>ge")

        assertUsages(
            files,
            "page_live.ex:4:MyApp.Badge", "page_live.ex:8:Badge", "page_live.ex:8:Badge",
            "page_live.html.heex:1:Badge", "page_live.html.heex:1:Badge"
        )
        assertRename(files, "Label", PAGE.mapValues { (_, text) -> text.replace("MyApp.Badge", "Label").replace("Badge", "Label") })
    }

    fun testFullNameInTag() {
        val files = page("", "<MyApp.Badge.show>c</MyApp.Badge.show>") + BADGE

        assertUsages(
            files.at(BADGE_EX, "MyApp.Bad<caret>ge"),
            "page_live.ex:3:MyApp.Badge", "page_live.ex:3:MyApp.Badge",
            "page_live.html.heex:1:MyApp.Badge", "page_live.html.heex:1:MyApp.Badge"
        )
        assertRename(
            files.at(BADGE_EX, "MyApp.Bad<caret>ge"),
            "MyApp.Label",
            files.mapValues { (_, text) -> text.replace("MyApp.Badge", "MyApp.Label") }
        )
    }

    fun testAsName() {
        val files = PAGE.at(PAGE_EX, "as: Sto<caret>re")

        assertUsages(files, "page_live.ex:8:Store", "page_live.html.heex:1:Store")
        assertRename(files, "Shop", PAGE.mapValues { (_, text) -> text.replace("Store", "Shop") })
    }

    fun testAsNameInTag() {
        val files = page(
            "alias MyApp.Badge\nalias MyApp.Badge, as: Chip",
            "<Badge.show>a</Badge.show><Chip.show>b</Chip.show>"
        ) + BADGE

        assertUsages(
            files.at(PAGE_EX, "as: Ch<caret>ip"),
            "page_live.ex:4:Chip", "page_live.ex:4:Chip", "page_live.html.heex:1:Chip", "page_live.html.heex:1:Chip"
        )
        assertRename(files.at(PAGE_EX, "as: Ch<caret>ip"), "Seal", files.mapValues { (_, text) -> text.replace("Chip", "Seal") })
        assertUsages(
            files.at(BADGE_EX, "MyApp.Bad<caret>ge"),
            "page_live.ex:2:MyApp.Badge", "page_live.ex:3:MyApp.Badge", "page_live.ex:4:Badge", "page_live.ex:4:Badge",
            "page_live.html.heex:1:Badge", "page_live.html.heex:1:Badge"
        )
    }

    fun testAsNameHeadsATag() {
        val files = page("alias MyAppWeb.Components, as: C", "<C.Button.show>b</C.Button.show>", "  def button, do: C.Button.show(1)\n") +
            ("lib/button.ex" to component("MyAppWeb.Components.Button"))

        assertUsages(
            files.at(PAGE_EX, "as: <caret>C"),
            "page_live.ex:3:C", "page_live.ex:3:C", "page_live.ex:4:C", "page_live.html.heex:1:C", "page_live.html.heex:1:C"
        )
        assertRename(
            files.at(PAGE_EX, "as: <caret>C"),
            "D",
            files.mapValues { (_, text) -> text.replace("as: C", "as: D").replace("C.Button", "D.Button") }
        )
        assertUsages(
            files.at("lib/button.ex", "MyAppWeb.Components.But<caret>ton"),
            "page_live.ex:3:C.Button", "page_live.ex:3:C.Button", "page_live.ex:4:C.Button",
            "page_live.html.heex:1:C.Button", "page_live.html.heex:1:C.Button"
        )
        assertRename(
            files.at("lib/button.ex", "MyAppWeb.Components.But<caret>ton"),
            "MyAppWeb.Components.Link",
            files.mapValues { (_, text) -> text.replace("Button", "Link") }
        )
    }

    fun testAliasAfterUse() {
        val files = page("use MyAppWeb, :live_view\n\nalias MyApp.Repo", "{Repo.all()}") + REPO + WEB

        assertShortName(files, "page_live.ex:4:MyApp.Repo", "page_live.ex:5:Repo", "page_live.html.heex:1:Repo")
    }

    fun testAliasFromUse() {
        val files = page("use MyAppWeb, :live_view", "{Repo.all()}") + REPO + WEB.changed(WEB_EX) {
            it.replace("use Phoenix.LiveView", "alias MyApp.Repo")
        }

        assertShortName(files, "page_live.ex:3:Repo", "page_live.html.heex:1:Repo", "web.ex:4:MyApp.Repo")
    }

    fun testRenameOutOfTheNamespaceOfAnAliasFromUse() {
        val files = page("use MyAppWeb, :live_view", "{Badge.show(1)}<Badge.show>b</Badge.show>") + BADGE + WEB.changed(WEB_EX) {
            it.replace("use Phoenix.LiveView", "alias MyApp.Badge")
        }

        assertRename(
            files.at(BADGE_EX, "MyApp.Bad<caret>ge"),
            "Other.Label",
            files.mapValues { (_, text) -> text.replace("MyApp.Badge", "Other.Label").replace("Badge.show", "Other.Label.show") }
        )
    }

    fun testAliasInFunction() {
        val files = REPO + (PAGE_EX to
            """
            defmodule MyAppWeb.PageLive do
              def render(assigns) do
                alias MyApp.Repo
                ~H"{Repo.all()}"
              end
            end
            """.trimIndent() + "\n")

        assertShortName(files, "page_live.ex:3:MyApp.Repo", "page_live.ex:4:Repo")
    }

    fun testAliasInTemplate() {
        val files = page("", "<% alias MyApp.Repo %>{Repo.all()}") + REPO

        assertShortName(
            files,
            "page_live.ex:3:MyApp.Repo", "page_live.ex:3:Repo", "page_live.html.heex:1:MyApp.Repo", "page_live.html.heex:1:Repo"
        )
    }

    fun testAsNameInTemplate() {
        val files = page("", "<% alias MyApp.Repo, as: R %>{R.all()}") + REPO

        assertUsages(files.at(PAGE_EX, "as: <caret>R"), "page_live.ex:3:R")
        assertUsages(files.at(PAGE_HEEX, "as: <caret>R"), "page_live.html.heex:1:R")
        assertRename(files.at(PAGE_HEEX, "as: <caret>R"), "S", files.changed(PAGE_HEEX) { it.replace("as: R", "as: S").replace("{R", "{S") })
    }

    fun testNestedName() {
        val files = page("alias MyApp.Repo", "{Repo.Query.all()}") + REPO + (QUERY_EX to defining("MyApp.Repo.Query"))

        assertUsages(
            files.at(QUERY_EX, "MyApp.Repo.Que<caret>ry"),
            "page_live.ex:3:Repo.Query", "page_live.html.heex:1:Repo.Query"
        )
        assertRename(
            files.at(QUERY_EX, "MyApp.Repo.Que<caret>ry"),
            "MyApp.Repo.Search",
            files.mapValues { (_, text) -> text.replace("Query", "Search") }
        )
        assertUsages(files.at(REPO_EX, "MyApp.Re<caret>po"), "page_live.ex:2:MyApp.Repo")
    }

    fun testEmbeddedTemplate() {
        val files = REPO + mapOf(
            "lib/page_html.ex" to
                """
                defmodule MyAppWeb.PageHTML do
                  use Phoenix.Component
                  embed_templates "page_html/*"
                  alias MyApp.Repo
                end
                """.trimIndent() + "\n",
            "lib/page_html/index.html.heex" to "<p>{Repo.all()}</p>\n",
        )

        assertShortName(files, "index.html.heex:1:Repo", "page_html.ex:4:MyApp.Repo")
    }

    fun testFunctionFromFile() {
        val files = REPO + mapOf(
            "lib/show.ex" to
                """
                defmodule MyAppWeb.Show do
                  require EEx
                  EEx.function_from_file(:def, :show, Path.expand("show.eex", __DIR__), [])
                  alias MyApp.Repo
                end
                """.trimIndent() + "\n",
            "lib/show.eex" to "<p><%= Repo.all() %></p>\n",
        )

        assertShortName(files, "show.eex:1:Repo", "show.ex:4:MyApp.Repo")
    }

    fun testOlderSigils() {
        for (sigil in listOf("L", "E")) {
            val files = REPO + (PAGE_EX to
                """
                defmodule MyAppWeb.PageLive do
                  alias MyApp.Repo
                  def render(assigns), do: ~$sigil"<p><%= Repo.all() %> <%= MyApp.Repo.all() %></p>"
                end
                """.trimIndent() + "\n")

            assertShortName(files, "page_live.ex:2:MyApp.Repo", "page_live.ex:3:MyApp.Repo", "page_live.ex:3:Repo")
            assertUsages(files.at(REPO_EX, "al<caret>l"), "page_live.ex:3:all", "page_live.ex:3:all")
            assertRename(files.at(REPO_EX, "al<caret>l"), "every", files.mapValues { (_, text) -> text.replace("all", "every") })
        }
    }

    fun testFullNameInSigil() {
        val files = page("", "{MyApp.Repo.all()}") + REPO

        assertUsages(files.at(REPO_EX, "MyApp.Re<caret>po"), "page_live.ex:3:MyApp.Repo", "page_live.html.heex:1:MyApp.Repo")
        assertRename(
            files.at(REPO_EX, "MyApp.Re<caret>po"),
            "MyApp.Storage",
            files.mapValues { (_, text) -> text.replace("MyApp.Repo", "MyApp.Storage") }
        )
    }

    fun testRenameFromSigil() {
        val files = page("alias MyApp.Repo, as: R", "{MyApp.Repo.all()}") + REPO

        assertRename(
            files.at(PAGE_EX, "{MyApp.Re<caret>po.all()}"),
            "MyApp.Storage",
            files.mapValues { (_, text) -> text.replace("MyApp.Repo", "MyApp.Storage") }
        )
    }

    fun testDocumentationExample() {
        val files = REPO + (DOCS_EX to
            """
            defmodule Docs do
              alias MyApp.Repo

              @doc $QUOTES
              Example:

                  iex> MyApp.Repo.all()
                  [1, 2, 3]
                  iex> Repo.all()
                  [1, 2, 3]

              More prose.
              $QUOTES
              def f, do: Repo.all()
            end
            """.trimIndent() + "\n")

        assertUsages(files.at(REPO_EX, "MyApp.Re<caret>po"), "docs.ex:14:Repo", "docs.ex:2:MyApp.Repo", "docs.ex:7:MyApp.Repo")
        assertRename(
            files.at(REPO_EX, "MyApp.Re<caret>po"),
            "MyApp.Storage",
            files.mapValues { (_, text) -> text.replace("MyApp.Repo", "MyApp.Storage").replace("do: Repo", "do: Storage") }
        )
    }

    fun testModuleDeclaredInDocumentationExample() {
        val files = mapOf(DOCS_EX to
            """
            defmodule Docs do
              @doc $QUOTES
              Example:

                  defmodule Counter do
                    def zero, do: 0
                  end

                  Counter.zero()

              More prose.
              $QUOTES
              def f, do: :ok
            end
            """.trimIndent() + "\n")

        assertUsages(files.at(DOCS_EX, "defmodule Coun<caret>ter"), "docs.ex:9:Counter")
        assertRename(
            files.at(DOCS_EX, "defmodule Coun<caret>ter"),
            "Tally",
            files.mapValues { (_, text) -> text.replace("Counter", "Tally") }
        )
    }

    fun testChildOfCurrentModule() {
        val files = page("", "{__MODULE__.Child.all()}") + ("lib/child.ex" to defining("MyAppWeb.PageLive.Child"))

        assertUsages(
            files.at("lib/child.ex", "MyAppWeb.PageLive.Chi<caret>ld"),
            "page_live.ex:3:__MODULE__.Child", "page_live.html.heex:1:__MODULE__.Child"
        )
        assertRename(
            files.at("lib/child.ex", "MyAppWeb.PageLive.Chi<caret>ld"),
            "MyAppWeb.PageLive.Kid",
            files.mapValues { (_, text) ->
                text.replace("MyAppWeb.PageLive.Child", "MyAppWeb.PageLive.Kid").replace("__MODULE__.Child", "MyAppWeb.PageLive.Kid")
            }
        )
    }

    fun testTopLevelNamesake() {
        val repos = PAGE + (TOP_REPO_EX to defining("Repo"))
        val badges = PAGE + ("lib/top_badge.ex" to component("Badge"))

        assertUsages(repos.at(TOP_REPO_EX, "Re<caret>po"))
        assertRename(repos.at(TOP_REPO_EX, "Re<caret>po"), "Depot", repos.changed(TOP_REPO_EX) { it.replace("Repo", "Depot") })
        assertUsages(badges.at("lib/top_badge.ex", "Bad<caret>ge"))
        assertRename(
            badges.at("lib/top_badge.ex", "Bad<caret>ge"),
            "Label",
            badges.changed("lib/top_badge.ex") { it.replace("Badge", "Label") }
        )
    }

    fun testNamesakeDeclaredBelow() {
        val nested = component("Card").prependIndent("  ").trimEnd() + "\n"
        val files = page("use Phoenix.Component", "<Card.show>a</Card.show>{Card.show(1)}", nested) +
            (TOP_CARD_EX to component("Card"))

        assertUsages(
            files.at(TOP_CARD_EX, "Ca<caret>rd do"),
            "page_live.ex:3:Card", "page_live.ex:3:Card", "page_live.ex:3:Card",
        )
        assertUsages(
            files.at(PAGE_EX, "defmodule Ca<caret>rd do"),
            "page_live.html.heex:1:Card", "page_live.html.heex:1:Card", "page_live.html.heex:1:Card",
        )
        assertRename(
            files.at(TOP_CARD_EX, "Ca<caret>rd do"),
            "Panel",
            files.changed(TOP_CARD_EX) { it.replace("Card", "Panel") }
                .changed(PAGE_EX) { it.replace("Card.show", "Panel.show") }
        )
    }

    fun testNamesakeNestedInAnotherModule() {
        val nested = component("Card").prependIndent("    ").trimEnd()
        val files = page("use Phoenix.Component", "<Card.show>a</Card.show>{Card.show(1)}", "  defmodule Row do\n$nested\n  end\n")
            .changed(PAGE_HEEX) { "$it{~H\"<Card.show />\"}\n" } + (TOP_CARD_EX to component("Card"))

        assertUsages(
            files.at(TOP_CARD_EX, "Ca<caret>rd do"),
            "page_live.ex:3:Card", "page_live.ex:3:Card", "page_live.ex:3:Card",
            "page_live.html.heex:1:Card", "page_live.html.heex:1:Card", "page_live.html.heex:1:Card",
            "page_live.html.heex:2:Card",
        )
        assertUsages(files.at(PAGE_EX, "defmodule Ca<caret>rd do"))
    }

    fun testTemplateWithNoOwner() {
        val files = REPO + mapOf(
            PAGE_EX to
                """
                defmodule MyAppWeb.PageLive do
                  alias MyApp.Repo
                  def all, do: Repo.all()
                end

                defmodule MyAppWeb.Second do
                end
                """.trimIndent() + "\n",
            PAGE_HEEX to "{Repo.all()} {MyApp.Repo.all()}\n",
        )

        assertUsages(
            files.at(REPO_EX, "MyApp.Re<caret>po"),
            "page_live.ex:2:MyApp.Repo", "page_live.ex:3:Repo", "page_live.html.heex:1:MyApp.Repo"
        )
        assertRename(
            files.at(REPO_EX, "MyApp.Re<caret>po"),
            "MyApp.Store",
            files.mapValues { (_, text) -> text.replace("MyApp.Repo", "MyApp.Store").replace("do: Repo", "do: Store") }
        )
    }

    /** Find Usages of `MyApp.Repo` lists [usages], and Rename to `MyApp.Storage` writes `Storage` for `Repo` everywhere. */
    private fun assertShortName(files: Map<String, String>, vararg usages: String) {
        assertUsages(files.at(REPO_EX, "MyApp.Re<caret>po"), *usages)
        assertRename(
            files.at(REPO_EX, "MyApp.Re<caret>po"),
            "MyApp.Storage",
            files.mapValues { (_, text) -> text.replace("Repo", "Storage") }
        )
    }

    /** Find Usages from the caret in [files] lists [expected], whatever "Run the expander" is. */
    private fun assertUsages(files: Map<String, String>, vararg expected: String) {
        val found = offAndOn(files) {
            myFixture.usageViewUsagesAtCaret(project).let { usages ->
                read { usages.map { (file, range) -> describeRange(file, range) }.sorted() }
            }
        }

        val sorted = expected.sorted()
        assertEquals(listOf(sorted, sorted).joinToString("\n"), found.joinToString("\n"))
    }

    private companion object {
        const val QUOTES = "\"\"\""
        const val REPO_EX = "lib/repo.ex"
        const val TOP_REPO_EX = "lib/top_repo.ex"
        const val TOP_CARD_EX = "lib/card.ex"
        const val QUERY_EX = "lib/query.ex"
        const val BADGE_EX = "lib/badge.ex"
        const val DOCS_EX = "lib/docs.ex"

        val REPO = mapOf(REPO_EX to defining("MyApp.Repo"))
        val BADGE = mapOf(BADGE_EX to component("MyApp.Badge"))

        val PAGE = REPO + BADGE + mapOf(
            PAGE_EX to
                """
                defmodule MyAppWeb.PageLive do
                  use Phoenix.LiveView

                  alias MyApp.Badge
                  alias MyApp.Repo
                  alias MyApp.Repo, as: Store

                  def count(assigns), do: ~H"<Badge.show>{length(Repo.all())} {length(Store.all())}</Badge.show>"
                end
                """.trimIndent() + "\n",
            PAGE_HEEX to "<Badge.show>{length(Repo.all())} {length(Store.all())}</Badge.show>\n",
        )
    }
}
