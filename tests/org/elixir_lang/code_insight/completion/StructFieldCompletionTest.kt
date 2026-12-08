package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElementPresentation
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch

/**
 * What basic completion offers as a struct's keys are typed, as IEx's `container_context` does: where the caret is the
 * last pair of `%Alias{...}` or of `%Alias{s | ...}`, the earlier pairs keywords, only the struct's fields, less the keys
 * already given, those starting `_` only once a name is typed; each shown and inserted as a keyword key. The fields come
 * from the expander's struct, which completion reads only behind the harness's switch until it moves onto the expander;
 * with the setting off no field is offered and what was offered before stands.
 */
class StructFieldCompletionTest : ExpanderSettingTestCase() {
    fun testAtAnEmptyStructTheWalkOffersNoField() = assertNoField("%Geo.Point{<caret>}")

    fun testAtAnEmptyStructOnlyItsFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{<caret>}", "alpha", "beta")
    }

    fun testAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{alpha: 1, <caret>}")

    fun testAGivenKeyIsNotOfferedAgainWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{alpha: 1, <caret>}", "beta")
    }

    fun testAfterAGivenQuotedKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{\"alpha\": 1, <caret>}")

    fun testAGivenQuotedKeyIsNotOfferedAgainWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{\"alpha\": 1, <caret>}", "beta")
    }

    fun testOnTheirOwnLinesAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{\n  alpha: 1,\n  <caret>\n}")

    fun testOnTheirOwnLinesAGivenKeyIsNotOfferedAgainWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{\n  alpha: 1,\n  <caret>\n}", "beta")
    }

    fun testAtATypedNameTheWalkOffersNoField() = assertNoField("%Geo.Point{al<caret>}")

    fun testATypedNameOffersTheFieldsStartingWithItWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{al<caret>}", "alpha")
    }

    fun testAtATypedUnderscoreTheWalkOffersNoField() = assertNoField("%Geo.Point{_<caret>}")

    fun testATypedUnderscoreOffersTheFieldsStartingWithItWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{_<caret>}", "_hidden")
    }

    fun testAFieldIsShownAsAKeywordKeyWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        configure("%Geo.Point{al<caret>}")

        val item = myFixture.shownLookup().items.single()

        assertEquals("alpha:", LookupElementPresentation.renderElement(item).itemText)
    }

    fun testAtATypedNameTheWalkInsertsNoKeywordKey() {
        configure("%Geo.Point{alph<caret>}")
        myFixture.completeBasic()

        assertFalse(myFixture.editor.document.text.contains("alpha:"))
    }

    fun testAFieldIsInsertedAsAKeywordKeyWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        configure("%Geo.Point{alph<caret>}")
        myFixture.completeBasic()

        myFixture.checkResult(text("%Geo.Point{alpha: <caret>}"))
    }

    fun testAtAnAliasedStructTheWalkOffersNoField() = assertNoField("%Point{<caret>}", "alias Geo.Point\n\n  ")

    fun testAnAliasedStructsFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Point{<caret>}", "alpha", "beta", before = "alias Geo.Point\n\n  ")
    }

    fun testInAnUpdateTheWalkOffersNoField() = assertNoField("%Geo.Point{point | <caret>}")

    fun testInAnUpdateTheFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{point | <caret>}", "alpha", "beta")
    }

    fun testInAnUpdateAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{point | alpha: 1, <caret>}")

    fun testInAnUpdateAGivenKeyIsNotOfferedAgainWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{point | alpha: 1, <caret>}", "beta")
    }

    fun testAfterAPairThatIsNotAKeywordNoFieldIsOffered() = assertNoField("%Geo.Point{\"alpha\" => 1, <caret>}")

    fun testAfterAPairThatIsNotAKeywordNoFieldIsOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertNoField("%Geo.Point{\"alpha\" => 1, <caret>}")
    }

    fun testAtAFieldsValueNoFieldIsOffered() = assertNoField("%Geo.Point{alpha: <caret>}")

    fun testAtAFieldsValueNoFieldIsOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertNoField("%Geo.Point{alpha: <caret>}")
    }

    fun testInTheModuleDefiningItTheWalkOffersNoField() {
        configureDefining()

        assertNoField()
    }

    fun testInTheModuleDefiningItItsFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        configureDefining()

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testAtAValuesAlternativeNoFieldIsOffered() = assertNoTypeField("integer | <caret>")

    fun testAtAValuesAlternativeNoFieldIsOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertNoTypeField("integer | <caret>")
    }

    fun testAfterAValuesAlternativeTheWalkOffersNoField() = assertNoTypeField("integer | nil, <caret>")

    fun testAfterAValuesAlternativeTheFieldsNotGivenAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion {
            configureType("integer | nil, <caret>")

            assertSameElements(myFixture.shownLookupStrings(), "beta")
        }

    fun testAfterAnAnonymousFunctionsValueTheFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{alpha: fn x, y -> x end, <caret>}", "beta")
    }

    fun testAfterADoBlocksValueOnItsOwnLinesTheFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{alpha: case 1 do\n    1 -> 1\n  end, <caret>}", "beta")
    }

    fun testOnTheLineAfterAnUpdatesPipeTheFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Point{point |\n  <caret>}", "alpha", "beta")
    }

    fun testAfterAValueContinuedOnTheNextLineTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: 1 +\n  2, <caret>}", "beta") }

    fun testAfterAKeyWhoseValueIsOnTheNextLineTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha:\n  1, <caret>}", "beta") }

    /** A `\` before the line break joins the lines, so the `,` on the next line follows `alpha: 1`. */
    fun testAfterALineABackslashContinuesTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: 1 \\\n  , <caret>}", "beta") }

    /** Elixir reads on past a line end where the next line starts with an operator it reads as binary, here `|>`. */
    fun testAfterAValuePipedOnTheNextLineTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: [1, 2]\n  |> Enum.sum(), <caret>}", "beta") }

    fun testAfterAValuePipedPastACommentTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: [1, 2]\n  # sum\n  |> Enum.sum(), <caret>}", "beta") }

    fun testAfterAValueCalledOnTheNextLineTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: point\n  .alpha, <caret>}", "beta") }

    /** A single `-` starting a line is unary to Elixir, which reads a new expression there, not more of the value. */
    fun testAfterALineStartingWithAMinusNoFieldIsOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertNoField("%Geo.Point{alpha: 1\n  - 2, <caret>}") }

    /** A remote call named `do`, `end` or `fn` opens and closes no block. */
    fun testAfterARemoteCallNamedDoTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: Mod.do(), <caret>}", "beta") }

    fun testAfterARemoteCallNamedEndTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: Mod.end(), <caret>}", "beta") }

    fun testAfterARemoteCallNamedFnTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: Mod.fn(), <caret>}", "beta") }

    fun testAfterAFieldNamedDoTheFieldsAreOfferedWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion { assertOffered("%Geo.Point{alpha: point.do, <caret>}", "beta") }

    fun testAFieldThatNeedsQuotesIsInsertedAsAQuotedKeyWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion {
            myFixture.addFileToProject("lib/person.ex", "defmodule Person do\n  defstruct [:\"first-name\"]\nend\n")
            myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: %Person{fir<caret>}\nend\n")
            myFixture.completeBasic()

            myFixture.checkResult("defmodule User do\n  def f, do: %Person{\"first-name\": <caret>}\nend\n")
        }

    fun testBeforeAWrittenColonTheWalkInsertsNoField() {
        configure("%Geo.Point{alph<caret>: 1}")
        myFixture.completeBasic()

        myFixture.checkResult(text("%Geo.Point{alph<caret>: 1}"))
    }

    fun testBeforeAWrittenColonAFieldIsInsertedWithoutAnotherWithTheExpanderBehindCompletion() =
        withTheExpanderBehindCompletion {
            configure("%Geo.Point{alph<caret>: 1}")
            myFixture.completeBasic()

            myFixture.checkResult(text("%Geo.Point{alpha<caret>: 1}"))
        }

    fun testAKeywordDefstructsFieldsTheWalkOffersNoField() = assertNoField("%Geo.Pair{<caret>}")

    fun testAKeywordDefstructsFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        assertOffered("%Geo.Pair{<caret>}", "left", "right")
    }

    fun testACompiledStructTheWalkOffersNoField() {
        myFixture.configureByText("user.ex", text("%URI{sch<caret>}"))

        assertDoesntContain(myFixture.shownLookupStrings(), "scheme")
    }

    fun testACompiledStructsFieldsAreOfferedWithTheExpanderBehindCompletion() = withTheExpanderBehindCompletion {
        myFixture.configureByText("user.ex", text("%URI{sch<caret>}"))

        assertSameElements(myFixture.shownLookupStrings(), "scheme")
    }

    /** [test] with the expander on and behind completion. */
    private fun withTheExpanderBehindCompletion(test: () -> Unit) = withTheExpanderOn { withExpanderSwitch(test) }

    private fun configureDefining() {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  defstruct [:alpha, :beta]\n\n  def origin, do: %Point{<caret>}\nend\n"
        )
    }

    private fun assertOffered(body: String, vararg fields: String, before: String = "") {
        configure(body, before)

        assertSameElements(myFixture.shownLookupStrings(), *fields)
    }

    private fun assertNoField(body: String, before: String = "") {
        configure(body, before)

        assertNoField()
    }

    private fun assertNoField() {
        assertDoesntContain(myFixture.shownLookupStrings(), FIELDS)
    }

    private fun configure(body: String, before: String = "") {
        addStructs()
        myFixture.configureByText("user.ex", text(body, before))
    }

    private fun addStructs() {
        myFixture.addFileToProject("lib/geo/point.ex", "defmodule Geo.Point do\n  defstruct [:alpha, :beta, :_hidden]\nend\n")
        myFixture.addFileToProject("lib/geo/pair.ex", "defmodule Geo.Pair do\n  defstruct [left: 1, right: 2]\nend\n")
    }

    /** [alpha] written as the type of `alpha` in a struct type. */
    private fun configureType(alpha: String) {
        addStructs()
        myFixture.configureByText("user.ex", "defmodule User do\n  @type t :: %Geo.Point{alpha: $alpha}\nend\n")
    }

    private fun assertNoTypeField(alpha: String) {
        configureType(alpha)

        assertNoField()
    }

    private fun text(body: String, before: String = ""): String =
        "defmodule User do\n  ${before}def f(point), do: $body\nend\n"

    private companion object {
        val FIELDS = listOf("alpha", "beta", "_hidden", "alpha:", "beta:", "_hidden:", "__struct__")
    }
}
