package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What choosing a function inserts as an operator's left operand with a space before the operator: a call, with its
 * parentheses, as it is with no space, since a bare name there reads as a variable. Both settings agree: where the name
 * is inserted decides how, not which source offered it.
 */
class OperandCompletionTest : ExpanderSettingTestCase() {
    fun testANameBeforeASpacedPipeIsACall() = assertANameBeforeASpacedPipeIsACall()

    fun testANameBeforeASpacedPipeIsACallWithTheExpanderOn() = withTheExpanderOn(::assertANameBeforeASpacedPipeIsACall)

    fun testANameBeforeASpacedAdditionIsACall() = assertANameBeforeASpacedAdditionIsACall()

    fun testANameBeforeASpacedAdditionIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertANameBeforeASpacedAdditionIsACall)

    fun testANameBeforeASpacedMatchIsACall() = assertANameBeforeASpacedMatchIsACall()

    fun testANameBeforeASpacedMatchIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertANameBeforeASpacedMatchIsACall)

    private fun assertANameBeforeASpacedPipeIsACall() = assertChoosing("name", "na<caret> |> f()", "name(a) |> f()")

    private fun assertANameBeforeASpacedAdditionIsACall() = assertChoosing("count", "coun<caret> + 1", "count() + 1")

    /** As `coun|=1` gives `count()=1`. */
    private fun assertANameBeforeASpacedMatchIsACall() = assertChoosing("count", "coun<caret> = 1", "count() = 1")

    /** Choosing [name] at [written]'s caret, in `run`, leaves [after] there. */
    private fun assertChoosing(name: String, written: String, after: String) {
        myFixture.configureByText("operand.ex", module(written))

        assertEquals(module(after), myFixture.completeCandidateAtCaret(name))
    }

    private fun module(body: String) =
        """
        defmodule Test do
          def name(a), do: a
          def named(a), do: a
          def count, do: 0
          def counter, do: 0
          def f, do: :ok

          def run do
            $body
          end
        end
        """.trimIndent()
}
