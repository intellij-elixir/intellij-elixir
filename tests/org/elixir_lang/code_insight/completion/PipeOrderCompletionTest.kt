package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElement
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * The order of functions and variables in completion's list: after `|>` a variable is seldom what follows, though
 * `x |> fun.()` is valid, so every function stands above every variable; elsewhere the two are mixed by name.
 */
class PipeOrderCompletionTest : ExpanderSettingTestCase() {
    fun testAfterAPipeFunctionsStandAboveVariables() = assertFunctionsAboveVariables("x |> <caret>")

    fun testAfterAPipeFunctionsStandAboveVariablesWithTheExpanderOn() =
        withTheExpanderOn { assertFunctionsAboveVariables("x |> <caret>") }

    fun testAfterAPipeAndALetterFunctionsStandAboveVariables() = assertFunctionsAboveVariables("x |> b<caret>")

    fun testAfterAPipeAndALetterFunctionsStandAboveVariablesWithTheExpanderOn() =
        withTheExpanderOn { assertFunctionsAboveVariables("x |> b<caret>") }

    fun testAfterAPipeOnTheNextLineFunctionsStandAboveVariables() = assertFunctionsAboveVariables("x\n    |> b<caret>")

    fun testAfterAPipeOnTheNextLineFunctionsStandAboveVariablesWithTheExpanderOn() =
        withTheExpanderOn { assertFunctionsAboveVariables("x\n    |> b<caret>") }

    fun testWithoutAPipeFunctionsAndVariablesAreMixed() = assertMixed("b<caret>")

    fun testWithoutAPipeFunctionsAndVariablesAreMixedWithTheExpanderOn() = withTheExpanderOn { assertMixed("b<caret>") }

    fun testInAPipedCallsArgumentFunctionsAndVariablesAreMixed() = assertMixed("x |> foo(b<caret>)")

    fun testInAPipedCallsArgumentFunctionsAndVariablesAreMixedWithTheExpanderOn() =
        withTheExpanderOn { assertMixed("x |> foo(b<caret>)") }

    private fun assertFunctionsAboveVariables(statement: String) =
        assertEquals(FUNCTIONS + VARIABLES, offeredInOrder(statement))

    private fun assertMixed(statement: String) = assertEquals((FUNCTIONS + VARIABLES).sorted(), offeredInOrder(statement))

    /** The module's own functions and `run`'s variables completion lists at [statement]'s `<caret>`, in the list's order. */
    private fun offeredInOrder(statement: String): List<String> {
        myFixture.configureByText(
            "shop.ex",
            "defmodule Shop do\n" +
                FUNCTIONS.joinToString("") { "  def $it(a, c), do: {a, c}\n" } +
                "\n  def run(${VARIABLES.joinToString()}, x) do\n    $statement\n  end\nend\n",
        )

        return myFixture.shownLookup().items.map(LookupElement::getLookupString).filter { it in FUNCTIONS || it in VARIABLES }
    }

    private companion object {
        val FUNCTIONS = listOf("bind_order", "build_cart", "buy_all")
        val VARIABLES = listOf("basket", "book", "bundle")
    }
}
