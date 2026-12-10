package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What completion offers after a whole name, one ending in `!` or `?`, where nothing of its call follows the caret: what
 * it offers after the name's start, as Elixir's does. A keyword key is no call's name, so the call it is an argument of
 * offers nothing for it. The walk, with the setting off, and the expander, with it on, offer the same.
 */
class WholeNameCompletionTest : ExpanderSettingTestCase() {
    fun testAWholeNameAtALinesEndOffersWhatItsStartDoes() = assertOffersWhatItsStartDoes("run!<caret>\n", "ru<caret>\n")

    fun testAWholeNameAtALinesEndOffersWhatItsStartDoesWithTheExpanderOn() =
        withTheExpanderOn { testAWholeNameAtALinesEndOffersWhatItsStartDoes() }

    fun testAWholeNameAsACallsLastArgumentOffersWhatItsStartDoes() =
        assertOffersWhatItsStartDoes("f(run!<caret>)\n", "f(ru<caret>)\n")

    fun testAWholeNameAsACallsLastArgumentOffersWhatItsStartDoesWithTheExpanderOn() =
        withTheExpanderOn { testAWholeNameAsACallsLastArgumentOffersWhatItsStartDoes() }

    fun testAKeywordKeyOffersNothingOfItsCall() = assertEquals(emptyList<String>(), offered("f(valid?<caret>: true)\n"))

    fun testAKeywordKeyOffersNothingOfItsCallWithTheExpanderOn() =
        withTheExpanderOn { testAKeywordKeyOffersNothingOfItsCall() }

    /** `run!` is offered after [whole] as after [start], each the body of a function of [MODULE]. */
    private fun assertOffersWhatItsStartDoes(whole: String, start: String) {
        val afterStart = offered(start).filter { it == "run!" }

        assertEquals(listOf("run!"), afterStart)
        assertEquals(afterStart, offered(whole).filter { it == "run!" })
    }

    /** What completion shows at the caret in [body], the body of a function of [MODULE]. */
    private fun offered(body: String): List<String> =
        myFixture.shownLookupStrings("whole.ex", MODULE.replace("BODY", body))

    private companion object {
        const val MODULE = "defmodule Whole do\n  def run!(a), do: a\n  def valid?(a), do: a\n  def f(a), do: a\n\n" +
            "  def go do\n    BODY  end\nend\n"
    }
}
