package org.elixir_lang.model.psi.config

import com.intellij.testFramework.DumbModeTestUtils
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.code_insight.gtduNavigationInInjectionAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.language_level.atLanguageLevel

/** Ctrl-Click between an application env key's reads and the config lines that set it. */
class ConfigKeyNavigationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/config"

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        LegSdk.setUp(module, testRootDisposable)
        enableExpander(testRootDisposable)
        myFixture.copyDirectoryToProject("navigation", "")
    }

    override fun tearDown() {
        try {
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    // read to settings

    fun testReadKeyGoesToEverySettingLine() {
        myFixture.caret(WORKER, "fetch_env!(:my_app, :ret<caret>ries)")

        assertEquals(listOf("config/config.exs:3", "config/dev.exs:3"), myFixture.destinations())
    }

    fun testCompileEnvKeyPathHeadGoesToSetting() {
        myFixture.caret(WORKER, "[:gree<caret>ting, :nested]")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    /** Elixir reads `[a | rest]` as `[a] ++ rest`, so the first key is still the one the setting is under. */
    fun testCompileEnvKeyPathHeadBeforeATailGoesToSetting() {
        myFixture.addFileToProject(
            TAILED,
            "defmodule MyApp.Tailed do\n  @rest [:nested]\n  @value Application.compile_env(:my_app, [:greeting | @rest])\n\n" +
                "  def value, do: @value\nend\n",
        )
        myFixture.caret(TAILED, "[:gree<caret>ting | @rest]")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    /** The `\` Elixir drops before a terminator is no part of the template, so the key is read from inside the fragment. */
    fun testEscapedTerminatorKeyInAnInjectedTemplateGoesToSetting() {
        myFixture.addFileToProject(
            TEMPLATES,
            """
            defmodule MyAppWeb.Templates do
              def greeting(assigns), do: ~E"<%= Application.get_env(:my_app, :\"greeting\") %>"
            end
            """.trimIndent(),
        )

        val destinations = myFixture.withSigilInjection {
            myFixture.caret(TEMPLATES, ":\\\"greet<caret>ing")
            myFixture.destinations(myFixture.gtduNavigationInInjectionAtCaret())
        }

        assertEquals(listOf("config/config.exs:3"), destinations)
    }

    fun testReadThroughAnAliasOfApplicationInAnInjectedTemplateGoesToSetting() {
        assertEquals(
            listOf("config/config.exs:3"),
            injectedDestinations("alias Application, as: App", "<%= App.get_env(:my_app, :greeting) %>", ":gree<caret>ting"),
        )
    }

    fun testReadOfApplicationAliasedAwayInAnInjectedTemplateGoesNowhere() {
        assertEquals(
            emptyList<String>(),
            injectedDestinations("alias MyApp.Fake, as: Application", "<%= Application.get_env(:my_app, :greeting) %>", ":gree<caret>ting"),
        )
    }

    fun testAliasKeyInAnInjectedTemplateGoesToSetting() {
        assertEquals(
            listOf("config/config.exs:4"),
            injectedDestinations("alias MyApp.Repo", "<%= Application.get_env(:my_app, Repo) %>", "(:my_app, Re<caret>po)")
                .filter { it.startsWith("config/") },
        )
    }

    fun testAliasKeyAfterAnAliasInAnInjectedTemplateGoesToNoSetting() {
        assertEquals(
            emptyList<String>(),
            injectedDestinations("alias MyApp.Repo", "<% alias Other.Repo %><%= Application.get_env(:my_app, Repo) %>", "(:my_app, Re<caret>po)")
                .filter { it.startsWith("config/") },
        )
    }

    /** Before 1.16 a `require` without `as:` removes the alias keyed by its module, the host's included. */
    fun testAliasKeyAfterARequireOfItsModuleInAnInjectedTemplateGoesToNoSettingBefore116() {
        assertEquals(
            emptyList<String>(),
            atLanguageLevel(project, "1.15.0") { aliasKeyDestinations("<% require Elixir.Repo %>") },
        )
    }

    /** From 1.16 a `require` without `as:` stores nothing, so the host's alias still names the key. */
    fun testAliasKeyAfterARequireOfItsModuleInAnInjectedTemplateGoesToSetting() {
        assertEquals(
            listOf("config/config.exs:4"),
            atLanguageLevel(project, "1.16.0") { aliasKeyDestinations("<% require Elixir.Repo %>") },
        )
    }

    /** `alias` is a special form, not a macro of `Kernel`, so `Kernel.alias` stores no alias. */
    fun testAliasKeyAfterAKernelAliasInAnInjectedTemplateGoesToSetting() {
        assertEquals(listOf("config/config.exs:4"), aliasKeyDestinations("<% Kernel.alias Other.Repo %>"))
    }

    fun testAliasKeyAfterARequireAsInAnInjectedTemplateGoesToNoSetting() {
        assertEquals(emptyList<String>(), aliasKeyDestinations("<% require Other.Repo, as: Repo %>"))
    }

    /** A `use` may store any alias. */
    fun testAliasKeyAfterAUseInAnInjectedTemplateGoesToNoSetting() {
        assertEquals(emptyList<String>(), aliasKeyDestinations("<% use Other %>"))
    }

    /** A nested `defmodule` aliases the first segment of its name. */
    fun testAliasKeyAfterADefmoduleInAnInjectedTemplateGoesToNoSetting() {
        assertEquals(emptyList<String>(), aliasKeyDestinations("<% defmodule Repo do %><% end %>"))
    }

    fun testReadAfterTheTemplateAliasesApplicationAwayInAnInjectedTemplateGoesNowhere() {
        assertEquals(
            emptyList<String>(),
            injectedDestinations("", "<% alias MyApp.Fake, as: Application %><%= Application.get_env(:my_app, :greeting) %>", ":gree<caret>ting"),
        )
    }

    fun testReadThroughTheTemplatesAliasOfApplicationInAnInjectedTemplateGoesNowhere() {
        assertEquals(
            emptyList<String>(),
            injectedDestinations("", "<% alias Application, as: App %><%= App.get_env(:my_app, :greeting) %>", ":gree<caret>ting"),
        )
    }

    fun testReadThroughTheTemplatesImportOfApplicationInAnInjectedTemplateGoesNowhere() {
        assertEquals(
            emptyList<String>(),
            injectedDestinations("", "<% import Application %><%= get_env(:my_app, :greeting) %>", ":gree<caret>ting"),
        )
    }

    fun testReadKeyGoesToASettingThroughAnAliasOfConfig() {
        aliasedConfig()
        myFixture.caret(ALIASED_CONFIG_READER, ":alia<caret>sed")

        assertEquals(listOf("config/runtime.exs:4"), myFixture.destinations())
    }

    fun testPipedReadKeyGoesToSetting() {
        myFixture.caret(WORKER, "Application.get_env(:gree<caret>ting)")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    fun testAnyAppReadGoesToTheSettingsOfEveryApp() {
        myFixture.caret(WORKER, "get_env(@app, :lev<caret>el)")

        assertEquals(listOf("config/config.exs:6", "config/dev.exs:4"), myFixture.destinations())
    }

    fun testLibraryAppKeyGoesToSetting() {
        myFixture.caret(WORKER, ":time<caret>out)")

        assertEquals(listOf("config/config.exs:7"), myFixture.destinations())
    }

    fun testSettingInUncountedFileIsNotATarget() {
        myFixture.caret(WORKER, "get_env(:my_app, :gree<caret>ting)")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    fun testUnsetKeyGoesNowhere() {
        myFixture.caret(WORKER, ":gre<caret>ting)")

        assertEquals(GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    fun testReadKeyInDumbModeGoesNowhereThenToSetting() {
        myFixture.caret(WORKER, "get_env(:my_app, :gree<caret>ting)")

        assertEquals(
            GtduNavigation.None,
            DumbModeTestUtils.computeInDumbModeSynchronously(project) { myFixture.gtduNavigationAtCaret() },
        )
        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    fun testReadThroughAnAliasOfApplicationGoesToSetting() {
        myFixture.caret(ALIASED, "App.get_env(:my_app, :gree<caret>ting)")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    fun testPipedKeyReadGoesToSetting() {
        myFixture.caret(ALIASED, ":gree<caret>ting |> :application.get_env()")

        assertEquals(listOf("config/config.exs:3"), myFixture.destinations())
    }

    fun testAHeadDefiningAnImportedReadsNameGoesNowhere() {
        myFixture.caret("lib/my_app/imported.ex", "def get_env(:my_app, :gree<caret>ting)")

        assertEquals(GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    fun testAnotherModulesGetEnvKeyGoesNowhere() {
        myFixture.caret(ALIASED, "Fake.get_env(:my_app, :gree<caret>ting)")

        assertEquals(GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    // setting to reads

    fun testConfig3KeyThroughAnAliasOfConfigShowsReads() {
        aliasedConfig()
        myFixture.caret(RUNTIME, ":alia<caret>sed")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "aliased"))
    }

    /** A setting through an alias of `Config`, in `config/runtime.exs`, and a read of it. */
    private fun aliasedConfig() {
        myFixture.addFileToProject(RUNTIME, "import Config\n\nalias Config, as: C\nC.config(:my_app, :aliased, 1)\n")
        myFixture.addFileToProject(
            ALIASED_CONFIG_READER,
            "defmodule MyApp.AliasedConfigReader do\n  def read, do: Application.get_env(:my_app, :aliased)\nend\n",
        )
    }

    fun testConfig2KeyShowsReads() {
        myFixture.caret(CONFIG, "gree<caret>ting: \"hello\"")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "greeting"))
    }

    fun testConfig3AtomKeyShowsReads() {
        myFixture.caret(DEV, ":ret<caret>ries, 5")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "retries"))
    }

    fun testConfig3AtomKeyNamingAModuleShowsReads() {
        myFixture.caret(CONFIG, ":\"Elixir.MyApp.Wo<caret>rker\"")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "Elixir.MyApp.Worker"))
    }

    fun testPipedConfigKeyShowsReads() {
        myFixture.caret(CONFIG, ":pip<caret>ed, 1")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "piped"))
    }

    fun testParenthesisedConfig2KeyShowsReads() {
        myFixture.caret(CONFIG, "parenthe<caret>sised: 2")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "parenthesised"))
    }

    // alias and __MODULE__

    fun testAliasKeyReadOffersModuleAndSettings() {
        myFixture.caret(WORKER, "MyApp.Re<caret>po)")

        assertEquals(listOf("config/config.exs:4", "lib/my_app/repo.ex:1"), myFixture.destinations())
    }

    fun testModuleKeySettingWithNoOtherSettingGoesToTheModule() {
        myFixture.caret(CONFIG, "MyApp.Re<caret>po, pool_size")

        assertEquals(listOf("lib/my_app/repo.ex:1"), myFixture.destinations())
    }

    /** The key's other settings are found at a read of it. */
    fun testModuleKeySettingWithOtherSettingsGoesToTheModule() {
        myFixture.addFileToProject(RUNTIME, "import Config\n\nconfig :my_app, MyApp.Repo, pool_size: 20\n")

        myFixture.caret(CONFIG, "MyApp.Re<caret>po, pool_size")
        assertEquals(listOf("lib/my_app/repo.ex:1"), myFixture.destinations())

        myFixture.caret(RUNTIME, "MyApp.Re<caret>po, pool_size")
        assertEquals(listOf("lib/my_app/repo.ex:1"), myFixture.destinations())
    }

    fun testModuleKeySettingWithOtherSettingsGoesToTheModuleWithTheExpanderOff() {
        disableExpander(testRootDisposable)

        testModuleKeySettingWithOtherSettingsGoesToTheModule()
    }

    fun testModuleKeySettingOfNoModuleShowsReads() {
        myFixture.addFileToProject("config/test.exs", "import Config\n\nconfig :my_app, MyApp.Missing, size: 1\n")
        myFixture.addFileToProject(RUNTIME, "import Config\n\nconfig :my_app, MyApp.Missing, size: 2\n")

        myFixture.caret(RUNTIME, "MyApp.Miss<caret>ing")

        assertShowsReadsOf(ConfigKeySymbol("my_app", "Elixir.MyApp.Missing"))
    }

    fun testModuleKeyReadOffersNoSetting() {
        myFixture.caret(REPO, "__MOD<caret>ULE__")

        assertEquals(emptyList<String>(), myFixture.destinations().filter { it.startsWith("config/") })
    }

    fun testAliasKeyInDumbModeOffersNoSettingThenBoth() {
        myFixture.caret(WORKER, "MyApp.Re<caret>po)")

        assertEquals(
            emptyList<String>(),
            DumbModeTestUtils.computeInDumbModeSynchronously(project) { myFixture.destinations() }.filter { it.startsWith("config/") },
        )
        assertEquals(listOf("config/config.exs:4", "lib/my_app/repo.ex:1"), myFixture.destinations())
    }

    /*
     * `Late.late()`, a macro the expander can't run, and a module whose name it can't read give no env of their own. A
     * key after one is read with the aliases written before it and after it.
     */

    fun testAKeyAfterACallThatCannotBeExpandedReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inF("alias Second.Repo\nLate.late()\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedInItsModulesBodyReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inX("alias Second.Repo\n\nLate.late()\n\ndef f, do: $READ"))

    fun testAKeyAfterAnIfHoldingACallThatCannotBeExpandedReadsAnAliasBeforeTheIf() =
        assertGoesTo("Second.Repo", inF("alias Second.Repo\nif true do\n  Late.late()\nend\n$READ"))

    fun testAKeyAfterAStopReadsAnAliasBeforeIt() = assertGoesTo("Second.Repo", inF("alias Second.Repo\n$STOPS\n$READ"))

    fun testAKeyInTheBlockOfACallThatCannotBeExpandedReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inF("alias Second.Repo\n\nLate.late do\n  $READ\nend"))

    fun testAKeyAfterACallThatCannotBeExpandedReadsAnAliasAfterIt() =
        assertGoesTo("Second.Repo", inF("Late.late()\nalias Second.Repo\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedReadsARequireAsAfterIt() =
        assertGoesTo("Second.Repo", inF("Late.late()\nrequire Second.Repo, as: Repo\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedReadsANestedModuleAfterIt() =
        assertGoesTo("X.Repo", inX("Late.late()\n\ndefmodule Repo do\nend\n\ndef f, do: $READ"))

    fun testAKeyAfterAUseThatCannotBeExpandedReadsAnAliasAfterIt() =
        assertGoesTo("Second.Repo", inX("use Late\nalias Second.Repo\n\ndef f, do: $READ"))

    fun testAKeyAfterACallThatCannotBeExpandedReadsAnAliasOfSeveralAfterIt() =
        assertGoesTo("Second.Repo", inF("Late.late()\nalias Second.{Repo}\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedReadsAnAliasUndoneAfterIt() =
        assertGoesTo("Repo", inF("alias Second.Repo\nLate.late()\nalias Elixir.Repo\n$READ"))

    fun testAKeyAfterAStopReadsAnAliasAfterIt() = assertGoesTo("Second.Repo", inF("$STOPS\nalias Second.Repo\n$READ"))

    fun testAKeyAfterAStopInItsModulesBodyReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inX("alias Second.Repo\n\n$STOPS\n\ndef f, do: $READ"))

    fun testAKeyInAModuleAfterACallThatCannotBeExpandedReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inX("alias Second.Repo\n\nLate.late()\n\ndefmodule Inner do\n  def f, do: $READ\nend"))

    fun testAKeyInTheBlockOfACallThatCannotBeExpandedReadsAnAliasInTheBlock() =
        assertGoesTo("Second.Repo", inF("Late.late do\n  alias Second.Repo\n  $READ\nend"))

    fun testAnAtomKeyAfterACallThatCannotBeExpandedIsItself() =
        assertGoesTo(":repo", inF("alias Second.Repo\nLate.late()\nApplication.get_env(:demo, :re<caret>po)"))

    fun testAKeyReadThroughAnAtomAfterACallThatCannotBeExpandedReadsAnAliasBeforeIt() =
        assertGoesTo("Second.Repo", inF("alias Second.Repo\nLate.late()\n:\"Elixir.Application\".get_env(:demo, Re<caret>po)"))

    fun testAKeyWithNoCallThatCannotBeExpandedBeforeItReadsItsAlias() =
        assertGoesTo("Second.Repo", inF("alias Second.Repo\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedIsNotNamedByAnotherAlias() =
        assertGoesTo("Repo", inF("Late.late()\nalias Second.Thing, warn: false\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedIsNotNamedByAnAliasThatEndedAfterIt() =
        assertGoesTo("Repo", inF("Late.late()\nif true do\n  alias Second.Repo, warn: false\n  Repo\nend\n$READ"))

    fun testAKeyAfterAnIfThatEndsWithACallThatCannotBeExpandedIsNotNamedByItsAlias() =
        assertGoesTo("Repo", inF("if true do\n  alias Second.Repo, warn: false\n  Late.late()\nend\n$READ"))

    fun testAKeyAfterACaseThatEndsWithACallThatCannotBeExpandedIsNotNamedByItsAlias() =
        assertGoesTo("Repo", inF("case 1 do\n  1 ->\n    alias Second.Repo, warn: false\n    Late.late()\nend\n$READ"))

    fun testAKeyAfterAnFnThatEndsWithACallThatCannotBeExpandedIsNotNamedByItsAlias() =
        assertGoesTo("Repo", inF("_ = fn ->\n  alias Second.Repo, warn: false\n  Late.late()\nend\n$READ"))

    fun testAKeyInADefAfterOneThatEndsWithACallThatCannotBeExpandedIsNotNamedByItsAlias() =
        assertGoesTo("Repo", inX("def g do\n  alias Second.Repo, warn: false\n  Late.late()\nend\n\ndef f, do: $READ"))

    fun testAKeyAfterAnIfThatStopsIsNotNamedByItsAlias() =
        assertGoesTo("Repo", inF("if true do\n  alias Second.Repo\n  $STOPS\nend\n$READ"))

    fun testAKeyInACaseClauseAfterACallThatCannotBeExpandedIsNotNamedByTheOtherClausesAlias() =
        assertGoesTo("Repo", inF("case x do\n  1 ->\n    alias Second.Repo, warn: false\n    Late.late()\n\n  _ ->\n    $READ\nend"))

    fun testAKeyInACaseClauseAfterAStoppedOneIsNotNamedByTheOtherClausesAlias() =
        assertGoesTo("Repo", inF("case x do\n  1 ->\n    alias Second.Repo, warn: false\n    $STOPS\n\n  _ ->\n    $READ\nend"))

    fun testAKeyReadThroughAnAliasOfApplicationAfterACallThatCannotBeExpanded() =
        assertGoesTo("Repo", inF("Late.late()\nalias Application, as: App\nApp.get_env(:demo, Re<caret>po)"))

    fun testAKeyReadThroughAnAliasOfApplicationBeforeACallThatCannotBeExpanded() =
        assertGoesTo("Repo", inF("alias Application, as: App\nLate.late()\nApp.get_env(:demo, Re<caret>po)"))

    /** Which imports hold after the call isn't followed, only which aliases do. */
    fun testAKeyReadThroughAnImportOfApplicationAfterACallThatCannotBeExpandedGoesNowhere() =
        assertGoesTo(null, inF("Late.late()\nimport Application\nget_env(:demo, Re<caret>po)"))

    fun testAKeyReadThroughAnImportOfApplicationBeforeACallThatCannotBeExpanded() =
        assertGoesTo("Repo", inF("import Application\nLate.late()\nget_env(:demo, Re<caret>po)"))

    fun testAKeyReadThroughAnImportAfterACallThatCannotBeExpandedAndAnImportInAMatchGoesNowhere() =
        assertGoesTo(null, inF("import Application\nLate.late()\n_ = import(Application, only: [])\nget_env(:demo, Re<caret>po)"))

    fun testAnAtomKeyReadThroughAnImportAfterACallThatCannotBeExpandedAndAUseInAMatchGoesNowhere() =
        assertGoesTo(null, inF("import Application\nLate.late()\n_ = use(Case)\nget_env(:demo, :re<caret>po)"))

    fun testAnAtomKeyReadThroughAnImportAfterACallThatCannotBeExpanded() =
        assertGoesTo(":repo", inF("import Application\nLate.late()\n_ = require(Case)\nget_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportBringsInNothingGoesNowhere() =
        assertGoesTo(null, "import Application, only: []\n\n" + inF("Late.late()\nimport Other\nget_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportListsAnotherArityGoesNowhere() =
        assertGoesTo(null, "import Application, only: [get_env: 3]\n\n" + inF("Late.late()\nimport Other\nget_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportExcludesTheReadGoesNowhere() =
        assertGoesTo(null, "import Application, except: [get_env: 2]\n\n" + inF("Late.late()\nimport Other\nget_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportBringsInMacrosAndTheReadIsAFunctionGoesNowhere() =
        assertGoesTo(null, "import Application, only: :macros\n\n" + inF("Late.late()\nimport Other\nget_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportBringsInFunctionsAndTheReadIsAMacroGoesNowhere() =
        assertGoesTo(null, "import Application, only: :functions\n\n" + inF("Late.late()\nimport Other\ncompile_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportBringsInMacrosAndTheReadIsOne() =
        assertGoesTo(":repo", "import Application, only: :macros\n\n" + inF("Late.late()\nimport Other\ncompile_env(:demo, :re<caret>po)"))

    fun testAKeyAfterACallThatCannotBeExpandedWhereTheFilesImportBringsInFunctionsAndTheReadIsOne() =
        assertGoesTo(":repo", "import Application, only: :functions\n\n" + inF("Late.late()\nimport Other\nget_env(:demo, :re<caret>po)"))

    fun testAKeyReadThroughAFilesImportAfterACallThatCannotBeExpandedAndAnotherImport() =
        assertGoesTo(":repo", "import Application\n\n" + inF("Late.late()\nimport Enum\nget_env(:demo, :re<caret>po)"))

    fun testAKeyReadThroughAFilesImportThatListsItAfterACallThatCannotBeExpandedAndAnotherImport() =
        assertGoesTo(":repo", "import Application, only: [get_env: 2]\n\n" + inF("Late.late()\nimport Enum\nget_env(:demo, :re<caret>po)"))

    fun testAKeyReadThroughAFilesSecondImportAfterACallThatCannotBeExpandedAndAnotherImport() =
        assertGoesTo(":repo", "import Application, only: []\nimport Application\n\n" + inF("Late.late()\nimport Enum\nget_env(:demo, :re<caret>po)"))

    /** `Tame`'s `use` and the calls after `Late.late()` alias nothing. */
    fun testAKeyAfterCallsThatAliasNothingReadsAnAliasBeforeThem() = assertGoesTo(
        "Second.Repo",
        "defmodule X do\n  use Tame\n  require Late\n  alias Second.Repo\n\n  def f do\n    Late.late()\n\n    if g() == :never do\n      :ok\n    end\n\n" +
            "    g()\n    $READ\n  end\n\n  def g, do: :ok\nend\n",
    )

    /** `Case`'s `use` aliases `Second.Repo`, which is not read after `Late.late()`, so what `Repo` names isn't known. */
    fun testAKeyAfterACallThatCannotBeExpandedAndAUseGoesNowhere() = assertGoesTo(null, inF("Late.late()\nuse Case\n$READ"))

    /** The `use` may alias `Third` too. */
    fun testAKeyAfterACallThatCannotBeExpandedAUseAndAnAliasGoesNowhere() =
        assertGoesTo(null, inF("Late.late()\nuse Case\nalias Third.Repo\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedAUseAndAnAliasFromTheRootReadsTheAlias() =
        assertGoesTo("Third.Repo", inF("Late.late()\nuse Case\nalias Elixir.Third.Repo\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedAndAUseInAMatchGoesNowhere() =
        assertGoesTo(null, inF("Late.late()\nx = use Case\n_ = x\n$READ"))

    fun testAKeyAfterACallThatCannotBeExpandedAndAnAliasOfAModuleNotReadGoesNowhere() = assertGoesTo(
        null,
        "defmodule X do\n  defmacrop second, do: {:__aliases__, [alias: false], [:Second, :Repo]}\n  require Late\n\n  def f do\n    Late.late()\n" +
            "    alias second(), as: Repo\n    $READ\n  end\nend\n",
    )

    fun testAnAtomKeyInAModuleWithItsOwnUseAfterAUseThatCannotBeExpanded() =
        assertGoesTo(":repo", "defmodule X do\n  use Late\n\n  defmodule Global do\n    use Case\n\n    def f, do: $ATOM_READ\n  end\nend\n")

    fun testAnAtomKeyInAModuleWithTheSameUseAsTheOneThatCannotBeExpandedAroundIt() = assertGoesTo(
        ":repo",
        "defmodule X do\n  use Late, async: true\n\n  defmodule Global do\n    use Late, async: false\n\n    def f, do: $ATOM_READ\n  end\nend\n",
    )

    /** Elixir reads `Application` through `App` here: past a `use`, an alias isn't read. */
    fun testAnAtomKeyReadThroughAnAliasOfApplicationPastAUseGoesNowhere() = assertGoesTo(
        null,
        "defmodule X do\n  use Late\n  alias Application, as: App\n\n  defmodule Global do\n    use Late, async: false\n\n" +
            "    def f, do: App.get_env(:demo, :re<caret>po)\n  end\nend\n",
    )

    /** Elixir calls `Other.get_env/2` here: past a `use`, a module is read as it is written. */
    fun testAnAtomKeyReadThroughAnotherModuleAliasedToApplicationPastAUseGoesToTheSetting() = assertGoesTo(
        ":repo",
        "defmodule X do\n  use Late\n  alias Other, as: Application\n\n  defmodule Global do\n    use Late, async: false\n\n    def f, do: $ATOM_READ\n  end\nend\n",
    )

    fun testAnAtomKeyInAModuleWithItsOwnUse() =
        assertGoesTo(":repo", "defmodule X do\n  defmodule Global do\n    use Case\n\n    def f, do: $ATOM_READ\n  end\nend\n")

    fun testAnAtomKeyReadThroughAnAliasOfApplicationAroundItsModule() = assertGoesTo(
        ":repo",
        "defmodule X do\n  alias Application, as: App\n\n  defmodule Global do\n    def f, do: App.get_env(:demo, :re<caret>po)\n  end\nend\n",
    )

    /** `LateAlias.late()` aliases `Other.Repo`, which nothing in the file shows. */
    fun testAKeyAfterACallThatCannotBeExpandedAndAliasesItIsReadWithoutThatAlias() =
        assertGoesTo("Repo", "defmodule X do\n  require LateAlias\n\n  def f do\n    LateAlias.late()\n    $READ\n  end\nend\n")

    /** From the key at `<caret>` in [module], Go To Declaration lands on [setting]'s line alone, or on none for `null`. */
    private fun assertGoesTo(setting: String?, module: String) {
        myFixture.addFileToProject(RUNTIME, SETTINGS.joinToString("\n", "import Config\n\n", "\n") { "config :demo, $it, a: 1" })
        myFixture.addFileToProject("lib/late.ex", LATE)
        myFixture.addFileToProject(
            "lib/uses.ex",
            "defmodule Case do\n  defmacro __using__(_), do: quote(do: alias(Second.Repo, warn: false))\nend\n\n" +
                "defmodule Tame do\n  defmacro __using__(_), do: :ok\nend\n\ndefmodule Other do\n  def get_env(app, key), do: {app, key}\nend\n",
        )
        myFixture.addFileToProject(READER, module.replace("<caret>", ""))
        myFixture.caret(READER, module.lines().single { "<caret>" in it })
        val landed = myFixture.destinations().filter { it.startsWith("config/") }.map { SETTINGS[it.substringAfter("$RUNTIME:").toInt() - 3] }

        assertEquals(listOfNotNull(setting), landed)
    }

    private fun inF(body: String): String = inX("def f(x \\\\ 2) do\n  ${body.replace("\n", "\n  ")}\nend")

    private fun inX(body: String): String = "defmodule X do\n  require Late\n\n  ${body.replace("\n", "\n  ")}\nend\n"

    private fun assertShowsReadsOf(symbol: ConfigKeySymbol) {
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(listOf(symbol), myFixture.searchTargetsAtCaret(project))
    }

    /**
     * [destinations] from [caret] in `~E"[template]"`, injected, in a function whose body runs [setup] before the
     * sigil.
     */
    private fun injectedDestinations(setup: String, template: String, caret: String): List<String> {
        myFixture.addFileToProject(
            TEMPLATES,
            "defmodule MyAppWeb.Templates do\n  def render(assigns) do\n    $setup\n\n    ~E\"$template\"\n  end\nend\n",
        )

        return myFixture.withSigilInjection {
            myFixture.caret(TEMPLATES, caret)
            myFixture.destinations(myFixture.gtduNavigationInInjectionAtCaret())
        }
    }

    /** The settings [injectedDestinations] gives for the key `Repo`, after the host's `alias MyApp.Repo` and [before]. */
    private fun aliasKeyDestinations(before: String): List<String> =
        injectedDestinations("alias MyApp.Repo", "$before<%= Application.get_env(:my_app, Repo) %>", "(:my_app, Re<caret>po)")
            .filter { it.startsWith("config/") }

    private companion object {
        const val ALIASED = "lib/my_app/aliased.ex"
        const val ALIASED_CONFIG_READER = "lib/my_app/aliased_config_reader.ex"
        const val CONFIG = "config/config.exs"
        const val DEV = "config/dev.exs"
        const val READER = "lib/reader.ex"
        const val REPO = "lib/my_app/repo.ex"
        const val RUNTIME = "config/runtime.exs"
        const val TAILED = "lib/my_app/tailed.ex"
        const val TEMPLATES = "lib/my_app_web/templates.ex"
        const val WORKER = "lib/my_app/worker.ex"

        /** The keys [RUNTIME] sets, a line each. */
        val SETTINGS = listOf("Repo", "Second.Repo", "Third.Repo", "Other.Repo", "X.Repo", ":repo")
        const val READ = "Application.get_env(:demo, Re<caret>po)"
        const val ATOM_READ = "Application.get_env(:demo, :re<caret>po)"

        /** A module whose name the expander can't read. */
        const val STOPS = "defmodule String.to_atom(\"Elixir.Made\") do\nend"
    }
}
