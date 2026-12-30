package org.elixir_lang.model.psi.config

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.documentationTargetAtCaret
import org.elixir_lang.documentation.followedLinkAtCaret
import org.elixir_lang.documentation.injectedQuickDocumentationsAtCaret
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.documentation.quickDocumentationsAtCaret
import org.elixir_lang.documentation.renderedAfterPointerRoundTrip
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.settings.ElixirExperimentalSettings

/**
 * Quick Documentation on a config key, over a project on disk: an `import_config` under a light fixture's `temp://` files
 * declines.
 */
class ConfigKeyDocumentationHeavyTest : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
    }

    fun testBothEndsAnswerAlike() {
        fixture()

        val read = documentationAt(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")

        assertEquals(RETRIES, read)
        assertEquals(RETRIES, documentationAt("config/dev.exs", "config :my_app, :ret<caret>ries, 5"))
        assertEquals(RETRIES, documentationAt("config/config.exs", "ret<caret>ries: 3"))
    }

    fun testAModuleKey() {
        fixture(configEnd = "config :my_app, :my_app_cache, size: 1\n")

        val repo = "config :my_app, MyApp.Repo\nconfig/config.exs:4\nconfig/test.exs:3"
        assertPages(repo, "Stores what the app keeps.", READS to "get_env(:my_app, MyApp.Re<caret>po)")
        assertPages(repo, "Stores what the app keeps.", "config/config.exs" to "MyApp.Re<caret>po, pool_size: 10")

        val cache = "config :my_app, :my_app_cache\nconfig/config.exs:12"
        assertPages(cache, "Keeps what was asked for.", READS to "get_env(:my_app, :my_app_ca<caret>che)")
    }

    fun testASetInLinkShowsTheLine() {
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals("config :my_app, :retries, 5\nconfig/dev.exs:4", followed(html, "config/dev.exs:4"))
    }

    fun testALinkToALineThatHasSinceMovedOpensNothing() {
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        write("config/dev.exs", "# moved\n" + read("config/dev.exs"))

        assertEquals("", followed(html, "config/dev.exs:4"))
    }

    fun testAFileOutsideTheProjectFolderShowsItsFullPath() {
        ElixirExperimentalSettings.instance.state.enableExpander = false
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")

        val shown = popupText(myFixture.quickDocumentationAtCaret(project).orEmpty(), fromFixture = false)

        assertEquals("${myFixture.tempDirPath}/config/config.exs:3", shown.lines()[1])
    }

    fun testWithTheExpanderOff() {
        ElixirExperimentalSettings.instance.state.enableExpander = false
        fixture(configEnd = "opts = [pool: 5]\nconfig :my_app, opts\n")

        assertDocumentation(RETRIES, READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
    }

    fun testSiblingProjectsAreNamedFromTheProjectFolder() {
        ElixirExperimentalSettings.instance.state.enableExpander = false
        val one = siblingProject("one")
        siblingProject("two")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        myFixture.caret(one.findFileByRelativePath("lib/reader.ex")!!, "get_env(:my_app, :lev<caret>el)")

        val (first, second) = listOf("one", "two").map { "${FileUtil.toSystemDependentName("$it/config/config.exs")}:3" }
        assertEquals(
            "config :my_app, :level\n$first\n$second",
            popupText(myFixture.quickDocumentationAtCaret(project).orEmpty()),
        )
    }

    fun testTheTargetFromItsPointerGivesTheSameText() {
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
        val before = myFixture.quickDocumentationAtCaret(project)
        assertNotNull(before)

        val after = renderedAfterPointerRoundTrip(myFixture.documentationTargetAtCaret(project)!!)

        assertEquals(before, after)
    }

    fun testALineInElse() {
        fixture(configEnd = "if config_env() == :prod do\n  config :my_app, mode: :live\nelse\n  config :my_app, mode: :local\nend\n")
        write("lib/mode.ex", "defmodule Mode do\n  def mode, do: Application.get_env(:my_app, :mode)\nend\n")

        assertDocumentation(
            "config :my_app, :mode\nconfig/config.exs:13 in if config_env() == :prod\n" +
                "config/config.exs:15 in if config_env() == :prod, else",
            "lib/mode.ex" to "get_env(:my_app, :mo<caret>de)",
        )
    }

    fun testALineInACaseClause() {
        fixture(
            configEnd = "case config_env() do\n  :dev -> config :my_app, level: :debug\n  _ -> config :my_app, level: :info\nend\n",
        )
        write("lib/level.ex", "defmodule Level do\n  def level, do: Application.get_env(:my_app, :level)\nend\n")

        assertDocumentation(
            "config :my_app, :level\nconfig/config.exs:13 in case config_env(), :dev\nconfig/config.exs:14 in case config_env(), _",
            "lib/level.ex" to "get_env(:my_app, :lev<caret>el)",
        )
    }

    fun testALineAfterDo() {
        fixture(configEnd = "if config_env() == :prod, do: config(:my_app, cache: true)\n")
        write("lib/cached.ex", "defmodule Cached do\n  def cached, do: Application.get_env(:my_app, :cache)\nend\n")

        assertDocumentation(
            "config :my_app, :cache\nconfig/config.exs:12 in if config_env() == :prod",
            "lib/cached.ex" to "get_env(:my_app, :ca<caret>che)",
        )
    }

    fun testALineInNestedBlocks() {
        fixture(configEnd = "if config_env() == :dev do\n  if true do\n    config :my_app, nested: 1\n  end\nend\n")
        write("lib/nest.ex", "defmodule Nest do\n  def nest, do: Application.get_env(:my_app, :nested)\nend\n")

        assertDocumentation(
            "config :my_app, :nested\nconfig/config.exs:14 in if config_env() == :dev › if true",
            "lib/nest.ex" to "get_env(:my_app, :nes<caret>ted)",
        )
    }

    fun testALineInAFunction() {
        fixture(configEnd = "Enum.each([:a], fn name -> config :my_app, each: name end)\n")
        write("lib/each.ex", "defmodule Each do\n  def each, do: Application.get_env(:my_app, :each)\nend\n")

        assertDocumentation(
            "config :my_app, :each\nconfig/config.exs:12 in fn name",
            "lib/each.ex" to "get_env(:my_app, :ea<caret>ch)",
        )
    }

    fun testAReadOfAnyApp() {
        fixture(configEnd = "config :other_app, retries: 1\n")

        myFixture.caret(READS, "get_env(app, :ret<caret>ries)")
        val pages = myFixture.quickDocumentationsAtCaret(project).map { popupText(it.orEmpty()) }.sorted()

        assertEquals(listOf(RETRIES, "config :other_app, :retries\nconfig/config.exs:12").sorted(), pages)
    }

    fun testAPipedRead() {
        fixture()

        assertDocumentation(RETRIES, READS to "Application.fetch_env!(:ret<caret>ries)\n")
    }

    fun testAReadInASigil() {
        fixture()
        write(
            "lib/page.ex",
            "defmodule Page do\n  def page(assigns), do: ~H\"<%= Application.get_env(:my_app, :retries) %>\"\nend\n",
        )

        myFixture.withSigilInjection {
            myFixture.caret("lib/page.ex", "get_env(:my_app, :ret<caret>ries)")
            val pages = myFixture.injectedQuickDocumentationsAtCaret(project)

            assertEquals(RETRIES, popupText(pages.single().orEmpty()))
        }
    }

    fun testAModuleOutsideAConfigKeyShowsItsDocumentation() {
        fixture()
        write("lib/uses.ex", "defmodule Uses do\n  def repo, do: MyApp.Repo\nend\n")
        myFixture.caret("lib/uses.ex", "MyApp.Re<caret>po")

        val pages = myFixture.quickDocumentationsAtCaret(project)

        assertEquals(1, pages.size)
        assertTrue(pages.single().orEmpty(), "Stores what the app keeps." in pages.single().orEmpty())
    }

    fun testAnAtomThatIsNoConfigKeyShowsNothing() {
        fixture()
        write("lib/uses.ex", "defmodule Uses do\n  def other, do: :elsewhere\nend\n")
        myFixture.caret("lib/uses.ex", ":else<caret>where")

        assertEquals(emptyList<String>(), myFixture.quickDocumentationsAtCaret(project).filterNotNull())
    }

    /** The test data, with [configEnd] at the end of `config/config.exs`. */
    private fun fixture(configEnd: String = "") {
        myFixture.testDataPath = "testData/org/elixir_lang/model/psi/config"
        myFixture.copyDirectoryToProject("documentation", "")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        if (configEnd.isNotEmpty()) write("config/config.exs", read("config/config.exs") + configEnd)
    }

    /** A Mix project in [name] under the project's folder, as a content root of its own. */
    private fun siblingProject(name: String): VirtualFile {
        val root = VfsUtil.createDirectories("${project.basePath}/$name")
        VfsTestUtil.createFile(root, "mix.exs", mixExs("my_app"))
        VfsTestUtil.createFile(root, "config/config.exs", "import Config\n\nconfig :my_app, :level, :$name\n")
        VfsTestUtil.createFile(
            root,
            "lib/reader.ex",
            "defmodule Reader do\n  def level, do: Application.get_env(:my_app, :level)\nend\n",
        )
        PsiTestUtil.addContentRoot(module, root)

        return root
    }

    private fun read(path: String): String = VfsUtilCore.loadText(myFixture.findFileInTempDir(path)!!)

    private fun write(path: String, text: String) {
        val file = myFixture.tempDirFixture.getFile(path)
        if (file == null) {
            myFixture.addFileToProject(path, text)
        } else {
            WriteAction.runAndWait<Throwable> { VfsUtil.saveText(file, text) }
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun documentationAt(path: String, marked: String): String {
        myFixture.caret(path, marked)

        return popupText(myFixture.quickDocumentationAtCaret(project).orEmpty())
    }

    private fun assertDocumentation(expected: String, at: Pair<String, String>) =
        assertEquals(expected.trimIndent(), documentationAt(at.first, at.second))

    /** The key's page [key], then the module's, holding [moduleDoc]. */
    private fun assertPages(key: String, moduleDoc: String, at: Pair<String, String>) {
        myFixture.caret(at.first, at.second)
        val pages = myFixture.quickDocumentationsAtCaret(project).map { it.orEmpty() }

        assertEquals(pages.joinToString("\n---\n"), 2, pages.size)
        assertEquals(key, popupText(pages[0]))
        assertTrue(pages[1], moduleDoc in pages[1])
    }

    /** The text of the documentation that the link labelled [label] in [html], the page at the caret, opens. */
    private fun followed(html: String, label: String): String {
        val folder = Regex.escape("${myFixture.tempDirPath}/")
        val found = Regex("""<a href="([^"]*)">(?:$folder)?${Regex.escape(label)}</a>""").find(html)
        val link = checkNotNull(found) { "no link `$label` in:\n${popupText(html)}" }.groupValues[1]

        return popupText(myFixture.followedLinkAtCaret(project, StringUtil.unescapeXmlEntities(link)).orEmpty())
    }

    /**
     * [html]'s text, a line for each section header, value and config line, whatever its styling, its paths from the
     * fixture's folder where [fromFixture]: that folder is outside the project's.
     */
    private fun popupText(html: String, fromFixture: Boolean = true): String =
        StringUtil.unescapeXmlEntities(
            html.replace(Regex("</?(tr|td|p|pre|div|br)[^>]*>"), "\n").replace(Regex("<[^>]*>"), ""),
        ).lines().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
            .let { if (fromFixture) it.replace("${myFixture.tempDirPath}/", "") else it }

    private companion object {
        const val READS = "lib/my_app.ex"

        val RETRIES =
            """
            config :my_app, :retries
            config/config.exs:3
            config/dev.exs:4
            config/prod.exs:3
            config/staging.exs:3
            """.trimIndent()
    }
}
