package org.elixir_lang.code_insight.completion

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.renderVisible
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.call.Call

/**
 * What basic completion offers where the expander can't be sure a definition is Elixir's: completion suggests, so it
 * offers such a definition too. The walk, which marks nothing, offers what it offered before.
 */
class UncertainCompletionHeavyTest : LegSdkFixtureTestCase() {
    fun testAfterAModuleWrittenTwiceTheWalkOffersItsFunctions() {
        disableExpander(testRootDisposable)
        twice()

        assertContainsElements(offered("Twice.g<caret>"), "g")
    }

    fun testAfterAModuleWrittenTwiceItsFunctionsAreOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        twice()

        assertContainsElements(withExpanderSwitch { offered("Twice.g<caret>") }, "g")
    }

    /** `g` once, as after any module, marked `SEVERAL`: Elixir loads one of the copies, and which isn't known. */
    fun testAfterAModuleWrittenTwiceItsFunctionIsMarkedSeveral() {
        twice()
        val call = read {
            PsiTreeUtil.findChildrenOfType(myFixture.psiManager.findFile(myFixture.findFileInTempDir(CALLER)), Call::class.java)
                .single { it.text == "Twice.g" }
        }

        assertEquals(
            "g/1 line 2 SEVERAL",
            renderVisible(read { ExpanderSource.visible(call) }, marked = true),
        )
    }

    fun testAFunctionInBranchesTheExpanderCannotChooseTheWalkOffers() {
        disableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(offered("do: unc<caret>"), "unchosen")
    }

    /** Each clause of `unchosen` is in a branch of an `if` the expander can't choose, so neither may be Elixir's. */
    fun testAFunctionInBranchesTheExpanderCannotChooseIsOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(withExpanderSwitch { offered("do: unc<caret>") }, "unchosen")
    }

    /** `Twice`, written in two files, each defining `g/1`, and a caller of `Twice.g`. */
    private fun twice() {
        myFixture.addFileToProject("lib/twice_a.ex", "defmodule Twice do\n  def g(a), do: a\nend\n")
        myFixture.addFileToProject("lib/twice_b.ex", "defmodule Twice do\n  def g(a), do: a\nend\n")
        caller("defmodule Caller do\n  def go, do: Twice.g\nend")
    }

    /** `Unchosen`, whose `unchosen/1` is defined in each branch of an `if` on a call the expander can't run. */
    private fun unchosen() {
        caller(
            """
            defmodule Unchosen do
              if Unknown.legacy?() do
                def unchosen(a), do: a
              else
                def unchosen(a), do: [a]
              end

              def go, do: unc
            end
            """
        )
    }

    /** What completion shows at `<caret>` in [marked], in the caller. */
    private fun offered(marked: String): List<String> {
        myFixture.caret(CALLER, marked)

        return myFixture.shownLookupStrings()
    }
}
