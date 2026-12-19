package org.elixir_lang.reference

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.psi.operation.capture.NonNumeric

/**
 * Go To Declaration on the name a capture writes with its arity in parentheses, as `&(captured/1)` does, lands at that
 * arity's definition, as it does without the parentheses; the capture's name identifier is its `name/arity`, and Find
 * Usages starts from what it starts from without them. A call with arguments divided by a number, as in
 * `&(captured(&1) / 2)`, writes no arity: it lands at its own, as does a local call with parentheses, as in
 * `&captured()/1`; a remote one, as in `&Mod.captured()/1`, writes it.
 */
class CaptureNameArityResolveTest : ExpanderSettingTestCase() {
    fun testALocalNameInParenthesesLandsAtItsArity() = assertLandsAtItsArity("&(captu<caret>red/1)")

    fun testALocalNameInParenthesesLandsAtItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&(captu<caret>red/1)") }

    fun testARemoteNameInParenthesesLandsAtItsArity() = assertLandsAtItsArity("&(Mod.captu<caret>red/1)")

    fun testARemoteNameInParenthesesLandsAtItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&(Mod.captu<caret>red/1)") }

    fun testACallWithArgumentsDividedInParenthesesLandsAtItsOwnArity() = assertLandsAtItsArity("&(captu<caret>red(&1) / 2)")

    fun testACallWithArgumentsDividedInParenthesesLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&(captu<caret>red(&1) / 2)") }

    fun testACallWithArgumentsDividedLandsAtItsOwnArity() = assertLandsAtItsArity("&captu<caret>red(&1) / 2")

    fun testACallWithArgumentsDividedLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&captu<caret>red(&1) / 2") }

    fun testARemoteCallWithArgumentsDividedInParenthesesLandsAtItsOwnArity() =
        assertLandsAtItsArity("&(Mod.captu<caret>red(&1) / 2)")

    fun testARemoteCallWithArgumentsDividedInParenthesesLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&(Mod.captu<caret>red(&1) / 2)") }

    fun testALocalCallWithParenthesesBeforeANumberLandsAtItsOwnArity() =
        assertLandsAt("&captu<caret>red()/1", "def captured, do: nil")

    fun testALocalCallWithParenthesesBeforeANumberLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAt("&captu<caret>red()/1", "def captured, do: nil") }

    fun testALocalCallWithParenthesesBeforeANumberInParenthesesLandsAtItsOwnArity() =
        assertLandsAt("&(captu<caret>red()/1)", "def captured, do: nil")

    fun testALocalCallWithParenthesesBeforeANumberInParenthesesLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAt("&(captu<caret>red()/1)", "def captured, do: nil") }

    fun testARemoteCallWithEmptyParenthesesLandsAtItsArity() = assertLandsAtItsArity("&Mod.captu<caret>red()/1")

    fun testARemoteCallWithEmptyParenthesesLandsAtItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&Mod.captu<caret>red()/1") }

    fun testARemoteCallOfWhatACallReturnsDividedLandsAtItsOwnArity() =
        assertLandsAt("&(Mod.captu<caret>red()(&1) / 2)", "def captured, do: nil")

    fun testARemoteCallOfWhatACallReturnsDividedLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAt("&(Mod.captu<caret>red()(&1) / 2)", "def captured, do: nil") }

    fun testACallWithADoBlockDividedLandsAtItsOwnArity() = assertLandsAtItsArity("&(captu<caret>red do\n  end / 2)")

    fun testACallWithADoBlockDividedLandsAtItsOwnArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsArity("&(captu<caret>red do\n  end / 2)") }

    fun testTheSlashDividingACapturedArgumentShowsItsDocumentation() = assertTheSlashShowsItsDocumentation("&(&1 <caret>/ 2)")

    fun testTheSlashDividingACapturedArgumentShowsItsDocumentationWithTheExpanderOn() =
        withTheExpanderOn { assertTheSlashShowsItsDocumentation("&(&1 <caret>/ 2)") }

    fun testTheSlashDividingASumInParenthesesShowsItsDocumentation() =
        assertTheSlashShowsItsDocumentation("&((&1 + &2) <caret>/ 2)")

    fun testTheSlashDividingASumInParenthesesShowsItsDocumentationWithTheExpanderOn() =
        withTheExpanderOn { assertTheSlashShowsItsDocumentation("&((&1 + &2) <caret>/ 2)") }

    fun testTheNameIdentifierOfACaptureInParenthesesIsItsNameAndArity() {
        configure("&(captu<caret>red/1)")

        val capture = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), NonNumeric::class.java)!!

        assertEquals("captured/1", (capture as PsiNameIdentifierOwner).nameIdentifier?.text)
    }

    fun testFindUsagesAtALocalNameInParenthesesStartsAsWithout() =
        assertTargetsAsWithout("&(captu<caret>red/1)", "&captu<caret>red/1")

    fun testFindUsagesAtARemoteNameInParenthesesStartsAsWithout() =
        assertTargetsAsWithout("&(Mod.captu<caret>red/1)", "&Mod.captu<caret>red/1")

    private fun assertTargetsAsWithout(parenthesised: String, bare: String) {
        assertEquals(target(bare), target(parenthesised))
    }

    /** The first line of the element Find Usages starts from at the caret in [capture]. */
    private fun target(capture: String): String? {
        configure(capture)

        return ReadAction.computeBlocking<String?, Throwable> {
            TargetElementUtil.findTargetElement(myFixture.editor, TargetElementUtil.getInstance().allAccepted)
                ?.text?.lineSequence()?.first()
        }
    }

    private fun assertLandsAtItsArity(capture: String) = assertLandsAt(capture, "def captured(x), do: x")

    private fun assertLandsAt(capture: String, definition: String) {
        configure(capture)

        assertEquals(listOf(definition), myFixture.gotoDeclarationLinesAtCaret())
    }

    /** Quick Documentation at the `/` in [capture] shows the module's own `/`, which it defines in place of `Kernel`'s. */
    private fun assertTheSlashShowsItsDocumentation(capture: String) {
        myFixture.configureByText(
            "capture.ex",
            """
            defmodule Mod do
              import Kernel, except: [/: 2]

              @doc "Divides the pair."
              def x / y, do: {x, y}

              def run do
                _ = $capture
              end
            end
            """.trimIndent()
        )

        val documentation = myFixture.quickDocumentationAtCaret(project)

        assertTrue("$documentation", documentation?.contains("Divides the pair.") == true)
    }

    private fun configure(capture: String) {
        myFixture.configureByText(
            "capture.ex",
            """
            defmodule Mod do
              def captured, do: nil
              def captured(x), do: x
              def captured(x, y), do: {x, y}

              def run do
                _ = $capture
              end
            end
            """.trimIndent()
        )
    }
}
