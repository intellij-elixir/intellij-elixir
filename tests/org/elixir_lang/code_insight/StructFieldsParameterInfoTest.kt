package org.elixir_lang.code_insight

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR
import org.elixir_lang.language_level.atLanguageLevel

/**
 * What Parameter Info shows between a struct's braces: its fields, as Quick Documentation's Fields rows write them, the
 * one the caret is in bold and the others already given dimmed. The fields come from the expander's struct, so with Run
 * the expander off a call around the struct keeps the hint.
 */
class StructFieldsParameterInfoTest : ExpanderSettingTestCase() {
    fun testAfterAGivenFieldNoFieldIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1, <caret>}", "<font>a: 1,</font> b: nil, c: []")

    fun testInEmptyBracesEveryFieldIsShownPlainWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{<caret>}", "a: 1, b: nil, c: []")

    fun testAFieldWithNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1, b: <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAFieldWithNoValueYetIsCurrentAtModuleWithTheExpanderOn() = assertShownInItsOwnModuleWithTheExpanderOn("__MODULE__")

    fun testAFieldWithNoValueYetIsCurrentAtTheModulesOwnNameWithTheExpanderOn() =
        assertShownInItsOwnModuleWithTheExpanderOn("Point")

    fun testAFieldWithNoValueYetIsCurrentInAModuleThatReadsConfigWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  @limit Application.compile_env(:shop, :limit, 10)\n\n  defstruct a: 1, b: nil\n\n  def limit, do: @limit\n\n" +
                "  def f do\n    %__MODULE__{a: 1, b: <caret>}\n  end\nend\n"
        )

        assertEquals("<font>a: 1,</font> <b>b: nil</b>", shown())
    }

    fun testInAnUpdateInItsOwnModuleAFieldAfterAGapIsCurrentWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("<font>a: 1,</font> <b>b: nil</b>", shownInPoint("%__MODULE__{s | a: 1, b: <caret>}"))
    }

    fun testAStructAfterAGapInAnUpdateInItsOwnModuleIsShownWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("<b>a: 1,</b> b: nil", shownInPoint("%{s | x: 1, y: , z: %__MODULE__{a: 2<caret>}}"))
    }

    fun testAStructAfterAGapInAMapInItsOwnModuleIsShownWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("<b>a: 1,</b> b: nil", shownInPoint("%{x: 1, y: , z: %__MODULE__{a: 2<caret>}}"))
    }

    fun testAFieldWithNoValueYetBeforeAGivenOneIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{b: <caret>, c: 1}", "a: 1, <b>b: nil,</b> <font>c: []</font>")

    fun testAFieldIsCurrentAtItsKeyWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{b<caret>: 2}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldIsCurrentInsideItsValueWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{b: [1, <caret>]}", "a: 1, <b>b: nil,</b> c: []")

    fun testInAnUpdateAFieldWithNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{s | b: <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testInAnUpdateAGivenFieldIsDimmedWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{s | a: 2, b: <caret>, c: 1}", "<font>a: 1,</font> <b>b: nil,</b> <font>c: []</font>")

    fun testAnEnforcedFieldIsMarkedWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/e.ex", "defmodule E do\n  @enforce_keys [:id]\n  defstruct [:id, active: true]\nend\n")

        assertEquals("id: nil enforced, <b>active: true</b>", shown("%E{active: <caret>}"))
    }

    fun testAnExceptionsOwnFieldIsNotShownWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/oops.ex", "defmodule Oops do\n  defexception message: \"oops\", code: 1\nend\n")

        assertEquals("message: \"oops\", <b>code: 1</b>", shown("%Oops{code: <caret>}"))
    }

    fun testAnotherUnderscoredFieldIsShownWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/row.ex", "defmodule Row do\n  defstruct __meta__: 1, a: 2\nend\n")

        assertEquals("__meta__: 1, <b>a: 2</b>", shown("%Row{a: <caret>}"))
    }

    fun testAFieldOfAStructWhoseModuleKeepsARegexIsShownWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/token.ex", "defmodule Token do\n  @token ~r/b/\n  defstruct a: 1\n  def token, do: @token\nend\n")

        assertEquals("<b>a: 1</b>", shown("%Token{a: <caret>}"))
    }

    fun testAQuotedFieldAndOneWithNoShownDefaultWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/person.ex", "defmodule Person do\n  defstruct [\"first-name\": 1, site: %URI{}]\nend\n")

        assertEquals("<b>\"first-name\": 1,</b> site", shown("%Person{\"first-name\": 2<caret>}"))
    }

    fun testAQuotedFieldWithNoValueYetIsCurrentWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/person.ex", "defmodule Person do\n  defstruct [\"first-name\": 1, age: 2]\nend\n")

        assertEquals("<b>\"first-name\": 1,</b> age: 2", shown("%Person{\"first-name\": <caret>}"))
    }

    fun testAQuotedFieldWithASpaceBetweenEscapesAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertSpacedFieldShown("\"\\x61 \\x62\": <caret>")

    fun testAQuotedFieldWithASpaceBetweenEscapesAndAnArrowIsCurrentWithTheExpanderOn() =
        assertSpacedFieldShown(":\"\\x61 \\x62\" => <caret>")

    fun testAFieldGivenWithAnArrowIsDimmedWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:a => 1, <caret>}", "<font>a: 1,</font> b: nil, c: []")

    fun testAFieldGivenWithAnArrowIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:a => 1, :b => 2<caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAFieldWithAnArrowAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:b => <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldInParenthesesIsDimmedWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{(:a) => 1, <caret>}", "<font>a: 1,</font> b: nil, c: []")

    fun testAFieldInParenthesesIsCurrentInsideItsValueWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{(:b) => 2<caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldInParenthesesWithNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{(:b) => <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testACallAsAKeyWithNoValueYetIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{foo(:b) => <caret>}", "a: 1, b: nil, c: []")

    fun testACallWithASpaceAsAKeyWithNoValueYetIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{foo (:b) => <caret>}", "a: 1, b: nil, c: []")

    fun testACallWithoutParenthesesAsAKeyWithNoValueYetIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{foo :b => <caret>}", "a: 1, b: nil, c: []")

    fun testAComparisonAsAKeyWithNoValueYetIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{s == :b => <caret>}", "a: 1, b: nil, c: []")

    fun testAFieldInParenthesesWithNoValueYetAfterAMissingCommaIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1 (:b) => <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAFieldWithAnArrowBeforeALineEndAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:b =>\n  <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldWithAnArrowOnTheNextLineAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:b\n  => <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldAfterAValueOnTheLineAfterItsArrowIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:a =>\n  1, :b => <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAnEscapeInAQuotedFieldWithNoValueYetWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{\"\\x62\": <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testASingleQuotedFieldWithNoValueYetWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{'b': <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldWithAnArrowAndNoValueYetAfterAnotherIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1, :b => <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAQuotedFieldWithAnArrowAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{:\"b\" => <caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAFieldWithNoValueYetAfterAMissingCommaIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1 b: <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testTheFieldHoldingTheCallIsCurrentAfterACommaInACallWithoutParenthesesWithTheExpanderOn() =
        assertHoldingFieldCurrent("foo 1, <caret>")

    fun testTheFieldHoldingTheCallIsCurrentAtAKeyOfACallWithoutParenthesesWithTheExpanderOn() =
        assertHoldingFieldCurrent("foo b: <caret>")

    fun testTheFieldHoldingTheCallIsCurrentAtALaterKeyOfACallWithoutParenthesesWithTheExpanderOn() =
        assertHoldingFieldCurrent("foo x: 1, b: <caret>")

    fun testTheFieldHoldingTheCallIsCurrentAtTheThirdKeyOfACallWithoutParenthesesWithTheExpanderOn() =
        assertHoldingFieldCurrent("foo x: 1, b: 2, c: <caret>")

    fun testTheFieldHoldingTheCallIsCurrentAtAKeyAfterADoKeyWithTheExpanderOn() =
        assertHoldingFieldCurrent("quote do: 1, b: <caret>")

    /** Until 1.16 the `-` in `foo -(1)` is an operator, so the `,` ends the value of `a`. */
    fun testAFieldAfterASignBeforeABracketIsCurrentUntil117WithTheExpanderOn() = atLanguageLevel(project, "1.16.3") {
        assertShownWithTheExpanderOn("%S{a: foo -(1), b: <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")
    }

    fun testTheFieldHoldingTheCallIsCurrentAfterASignBeforeABracketFrom117WithTheExpanderOn() =
        atLanguageLevel(project, "1.17.0") { assertHoldingFieldCurrent("foo -(1), b: <caret>") }

    fun testTheFieldHoldingTheCallIsCurrentAfterASignedNumberWithTheExpanderOn() =
        assertHoldingFieldCurrent("foo -1, b: <caret>")

    fun testAFieldAfterASubtractionIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: foo - 1, b: <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAFieldAfterACallWithParenthesesIsCurrentWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: foo(x: 1), b: <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAFieldIsCurrentAfterASpacePastItsValueWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: 1, b: 2 <caret>}", "<font>a: 1,</font> <b>b: nil,</b> c: []")

    fun testAStringKeyIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{\"a\" => 1, \"b\" => <caret>}", "a: 1, b: nil, c: []")

    fun testAnInterpolatedKeyIsNoFieldWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{\"#{x}b\": 2<caret>}", "a: 1, b: nil, c: []")

    fun testAFieldNamedAsTheStepOperatorWithNoValueYetIsCurrentWithTheExpanderOn() = assertStepFieldShown("..//: <caret>")

    fun testAFieldNamedAsTheStepOperatorWithAnArrowAndNoValueYetIsCurrentWithTheExpanderOn() =
        assertStepFieldShown(":..// => <caret>")

    fun testAFieldNamedAsTheStepOperatorIsCurrentInsideItsValueWithTheExpanderOn() = assertStepFieldShown("..//: 3<caret>")

    fun testASingleQuotedFieldIsCurrentInsideItsValueWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{'b': 2<caret>}", "a: 1, <b>b: nil,</b> c: []")

    fun testAStructInACallIsShownRatherThanTheCallWithTheExpanderOn() =
        assertShownWithTheExpanderOn("foo(%S{a: <caret>})", "<b>a: 1,</b> b: nil, c: []")

    fun testACallInAFieldsValueIsShownRatherThanTheStructWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: foo(<caret>)}", "<b>one</b>")

    fun testAStructInAFieldsValueIsShownRatherThanTheOuterOneWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/t.ex", "defmodule T do\n  defstruct x: 0\nend\n")

        assertEquals("<b>x: 0</b>", shown("%S{a: %T{x: <caret>}, b: 2}"))
    }

    fun testAStructWithNoFieldLeavesTheCallShownWithTheExpanderOn() =
        assertShownWithTheExpanderOn("foo(%Empty{<caret>})", "<b>one</b>")

    fun testAStructWithNoFieldLeavesTheOuterStructShownWithTheExpanderOn() =
        assertShownWithTheExpanderOn("%S{a: %Empty{<caret>}}", "<b>a: 1,</b> b: nil, c: []")

    fun testAnUnknownStructLeavesTheCallShownWithTheExpanderOn() =
        assertShownWithTheExpanderOn("foo(%Unknown{a: <caret>})", "<b>one</b>")

    fun testAMapLeavesTheCallShownWithTheExpanderOn() = assertShownWithTheExpanderOn("foo(%{a: <caret>})", "<b>one</b>")

    fun testAfterAStructsBracesTheCallIsShownWithTheExpanderOn() =
        assertShownWithTheExpanderOn("foo(%S{a: 1}<caret>)", "<b>one</b>")

    fun testAStructInACallLeavesTheCallShownOnTheWalk() = onTheWalk {
        assertEquals("<b>one</b>", shown("foo(%S{a: <caret>})"))
    }

    fun testAStructShowsNothingOnTheWalk() = onTheWalk { assertNull(shown("%S{a: 1, <caret>}")) }

    fun testTheHintFollowsTheCaretToAnotherFieldWithTheExpanderOn() = withTheExpanderOn {
        configure("%S{a: 1<caret>, b: 2}")
        assertEquals("<b>a: 1,</b> <font>b: nil,</font> c: []", shown())

        val popup = myFixture.parameterInfoPopupAfter { editor.caretModel.moveToOffset(file.text.indexOf("2}") + 1) }

        assertEquals(ParameterInfoPopup(listOf("a: 1, b: nil, c: []"), 1), popup)
    }

    fun testACommaTypedInTheBracesShowsTheFieldsWithTheExpanderOn() = withTheExpanderOn {
        configure("%S{a: 1<caret>}")

        assertEquals(listOf("a: 1, b: nil, c: []"), myFixture.parameterInfoPopupAfterTyping(',')?.signatures)
    }

    /** All that follows the name of the call in [value] is its arguments, keys too, so the caret is in the value of `a`. */
    private fun assertHoldingFieldCurrent(value: String) =
        assertShownWithTheExpanderOn("%S{a: $value}", "<b>a: 1,</b> b: nil, c: []")

    private fun assertShownWithTheExpanderOn(expression: String, expected: String) =
        withTheExpanderOn { assertEquals(expected, shown(expression)) }

    /** That [pair] is in the field `"a b"`, beside one named `b`. */
    private fun assertSpacedFieldShown(pair: String) = withTheExpanderOn {
        myFixture.addFileToProject("lib/spaced.ex", "defmodule Spaced do\n  defstruct [\"a b\": 1, b: 2]\nend\n")

        assertEquals("<b>\"a b\": 1,</b> b: 2", shown("%Spaced{$pair}"))
    }

    /**
     * That [pair] is in the field `..//`, beside one named `/`. Before 1.12 Elixir reads the `..//: 1` of the `defstruct` as
     * a call of `..`, which doesn't compile, so the module has no struct.
     */
    private fun assertStepFieldShown(pair: String) = withTheExpanderOn {
        myFixture.addFileToProject("lib/operators.ex", "defmodule Operators do\n  defstruct [..//: 1, /: 2]\nend\n")

        assertEquals("<b>..//: 1,</b> /: 2".takeIf { STEP_OPERATOR.isSufficient(legLevel()) }, shown("%Operators{$pair}"))
    }

    /** `Point`'s own code building its struct, as [name] names it. */
    private fun assertShownInItsOwnModuleWithTheExpanderOn(name: String) = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  defstruct a: 1, b: nil\n\n  def f do\n    %$name{a: 1, b: <caret>}\n  end\nend\n"
        )

        assertEquals("<font>a: 1,</font> <b>b: nil</b>", shown())
    }

    private fun shownInPoint(expression: String): String? {
        myFixture.configureByText("point.ex", "defmodule Point do\n  defstruct a: 1, b: nil\n\n  def f(s) do\n    $expression\n  end\nend\n")

        return shown()
    }

    private fun shown(expression: String): String? {
        configure(expression)

        return shown()
    }

    /** The hint at the caret, the colour of its dimmed parts and the empty ones left out. */
    private fun shown(): String? =
        myFixture.parameterInfoAtCaret?.replace(Regex("<font[^>]*>"), "<font>")?.replace("<font></font>", "")

    private fun configure(expression: String) {
        myFixture.addFileToProject("lib/s.ex", "defmodule S do\n  defstruct a: 1, b: nil, c: []\nend\n")
        myFixture.addFileToProject("lib/empty.ex", "defmodule Empty do\n  defstruct []\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f(s) do\n    $expression\n  end\n\n  def foo(one), do: one\nend\n")
    }
}
