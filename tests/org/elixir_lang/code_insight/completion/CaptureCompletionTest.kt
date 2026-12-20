package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What a capture offers, each arity of a name, and what choosing a captured name inserts: the name alone, as Elixir
 * writes a capture, whether or not the `/arity` is written yet, unqualified or after a module's dot. Where the capture's
 * operand is a call with its arguments, the name is a call's. Both settings agree: where the name is inserted decides
 * how, not which source offered it.
 */
class CaptureCompletionTest : ExpanderSettingTestCase() {
    fun testALocalNameInsertsAlone() = assertALocalNameInsertsAlone()

    fun testALocalNameInsertsAloneWithTheExpanderOn() = withTheExpanderOn(::assertALocalNameInsertsAlone)

    fun testARemoteNameInsertsAlone() = assertARemoteNameInsertsAlone()

    fun testARemoteNameInsertsAloneWithTheExpanderOn() = withTheExpanderOn(::assertARemoteNameInsertsAlone)

    fun testARemoteNameAfterTheDotInsertsAlone() = assertARemoteNameAfterTheDotInsertsAlone()

    fun testARemoteNameAfterTheDotInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameAfterTheDotInsertsAlone)

    fun testALocalNameBeforeItsArityInsertsAlone() = assertALocalNameBeforeItsArityInsertsAlone()

    fun testALocalNameBeforeItsArityInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeItsArityInsertsAlone)

    fun testARemoteNameBeforeItsArityInsertsAlone() = assertARemoteNameBeforeItsArityInsertsAlone()

    fun testARemoteNameBeforeItsArityInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeItsArityInsertsAlone)

    fun testACapturedCallKeepsItsArguments() = assertACapturedCallKeepsItsArguments()

    fun testACapturedCallKeepsItsArgumentsWithTheExpanderOn() = withTheExpanderOn(::assertACapturedCallKeepsItsArguments)

    fun testALocalNameInParenthesesBeforeItsArityInsertsAlone() = assertALocalNameInParenthesesBeforeItsArityInsertsAlone()

    fun testALocalNameInParenthesesBeforeItsArityInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameInParenthesesBeforeItsArityInsertsAlone)

    fun testARemoteNameDividedInACaptureIsACall() = assertARemoteNameDividedInACaptureIsACall()

    fun testARemoteNameDividedInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameDividedInACaptureIsACall)

    fun testALocalNameDividedInACaptureIsACall() = assertALocalNameDividedInACaptureIsACall()

    fun testALocalNameDividedInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameDividedInACaptureIsACall)

    fun testARemoteNameDividedOnTwoLinesInACaptureIsACall() = assertARemoteNameDividedOnTwoLinesInACaptureIsACall()

    fun testARemoteNameDividedOnTwoLinesInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameDividedOnTwoLinesInACaptureIsACall)

    fun testALocalNameDividedOnTwoLinesInACaptureIsACall() = assertALocalNameDividedOnTwoLinesInACaptureIsACall()

    fun testALocalNameDividedOnTwoLinesInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameDividedOnTwoLinesInACaptureIsACall)

    fun testARemoteNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall() =
        assertARemoteNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall()

    fun testARemoteNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall)

    fun testALocalNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall() =
        assertALocalNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall()

    fun testALocalNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall)

    fun testARemoteNameBeforeItsArityIsOfferedForEachArity() = assertARemoteNameBeforeItsArityIsOfferedForEachArity()

    fun testARemoteNameBeforeItsArityIsOfferedForEachArityWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeItsArityIsOfferedForEachArity)

    fun testARemoteNameIsOfferedForEachArity() = assertARemoteNameIsOfferedForEachArity()

    fun testARemoteNameIsOfferedForEachArityWithTheExpanderOn() = withTheExpanderOn(::assertARemoteNameIsOfferedForEachArity)

    fun testARemoteNameOutsideACaptureIsOfferedOnce() = assertARemoteNameOutsideACaptureIsOfferedOnce()

    fun testARemoteNameOutsideACaptureIsOfferedOnceWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameOutsideACaptureIsOfferedOnce)

    fun testALocalNameBeforeAnotherExpressionInACaptureIsACall() = assertALocalNameBeforeAnotherExpressionInACaptureIsACall()

    fun testALocalNameBeforeAnotherExpressionInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeAnotherExpressionInACaptureIsACall)

    fun testARemoteNameBeforeAnotherExpressionInACaptureIsACall() = assertARemoteNameBeforeAnotherExpressionInACaptureIsACall()

    fun testARemoteNameBeforeAnotherExpressionInACaptureIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeAnotherExpressionInACaptureIsACall)

    fun testALocalNameDividedWithoutSpacesInACaptureIsACall() = assertALocalNameDividedWithoutSpacesInACaptureIsACall()

    fun testALocalNameDividedWithoutSpacesInACaptureIsACallWithTheExpanderOn() = withTheExpanderOn(::assertALocalNameDividedWithoutSpacesInACaptureIsACall)

    fun testALocalNameBeforeAHexadecimalArityInsertsAlone() = assertALocalNameBeforeAHexadecimalArityInsertsAlone()

    fun testALocalNameBeforeAHexadecimalArityInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeAHexadecimalArityInsertsAlone)

    fun testARemoteNameBeforeABinaryArityInsertsAlone() = assertARemoteNameBeforeABinaryArityInsertsAlone()

    fun testARemoteNameBeforeABinaryArityInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeABinaryArityInsertsAlone)

    fun testALocalNameBeforeASlashWithNoArityYetInsertsAlone() = assertALocalNameBeforeASlashWithNoArityYetInsertsAlone()

    fun testALocalNameBeforeASlashWithNoArityYetInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeASlashWithNoArityYetInsertsAlone)

    fun testARemoteNameBeforeASlashWithNoArityYetInsertsAlone() = assertARemoteNameBeforeASlashWithNoArityYetInsertsAlone()

    fun testARemoteNameBeforeASlashWithNoArityYetInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeASlashWithNoArityYetInsertsAlone)

    fun testALocalNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone() =
        assertALocalNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone()

    fun testALocalNameBeforeASlashWithNoArityYetAboveAStatementInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone)

    fun testARemoteNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone() =
        assertARemoteNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone()

    fun testARemoteNameBeforeASlashWithNoArityYetAboveAStatementInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone)

    fun testALocalNameBeforeASlashContinuedOnTheNextLineIsACall() =
        assertALocalNameBeforeASlashContinuedOnTheNextLineIsACall()

    fun testALocalNameBeforeASlashContinuedOnTheNextLineIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeASlashContinuedOnTheNextLineIsACall)

    fun testARemoteNameBeforeASlashContinuedOnTheNextLineIsACall() =
        assertARemoteNameBeforeASlashContinuedOnTheNextLineIsACall()

    fun testARemoteNameBeforeASlashContinuedOnTheNextLineIsACallWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeASlashContinuedOnTheNextLineIsACall)

    fun testALocalNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertALocalNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone()

    fun testALocalNameBeforeASlashWithNoArityYetAboveAMatchInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone)

    fun testARemoteNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertARemoteNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone()

    fun testARemoteNameBeforeASlashWithNoArityYetAboveAMatchInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertARemoteNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone)

    fun testALocalNameInParenthesesBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertALocalNameInParenthesesBeforeASlashWithNoArityYetAboveAMatchInsertsAlone()

    fun testALocalNameInParenthesesBeforeASlashWithNoArityYetAboveAMatchInsertsAloneWithTheExpanderOn() =
        withTheExpanderOn(::assertALocalNameInParenthesesBeforeASlashWithNoArityYetAboveAMatchInsertsAlone)

    /**
     * The next line binds with `=`, which the parser joins to the `/` below the capture, as `&((na / _) = ...)`; the
     * arity is still to come.
     */
    private fun assertALocalNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertChoosingName("_ = &na<caret>/\n$NEXT_MATCH", "_ = &name/\n$NEXT_MATCH")

    private fun assertARemoteNameBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertChoosingName("_ = &Mod.na<caret>/\n$NEXT_MATCH", "_ = &Mod.name/\n$NEXT_MATCH")

    private fun assertALocalNameInParenthesesBeforeASlashWithNoArityYetAboveAMatchInsertsAlone() =
        assertChoosingName("_ = &(na<caret>/)\n$NEXT_MATCH", "_ = &(name/)\n$NEXT_MATCH")

    /** The arity is still to be written after the `/`. */
    private fun assertALocalNameBeforeASlashWithNoArityYetInsertsAlone() = assertChoosingName("&na<caret>/", "&name/")

    private fun assertARemoteNameBeforeASlashWithNoArityYetInsertsAlone() =
        assertChoosingName("&Mod.na<caret>/", "&Mod.name/")

    /** The next line is the next statement, which the parser reads as the `/`'s operand; the arity is still to come. */
    private fun assertALocalNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone() =
        assertChoosingName("mapper = &na<caret>/\n$NEXT_STATEMENT", "mapper = &name/\n$NEXT_STATEMENT")

    private fun assertARemoteNameBeforeASlashWithNoArityYetAboveAStatementInsertsAlone() =
        assertChoosingName("mapper = &Mod.na<caret>/\n$NEXT_STATEMENT", "mapper = &Mod.name/\n$NEXT_STATEMENT")

    /** A `\` continues the line, so the next line is the `/`'s operand and the name is a call's, as on one line. */
    private fun assertALocalNameBeforeASlashContinuedOnTheNextLineIsACall() =
        assertChoosingName("mapper = &na<caret>/ \\\n$NEXT_STATEMENT", "mapper = &name(a)/ \\\n$NEXT_STATEMENT")

    private fun assertARemoteNameBeforeASlashContinuedOnTheNextLineIsACall() =
        assertChoosingName("mapper = &Mod.na<caret>/ \\\n$NEXT_STATEMENT", "mapper = &Mod.name(a, b)/ \\\n$NEXT_STATEMENT")

    /** Elixir reads `0x1` as `1`, so `&name/0x1` is `&name/1`. */
    private fun assertALocalNameBeforeAHexadecimalArityInsertsAlone() =
        assertChoosingName("&na<caret>/0x1", "&name/0x1")

    private fun assertARemoteNameBeforeABinaryArityInsertsAlone() =
        assertChoosingName("&Mod.na<caret>/0b10", "&Mod.name/0b10")

    /** `/` before anything but an arity divides, so the name is a call's: `&(Mod.name(a, b) / &1)`. */
    private fun assertARemoteNameDividedInACaptureIsACall() =
        assertChoosingName("&(Mod.na<caret> / &1)", "&(Mod.name(a, b) / &1)")

    private fun assertALocalNameDividedInACaptureIsACall() = assertChoosingName("&(na<caret> / &1)", "&(name(a) / &1)")

    /** The operand on the next line closes the parentheses the `/` is in, so it is the `/`'s, not the next statement. */
    private fun assertARemoteNameDividedOnTwoLinesInACaptureIsACall() =
        assertChoosingName("&(Mod.na<caret> /\n  &1)", "&(Mod.name(a, b) /\n  &1)")

    private fun assertALocalNameDividedOnTwoLinesInACaptureIsACall() =
        assertChoosingName("&(na<caret> /\n  &1)", "&(name(a) /\n  &1)")

    /** The parentheses close after the next line's `+`, which holds the `/`, so that line is the `/`'s operand too. */
    private fun assertARemoteNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall() =
        assertChoosingName("&(Mod.na<caret> /\n  &1 + 2)", "&(Mod.name(a, b) /\n  &1 + 2)")

    private fun assertALocalNameDividedOnTwoLinesBeforeAnotherOperatorInACaptureIsACall() =
        assertChoosingName("&(na<caret> /\n  &1 + 2)", "&(name(a) /\n  &1 + 2)")

    private fun assertARemoteNameBeforeItsArityIsOfferedForEachArity() =
        assertOffered("&Mod.ru<caret>/2", "run(a)", "run(a, b)", "rune(a)")

    private fun assertARemoteNameIsOfferedForEachArity() = assertOffered("&Mod.ru<caret>", "run(a)", "run(a, b)", "rune(a)")

    private fun assertARemoteNameOutsideACaptureIsOfferedOnce() = assertOffered("Mod.ru<caret>", "run(a)", "rune(a)")

    /** What completion offers at [code] in a module calling `Mod`, which defines `run/1`, `run/2` and `rune/1`: each name with its parameters. */
    private fun assertOffered(code: String, vararg offered: String) {
        myFixture.configureByText(
            "capture.ex",
            """
            defmodule Mod do
              def run(a), do: a
              def run(a, b), do: {a, b}
              def rune(a), do: a
            end

            defmodule Test do
              def go do
                $code
              end
            end
            """.trimIndent()
        )

        assertSameElements(
            myFixture.completeBasic().orEmpty().map { element ->
                shownPresentation(element).let { "${it.itemText}${it.tailText?.substringBefore(" (")}" }
            },
            *offered
        )
    }

    private fun assertALocalNameBeforeAnotherExpressionInACaptureIsACall() =
        assertChoosingName("&(na<caret>; &1)", "&(name(a); &1)")

    private fun assertARemoteNameBeforeAnotherExpressionInACaptureIsACall() =
        assertChoosingName("&(Mod.na<caret>; &1)", "&(Mod.name(a, b); &1)")

    private fun assertALocalNameDividedWithoutSpacesInACaptureIsACall() =
        assertChoosingName("&(na<caret>/&1)", "&(name(a)/&1)")

    private fun assertALocalNameInParenthesesBeforeItsArityInsertsAlone() = assertChoosingName("&(na<caret>/1)", "&(name/1)")

    private fun assertALocalNameInsertsAlone() = assertChoosingName("&na<caret>", "&name")

    private fun assertARemoteNameInsertsAlone() = assertChoosingName("&Mod.na<caret>", "&Mod.name")

    private fun assertARemoteNameAfterTheDotInsertsAlone() = assertChoosingName("&Mod.<caret>", "&Mod.name")

    private fun assertALocalNameBeforeItsArityInsertsAlone() = assertChoosingName("&na<caret>/1", "&name/1")

    private fun assertARemoteNameBeforeItsArityInsertsAlone() = assertChoosingName("&Mod.na<caret>/2", "&Mod.name/2")

    private fun assertACapturedCallKeepsItsArguments() = assertChoosingName("&na<caret>(&1)", "&name(&1)")

    /** Choosing `name` at [capture]'s caret, in `run`, leaves [after] there. */
    private fun assertChoosingName(capture: String, after: String) {
        myFixture.configureByText("capture.ex", module(capture))

        assertEquals(module(after), myFixture.completeCandidateAtCaret("name"))
    }

    private companion object {
        /** A statement on the line after the capture, indented as `run`'s body is in [module]. */
        const val NEXT_STATEMENT = "            Enum.map([1], mapper)"

        /** A match on the line after the capture, indented as `run`'s body is in [module]. */
        const val NEXT_MATCH = "            _ = &Mod.name/2"
    }

    private fun module(capture: String) =
        """
        defmodule Mod do
          def name(a, b), do: {a, b}
          def named(a, b), do: {a, b}
        end

        defmodule Test do
          def name(a), do: a
          def named(a), do: a

          def run do
            $capture
          end
        end
        """.trimIndent()
}
