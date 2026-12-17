package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What completion offers of the definitions written in the caret's own module or `quote` body where the expansion
 * reaches no module for it, of a function each branch of a module-body condition defines, and of the name being typed.
 */
class OwnBodyCompletionTest : ExpanderSettingTestCase() {
    fun testAFunctionAQuoteNoModuleUsesDefinesIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offeredInUnusedQuote(), "own_kay")
    }

    /** No module uses `U`, so nothing injects the quote, yet its own `own_kay` is written. */
    fun testAFunctionAQuoteNoModuleUsesDefinesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredInUnusedQuote(), "own_kay")
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_if", local = true)
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_if", local = true)
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_if", local = false)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_unless", local = true)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_unless", local = true)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_unless", local = false)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_case", local = true)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_case", local = true)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_case", local = false)
    }

    fun testANameTypedAsAMatchsValueIsNotOfferedAsAVariableOnTheWalk() = onTheWalk {
        assertEquals(listOf("forked_if"), offeredInRun("x = forked_i<caret>"))
    }

    /** The name being typed is not offered as a binding of itself. */
    fun testANameTypedAsAMatchsValueIsNotOfferedAsAVariableWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("forked_if"), offeredInRun("x = forked_i<caret>"))
    }

    fun testANameTypedInAPatternIsNotOfferedAsAVariableOnTheWalk() = onTheWalk {
        assertEquals(listOf("forked_if"), offeredInRun("{forked_i<caret>} = y"))
    }

    fun testANameTypedInAPatternIsNotOfferedAsAVariableWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("forked_if"), offeredInRun("{forked_i<caret>} = y"))
    }

    /** What is offered at [line], the body of `Plain.run(y)`, beside `Plain.forked_if/1`. */
    private fun offeredInRun(line: String): List<String> =
        myFixture.shownLookupStrings(
            "plain.ex",
            "defmodule Plain do\n  def forked_if(x), do: x\n\n  def run(y) do\n    $line\n  end\nend\n"
        )

    /**
     * That [name], less its last letter, typed in `Branched.run` in place of its call, locally or on `Branched`, offers
     * [name] alone.
     */
    private fun assertOfferedOnce(name: String, local: Boolean) {
        val qualifier = if (local) "" else "Branched."
        myFixture.configureByText(
            "branched.ex",
            BRANCHED.replace("_ = $qualifier$name(1)\n", "_ = $qualifier${name.dropLast(1)}<caret>\n")
        )

        assertEquals(listOf(name), myFixture.shownLookupStrings())
    }

    private fun offeredInUnusedQuote(): List<String> = myFixture.shownLookupStrings("u.ex", UNUSED_QUOTE.trimIndent() + "\n")

    private companion object {
        /** `own_k|` in a `quote` that defines `own_kay/1`, returned by `U.__using__/1`, which no module uses. */
        const val UNUSED_QUOTE = """
            defmodule U do
              defmacro __using__(_) do
                quote do
                  def own_kay(x), do: x
                  def f(y), do: own_k<caret>
                end
              end
            end
        """

        /** `Branched`, each function defined in both branches of a condition the expander can't decide and called in `run`. */
        val BRANCHED =
            """
            defmodule Branched do
              if System.get_env("BRANCH") do
                def forked_if(x), do: x
              else
                def forked_if(x), do: {x}
              end

              unless System.get_env("BRANCH") do
                def forked_unless(x), do: x
              else
                def forked_unless(x), do: {x}
              end

              case System.get_env("BRANCH") do
                nil ->
                  def forked_case(x), do: x

                _ ->
                  def forked_case(x), do: {x}
              end

              def run do
                _ = forked_if(1)
                _ = Branched.forked_if(1)
                _ = forked_unless(1)
                _ = Branched.forked_unless(1)
                _ = forked_case(1)
                _ = Branched.forked_case(1)
              end
            end
            """.trimIndent() + "\n"
    }
}
