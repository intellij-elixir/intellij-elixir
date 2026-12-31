package org.elixir_lang.model.psi.config

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.runReadActionBlocking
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
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.settings.ElixirExperimentalSettings

/**
 * Quick Documentation on a config key, over a project on disk: an `import_config` under a light fixture's `temp://` files
 * declines.
 */
class ConfigKeyDocumentationHeavyTest : LegSdkFixtureTestCase() {
    /** With `/` on Windows too, as in the paths shown. */
    private val fixtureFolder: String
        get() = FileUtil.toSystemIndependentName(myFixture.tempDirPath)

    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
    }

    fun testAValueInOneEnvironment() {
        fixture()

        assertDocumentation(
            """
            config :my_app, :dev_routes
            dev
            true
            config/dev.exs:3
            test
            not set in config
            prod
            not set in config
            staging
            not set in config
            """,
            READS to "compile_env(:my_app, :dev_<caret>routes)",
        )
    }

    fun testBothEndsAnswerAlike() {
        fixture()

        val read = documentationAt(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")

        assertEquals(RETRIES, read)
        assertEquals(RETRIES, documentationAt("config/dev.exs", "config :my_app, :ret<caret>ries, 5"))
        assertEquals(RETRIES, documentationAt("config/config.exs", "ret<caret>ries: 3"))
    }

    fun testAKeySetTwice() {
        fixture()

        assertDocumentation(RETRIES, READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
    }

    fun testKeywordListsMerge() {
        fixture()

        val expected =
            """
            config :my_app, :limits
            dev
            [daily: 10, hourly: 60]
            config/config.exs:3
            config/dev.exs:5
            test
            [daily: 10, hourly: 2]
            config/config.exs:3
            prod
            [daily: 10, hourly: 2]
            config/config.exs:3
            staging
            [daily: 10, hourly: 2]
            config/config.exs:3
            """

        assertDocumentation(expected, READS to "get_env(:my_app, :lim<caret>its)")
        assertDocumentation(expected, READS to "[:lim<caret>its, :daily]")
    }

    fun testAModuleKey() {
        fixture(configEnd = "config :my_app, :my_app_cache, size: 1\n")

        val cut = "[pool_size: 10, pool: Ecto.Adapters.SQL${Typography.ellipsis}"
        val repo =
            """
            config :my_app, MyApp.Repo
            dev
            [pool_size: 10]
            config/config.exs:4
            test
            $cut
            config/config.exs:4
            config/test.exs:3
            prod
            [pool_size: 10]
            config/config.exs:4
            staging
            [pool_size: 10]
            config/config.exs:4
            """.trimIndent()
        assertPages(repo, "Stores what the app keeps.", READS to "get_env(:my_app, MyApp.Re<caret>po)")
        assertPages(repo, "Stores what the app keeps.", "config/config.exs" to "MyApp.Re<caret>po, pool_size: 10")

        val cache =
            """
            config :my_app, :my_app_cache
            dev
            [size: 1]
            config/config.exs:12
            test
            [size: 1]
            config/config.exs:12
            prod
            [size: 1]
            config/config.exs:12
            staging
            [size: 1]
            config/config.exs:12
            """.trimIndent()
        assertPages(cache, "Keeps what was asked for.", READS to "get_env(:my_app, :my_app_ca<caret>che)")
    }

    fun testAnEnvironmentVariable() {
        fixture()

        val row = "not known\nconfig/config.exs:5 System.get_env(\"MY_APP_TOKEN\")"

        assertDocumentation(
            "config :my_app, :token\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row",
            READS to "get_env(:my_app, :tok<caret>en)",
        )
    }

    fun testRuntimeConfig() {
        fixture()

        val row = "\"hello\"\nconfig/config.exs:3"

        assertDocumentation(
            "config :my_app, :greeting\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row\n" +
                "when the app starts\n" +
                "config/runtime.exs:4 System.fetch_env!(\"GREETING\") in if config_env() == :prod",
            READS to "get_env(:my_app, :greet<caret>ing)",
        )
    }

    fun testALineInABlock() {
        fixture()

        assertDocumentation(
            """
            config :my_app, :sandbox
            dev
            not set in config
            test
            true
            config/config.exs:8 in if config_env() == :test
            prod
            not set in config
            staging
            not set in config
            """,
            READS to "get_env(:my_app, :sand<caret>box)",
        )
    }

    fun testAnEnvironmentWithNoFile() {
        fixture()
        val prod = myFixture.findFileInTempDir("config/prod.exs")!!
        WriteAction.runAndWait<Throwable> { prod.delete(this) }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertDocumentation(
            """
            config :my_app, :retries
            dev
            5
            config/config.exs:3
            config/dev.exs:4
            test
            3
            config/config.exs:3
            prod
            not known
            config/config.exs:3 3
            staging
            7
            config/config.exs:3
            config/staging.exs:3
            """,
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
    }

    fun testAFileThatIsNoEnvironment() {
        fixture()
        write("config/config.exs", read("config/config.exs").replace("\"#{config_env()}.exs\"", "\"dev.exs\""))
        write("config/notes.exs", "import Config\n\nconfig :my_app, retries: 1\n")
        write("config/releases.exs", "import Config\n\nconfig :my_app, retries: 2\n")

        val row = "5\nconfig/config.exs:3\nconfig/dev.exs:4"

        assertDocumentation(
            "config :my_app, :retries\ndev\n$row\ntest\n$row\nprod\n$row\n" +
                "other lines\nconfig/notes.exs:3\nconfig/prod.exs:3\nconfig/releases.exs:3\nconfig/staging.exs:3",
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
    }

    fun testASetInLinkShowsTheLine() {
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals("config :my_app, :retries, 5\nconfig/dev.exs:4", followed(html, "config/dev.exs:4"))
    }

    fun testAMayAlsoSetLinkShowsItsLine() {
        fixture(
            configEnd = "config :my_app, workers: 1\n" +
                "if config_env() == :test do\n  Application.put_env(:my_app, :workers, 9)\nend\n" +
                "opts = [workers: 5]\nconfig :my_app, opts\n",
        )
        write("lib/workers.ex", "defmodule Workers do\n  def count, do: Application.get_env(:my_app, :workers)\nend\n")
        myFixture.caret("lib/workers.ex", "get_env(:my_app, :work<caret>ers)")
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals(
            "Application.put_env(:my_app, :workers, 9)\nconfig/config.exs:14",
            followed(html, "config/config.exs:14"),
        )
        assertEquals("config :my_app, opts\nconfig/config.exs:17", followed(html, "config/config.exs:17"))
    }

    fun testALinkToAConfigLineShowsTheConfigCallAroundItsArgument() {
        fixture(configEnd = "config :my_app, workers: 1\nconfig :my_app, Application.put_env(:other_app, :workers, 9)\n")
        write("lib/workers.ex", "defmodule Workers do\n  def count, do: Application.get_env(:my_app, :workers)\nend\n")
        myFixture.caret("lib/workers.ex", "get_env(:my_app, :work<caret>ers)")
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals(
            "config :my_app, Application.put_env(:other_app, :workers, 9)\nconfig/config.exs:13",
            followed(html, "config/config.exs:13"),
        )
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

        assertEquals("$fixtureFolder/config/config.exs:3", shown.lines()[1])
    }

    fun testWithTheExpanderOff() {
        ElixirExperimentalSettings.instance.state.enableExpander = false
        fixture(configEnd = "opts = [pool: 5]\nconfig :my_app, opts\n")

        assertDocumentation(
            """
            config :my_app, :retries
            config/config.exs:3
            config/dev.exs:4
            config/prod.exs:3
            config/staging.exs:3
            """,
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
    }

    fun testAnUnfinishedReadIsNotKnown() {
        fixture()
        write(
            "config/config.exs",
            read("config/config.exs").replace(
                "import_config",
                "config String.to_atom(System.get_env(\"APP\")), k: 1\n\nimport_config",
            ),
        )

        val alsoMay = "May also set it:\nconfig/config.exs:11"

        assertDocumentation(
            "config :my_app, :retries\n" +
                "dev\nnot known\nconfig/config.exs:3 3\n$alsoMay\n" +
                "test\nnot known\nconfig/config.exs:3 3\n$alsoMay\n" +
                "prod\nnot known\nconfig/config.exs:3 3\n$alsoMay\n" +
                "other lines\nconfig/dev.exs:4\nconfig/prod.exs:3\nconfig/staging.exs:3",
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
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

    fun testGoToDeclarationNamesSiblingProjectsFromTheProjectFolder() {
        siblingProject("one")
        siblingProject("two")
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals(
            listOf("one", "two").map { FileUtil.toSystemDependentName("$it/config/config.exs") },
            runReadActionBlocking { locations(ConfigKeySymbol("my_app", "level")) }.sorted(),
        )
    }

    fun testTwoProjects() {
        for (name in listOf("one", "two")) {
            write("$name/mix.exs", mixExs("my_app"))
            write("$name/config/config.exs", "import Config\n\nconfig :my_app, :level, :$name\n")
        }
        write("one/lib/reader.ex", "defmodule Reader do\n  def level, do: Application.get_env(:my_app, :level)\nend\n")
        write("shop/mix.exs", UMBRELLA_MIX_EXS)
        for (app in listOf("a", "b")) {
            write("shop/apps/$app/mix.exs", mixExsReturning("[app: :$app, config_path: \"../../config/config.exs\"]"))
        }
        write("shop/config/config.exs", "import Config\n\nconfig :shop, root: Path.basename(File.cwd!())\n")
        write("shop/apps/a/lib/a.ex", "defmodule A do\n  def root, do: Application.get_env(:shop, :root)\nend\n")

        val one = ":one\none/config/config.exs:3"
        val two = ":two\ntwo/config/config.exs:3"

        assertDocumentation(
            "config :my_app, :level\n" +
                "one/config/config.exs\ndev\n$one\ntest\n$one\nprod\n$one\n" +
                "two/config/config.exs\ndev\n$two\ntest\n$two\nprod\n$two",
            "one/lib/reader.ex" to "get_env(:my_app, :lev<caret>el)",
        )
        val shop = "\"shop\"\nshop/config/config.exs:3"
        assertDocumentation(
            "config :shop, :root\ndev\n$shop\ntest\n$shop\nprod\n$shop",
            "shop/apps/a/lib/a.ex" to "get_env(:shop, :ro<caret>ot)",
        )
    }

    fun testAChangedFile() {
        fixture()
        val read = READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)"
        assertDocumentation(RETRIES, read)

        write("config/dev.exs", read("config/dev.exs").replace("config :my_app, :retries, 5", "config :my_app, :retries, 6"))

        assertDocumentation(RETRIES.replaceFirst("dev\n5", "dev\n6"), read)
    }

    fun testTheTargetFromItsPointerGivesTheSameText() {
        fixture()
        myFixture.caret(READS, "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
        val before = myFixture.quickDocumentationAtCaret(project)
        assertNotNull(before)

        val after = renderedAfterPointerRoundTrip(myFixture.documentationTargetAtCaret(project)!!)

        assertEquals(before, after)
    }

    fun testAnImportThatMayHaveRun() {
        fixture()
        write(
            "config/dev.exs",
            read("config/dev.exs") + "import_config System.get_env(\"MY_APP_SECRETS\") || \"dev.secret.exs\"\n",
        )
        write("config/dev.secret.exs", "import Config\n\nconfig :my_app, retries: 99\n")

        assertDocumentation(
            """
            config :my_app, :retries
            dev
            not known
            config/config.exs:3 3
            config/dev.exs:4 5
            test
            3
            config/config.exs:3
            prod
            10
            config/config.exs:3
            config/prod.exs:3
            other lines
            config/dev.secret.exs:3
            config/staging.exs:3
            """,
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
    }

    fun testAFileDevImportsIsNotReadAsAnEnvironment() {
        fixture()
        write("config/dev.exs", read("config/dev.exs") + "import_config \"dev.secret.exs\"\n")
        // Read as an environment of its own, this file would import one that can't be told.
        write(
            "config/dev.secret.exs",
            "import Config\n\nif config_env() != :dev, do: import_config(System.get_env(\"MY_APP_SECRETS\") || \"other.exs\")\n",
        )

        assertDocumentation(RETRIES, READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)")
    }

    fun testAFileAnEnvironmentImports() {
        fixture()
        write("config/staging.exs", read("config/staging.exs") + "import_config \"staging.secret.exs\"\n")
        write("config/staging.secret.exs", "import Config\n\nconfig :my_app, retries: 8\n")

        assertDocumentation(
            RETRIES.replace(
                "staging\n7\nconfig/config.exs:3\nconfig/staging.exs:3",
                "staging\n8\nconfig/config.exs:3\nconfig/staging.exs:3\nconfig/staging.secret.exs:3",
            ),
            READS to "def retries, do: Application.fetch_env!(:my_app, :ret<caret>ries)",
        )
    }

    fun testALineInElse() {
        fixture(configEnd = "if config_env() == :prod do\n  config :my_app, mode: :live\nelse\n  config :my_app, mode: :local\nend\n")
        write("lib/mode.ex", "defmodule Mode do\n  def mode, do: Application.get_env(:my_app, :mode)\nend\n")
        val inElse = "config/config.exs:15 in if config_env() == :prod, else"
        val inThen = "config/config.exs:13 in if config_env() == :prod"
        val local = ":local\n$inThen\n$inElse"

        assertDocumentation(
            "config :my_app, :mode\ndev\n$local\ntest\n$local\nprod\n:live\n$inThen\n$inElse\nstaging\n$local",
            "lib/mode.ex" to "get_env(:my_app, :mo<caret>de)",
        )
    }

    fun testALineInACaseClause() {
        fixture(
            configEnd = "case config_env() do\n  :dev -> config :my_app, level: :debug\n  _ -> config :my_app, level: :info\nend\n",
        )
        write("lib/level.ex", "defmodule Level do\n  def level, do: Application.get_env(:my_app, :level)\nend\n")
        val lines = "config/config.exs:13 in case config_env(), :dev\nconfig/config.exs:14 in case config_env(), _"

        assertDocumentation(
            "config :my_app, :level\ndev\n:debug\n$lines\ntest\n:info\n$lines\nprod\n:info\n$lines\nstaging\n:info\n$lines",
            "lib/level.ex" to "get_env(:my_app, :lev<caret>el)",
        )
    }

    fun testALineAfterDo() {
        fixture(configEnd = "if config_env() == :prod, do: config(:my_app, cache: true)\n")
        write("lib/cached.ex", "defmodule Cached do\n  def cached, do: Application.get_env(:my_app, :cache)\nend\n")

        assertDocumentation(
            """
            config :my_app, :cache
            dev
            not set in config
            test
            not set in config
            prod
            true
            config/config.exs:12 in if config_env() == :prod
            staging
            not set in config
            """,
            "lib/cached.ex" to "get_env(:my_app, :ca<caret>che)",
        )
    }

    fun testALineInNestedBlocks() {
        fixture(configEnd = "if config_env() == :dev do\n  if true do\n    config :my_app, nested: 1\n  end\nend\n")
        write("lib/nest.ex", "defmodule Nest do\n  def nest, do: Application.get_env(:my_app, :nested)\nend\n")

        assertDocumentation(
            """
            config :my_app, :nested
            dev
            1
            config/config.exs:14 in if config_env() == :dev › if true
            test
            not set in config
            prod
            not set in config
            staging
            not set in config
            """,
            "lib/nest.ex" to "get_env(:my_app, :nes<caret>ted)",
        )
    }

    fun testALineInAFunction() {
        fixture(configEnd = "Enum.each([:a], fn name -> config :my_app, each: name end)\n")
        write("lib/each.ex", "defmodule Each do\n  def each, do: Application.get_env(:my_app, :each)\nend\n")
        val row = ":a\nconfig/config.exs:12 in fn name"

        assertDocumentation(
            "config :my_app, :each\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row",
            "lib/each.ex" to "get_env(:my_app, :ea<caret>ch)",
        )
    }

    fun testALineThatCannotBeRead() {
        fixture(configEnd = "config :my_app, workers: 1\nopts = [workers: 5]\nconfig :my_app, opts\n")
        write("lib/workers.ex", "defmodule Workers do\n  def count, do: Application.get_env(:my_app, :workers)\nend\n")
        val row = "5\nconfig/config.exs:12\nMay also set it:\nconfig/config.exs:14"

        assertDocumentation(
            "config :my_app, :workers\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row",
            "lib/workers.ex" to "get_env(:my_app, :work<caret>ers)",
        )
        assertDocumentation(
            """
            config :my_app, :dev_routes
            dev
            true
            config/dev.exs:3
            May also set it:
            config/config.exs:14
            test
            not set in config
            prod
            not set in config
            staging
            not set in config
            """,
            READS to "compile_env(:my_app, :dev_<caret>routes)",
        )

        write("config/runtime.exs", read("config/runtime.exs") + "opts = [workers: 5]\nconfig :my_app, opts\n")

        assertDocumentation(
            "config :my_app, :workers\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row\n" +
                "when the app starts\nMay also set it:\nconfig/runtime.exs:7",
            "lib/workers.ex" to "get_env(:my_app, :work<caret>ers)",
        )
    }

    fun testASoleEnvWriteInABlockMayAlsoSet() {
        fixture(
            configEnd = "config :my_app, workers: 1\n" +
                "if config_env() == :prod do\n  Application.put_env(:my_app, :workers, 9)\nend\n",
        )
        write("lib/workers.ex", "defmodule Workers do\n  def count, do: Application.get_env(:my_app, :workers)\nend\n")
        val row = "1\nconfig/config.exs:12\nMay also set it:\nconfig/config.exs:14 in if config_env() == :prod"

        assertDocumentation(
            "config :my_app, :workers\ndev\n$row\ntest\n$row\nprod\n$row\nstaging\n$row",
            "lib/workers.ex" to "get_env(:my_app, :work<caret>ers)",
        )
    }

    fun testAReadOfAnyApp() {
        fixture(configEnd = "config :other_app, retries: 1\n")

        myFixture.caret(READS, "get_env(app, :ret<caret>ries)")
        val pages = myFixture.quickDocumentationsAtCaret(project).map { popupText(it.orEmpty()) }.sorted()

        val one = "1\nconfig/config.exs:12"
        assertEquals(
            listOf(
                RETRIES,
                "config :other_app, :retries\ndev\n$one\ntest\n$one\nprod\n$one\nstaging\n$one",
            ).sorted(),
            pages,
        )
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

    /** Where Go To Declaration's list says each of [symbol]'s lines is. */
    // NavigationTarget is @ApiStatus.OverrideOnly, and the platform offers no public call for its presentation.
    @Suppress("OverrideOnly")
    private fun locations(symbol: ConfigKeySymbol): List<String> =
        symbol.getNavigationTargets(project).mapNotNull { it.computePresentation().locationText }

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
        val folder = Regex.escape("$fixtureFolder/")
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
            .let { if (fromFixture) it.replace("$fixtureFolder/", "") else it }

    private companion object {
        const val READS = "lib/my_app.ex"

        val RETRIES =
            """
            config :my_app, :retries
            dev
            5
            config/config.exs:3
            config/dev.exs:4
            test
            3
            config/config.exs:3
            prod
            10
            config/config.exs:3
            config/prod.exs:3
            staging
            7
            config/config.exs:3
            config/staging.exs:3
            """.trimIndent()
    }
}
