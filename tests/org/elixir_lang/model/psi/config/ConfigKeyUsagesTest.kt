@file:Suppress("UnstableApiUsage")

package org.elixir_lang.model.psi.config

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiManager
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.highlightUsagesInFile
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.elixir
import org.elixir_lang.psi.call.Call
import java.io.File

/**
 * Find Usages of an application env key: its reads, wherever they are, are its usages, and the config lines that set it
 * its declarations.
 */
class ConfigKeyUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/config"

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        LegSdk.setUp(module, testRootDisposable)
        enableExpander(testRootDisposable)
        myFixture.copyDirectoryToProject("usages", "")
    }

    override fun tearDown() {
        try {
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    fun testUsagesOfAKeyAreItsReads() {
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        assertEquals(
            listOf(
                "worker.ex:4 retries",
                "worker.ex:7 Application.get_all_env(:my_app)",
                "worker.ex:9 key",
            ),
            usages(),
        )
    }

    fun testShowUsagesAtASettingDoesNotListIt() {
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        myFixture.assertShowUsagesChosenAtCaret()
        assertDoesntContain(usages(), "config.exs:3 retries", "dev.exs:3 retries")
    }

    fun testShowUsagesOfAKeyNoCodeReadsIsEmpty() {
        myFixture.caret(CONFIG, "time<caret>out: 5")

        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(emptyList<String>(), usages())
    }

    fun testHighlightUsagesInFileAtASettingMarksIt() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        assertEquals(listOf("retries"), myFixture.highlightUsagesInFile())
    }

    fun testUsagesIncludeAReadInAHeexFile() {
        myFixture.addFileToProject("lib/my_app_web/page.html.heex", "<p><%= Application.get_env(:my_app, :retries) %></p>\n")
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        assertContainsElements(usages(), "page.html.heex:1 retries")
    }

    fun testUsagesIncludeAnAliasKeyReadByExpansion() {
        myFixture.caret(CONFIG, "MyApp.Re<caret>po")

        assertContainsElements(configKeyUsages(), "worker.ex:5 Repo")
    }

    fun testFindUsagesAtAModuleKeySettingListsItsReads() {
        myFixture.caret(CONFIG, "MyApp.Re<caret>po")

        val usages = configKeyUsages()
        assertContainsElements(usages, "worker.ex:5 Repo")
        assertDoesntContain(usages, "config.exs:4 Repo")
    }

    fun testUsagesIncludeAModuleKeyRead() {
        myFixture.caret(CONFIG, "MyApp.Re<caret>po")

        assertContainsElements(configKeyUsages(), "repo.ex:2 __MODULE__")
    }

    fun testUsagesIncludeAnAnyAppRead() {
        myFixture.caret(DEV, "lev<caret>el: :debug")

        assertContainsElements(usages(), "worker.ex:6 level")
    }

    fun testUsagesIncludeAnAnyAppModuleKeyRead() {
        myFixture.caret(CONFIG, "MyApp.Re<caret>po")

        assertContainsElements(configKeyUsages(), "repo.ex:3 __MODULE__")
    }

    fun testUsagesIncludeGetAllEnvOfTheApp() {
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertContainsElements(usages(), "worker.ex:7 Application.get_all_env(:my_app)")
    }

    fun testUsagesIncludeAGetAllEnvThatIsABlocksOnlyStatement() {
        myFixture.addFileToProject(
            "lib/my_app/sole.ex",
            "defmodule Sole do\n  def all do\n    Application.get_all_env(:my_app)\n  end\nend\n",
        )
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertContainsElements(usages(), "sole.ex:3 Application.get_all_env(:my_app)")
    }

    fun testUsagesIncludeAGetAllEnvThatIsTheOnlyArgumentWithoutParentheses() {
        myFixture.addFileToProject(
            "lib/my_app/sole.ex",
            "defmodule Sole do\n  @env Application.get_all_env(:my_app)\n\n  def all do\n" +
                "    case Application.get_all_env(:my_app) do\n      env -> env\n    end\n  end\nend\n",
        )
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertContainsElements(
            usages(),
            "sole.ex:2 Application.get_all_env(:my_app)",
            "sole.ex:5 Application.get_all_env(:my_app)",
        )
    }

    fun testUsagesIncludeAGetEnvWhoseKeyIsAnotherGetEnv() {
        myFixture.addFileToProject(
            "lib/my_app/nested.ex",
            "defmodule Nested do\n  def one do\n    Application.get_env(:my_app,\n" +
                "      Application.get_env(:my_app, :retries))\n  end\nend\n",
        )
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertEquals(2, usages().count { it.startsWith("nested.ex:4 ") })
    }

    fun testUsagesIncludeAGetEnvWhoseKeyIsAReadThroughAnotherAttribute() {
        myFixture.addFileToProject(
            "lib/my_app/receivers.ex",
            "defmodule Receivers do\n  @app Application\n  @keys Keys\n" +
                "  def one, do: @app.get_env(:my_app, @keys.get_env(:my_app, :selector))\nend\n",
        )
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertEquals(1, usages().count { it.startsWith("receivers.ex:4 ") })
    }

    fun testUsagesIncludeAGetEnvThatIsABlocksOnlyStatement() {
        myFixture.addFileToProject(
            "lib/my_app/sole.ex",
            "defmodule Sole do\n  def one do\n    Application.get_env(:my_app, :retries)\n  end\nend\n",
        )
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertContainsElements(usages(), "sole.ex:3 retries")
    }

    fun testUsagesIncludeANonLiteralKeyReadOfTheApp() {
        myFixture.caret(DEV, ":retr<caret>ies, 5")

        assertContainsElements(usages(), "worker.ex:9 key")
    }

    fun testUsagesIncludeALibraryRead() {
        myFixture.withSourceLibrary("library_app", File(testDataPath, "usages_library")) {
            myFixture.caret(CONFIG, "time<caret>out: 5")

            assertContainsElements(usages(), "library_app.ex:2 timeout")
        }
    }

    fun testUsagesInALocalScopeAreOnlyThoseInIt() {
        val worker = PsiManager.getInstance(project).findFile(myFixture.findFileInTempDir("lib/my_app/worker.ex"))!!
        val definition = PsiTreeUtil.getParentOfType(worker.findElementAt(worker.text.indexOf("def retries")), Call::class.java)!!
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        assertEquals(
            listOf("worker.ex:4 retries"),
            labels(myFixture.usageViewUsagesAtCaret(project, LocalSearchScope(definition))),
        )
    }

    fun testUsagesExcludeAnotherAppsRead() {
        myFixture.caret(CONFIG, "retr<caret>ies: 3")

        assertDoesntContain(usages(), "worker.ex:8 retries")
    }

    // the module a read calls

    fun testUsagesIncludeAReadThroughAnAliasOfApplication() {
        myFixture.caret(CONFIG, "alia<caret>sed: 1")

        assertContainsElements(usages(), "aliased.ex:4 aliased")
    }

    fun testUsagesExcludeApplicationAliasedToAnotherModule() {
        myFixture.caret(CONFIG, "aliased_aw<caret>ay: 1")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesIncludeAnElixirApplicationRead() {
        myFixture.caret(CONFIG, "elixir_appli<caret>cation: 1")

        assertContainsElements(usages(), "aliased.ex:5 elixir_application")
    }

    fun testUsagesIncludeAnErlangApplicationRead() {
        myFixture.caret(CONFIG, "erl<caret>ang: 1")

        assertContainsElements(usages(), "aliased.ex:6 erlang")
    }

    fun testUsagesExcludeAnApplicationAliasCallingGetEnv1() {
        myFixture.caret(CONFIG, "get_en<caret>v1: 1")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesIncludeAnImportedApplicationRead() {
        myFixture.caret(CONFIG, "impor<caret>ted: 1")

        assertContainsElements(usages(), "imported.ex:4 imported")
    }

    fun testUsagesIncludeAnImportedCompileEnvRead() {
        myFixture.caret(CONFIG, "imported_compile_e<caret>nv: 1")

        assertContainsElements(usages(), "imported.ex:6 imported_compile_env")
    }

    fun testUsagesExcludeAnUnqualifiedGetEnvWithoutTheImport() {
        myFixture.caret(CONFIG, "loc<caret>al: 1")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesIncludeAReadThroughAnAttributeHoldingApplication() {
        myFixture.caret(CONFIG, "attri<caret>bute: 1")

        assertContainsElements(usages(), "attribute.ex:5 attribute")
    }

    fun testUsagesIncludeAReadThroughAParenthesisedAttribute() {
        myFixture.caret(CONFIG, "parenthesised_he<caret>ld: 1")

        assertContainsElements(usages(), "attribute.ex:6 parenthesised_held")
    }

    fun testUsagesIncludeAPipedKeyReadThroughAnAttribute() {
        myFixture.caret(CONFIG, "piped_he<caret>ld: 1")

        assertContainsElements(usages(), "attribute.ex:7 piped_held")
    }

    fun testUsagesIncludeAnAliasQualifiedReadWhereExpansionDidNotReach() {
        myFixture.caret(CONFIG, "unreached_ali<caret>as: 1")

        assertContainsElements(usages(), "unreached.ex:6 unreached_alias")
    }

    fun testUsagesIncludeAWrittenApplicationReadWhereExpansionDidNotReach() {
        myFixture.caret(CONFIG, "unreached_writ<caret>ten: 1")

        assertContainsElements(usages(), "unreached.ex:7 unreached_written")
    }

    fun testUsagesIncludeAnAbsoluteApplicationReadWhereExpansionDidNotReach() {
        myFixture.caret(CONFIG, "unreached_abso<caret>lute: 1")

        assertContainsElements(usages(), "unreached.ex:8 unreached_absolute", "unreached.ex:9 unreached_absolute")
    }

    fun testUsagesExcludeAHeadDefiningAnImportedReadsName() {
        myFixture.caret(CONFIG, "defined_he<caret>ad: 1")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesExcludeAGuardedHeadDefiningAnImportedReadsName() {
        myFixture.caret(CONFIG, "guarded_he<caret>ad: 1")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesIncludeAHeexBraceRead() {
        myFixture.caret(TEMPLATES_CONFIG, "heex_br<caret>ace: true")

        assertEquals(
            listOf(
                "templates.ex:2 heex_brace",
                "worker.ex:7 Application.get_all_env(:my_app)",
                "worker.ex:9 key",
            ),
            usages(),
        )
    }

    fun testUsagesIncludeAHeexTagRead() {
        myFixture.caret(TEMPLATES_CONFIG, "heex_t<caret>ag: true")

        assertContainsElements(usages(), "templates.ex:3 heex_tag")
    }

    fun testUsagesIncludeAnESigilRead() {
        myFixture.caret(TEMPLATES_CONFIG, "e_sig<caret>il: true")

        assertContainsElements(usages(), "templates.ex:4 e_sigil")
    }

    fun testUsagesIncludeAnLSigilRead() {
        myFixture.caret(TEMPLATES_CONFIG, "l_sig<caret>il: true")

        assertContainsElements(usages(), "templates.ex:5 l_sigil")
    }

    fun testUsagesIncludeAHeredocTemplateRead() {
        myFixture.caret(TEMPLATES_CONFIG, "heredoc_temp<caret>late: true")

        assertContainsElements(usages(), "templates.ex:10 heredoc_template")
    }

    fun testUsagesIncludeAReadInAnIfSpanningTemplateParts() {
        myFixture.caret(TEMPLATES_CONFIG, "ban<caret>ner: true")

        assertContainsElements(usages(), "templates.ex:18 banner")
    }

    fun testUsagesIncludeAnAliasKeyReadInATemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "MyApp.Mai<caret>ler")

        assertContainsElements(configKeyUsages(), "templates.ex:29 Mailer")
    }

    fun testUsagesIncludeAModuleKeyReadInATemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "MyAppWeb.Templa<caret>tes")

        assertContainsElements(configKeyUsages(), "templates.ex:32 __MODULE__")
    }

    fun testUsagesIncludeAnEscapedTerminatorKeyReadInATemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "\"banner-te<caret>xt\": true")

        assertContainsElements(usages(), "templates.ex:59 banner-text")
    }

    fun testUsagesIncludeAReadWithAnEscapedTerminatorDefaultInATemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "tit<caret>le: \"Home\"")

        assertContainsElements(usages(), "templates.ex:61 title")
    }

    fun testUsagesIncludeAReadAfterAnEscapedHeredocTerminatorInATemplate() {
        assertContainsElements(afterEscapeUsagesOn(elixir("1.13.0")), "templates.ex:68 after_escape")
    }

    /** Before 1.13, Elixir keeps the `\` of `\"""` in an uppercase sigil's heredoc, so the template's Elixir differs. */
    fun testUsagesExcludeAReadAfterAnEscapedHeredocTerminatorInATemplateBeforeElixir113() {
        assertDoesntContain(afterEscapeUsagesOn(elixir("1.12.3")), "templates.ex:68 after_escape")
    }

    /** [usages] of `:after_escape` with the project at [languageLevel]. */
    private fun afterEscapeUsagesOn(languageLevel: ElixirLanguageLevel): List<String> {
        ElixirLanguageLevelResolver.overrideLanguageLevel(project, languageLevel)

        try {
            myFixture.caret(TEMPLATES_CONFIG, "after_esc<caret>ape: true")

            return usages()
        } finally {
            ElixirLanguageLevelResolver.overrideLanguageLevel(project, null)
        }
    }

    fun testUsagesExcludeAnAliasKeyReadAfterAnAliasInTheTemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "Cryp<caret>to, enabled")

        assertDoesntContain(configKeyUsages(), "templates.ex:37 Crypto")
    }

    fun testUsagesIncludeATemplateReadThroughAnAliasOfApplication() {
        myFixture.caret(TEMPLATES_CONFIG, "template_alia<caret>sed: true")

        assertContainsElements(usages(), "templates.ex:44 template_aliased")
    }

    fun testUsagesExcludeATemplateReadOfApplicationAliasedToAnotherModule() {
        myFixture.caret(TEMPLATES_CONFIG, "template_aliased_aw<caret>ay: true")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesIncludeAnImportedApplicationReadInATemplate() {
        myFixture.caret(TEMPLATES_CONFIG, "template_impor<caret>ted: true")

        assertContainsElements(usages(), "templates.ex:56 template_imported")
    }

    fun testUsagesExcludeAReadAfterTheTemplateAliasesApplicationAway() {
        myFixture.caret(TEMPLATES_CONFIG, "own_aliased_aw<caret>ay: true")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesExcludeAParenthesisedReadAfterTheTemplateAliasesApplicationAway() {
        myFixture.caret(TEMPLATES_CONFIG, "own_parenthesised_aw<caret>ay: true")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesExcludeAReadThroughTheTemplatesAliasOfApplication() {
        myFixture.caret(TEMPLATES_CONFIG, "own_alia<caret>sed: true")

        assertEquals(EVERY_KEY, usages())
    }

    fun testUsagesExcludeAReadThroughTheTemplatesImportOfApplication() {
        myFixture.caret(TEMPLATES_CONFIG, "own_impor<caret>ted: true")

        assertEquals(EVERY_KEY, usages())
    }

    /** `Late.late()`, which can't be expanded, leaves a key after it named by the aliases around it. */
    fun testUsagesIncludeAReadAfterACallThatCannotBeExpandedUnderTheKeyElixirReads() {
        myFixture.addFileToProject("config/runtime.exs", "import Config\n\nconfig :demo, Repo, a: 1\nconfig :demo, Second.Repo, a: 1\n")
        myFixture.addFileToProject("lib/late.ex", LATE)
        myFixture.addFileToProject(
            "lib/reader.ex",
            "defmodule Reader do\n  require Late\n\n" +
                "  def after_it do\n    Late.late()\n    alias Second.Repo\n    Application.get_env(:demo, Repo)\n  end\n\n" +
                "  def before_it do\n    alias Second.Repo\n    Late.late()\n    Application.get_env(:demo, Repo)\n  end\n\n" +
                "  def through_it do\n    alias Application, as: App\n    Late.late()\n    App.get_env(:demo, Repo)\n  end\nend\n",
        )
        val usages = listOf("demo, Second.Re<caret>po", "demo, Re<caret>po").map { key ->
            myFixture.caret("config/runtime.exs", key)
            configKeyUsages().toSet()
        }

        assertEquals(listOf(setOf("reader.ex:7 Repo", "reader.ex:13 Repo"), setOf("reader.ex:19 Repo")), usages)
    }

    /** Find Usages of the one search target at the caret. */
    private fun usages(): List<String> = labels(myFixture.usageViewUsagesAtCaret(project))

    /** Find Usages of the config key, where the chooser also offers the module the key names. */
    private fun configKeyUsages(): List<String> =
        labels(myFixture.usageViewUsagesAtCaret(project) { targets -> targets.single { it is ConfigKeySymbol } })

    private companion object {
        const val CONFIG = "config/config.exs"
        const val DEV = "config/dev.exs"
        const val TEMPLATES_CONFIG = "config/test.exs"

        /** The reads in `worker.ex` of every key of `:my_app`. */
        val EVERY_KEY = listOf("worker.ex:7 Application.get_all_env(:my_app)", "worker.ex:9 key")
    }
}
