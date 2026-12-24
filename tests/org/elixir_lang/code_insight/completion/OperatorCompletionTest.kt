package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElement
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.psi.call.Call

/**
 * What basic completion offers where Elixir reads an operator being typed: only the visible operators starting with it;
 * after `op/`, `name/` and `Mod.name/` the definitions by that name, which choosing leaves as written; and in a
 * bitstring segment's type, after `::` or a `-`, at a name's start or on the line after, the modifiers not yet written;
 * between a module's dot and an operator, the module's functions, and after a module's dot an operator or a name ending
 * in `?`, the module's functions starting with it. Outside a
 * bitstring after `-`, and after a step's `//`, the expander also offers Kernel's operators, which the walk does not
 * find in these fixtures, so the `-` row asserts `---` among those offered and the `//` row each name once. In a
 * segment's value and after a `+` in its type, it also offers Kernel's functions starting with the name, so those rows
 * assert the modifiers left out and, in the value, `bits` among those offered.
 */
class OperatorCompletionTest : ExpanderSettingTestCase() {
    fun testBetweenAModulesDotAndAnOperatorTheModulesFunctionsAreOffered() =
        assertBetweenAModulesDotAndAnOperatorTheModulesFunctionsAreOffered()

    fun testBetweenAModulesDotAndAnOperatorTheModulesFunctionsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBetweenAModulesDotAndAnOperatorTheModulesFunctionsAreOffered)

    private fun assertBetweenAModulesDotAndAnOperatorTheModulesFunctionsAreOffered() {
        configure(ops("&Ops.<caret>+/2"))

        assertContainsElements(myFixture.shownLookupStrings(), "plus")
    }

    fun testTabbingAFunctionBetweenAModulesDotAndAnOperatorReplacesTheOperator() =
        assertTabbingAFunctionBetweenAModulesDotAndAnOperatorReplacesTheOperator()

    fun testTabbingAFunctionBetweenAModulesDotAndAnOperatorReplacesTheOperatorWithTheExpanderOn() =
        withTheExpanderOn(::assertTabbingAFunctionBetweenAModulesDotAndAnOperatorReplacesTheOperator)

    private fun assertTabbingAFunctionBetweenAModulesDotAndAnOperatorReplacesTheOperator() {
        configure(ops("&Ops.<caret>+/2"))

        myFixture.chooseItem("", "plus", Lookup.REPLACE_SELECT_CHAR)

        myFixture.checkResult(ops("&Ops.plus<caret>/2"))
    }

    fun testTabbingAQualifiedOperatorKeepsTheOperandAfterIt() = assertTabbingAQualifiedOperatorKeepsTheOperandAfterIt()

    fun testTabbingAQualifiedOperatorKeepsTheOperandAfterItWithTheExpanderOn() = withTheExpanderOn(::assertTabbingAQualifiedOperatorKeepsTheOperandAfterIt)

    fun testTabbingAQualifiedOperatorKeepsTheVariableAfterIt() = assertTabbingAQualifiedOperatorKeepsTheVariableAfterIt()

    fun testTabbingAQualifiedOperatorKeepsTheVariableAfterItWithTheExpanderOn() = withTheExpanderOn(::assertTabbingAQualifiedOperatorKeepsTheVariableAfterIt)

    /** As [assertTabbingAQualifiedOperatorKeepsTheOperandAfterIt], with the operand a variable the reference is to. */
    private fun assertTabbingAQualifiedOperatorKeepsTheVariableAfterIt() {
        val entered = assertTabbingAQualifiedOperatorLeavesWhatEnterLeaves(
            ops("Ops.+<caret>argument").replace("def g, do:", "def g(argument), do:")
        )

        assertTrue(entered, entered.contains("argument"))
    }

    /** Tab at `Ops.+`'s end replaces none of the operand after it, so it leaves what Enter leaves. */
    private fun assertTabbingAQualifiedOperatorKeepsTheOperandAfterIt() {
        assertTabbingAQualifiedOperatorLeavesWhatEnterLeaves(ops("Ops.+<caret>x"))
    }

    /** Chooses `+` in [text] with Enter, then with Tab, asserts both leave the same text, and returns it. */
    private fun assertTabbingAQualifiedOperatorLeavesWhatEnterLeaves(text: String): String {
        configure(text)
        myFixture.chooseItem(null, "+", Lookup.NORMAL_SELECT_CHAR)
        val entered = myFixture.editor.document.text

        configure(text)
        myFixture.chooseItem(null, "+", Lookup.REPLACE_SELECT_CHAR)

        assertEquals(entered, myFixture.editor.document.text)

        return entered
    }

    fun testAnOperatorsStartOffersTheVisibleOperatorsStartingWithIt() = assertAnOperatorsStartOffersTheVisibleOperatorsStartingWithIt()

    fun testAnOperatorsStartOffersTheVisibleOperatorsStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertAnOperatorsStartOffersTheVisibleOperatorsStartingWithIt)

    fun testAnOperatorOffersOnlyTheOperatorsStartingWithIt() = assertAnOperatorOffersOnlyTheOperatorsStartingWithIt()

    fun testAnOperatorOffersOnlyTheOperatorsStartingWithItWithTheExpanderOn() = withTheExpanderOn(::assertAnOperatorOffersOnlyTheOperatorsStartingWithIt)

    fun testOutsideABitstringADashOffersOnlyTheOperatorsStartingWithIt() = assertOutsideABitstringADashOffersOnlyTheOperatorsStartingWithIt()

    fun testOutsideABitstringADashOffersOnlyTheOperatorsStartingWithItWithTheExpanderOn() = withTheExpanderOn(::assertOutsideABitstringADashOffersOnlyTheOperatorsStartingWithIt)

    fun testAfterAStepsSlashOnlyTheSlashIsOffered() = assertAfterAStepsSlashOnlyTheSlashIsOffered()

    fun testAfterAStepsSlashOnlyTheSlashIsOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAStepsSlashOnlyTheSlashIsOffered)

    fun testAfterANamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing() = assertAfterANamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing()

    fun testAfterANamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothingWithTheExpanderOn() = withTheExpanderOn(::assertAfterANamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing)

    fun testAfterAQualifiedNamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing() = assertAfterAQualifiedNamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing()

    fun testAfterAQualifiedNamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothingWithTheExpanderOn() = withTheExpanderOn(::assertAfterAQualifiedNamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing)

    fun testAnOperatorAfterAModulesDotOffersTheModulesFunctionsStartingWithIt() = assertAnOperatorAfterAModulesDotOffersTheModulesFunctionsStartingWithIt()

    fun testAnOperatorAfterAModulesDotOffersTheModulesFunctionsStartingWithItWithTheExpanderOn() = withTheExpanderOn(::assertAnOperatorAfterAModulesDotOffersTheModulesFunctionsStartingWithIt)

    fun testANameEndingInAQuestionMarkAfterAModulesDotOffersTheModulesFunctionsStartingWithIt() = assertANameEndingInAQuestionMarkAfterAModulesDotOffersTheModulesFunctionsStartingWithIt()

    fun testANameEndingInAQuestionMarkAfterAModulesDotOffersTheModulesFunctionsStartingWithItWithTheExpanderOn() = withTheExpanderOn(::assertANameEndingInAQuestionMarkAfterAModulesDotOffersTheModulesFunctionsStartingWithIt)

    fun testInsideAnOperatorTheOperatorsStartingWithWhatIsBeforeTheCaretAreOffered() =
        assertInsideAnOperatorTheOperatorsStartingWithWhatIsBeforeTheCaretAreOffered()

    fun testInsideAnOperatorTheOperatorsStartingWithWhatIsBeforeTheCaretAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAnOperatorTheOperatorsStartingWithWhatIsBeforeTheCaretAreOffered)

    fun testAfterAnExpressionInAnUnclosedTag() = assertAfterAnExpressionInAnUnclosedTag()

    fun testAfterAnExpressionInAnUnclosedTagWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnExpressionInAnUnclosedTag)

    private fun assertAfterAnExpressionInAnUnclosedTag() {
        for (name in listOf("page.html.eex", "page.html.heex")) {
            val offered = myFixture.shownLookupStrings(name, "<p>\n<% y = 1 %>\n<%= if g(@x) a<caret>\n</p>\n")

            assertContainsElements(offered, "and")
        }
    }

    fun testAfterALiteralTheImportedOperatorsAreOffered() = assertAfterALiteralTheImportedOperatorsAreOffered()

    fun testAfterALiteralTheImportedOperatorsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterALiteralTheImportedOperatorsAreOffered)

    fun testChoosingAnOperatorReplacesTheTypedOperator() = assertChoosingAnOperatorReplacesTheTypedOperator()

    fun testChoosingAnOperatorReplacesTheTypedOperatorWithTheExpanderOn() =
        withTheExpanderOn(::assertChoosingAnOperatorReplacesTheTypedOperator)

    fun testAfterAnOperatorsSlashTheOperatorIsOfferedAndChoosingItChangesNothing() =
        assertAfterAnOperatorsSlashTheOperatorIsOfferedAndChoosingItChangesNothing()

    fun testAfterAnOperatorsSlashTheOperatorIsOfferedAndChoosingItChangesNothingWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnOperatorsSlashTheOperatorIsOfferedAndChoosingItChangesNothing)

    fun testAfterAnOperatorsSlashAtTwoCaretsChoosingItChangesNothing() =
        assertAfterAnOperatorsSlashAtTwoCaretsChoosingItChangesNothing()

    fun testAfterAnOperatorsSlashAtTwoCaretsChoosingItChangesNothingWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnOperatorsSlashAtTwoCaretsChoosingItChangesNothing)

    fun testAfterAStepsSlashTabbingTheOperatorChangesNothing() = assertAfterAStepsSlashTabbingTheOperatorChangesNothing()

    fun testAfterAStepsSlashTabbingTheOperatorChangesNothingWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAStepsSlashTabbingTheOperatorChangesNothing)

    fun testInABitstringSegmentsTypeTheModifiersAreOffered() = assertInABitstringSegmentsTypeTheModifiersAreOffered()

    fun testInABitstringSegmentsTypeTheModifiersAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInABitstringSegmentsTypeTheModifiersAreOffered)

    fun testAfterAModifiersDashTheModifiersNotWrittenAreOffered() = assertAfterAModifiersDashTheModifiersNotWrittenAreOffered()

    fun testAfterAModifiersDashTheModifiersNotWrittenAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAModifiersDashTheModifiersNotWrittenAreOffered)

    fun testBeforeAWrittenModifierTheModifiersAreOffered() = assertBeforeAWrittenModifierTheModifiersAreOffered()

    fun testBeforeAWrittenModifierTheModifiersAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBeforeAWrittenModifierTheModifiersAreOffered)

    fun testBeforeAWrittenSizeTheModifiersAreOffered() = assertBeforeAWrittenSizeTheModifiersAreOffered()

    fun testBeforeAWrittenSizeTheModifiersAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBeforeAWrittenSizeTheModifiersAreOffered)

    fun testAfterADashBeforeAWrittenModifierTheModifiersNotWrittenBeforeAreOffered() =
        assertAfterADashBeforeAWrittenModifierTheModifiersNotWrittenBeforeAreOffered()

    fun testAfterADashBeforeAWrittenModifierTheModifiersNotWrittenBeforeAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterADashBeforeAWrittenModifierTheModifiersNotWrittenBeforeAreOffered)

    fun testOutsideABitstringADashOffersTheOperatorsStartingWithIt() = assertOutsideABitstringADashOffersTheOperatorsStartingWithIt()

    fun testOutsideABitstringADashOffersTheOperatorsStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertOutsideABitstringADashOffersTheOperatorsStartingWithIt)

    fun testOnTheLineAfterASegmentsTypeOperatorTheModifiersAreOffered() = assertOnTheLineAfterASegmentsTypeOperatorTheModifiersAreOffered()

    fun testOnTheLineAfterASegmentsTypeOperatorTheModifiersAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertOnTheLineAfterASegmentsTypeOperatorTheModifiersAreOffered)

    fun testAModifiersStartOffersTheModifiersStartingWithIt() = assertAModifiersStartOffersTheModifiersStartingWithIt()

    fun testAModifiersStartOffersTheModifiersStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertAModifiersStartOffersTheModifiersStartingWithIt)

    fun testAModifiersStartAfterADashLeavesOutTheModifiersWritten() = assertAModifiersStartAfterADashLeavesOutTheModifiersWritten()

    fun testAModifiersStartAfterADashLeavesOutTheModifiersWrittenWithTheExpanderOn() =
        withTheExpanderOn(::assertAModifiersStartAfterADashLeavesOutTheModifiersWritten)

    fun testAModifierWrittenInFullIsNotOfferedAgain() = assertAModifierWrittenInFullIsNotOfferedAgain()

    fun testAModifierWrittenInFullIsNotOfferedAgainWithTheExpanderOn() = withTheExpanderOn(::assertAModifierWrittenInFullIsNotOfferedAgain)

    fun testAModifiersStartBeforeADashOffersTheModifiersStartingWithIt() =
        assertAModifiersStartBeforeADashOffersTheModifiersStartingWithIt()

    fun testAModifiersStartBeforeADashOffersTheModifiersStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertAModifiersStartBeforeADashOffersTheModifiersStartingWithIt)

    fun testAfterAPlusInASegmentsTypeNoModifierIsOffered() = assertAfterAPlusInASegmentsTypeNoModifierIsOffered()

    fun testAfterAPlusInASegmentsTypeNoModifierIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAPlusInASegmentsTypeNoModifierIsOffered)

    fun testASegmentsValueOffersNamesNotModifiers() = assertASegmentsValueOffersNamesNotModifiers()

    fun testASegmentsValueOffersNamesNotModifiersWithTheExpanderOn() = withTheExpanderOn(::assertASegmentsValueOffersNamesNotModifiers)

    fun testTabbingAModifierBeforeAWrittenModifierReplacesIt() = assertTabbingAModifierBeforeAWrittenModifierReplacesIt()

    fun testTabbingAModifierBeforeAWrittenModifierReplacesItWithTheExpanderOn() =
        withTheExpanderOn(::assertTabbingAModifierBeforeAWrittenModifierReplacesIt)

    fun testAfterASpaceBeforeANamesSlashItsDefinitionsAreOffered() = assertOnlyOffered(ops("&Ops.plus /<caret>2"), "plus")

    fun testAfterASpaceBeforeANamesSlashItsDefinitionsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOnlyOffered(ops("&Ops.plus /<caret>2"), "plus") }

    fun testAfterANamesSlashAndASpaceItsDefinitionsAreOffered() = assertOnlyOffered(ops("&Ops.plus/ <caret>2"), "plus")

    fun testAfterANamesSlashAndASpaceItsDefinitionsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOnlyOffered(ops("&Ops.plus/ <caret>2"), "plus") }

    fun testADashStartingAStatementOffersTheOperatorsStartingWithIt() = assertADashStartingAStatementOffersTheOperatorsStartingWithIt()

    fun testADashStartingAStatementOffersTheOperatorsStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertADashStartingAStatementOffersTheOperatorsStartingWithIt)

    fun testADashStartingAStatementAfterASemicolonOffersTheOperatorsStartingWithIt() =
        assertADashStartingAStatementAfterASemicolonOffersTheOperatorsStartingWithIt()

    fun testADashStartingAStatementAfterASemicolonOffersTheOperatorsStartingWithItWithTheExpanderOn() =
        withTheExpanderOn(::assertADashStartingAStatementAfterASemicolonOffersTheOperatorsStartingWithIt)

    fun testADashStartingAFileOffersOnlyTheOperatorsStartingWithIt() {
        configure("-<caret>")

        assertEmpty(myFixture.shownLookupStrings().filterNot { it.startsWith("-") })
    }

    fun testADashStartingAFileOffersKernelsOperatorsWithTheExpanderOn() = withTheExpanderOn {
        configure("-<caret>")
        val shown = myFixture.shownLookupStrings()

        assertContainsElements(shown, "--")
        assertEmpty(shown.filterNot { it.startsWith("-") })
    }

    fun testChoosingANameEndingInAQuestionMarkAfterAModulesDotInsertsItAsACall() =
        assertChoosingANameEndingInAQuestionMarkAfterAModulesDotInsertsItAsACall()

    fun testChoosingANameEndingInAQuestionMarkAfterAModulesDotInsertsItAsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertChoosingANameEndingInAQuestionMarkAfterAModulesDotInsertsItAsACall)

    private fun assertTabbingAModifierBeforeAWrittenModifierReplacesIt() {
        configure(bitstring("x::big-<caret>signed"))

        myFixture.chooseItem(null, "little", Lookup.REPLACE_SELECT_CHAR)

        myFixture.checkResult(bitstring("x::big-little<caret>"))
    }

    private fun assertADashStartingAStatementOffersTheOperatorsStartingWithIt() =
        assertOnlyTheOperatorsStartingWithADashOffered(dashes("-<caret>"))

    private fun assertADashStartingAStatementAfterASemicolonOffersTheOperatorsStartingWithIt() =
        assertOnlyTheOperatorsStartingWithADashOffered(dashes("x; -<caret>"))

    /** Choosing `valid?` where it is written whole inserts what choosing it where `vali` is typed does. */
    private fun assertChoosingANameEndingInAQuestionMarkAfterAModulesDotInsertsItAsACall() {
        configure(ops("Ops.vali<caret>"))
        myFixture.chooseItem(null, "valid?", Lookup.NORMAL_SELECT_CHAR)
        val typed = myFixture.editor.document.text to myFixture.caretOffset

        configure(ops("Ops.valid?<caret>"))
        myFixture.chooseItem(null, "valid?", Lookup.NORMAL_SELECT_CHAR)

        assertEquals(typed, myFixture.editor.document.text to myFixture.caretOffset)
    }

    private fun assertAnOperatorsStartOffersTheVisibleOperatorsStartingWithIt() {
        configure(arrows("x <~<caret>"))

        val items = myFixture.itemsWithPattern("<~")
        assertSameElements(items.map(LookupElement::getLookupString), "<~", "<~>")
        items.forEach { assertInstanceOf(it.psiElement, Call::class.java) }
    }

    private fun assertAnOperatorOffersOnlyTheOperatorsStartingWithIt() {
        configure(arrows("x <~<caret>"))

        assertSameElements(myFixture.shownLookupStrings(), "<~", "<~>")
    }

    private fun assertOutsideABitstringADashOffersOnlyTheOperatorsStartingWithIt() =
        assertOnlyTheOperatorsStartingWithADashOffered(dashes("x -<caret>"))

    private fun assertOnlyTheOperatorsStartingWithADashOffered(text: String) {
        configure(text)
        val shown = myFixture.shownLookupStrings()

        assertContainsElements(shown, "---")
        assertEmpty(shown.filterNot { it.startsWith("-") })
    }

    private fun assertAfterAStepsSlashOnlyTheSlashIsOffered() = assertOnlyOffered(step("1..x//<caret>2"), "/")

    private fun assertAfterANamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing() =
        assertOnlyOfferedAndChoosingItChangesNothing(ops("&g/<caret>0"), "g")

    private fun assertAfterAQualifiedNamesSlashItsDefinitionsAreOfferedAndChoosingOneChangesNothing() =
        assertOnlyOfferedAndChoosingItChangesNothing(ops("&Ops.plus/<caret>2"), "plus")

    private fun assertAnOperatorAfterAModulesDotOffersTheModulesFunctionsStartingWithIt() =
        assertOnlyOffered(ops("Ops.+<caret>(1, 2)"), "+")

    private fun assertANameEndingInAQuestionMarkAfterAModulesDotOffersTheModulesFunctionsStartingWithIt() =
        assertOnlyOffered(ops("Ops.valid?<caret>(1)"), "valid?")

    /** At [text]'s caret only [name] is shown. */
    private fun assertOnlyOffered(text: String, name: String) {
        configure(text)

        assertSameElements(myFixture.shownLookupStrings().distinct(), name)
    }

    /** At [text]'s caret only [name] is shown, and choosing it leaves [text] as it was. */
    private fun assertOnlyOfferedAndChoosingItChangesNothing(text: String, name: String) {
        assertOnlyOffered(text, name)

        myFixture.chooseItem(null, name, Lookup.NORMAL_SELECT_CHAR)

        myFixture.checkResult(text)
    }

    private fun assertInsideAnOperatorTheOperatorsStartingWithWhatIsBeforeTheCaretAreOffered() {
        configure(arrows("x <~<caret>> y"))

        assertSameElements(myFixture.lookupStringsWithPattern("<~"), "<~", "<~>")
    }

    private fun assertAfterALiteralTheImportedOperatorsAreOffered() {
        configure(arrows("1 <~<caret>"))

        assertSameElements(myFixture.lookupStringsWithPattern("<~"), "<~", "<~>")
    }

    private fun assertChoosingAnOperatorReplacesTheTypedOperator() {
        configure(arrows("x <~<caret> y"))

        myFixture.chooseItem("<~", "<~>", Lookup.NORMAL_SELECT_CHAR)

        myFixture.checkResult(arrows("x <~><caret> y"))
    }

    private fun assertAfterAnOperatorsSlashTheOperatorIsOfferedAndChoosingItChangesNothing() {
        configure(arrows("x <~/<caret>"))

        assertSameElements(myFixture.lookupStringsWithPattern("<~"), "<~")

        myFixture.chooseItem("<~", "<~", Lookup.NORMAL_SELECT_CHAR)

        myFixture.checkResult(arrows("x <~/<caret>"))
    }

    private fun assertAfterAnOperatorsSlashAtTwoCaretsChoosingItChangesNothing() {
        val text = arrows("x <~/<caret>\n                y <~/<caret>")
        configure(text)

        myFixture.chooseItem("<~", "<~", Lookup.NORMAL_SELECT_CHAR)

        myFixture.checkResult(text)
    }

    private fun assertAfterAStepsSlashTabbingTheOperatorChangesNothing() {
        configure(step("1..x//<caret>2"))
        val expected = myFixture.editor.document.text

        assertSameElements(myFixture.lookupStringsWithPattern("/").distinct(), "/")

        myFixture.chooseItem("/", "/", Lookup.REPLACE_SELECT_CHAR)

        assertEquals(expected, myFixture.editor.document.text)
        assertEquals(expected.indexOf("//2") + 2, myFixture.caretOffset)
    }

    private fun assertInABitstringSegmentsTypeTheModifiersAreOffered() {
        configure(bitstring("x ::<caret>"))

        val items = myFixture.itemsWithPattern("")
        assertSameElements(items.map(LookupElement::getLookupString), MODIFIERS)
        items.forEach { assertNull("`${it.lookupString}` is no definition", it.psiElement) }
    }

    private fun assertAfterAModifiersDashTheModifiersNotWrittenAreOffered() {
        configure(bitstring("x::big-signed-<caret>"))

        assertSameElements(myFixture.lookupStringsWithPattern(""), MODIFIERS - setOf("big", "signed"))
    }

    private fun assertBeforeAWrittenModifierTheModifiersAreOffered() {
        configure(bitstring("x::<caret>big"))

        assertSameElements(myFixture.shownLookupStrings(), MODIFIERS)
    }

    private fun assertBeforeAWrittenSizeTheModifiersAreOffered() {
        configure(bitstring("x::<caret>size(8)"))

        assertSameElements(myFixture.shownLookupStrings(), MODIFIERS)
    }

    private fun assertAfterADashBeforeAWrittenModifierTheModifiersNotWrittenBeforeAreOffered() {
        configure(bitstring("x::big-<caret>signed"))

        assertSameElements(myFixture.shownLookupStrings(), MODIFIERS - "big")
    }

    private fun assertOnTheLineAfterASegmentsTypeOperatorTheModifiersAreOffered() {
        configure(bitstring("x ::\n          <caret>"))

        assertSameElements(myFixture.shownLookupStrings(), MODIFIERS)
    }

    private fun assertAModifiersStartOffersTheModifiersStartingWithIt() {
        configure(bitstring("x :: bi<caret>"))

        assertSameElements(myFixture.shownLookupStrings(), "big", "binary", "bitstring")
    }

    private fun assertAModifiersStartAfterADashLeavesOutTheModifiersWritten() {
        configure(bitstring("x::big-bi<caret>"))

        assertSameElements(myFixture.shownLookupStrings(), "binary", "bitstring")
    }

    private fun assertAModifierWrittenInFullIsNotOfferedAgain() {
        configure(bitstring("x::big<caret>"))

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertAModifiersStartBeforeADashOffersTheModifiersStartingWithIt() {
        configure(bitstring("x :: bi<caret>-integer"))

        assertSameElements(myFixture.shownLookupStrings(), "big", "binary", "bitstring")
    }

    /**
     * A modifier is an item that names no definition. A function of a modifier's name may still be offered: past the
     * stop 1.11 raises here, the index's `binary` functions are.
     */
    private fun assertAfterAPlusInASegmentsTypeNoModifierIsOffered() {
        configure(bitstring("x :: big+bi<caret>"))
        myFixture.shownLookupStrings()
        val modifiers = myFixture.lookupElements.orEmpty().filter { it.psiElement == null }.map { it.lookupString }

        assertDoesntContain(modifiers, "binary", "bitstring")
    }

    private fun assertASegmentsValueOffersNamesNotModifiers() {
        configure("defmodule Outer do\n  def f(bits), do: <<bi<caret>>>\nend\n")

        val shown = myFixture.shownLookupStrings()
        assertContainsElements(shown, "bits")
        assertDoesntContain(shown, "binary", "bitstring")
    }

    private fun assertOutsideABitstringADashOffersTheOperatorsStartingWithIt() {
        configure(dashes("x -<caret>"))

        assertContainsElements(myFixture.lookupStringsWithPattern("-"), "---")
        assertDoesntContain(myFixture.shownLookup().items.map(LookupElement::getLookupString), "big")
    }

    private fun configure(text: String) {
        myFixture.configureByText("operator.ex", text)
    }

    private companion object {
        /** IEx's bitstring modifiers. */
        val MODIFIERS = setOf(
            "big", "binary", "bitstring", "integer", "float", "little", "native", "signed", "size", "unit", "unsigned", "utf8",
            "utf16", "utf32",
        )

        /** [segment] in a function head's bitstring. */
        fun bitstring(segment: String): String = "defmodule Outer do\n  def f(<<$segment>>), do: x\nend\n"

        /** [expression] in a function, beside `Ops`, which defines `+` in place of Kernel's, `plus` and `valid?`. */
        fun ops(expression: String): String =
            """
            defmodule Ops do
              import Kernel, except: [+: 2]

              def left + right, do: {left, right}
              def plus(left, right), do: left + right
              def valid?(x), do: x
            end

            defmodule Outer do
              def g, do: $expression
            end
            """.trimIndent()

        /** [line] in a function that imports `Dashes`, which defines `---`. */
        fun dashes(line: String): String = importing("Dashes", "---", line)

        /** [line] in a function that imports `Slash`, which defines `/`. */
        fun step(line: String): String = importing("Slash", "/", line)

        /** [line] in a function that imports [module], which defines the infix [operator]. */
        fun importing(module: String, operator: String, line: String): String =
            """
            defmodule $module do
              def left $operator right, do: {left, right}
            end

            defmodule Outer do
              def g(x) do
                import $module
                $line
              end
            end
            """.trimIndent()

        /** [line] in a function that imports `Arrows`, which defines `<~>`, `<~` and `~>`. */
        fun arrows(line: String): String =
            """
            defmodule Arrows do
              def left <~> right, do: {left, right}
              def left <~ right, do: {left, right}
              def left ~> right, do: {left, right}
            end

            defmodule Outer do
              def g(x, y) do
                import Arrows
                $line
              end
            end
            """.trimIndent()
    }
}
