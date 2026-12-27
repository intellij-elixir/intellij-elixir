package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.statistics.StatisticsInfo
import com.intellij.psi.statistics.StatisticsManager
import com.intellij.psi.statistics.impl.StatisticsManagerImpl
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.scope.WalkTestSupport
import java.io.File

/** What completion offers past a stop of the names only the name index gives, and where it puts them. */
class IndexOnlyCompletionHeavyTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        super.setUp()
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("lib/m.ex", STOPS)
    }

    fun testANameSeveralModulesDefineIsOneRowOfItsNameAlone() {
        several()

        assertEquals(listOf("zorbe", "zorbing"), rows("zorb"))
    }

    fun testTheRowOfANameSeveralModulesDefineStandsForNoModulesDefinition() {
        several()
        caret("zorb")

        assertNull(myFixture.shownLookup().items.single { it.lookupString == "zorbe" }.psiElement)
    }

    fun testAcceptingANameSeveralModulesDefinePutsTheCaretBetweenItsBrackets() {
        several()
        caret("zorb")
        acceptZorbe()
        myFixture.type("1")

        assertTrue(myFixture.editor.document.text, "    zorbe(1)\n" in myFixture.editor.document.text)
    }

    fun testInACaptureANameSeveralModulesDefineIsWrittenAlone() {
        several()
        caret("&zorb", after = "/1")
        acceptZorbe()

        assertTrue(myFixture.editor.document.text, "    &zorbe/1\n" in myFixture.editor.document.text)
    }

    fun testANameOneModuleDefinesKeepsARowPerArity() {
        myFixture.addFileToProject("lib/q.ex", "defmodule Q do\n  def zorb(a), do: a\n  def zorb(a, b), do: {a, b}\nend\n")

        assertEquals(listOf("zorb(a) (q.ex defmodule Q)", "zorb(a, b) (q.ex defmodule Q)"), rows("zorb"))
    }

    fun testAFunctionTheModuleDefinesHasNoRowOfAnotherModules() {
        several()

        assertEquals(
            listOf("zorbe(own) (caller.ex defmodule Caller)", "zorbing(own) (caller.ex defmodule Caller)"),
            rows("zorb", "def zorbe(own), do: own\n  defp zorbing(own), do: own"),
        )
    }

    fun testAnErlangModulesNamesAreNotOffered() = assertDoesntContain(names("aco"), "acos", "acosh")

    fun testAnErlangModulesNamesAreOfferedWhereTheFileImportsItPastTheStop() =
        assertContainsElements(names("aco", "import :math"), "acos", "acosh")

    fun testAnErlangModulesNamesAreOfferedWhereTheFileImportsItBeforeTheStop() =
        assertContainsElements(names("aco", before = "import :math"), "acos", "acosh")

    fun testAnErlangModulesNamesAreOfferedWhereTheFileImportsItByAnAliasFromBeforeTheStop() = assertContainsElements(
        names("aco", "import Maths", before = "alias :math, as: Maths"),
        "acos",
        "acosh",
    )

    fun testAnErlangModulesNamesAreOfferedWhereTheFileImportsItByAnAliasFromPastTheStop() =
        assertContainsElements(names("aco", "alias :math, as: Maths\n  import Maths"), "acos", "acosh")

    fun testAnImportOfAnElixirModuleOffersNoErlangModulesNames() =
        assertDoesntContain(names("aco", "import Maths"), "acos", "acosh")

    fun testAnImportOfOneErlangModuleOffersNoOthers() =
        assertDoesntContain(names("aco", "import :lists"), "acos", "acosh")

    /** A module named as an Erlang one is offers its own functions with no `import` of itself. */
    fun testAnErlangNamedModulesOwnFunctionsAreOffered() =
        assertContainsElements(names("zorr", "def zorrot_own(a), do: a", module = ":caller"), "zorrot_own")

    fun testAVariableAndAnOwnFunctionComeBeforeIndexOnlyNames() {
        several()

        assertEquals(listOf("zorrot", "zorrot_own", "zorbe", "zorbing"), names("zor", "def zorrot_own(a), do: a"))
    }

    fun testAnIndexOnlyNameAcceptedBeforeStillComesAfterTheVariable() {
        several()
        (StatisticsManager.getInstance() as StatisticsManagerImpl).enableStatistics(testRootDisposable)
        acceptedBefore("zorbe")

        assertEquals("zorrot", names("zor").first())
    }

    fun testKernelsNameComesBeforeAnIndexOnlyOneAcceptedBefore() {
        (1..2).forEach { myFixture.addFileToProject("lib/e$it.ex", "defmodule E$it do\n  def element_of(a), do: a\nend\n") }
        (StatisticsManager.getInstance() as StatisticsManagerImpl).enableStatistics(testRootDisposable)
        acceptedBefore("element_of")
        val offered = names("el")

        assertEquals("elem", offered.first())
        assertContainsElements(offered, "element_of")
    }

    fun testAnIndexOnlyNameTypedInFullComesFirst() {
        several()

        assertEquals("zorbe", names("zorbe", "def zorbe_own(a), do: a").first())
    }

    fun testANameSeveralModulesDefineComesBeforeALibraryModules() {
        several()
        library("zorbe_more")

        val offered = names("zorb")

        assertTrue(offered.toString(), offered.indexOf("zorbe") in 0..<offered.indexOf("zorbe_more"))
    }

    fun testAProjectModulesNameComesFirstAndALibraryModulesLast() {
        several()
        projectModule("zorb_own")
        library("zorb_lib")

        assertEquals(listOf("zorb_own", "zorbe", "zorbing", "zorb_lib"), names("zorb"))
    }

    fun testAProjectModulesNameComesBeforeALibraryModulesAndSeveralModules() {
        several()
        projectModule("zorbe_own")
        library("zorbe_more")

        val offered = names("zorb")

        assertTrue(offered.toString(), offered.indexOf("zorbe_own") in 0..<offered.indexOf("zorbe"))
        assertTrue(offered.toString(), offered.indexOf("zorbe_own") < offered.indexOf("zorbe_more"))
    }

    fun testAVariableComesBeforeAProjectModulesIndexOnlyName() {
        several()
        projectModule("zorbe_own")
        library("zorbe_more")

        assertEquals("zorrot", names("zor").first())
    }

    /** A module of the project's that defines [name] alone. */
    private fun projectModule(name: String) {
        myFixture.addFileToProject("lib/own.ex", "defmodule Own do\n  def $name(a), do: a\nend\n")
    }

    /** A library module that defines [name] alone. */
    private fun library(name: String) {
        val directory = FileUtil.createTempDirectory("index-only-library", null)
        File(directory, "library_module.ex").writeText("defmodule LibraryModule do\n  def $name(a), do: a\nend\n")
        WalkTestSupport.addLibrary(project, module, testRootDisposable, "index-only-library", directory)
    }

    private fun several() = (1..3).forEach {
        myFixture.addFileToProject(
            "lib/p$it.ex",
            "defmodule P$it do\n  def zorbe(a), do: a\n  def zorbe(a, b), do: {a, b}\n  def zorbing(a), do: a\nend\n",
        )
    }

    /** Accepts the one row named `zorbe`. */
    private fun acceptZorbe() {
        val lookup = myFixture.shownLookup()
        lookup.currentItem = lookup.items.single { it.lookupString == "zorbe" }
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
    }

    /** That a completion has accepted [name] before. */
    private fun acceptedBefore(name: String) {
        StatisticsManager.getInstance().incUseCount(StatisticsInfo("completion#$ElixirLanguage", name))
    }

    private fun names(typed: String, definitions: String = "", before: String = "", module: String = "Caller"): List<String> {
        caret(typed, definitions, before, module = module)

        return myFixture.shownLookupStrings()
    }

    /** Each row, its tail's path cut to a file name. */
    private fun rows(typed: String, definitions: String = ""): List<String> {
        caret(typed, definitions)

        return myFixture.shownLookup().items.map {
            val shown = shownPresentation(it)

            shown.itemText + shown.tailText.orEmpty().replace(Regex("""\(\S*/(\w+\.ex) """), "($1 ")
        }.sorted()
    }

    /** The caret after [typed], past a stop, where `zorrot` is bound; [definitions] follow and [before] is above the stop. */
    private fun caret(
        typed: String,
        definitions: String = "",
        before: String = "",
        after: String = "",
        module: String = "Caller",
    ) {
        caller(
            "defmodule $module do\n  require M\n  $before\n  M.m()\n  def go(zorrot) do\n    $typed$after\n  end\n" +
                "  $definitions\nend",
        )
        myFixture.caret(CALLER, "    $typed<caret>$after\n")
    }
}
