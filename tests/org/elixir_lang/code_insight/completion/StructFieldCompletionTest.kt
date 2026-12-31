package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElementPresentation
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.edit
import org.elixir_lang.language_level.atLanguageLevel

/**
 * What basic completion offers as a struct's keys are typed, as IEx's `container_context` does: where the caret is the
 * last pair of `%Alias{...}` or of `%Alias{s | ...}`, the earlier pairs keywords, only the struct's fields, less the keys
 * already given, those starting `_` only once a name is typed; each shown and inserted as a keyword key. The fields come
 * from the expander's struct; with the setting off no field is offered and what was offered before stands.
 */
class StructFieldCompletionTest : ExpanderSettingTestCase() {
    fun testAtAnEmptyStructTheWalkOffersNoField() = assertNoField("%Geo.Point{<caret>}")

    fun testAtAnEmptyStructOnlyItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{<caret>}", "alpha", "beta")
    }

    fun testAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{alpha: 1, <caret>}")

    fun testAGivenKeyIsNotOfferedAgainWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{alpha: 1, <caret>}", "beta")
    }

    fun testAfterAGivenQuotedKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{\"alpha\": 1, <caret>}")

    fun testAGivenQuotedKeyIsNotOfferedAgainWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{\"alpha\": 1, <caret>}", "beta")
    }

    fun testOnTheirOwnLinesAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{\n  alpha: 1,\n  <caret>\n}")

    fun testOnTheirOwnLinesAGivenKeyIsNotOfferedAgainWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{\n  alpha: 1,\n  <caret>\n}", "beta")
    }

    fun testAtATypedNameTheWalkOffersNoField() = assertNoField("%Geo.Point{al<caret>}")

    fun testATypedNameOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{al<caret>}", "alpha")
    }

    fun testInUnclosedBracesATypedNameOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{al<caret>", "alpha")
    }

    fun testAtATypedUnderscoreTheWalkOffersNoField() = assertNoField("%Geo.Point{_<caret>}")

    fun testATypedUnderscoreOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{_<caret>}", "_hidden")
    }

    fun testAFieldIsShownAsAKeywordKeyWithTheExpanderOn() = withTheExpanderOn {
        configure("%Geo.Point{al<caret>}")

        val item = myFixture.shownLookup().items.single()

        assertEquals("alpha:", LookupElementPresentation.renderElement(item).itemText)
    }

    fun testAtATypedNameTheWalkInsertsNoKeywordKey() {
        configure("%Geo.Point{alph<caret>}")
        myFixture.completeBasic()

        assertFalse(myFixture.editor.document.text.contains("alpha:"))
    }

    fun testAFieldIsInsertedAsAKeywordKeyWithTheExpanderOn() = withTheExpanderOn {
        configure("%Geo.Point{alph<caret>}")
        myFixture.completeBasic()

        myFixture.checkResult(text("%Geo.Point{alpha: <caret>}"))
    }

    fun testAtANameTypedAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{alpha: 1, b<caret>}")

    fun testANameTypedAfterAGivenKeyOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{alpha: 1, b<caret>}", "beta")
    }

    fun testAnUnderscoreTypedAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{alpha: 1, _<caret>}")

    fun testAnUnderscoreTypedAfterAGivenKeyOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{alpha: 1, _<caret>}", "_hidden")
    }

    fun testInADoBlockANameTypedAfterAGivenKeyTheWalkOffersNoField() {
        configure("%Geo.Point{alpha: 1, b<caret>}", doBlock = true)

        assertNoField()
    }

    fun testInADoBlockANameTypedAfterAGivenKeyOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        configure("%Geo.Point{alpha: 1, b<caret>}", doBlock = true)

        assertSameElements(myFixture.shownLookupStrings(), "beta")
    }

    fun testInADoBlockAnUnderscoreTypedAfterAGivenKeyTheWalkOffersNoField() {
        configure("%Geo.Point{alpha: 1, _<caret>}", doBlock = true)

        assertNoField()
    }

    fun testInADoBlockAnUnderscoreTypedAfterAGivenKeyOffersTheFieldsStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        configure("%Geo.Point{alpha: 1, _<caret>}", doBlock = true)

        assertSameElements(myFixture.shownLookupStrings(), "_hidden")
    }

    fun testAtANameTypedAfterAWithsValueAndALaterPairTheWalkOffersNoField() = assertNoField(TYPED_AFTER_WITH_VALUE)

    fun testANameTypedAfterAWithsValueAndALaterPairOffersTheFieldsNotGivenWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(TYPED_AFTER_WITH_VALUE, "_hidden")
    }

    fun testAtANameTypedAfterAKeywordCallsValueTheWalkOffersNoField() = assertNoField(TYPED_AFTER_KEYWORD_CALL_VALUE)

    /** The call without parentheses takes `beta: 2` as its own keyword, so the typed name is no pair of the struct's. */
    fun testAtANameTypedAfterAKeywordCallsValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(TYPED_AFTER_KEYWORD_CALL_VALUE)
    }

    fun testAtANameTypedAfterALaterPairsKeywordCallValueTheWalkOffersNoField() =
        assertNoField(TYPED_AFTER_PAIR_THEN_KEYWORD_CALL_VALUE)

    fun testAtANameTypedAfterALaterPairsKeywordCallValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(TYPED_AFTER_PAIR_THEN_KEYWORD_CALL_VALUE)
    }

    fun testAfterANameThatIsNotAKeyTheWalkOffersNoField() = assertNoField(AFTER_A_NAME)

    /** `b` is no keyword, so IEx offers no field after it. */
    fun testAfterANameThatIsNotAKeyNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(AFTER_A_NAME)
    }

    fun testARaisedModulesFieldTheWalkOffersNone() {
        configureRaised("%Raised{rais<caret>}")

        assertDoesntContain(myFixture.shownLookupStrings(), "raised_field")
    }

    /** Elixir loads no module whose body raised, yet the fields it defined before the raise are what it held. */
    fun testARaisedModulesFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        configureRaised("%Raised{rais<caret>}")

        assertSameElements(myFixture.shownLookupStrings(), "raised_field")
    }

    fun testARaisedModulesFieldIsInsertedAsAKeywordKeyWithTheExpanderOn() = withTheExpanderOn {
        configureRaised("%Raised{raised_f<caret>}")
        myFixture.completeBasic()

        myFixture.checkResult("defmodule User do\n  def f, do: %Raised{raised_field: <caret>}\nend\n")
    }

    fun testAtAnAliasedStructTheWalkOffersNoField() = assertNoField("%Point{<caret>}", "alias Geo.Point\n\n  ")

    fun testAStructsFieldsAreOfferedWhileAnEditRaisesBeforeItsDefstructWithTheExpanderOn() =
        assertOfferedOnceEdited("  defstruct [:a, :b]\n", "  1.f()\n  defstruct [:a, :b]\n", "a", "b")

    fun testAnEditedStructsNewFieldsAreOfferedWhileItsModuleRaisesAfterItWithTheExpanderOn() =
        assertOfferedOnceEdited("  defstruct [:a, :b]\n", "  defstruct [:c, :d]\n  defoverridable nope: 0\n", "c", "d")

    /** The fields it had may be ones the edit removed, which its first line alone doesn't show. */
    fun testAStructEditedPastItsFirstLineOffersNoFieldWhileItsModuleRaisesBeforeItWithTheExpanderOn() =
        assertOfferedOnceEdited("  defstruct [\n    :a,\n    :b\n  ]\n", "  1.f()\n  defstruct [\n    :c,\n    :b\n  ]\n")

    fun testAStructOfAnAttributesFieldsOffersThemWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited("  @fields [:a, :b]\n  defstruct @fields\n", "  1.f()\n  @fields [:a, :b]\n  defstruct @fields\n", "a", "b")

    fun testAStructOfAnEditedAttributesFieldsOffersNoFieldWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited("  @fields [:a, :b]\n  defstruct @fields\n", "  1.f()\n  @fields [:c, :b]\n  defstruct @fields\n")

    fun testAStructOfAnAttributeWrittenAgainOffersNoFieldWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited(
            "  @fields [:a, :b]\n  defstruct @fields\n",
            "  1.f()\n  @fields [:a, :b]\n  @fields [:c, :d]\n  defstruct @fields\n",
        )

    /** Which fields are enforced is the struct's as well, though its `defstruct` doesn't write the attribute. */
    fun testAStructWhoseEnforcedKeysAreEditedOffersNoFieldWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited("  @enforce_keys [:a]\n  defstruct [:a, :b]\n", "  1.f()\n  @enforce_keys [:b]\n  defstruct [:a, :b]\n")

    fun testAStructAMacroWritesOffersItsFieldsWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited(schema(":a, :b"), "  1.f()\n${schema(":a, :b")}", "a", "b")

    fun testAStructAMacroWritesOffersNoFieldOnceItsCallIsEditedWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited(schema(":a, :b"), "  1.f()\n${schema(":c, :b")}")

    fun testAnAliasedStructsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Point{<caret>}", "alpha", "beta", before = "alias Geo.Point\n\n  ")
    }

    fun testInAnUpdateTheWalkOffersNoField() = assertNoField("%Geo.Point{point | <caret>}")

    fun testInAnUpdateTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{point | <caret>}", "alpha", "beta")
    }

    fun testInAnUpdateAfterAGivenKeyTheWalkOffersNoField() = assertNoField("%Geo.Point{point | alpha: 1, <caret>}")

    fun testInAnUpdateAGivenKeyIsNotOfferedAgainWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{point | alpha: 1, <caret>}", "beta")
    }

    fun testAfterAPairThatIsNotAKeywordNoFieldIsOffered() = assertNoField("%Geo.Point{\"alpha\" => 1, <caret>}")

    fun testAfterAPairThatIsNotAKeywordNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField("%Geo.Point{\"alpha\" => 1, <caret>}")
    }

    fun testAtAFieldsValueNoFieldIsOffered() = assertNoField("%Geo.Point{alpha: <caret>}")

    fun testAtAFieldsValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField("%Geo.Point{alpha: <caret>}")
    }

    fun testAtAFieldWithNoValueYetFunctionsAndVariablesAreOffered() = assertValuesOffered()

    fun testAtAFieldWithNoValueYetFunctionsAndVariablesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertValuesOffered() }

    private fun assertValuesOffered() {
        addStructs()
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  def f(given), do: %Geo.Point{alpha: 1, beta: <caret>}\n\n  def helper, do: 1\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "given", "helper")
    }

    /** The `|` is the value's operator, not an update's, which comes before any `=>`. */
    fun testAfterAPipeInAnArrowPairsValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField("%Geo.Point{:alpha => 1 | <caret>}")
    }

    fun testInTheModuleDefiningItTheWalkOffersNoField() {
        configureDefining()

        assertNoField()
    }

    fun testInTheModuleDefiningItItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        configureDefining()

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testAtAValuesAlternativeNoFieldIsOffered() = assertNoTypeField("integer | <caret>")

    fun testAtAValuesAlternativeNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoTypeField("integer | <caret>")
    }

    fun testAfterAValuesAlternativeTheWalkOffersNoField() = assertNoTypeField("integer | nil, <caret>")

    fun testAfterAValuesAlternativeTheFieldsNotGivenAreOfferedWithTheExpanderOn() =
        withTheExpanderOn {
            configureType("integer | nil, <caret>")

            assertSameElements(myFixture.shownLookupStrings(), "beta")
        }

    fun testAfterAnAnonymousFunctionsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{alpha: fn x, y -> x end, <caret>}", "beta")
    }

    fun testAfterADoBlocksValueOnItsOwnLinesTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{alpha: case 1 do\n    1 -> 1\n  end, <caret>}", "beta")
    }

    fun testOnTheLineAfterAnUpdatesPipeTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Point{point |\n  <caret>}", "alpha", "beta")
    }

    fun testAfterAWithsValueTheWalkOffersNoField() = assertNoField(WITH_VALUE)

    /** A call without parentheses owns the commas among its arguments, up to its `do` block's `end`. */
    fun testAfterAWithsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(WITH_VALUE, "beta")
    }

    fun testAfterAForsValueTheWalkOffersNoField() = assertNoField(FOR_VALUE)

    fun testAfterAForsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(FOR_VALUE, "beta")
    }

    fun testInAnUpdateAfterAWithsValueTheWalkOffersNoField() = assertNoField(UPDATE_WITH_VALUE)

    fun testInAnUpdateAfterAWithsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(UPDATE_WITH_VALUE, "beta")
    }

    fun testAfterARemoteDoCallsValueTheWalkOffersNoField() = assertNoField(REMOTE_DO_CALL_VALUE)

    fun testAfterARemoteDoCallsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(REMOTE_DO_CALL_VALUE, "beta")
    }

    fun testAfterAnAttributeDoCallsValueTheWalkOffersNoField() = assertNoField(ATTRIBUTE_DO_CALL_VALUE)

    fun testAfterAnAttributeDoCallsValueTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(ATTRIBUTE_DO_CALL_VALUE, "beta")
    }

    fun testAfterAWithsValueAndALaterPairTheWalkOffersNoField() = assertNoField(WITH_VALUE_THEN_PAIR)

    fun testAfterAWithsValueAndALaterPairTheFieldsNotGivenAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(WITH_VALUE_THEN_PAIR, "beta")
    }

    fun testAfterAKeywordCallsValueTheWalkOffersNoField() = assertNoField(KEYWORD_CALL_VALUE)

    /** A call without parentheses taking keywords takes every pair after it as its own, so the caret is in its keywords. */
    fun testAfterAKeywordCallsValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(KEYWORD_CALL_VALUE)
    }

    fun testInAnUpdateAfterAKeywordCallsValueTheWalkOffersNoField() = assertNoField(UPDATE_KEYWORD_CALL_VALUE)

    fun testInAnUpdateAfterAKeywordCallsValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(UPDATE_KEYWORD_CALL_VALUE)
    }

    fun testAfterAKeywordCallsValueAndALaterKeyTheWalkOffersNoField() = assertNoField(KEYWORD_CALL_VALUE_THEN_KEY)

    fun testAfterAKeywordCallsValueAndALaterKeyNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(KEYWORD_CALL_VALUE_THEN_KEY)
    }

    fun testAfterALaterPairsKeywordCallValueTheWalkOffersNoField() = assertNoField(PAIR_THEN_KEYWORD_CALL_VALUE)

    fun testAfterALaterPairsKeywordCallValueNoFieldIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertNoField(PAIR_THEN_KEYWORD_CALL_VALUE)
    }

    fun testAfterACallsValueTheWalkOffersNoField() = assertNoFieldAfterACallsValue()

    /** The `,` parts the arguments of the call without parentheses, so no pair of the struct's starts there. */
    fun testAfterACallsValueNoFieldIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNoFieldAfterACallsValue() }

    /** Until 1.16 the `-` in `foo -(1)` is an operator, so the struct's next pair follows. */
    fun testAfterASignBeforeABracketFieldsAreOfferedUntil117WithTheExpanderOn() = assertOfferingFields("1.16.3", SIGNED_BRACKETS)

    fun testAfterASignBeforeABracketNoFieldIsOfferedFrom117WithTheExpanderOn() =
        assertOfferingFields("1.17.0", SIGNED_BRACKETS, offering = emptyList())

    fun testAfterASignedNumberNoFieldIsOfferedUntil117WithTheExpanderOn() =
        assertOfferingFields("1.16.3", listOf(SIGNED_NUMBER), offering = emptyList())

    fun testAfterASignedNumberNoFieldIsOfferedFrom117WithTheExpanderOn() =
        assertOfferingFields("1.17.0", listOf(SIGNED_NUMBER), offering = emptyList())

    fun testAfterASubtractionFieldsAreOfferedUntil117WithTheExpanderOn() = assertOfferingFields("1.16.3", listOf(OPERATOR_VALUE))

    fun testAfterASubtractionFieldsAreOfferedFrom117WithTheExpanderOn() = assertOfferingFields("1.17.0", listOf(OPERATOR_VALUE))

    /** The `-` in `foo -:x` is the sign of an argument until 1.11 and from 1.17, and an operator between them. */
    fun testAfterASignedAtomNoFieldIsOfferedUntil112WithTheExpanderOn() =
        assertOfferingFields("1.11.4", listOf(SIGNED_ATOM), offering = emptyList())

    fun testAfterASignedAtomFieldsAreOfferedFrom112WithTheExpanderOn() = assertOfferingFields("1.12.3", listOf(SIGNED_ATOM))

    fun testAfterASignedAtomNoFieldIsOfferedFrom117WithTheExpanderOn() =
        assertOfferingFields("1.17.0", listOf(SIGNED_ATOM), offering = emptyList())

    fun testAfterAnOperatorsValueTheWalkOffersNoField() = assertNoField(OPERATOR_VALUE)

    fun testAfterAnOperatorsValueTheOtherFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered(OPERATOR_VALUE, "beta")
    }

    fun testAtAQuotesOwnAliasTheWalkOffersNoField() {
        configureQuoted()

        assertNoField()
    }

    /** The struct's alias is the `quote`'s own, so its module is the one each module the code is injected into expands. */
    fun testAtAQuotesOwnAliasItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        configureQuoted()

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testAfterAValueContinuedOnTheNextLineTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: 1 +\n  2, <caret>}", "beta") }

    fun testAfterAKeyWhoseValueIsOnTheNextLineTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha:\n  1, <caret>}", "beta") }

    /** A `\` before the line break joins the lines, so the `,` on the next line follows `alpha: 1`. */
    fun testAfterALineABackslashContinuesTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: 1 \\\n  , <caret>}", "beta") }

    /** Elixir reads on past a line end where the next line starts with an operator it reads as binary, here `|>`. */
    fun testAfterAValuePipedOnTheNextLineTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: [1, 2]\n  |> Enum.sum(), <caret>}", "beta") }

    fun testAfterAValuePipedPastACommentTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: [1, 2]\n  # sum\n  |> Enum.sum(), <caret>}", "beta") }

    fun testAfterAValueCalledOnTheNextLineTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: point\n  .alpha, <caret>}", "beta") }

    /** A single `-` starting a line is unary to Elixir, which reads a new expression there, not more of the value. */
    fun testAfterALineStartingWithAMinusNoFieldIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNoField("%Geo.Point{alpha: 1\n  - 2, <caret>}") }

    /** A remote call named `do`, `end` or `fn` opens and closes no block. */
    fun testAfterARemoteCallNamedDoTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: Mod.do(), <caret>}", "beta") }

    fun testAfterARemoteCallNamedEndTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: Mod.end(), <caret>}", "beta") }

    fun testAfterARemoteCallNamedFnTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: Mod.fn(), <caret>}", "beta") }

    fun testAfterAFieldNamedDoTheFieldsAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertOffered("%Geo.Point{alpha: point.do, <caret>}", "beta") }

    fun testAFieldThatNeedsQuotesIsInsertedAsAQuotedKeyWithTheExpanderOn() =
        withTheExpanderOn {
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

    fun testBeforeAWrittenColonAFieldIsInsertedWithoutAnotherWithTheExpanderOn() =
        withTheExpanderOn {
            configure("%Geo.Point{alph<caret>: 1}")
            myFixture.completeBasic()

            myFixture.checkResult(text("%Geo.Point{alpha<caret>: 1}"))
        }

    fun testAKeywordDefstructsFieldsTheWalkOffersNoField() = assertNoField("%Geo.Pair{<caret>}")

    fun testAKeywordDefstructsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("%Geo.Pair{<caret>}", "left", "right")
    }

    fun testACompiledStructTheWalkOffersNoField() {
        myFixture.configureByText("user.ex", text("%URI{sch<caret>}"))

        assertDoesntContain(myFixture.shownLookupStrings(), "scheme")
    }

    fun testACompiledStructsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("user.ex", text("%URI{sch<caret>}"))

        assertSameElements(myFixture.shownLookupStrings(), "scheme")
    }

    fun testUnderModuleTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        addStructs()
        myFixture.configureByText("geo.ex", "defmodule Geo do\n  def f, do: %__MODULE__.Point{<caret>}\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testInTheModuleItselfTheFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("point.ex", "defmodule Point do\n  defstruct [:alpha, :beta]\n\n  def f, do: %__MODULE__{<caret>}\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testInTheModuleItselfTheFieldsAreOfferedBeforeAnotherHalfTypedStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  defstruct [:alpha, :beta]\n\n  def f, do: %__MODULE__{<caret>}\n\n  def g, do: %__MODULE__{alpha: }\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testInAModuleThatReadsConfigTheFieldsAreOfferedBeforeAnotherHalfTypedStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  @limit Application.compile_env(:shop, :limit, 10)\n\n  defstruct [:alpha, :beta]\n\n  def limit, do: @limit\n\n" +
                "  def f, do: %__MODULE__{<caret>}\n\n  def g, do: %__MODULE__{alpha: }\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    /** In a `quote`, `__MODULE__` is each module the code is injected into. */
    fun testInAQuoteUsedByAModuleWithAStructItsFieldsAreOfferedAtModuleWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "provider.ex",
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      def build, do: %__MODULE__{<caret>}\n    end\n  end\nend\n\n" +
                "defmodule User do\n  defstruct [:alpha, :beta]\n\n  use Provider\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "alpha", "beta")
    }

    fun testAFieldIsShownWithItsDefaultWithTheExpanderOn() = withTheExpanderOn {
        assertShown(
            "defstruct [:id, active: true]",
            "id: = nil",
            "active: = true"
        )
    }

    fun testAnEnforcedFieldIsMarkedWithTheExpanderOn() = withTheExpanderOn {
        assertShown(
            "@enforce_keys [:id]\n  defstruct [:id, active: true]",
            "id: = nil enforced",
            "active: = true"
        )
    }

    fun testAFieldThatNeedsQuotesIsShownAsAQuotedKeyWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/person.ex", "defmodule Person do\n  defstruct [\"first-name\": 1]\nend\n")
        myFixture.configureByText("user.ex", text("%Person{fir<caret>}"))

        assertSameElements(shownFields(), "\"first-name\": = 1")
    }

    /** A struct's `inspect/1` is its own, so a default that is one is not shown. */
    fun testAFieldWhoseDefaultIsAStructIsShownAloneWithTheExpanderOn() = withTheExpanderOn {
        assertShown("defstruct [site: %URI{}]", "site:")
    }

    /**
     * In a `quote` that two modules expand, each has the struct `%__MODULE__{}` names, so a field both have shows what
     * they agree on: `same` its default, while `default` and `kept`, whose defaults or enforcement differ, show neither.
     */
    fun testInAQuoteAFieldIsShownAsItsModulesAgreeWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "provider.ex",
            """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def build(%__MODULE__{<caret>}), do: :ok
                end
              end
            end

            defmodule First do
              @enforce_keys [:kept, :both]
              defstruct [:alpha, :kept, :both, default: 1, same: 2]
              use Provider
            end

            defmodule Second do
              @enforce_keys [:both]
              defstruct [:beta, :kept, :both, default: 3, same: 2]
              use Provider
            end
            """.trimIndent() + "\n"
        )

        assertSameElements(shownFields(), "alpha: = nil", "beta: = nil", "both: = nil enforced", "default:", "kept:", "same: = 2")
    }

    /**
     * In a `quote` that two modules expand, one with a `defstruct` that can't be read: what that one gives the fields
     * isn't known, so the other's defaults and enforcement aren't said of both.
     */
    fun testInAQuoteAFieldIsShownAloneWhereOneModulesStructCannotBeReadWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "provider.ex",
            """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def build(%__MODULE__{<caret>}), do: :ok
                end
              end
            end

            defmodule First do
              @enforce_keys [:id]
              defstruct [:id, active: true]
              use Provider
            end

            defmodule Second do
              use Provider
              defstruct Unfollowed.fields()
            end
            """.trimIndent() + "\n"
        )

        assertSameElements(shownFields(), "id:", "active:")
    }

    /** At a struct whose module's body is [defstruct], each of its fields is shown as in [fields]: its key, tail and type. */
    private fun assertShown(defstruct: String, vararg fields: String) {
        myFixture.addFileToProject("lib/team.ex", "defmodule Team do\n  $defstruct\nend\n")
        myFixture.configureByText("user.ex", text("%Team{<caret>}"))

        assertSameElements(shownFields(), *fields)
    }

    private fun shownFields(): List<String> =
        myFixture.shownLookup().items.map(::shownPresentation).map { item ->
            item.itemText.orEmpty() + item.tailText.orEmpty() + item.typeText?.let { " $it" }.orEmpty()
        }

    private fun configureDefining() {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  defstruct [:alpha, :beta]\n\n  def origin, do: %Point{<caret>}\nend\n"
        )
    }

    private fun configureQuoted() {
        myFixture.addFileToProject("lib/lib.ex", "defmodule Lib do\n  defstruct [:alpha, :beta]\nend\n")
        myFixture.configureByText(
            "provider.ex",
            """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def build, do: %L{<caret>}
                end
              end
            end

            defmodule User do
              use Provider
            end
            """.trimIndent() + "\n"
        )
    }

    private fun assertOffered(body: String, vararg fields: String, before: String = "") {
        configure(body, before)

        assertSameElements(myFixture.shownLookupStrings(), *fields)
    }

    fun testAStructABeforeCompileCallbackWritesOffersItsFieldsWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited("  @before_compile Fx.Schema\n", "  1.f()\n  @before_compile Fx.Schema\n", "a", "b")

    fun testAStructABeforeCompileCallbackWritesOffersNoFieldOnceAnAttributeIsWrittenWhileItsModuleRaisesWithTheExpanderOn() =
        assertOfferedOnceEdited("  @before_compile Fx.Schema\n", "  1.f()\n  @before_compile Fx.Schema\n  @fields [:c]\n")

    /**
     * At `%Fx.Struct{}`, `a` and `b` while the module's body is [before], and then [fields] once it is edited to be [after].
     */
    private fun assertOfferedOnceEdited(before: String, after: String, vararg fields: String) = withTheExpanderOn {
        myFixture.addFileToProject(
            "lib/schema.ex",
            "defmodule Fx.Schema do\n  defmacro schema(do: fields) do\n    quote do\n      defstruct unquote(fields)\n    end\n  end\n\n" +
                "  defmacro __before_compile__(_), do: quote(do: defstruct([:a, :b]))\nend\n",
        )
        val struct = myFixture.addFileToProject("lib/struct.ex", "defmodule Fx.Struct do\n${before}end\n")
        assertSameElements(offeredOfStruct(), "a", "b")

        edit(project, struct, "defmodule Fx.Struct do\n${after}end\n")

        assertSameElements(offeredOfStruct(), *fields)
    }

    /** What is offered at `%Fx.Struct{}` of the names the tests give its fields. */
    private fun offeredOfStruct(): List<String> =
        myFixture.shownLookupStrings("user.ex", text("%Fx.Struct{<caret>}")).filter { it in listOf("a", "b", "c", "d") }

    private fun schema(fields: String): String = "  require Fx.Schema\n\n  Fx.Schema.schema do\n    [$fields]\n  end\n"

    private fun assertNoFieldAfterACallsValue() {
        addStructs()

        assertEquals(emptyList<String>(), offeringFields(CALL_VALUES))
    }

    /** That of [bodies], [offering] offer a field at Elixir [version]. */
    private fun assertOfferingFields(version: String, bodies: List<String>, offering: List<String> = bodies) = withTheExpanderOn {
        addStructs()

        assertEquals(offering, atLanguageLevel(project, version) { offeringFields(bodies) })
    }

    private fun offeringFields(bodies: List<String>): List<String> =
        bodies.filter { body ->
            myFixture.configureByText("user.ex", text(body))

            myFixture.shownLookupStrings().any { it in FIELDS }
        }

    private fun assertNoField(body: String, before: String = "") {
        configure(body, before)

        assertNoField()
    }

    private fun assertNoField() {
        assertDoesntContain(myFixture.shownLookupStrings(), FIELDS)
    }

    private fun configure(body: String, before: String = "", doBlock: Boolean = false) {
        addStructs()
        myFixture.configureByText("user.ex", if (doBlock) "defmodule User do\n  def f(point) do\n    $body\n  end\nend\n" else text(body, before))
    }

    /** [body] in `User`, beside `Raised`, whose body raises after its `defstruct`. */
    private fun configureRaised(body: String) {
        myFixture.addFileToProject("lib/raised.ex", RAISED)
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: $body\nend\n")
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

        const val WITH_VALUE = "%Geo.Point{alpha: with a <- 1, b <- 2 do {a, b} end, <caret>}"
        const val FOR_VALUE = "%Geo.Point{alpha: for x <- [1], y <- [2] do x end, <caret>}"
        const val UPDATE_WITH_VALUE = "%Geo.Point{point | alpha: with a <- 1, b <- 2 do a end, <caret>}"
        const val REMOTE_DO_CALL_VALUE = "%Geo.Point{alpha: Q.M.m 1, 2 do 3 end, <caret>}"
        const val ATTRIBUTE_DO_CALL_VALUE = "%Geo.Point{alpha: @m 1, 2 do 3 end, <caret>}"
        const val WITH_VALUE_THEN_PAIR = "%Geo.Point{_hidden: with a <- 1, b <- 2 do a end, alpha: 1, <caret>}"
        const val KEYWORD_CALL_VALUE = "%Geo.Point{alpha: foo a: 1, <caret>}"
        const val UPDATE_KEYWORD_CALL_VALUE = "%Geo.Point{point | alpha: foo a: 1, <caret>}"
        const val KEYWORD_CALL_VALUE_THEN_KEY = "%Geo.Point{_hidden: foo a: 1, alpha: 2, <caret>}"
        const val PAIR_THEN_KEYWORD_CALL_VALUE = "%Geo.Point{alpha: 1, _hidden: foo a: 1, <caret>}"
        const val OPERATOR_VALUE = "%Geo.Point{alpha: foo - 1, <caret>}"
        const val TYPED_AFTER_WITH_VALUE = "%Geo.Point{alpha: with a <- 1, b <- 2 do a end, beta: 1, _<caret>}"
        const val TYPED_AFTER_KEYWORD_CALL_VALUE = "%Geo.Point{alpha: foo a: 1, beta: 2, _<caret>}"
        const val TYPED_AFTER_PAIR_THEN_KEYWORD_CALL_VALUE = "%Geo.Point{alpha: 1, beta: foo a: 1, _<caret>}"
        const val AFTER_A_NAME = "%Geo.Point{alpha: 1, b, <caret>}"

        val CALL_VALUES = listOf(
            "%Geo.Point{alpha: foo 1, <caret>}",
            "%Geo.Point{alpha: foo a, _<caret>}",
            "%Geo.Point{point | alpha: Q.foo 1, <caret>}",
            "%Geo.Point{_hidden: foo 1, alpha: 2, <caret>}",
            "%Geo.Point{alpha: quote do: 1, <caret>}",
            "%Geo.Point{alpha: foo in: 1, <caret>}",
            "%Geo.Point{alpha: Q.do 1, <caret>}",
            "%Geo.Point{alpha: Q.\"a b\" 1, <caret>}",
        )

        val SIGNED_BRACKETS = listOf(
            "%Geo.Point{alpha: foo -(1), <caret>}",
            "%Geo.Point{alpha: foo +[1], <caret>}",
            "%Geo.Point{alpha: foo -{1}, <caret>}",
            "%Geo.Point{alpha: foo -%{}, <caret>}",
            "%Geo.Point{alpha: foo -<<1>>, <caret>}",
        )

        const val SIGNED_NUMBER = "%Geo.Point{alpha: foo -1, <caret>}"

        const val SIGNED_ATOM = "%Geo.Point{alpha: foo -:x, <caret>}"

        /** A module whose body raises, on an undefined variable, after its `defstruct`. */
        const val RAISED = "defmodule Raised do\n  defstruct [:raised_field]\n\n  def go, do: su\nend\n"
    }
}
