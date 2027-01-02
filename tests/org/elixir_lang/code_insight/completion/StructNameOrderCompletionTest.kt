package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.completion.impl.CamelHumpMatcher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.psi.statistics.StatisticsManager
import com.intellij.psi.statistics.impl.StatisticsManagerImpl
import com.intellij.testFramework.fixtures.CompletionAutoPopupTester
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.scope.module.Variants

/** The order of the names offered at a struct's name: an alias in scope above every full name. */
class StructNameOrderCompletionTest : ExpanderSettingTestCase() {
    private lateinit var tester: CompletionAutoPopupTester

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        tester = CompletionAutoPopupTester(myFixture)
        for (name in listOf("Alpha", "Beta", "Zulu")) {
            myFixture.addFileToProject("lib/shop/${name.lowercase()}.ex", "defmodule Shop.$name do\n  defstruct [:a]\nend\n")
        }
        myFixture.addFileToProject("lib/shelf.ex", "defmodule Shelf do\n  defstruct [:a]\nend\n")
    }

    fun testTheAliasesAreHandedOverBeforeTheFullNames() = onTheWalkOffTheEdt(::assertTheAliasesAreHandedOverBeforeTheFullNames)
    fun testTheAliasesAreHandedOverBeforeTheFullNamesWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertTheAliasesAreHandedOverBeforeTheFullNames)

    private fun assertTheAliasesAreHandedOverBeforeTheFullNames() {
        configure("%Sh<caret>")
        val offered = mutableListOf<LookupElement>()
        read {
            val name = myFixture.file.findElementAt(myFixture.editor.caretModel.offset - 1)!!.parent as QualifiableAlias
            Variants.structLookupElements(name, CamelHumpMatcher("Sh")) { offered += it }
        }

        assertAliasFirst(offered.map { it.lookupString })
    }

    fun testAnAliasIsAboveTheFullNames() = onTheWalkOffTheEdt(::assertAnAliasIsAboveTheFullNames)
    fun testAnAliasIsAboveTheFullNamesWithTheExpanderOn() = expanderOnOffTheEdt(::assertAnAliasIsAboveTheFullNames)

    private fun assertAnAliasIsAboveTheFullNames() {
        configure("%Sh<caret>")

        assertAliasFirst(shown())
    }

    fun testAnAliasIsAboveAFullNameTakenBefore() = onTheWalkOffTheEdt(::assertAnAliasIsAboveAFullNameTakenBefore)
    fun testAnAliasIsAboveAFullNameTakenBeforeWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertAnAliasIsAboveAFullNameTakenBefore)

    private fun assertAnAliasIsAboveAFullNameTakenBefore() {
        runInEdtAndWait { (StatisticsManager.getInstance() as StatisticsManagerImpl).enableStatistics(testRootDisposable) }
        configure("%Sh<caret>\n\n  def g, do: %Sh")
        runInEdtAndWait {
            myFixture.chooseItem(null, "Shop.Beta")
            myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.lastIndexOf("%Sh") + 3)
        }
        val offered = shown()

        assertAliasFirst(offered)
        assertEquals("$offered", "Shop.Beta", offered[1])
    }

    fun testAnAliasIsAboveTheFullNamesAfterALetterTypedWhileNamesArrive() =
        onTheWalkOffTheEdt(::assertAnAliasIsAboveTheFullNamesAfterALetterTypedWhileNamesArrive)

    fun testAnAliasIsAboveTheFullNamesAfterALetterTypedWhileNamesArriveWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertAnAliasIsAboveTheFullNamesAfterALetterTypedWhileNamesArrive)

    private fun assertAnAliasIsAboveTheFullNamesAfterALetterTypedWhileNamesArrive() {
        configure("%<caret>")
        tester.runWithAutoPopupEnabled {
            runInEdtAndWait { myFixture.type("S") }
            tester.joinAutopopup()
            runInEdtAndWait { myFixture.type("h") }
            tester.joinAutopopup()
            tester.joinCompletion()
        }

        assertAliasFirst(runInEdtAndGet { myFixture.lookupElementStrings.orEmpty() })
    }

    /** `Shelf` starts with what is typed, and the alias only holds it. */
    fun testAFullNameThatMatchesBetterIsAboveAnAlias() = onTheWalkOffTheEdt(::assertAFullNameThatMatchesBetterIsAboveAnAlias)
    fun testAFullNameThatMatchesBetterIsAboveAnAliasWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertAFullNameThatMatchesBetterIsAboveAnAlias)

    private fun assertAFullNameThatMatchesBetterIsAboveAnAlias() {
        configure("%She<caret>", alias = "OldShed")
        val offered = shown()

        assertContainsElements(offered, "Shelf", "OldShed")
        assertEquals("$offered", "Shelf", offered.first())
    }

    private fun assertAliasFirst(offered: List<String>) {
        assertContainsElements(offered, "Shy", "Shelf", "Shop.Alpha", "Shop.Beta", "Shop.Zulu")
        assertEquals("$offered", "Shy", offered.first())
    }

    private fun shown(): List<String> = runInEdtAndGet { myFixture.shownLookupStrings() }

    private fun configure(typed: String, alias: String = "Shy") = runInEdtAndWait {
        myFixture.configureByText("caret.ex", "defmodule Caret do\n  alias Shop.Zulu, as: $alias\n\n  def f, do: $typed\nend\n")
    }
}
