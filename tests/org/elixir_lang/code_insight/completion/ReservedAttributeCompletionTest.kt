package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.language_level.atLanguageLevel

/**
 * What basic completion offers at an attribute's head, an `@attr` that is a statement of its module's own `do` block:
 * the attributes declared before it and the names `Module.reserved_attributes/0` gives on the file's Elixir, each once;
 * at a read, or an `@attr` nested in a block of the body, the declared names alone. The reserved names are no
 * definition the expander reads, so the setting moves nothing.
 */
class ReservedAttributeCompletionTest : ExpanderSettingTestCase() {
    fun testAHeadOffersNoReservedNameBefore1_12() = assertHeadOffers("1.11.4", emptyList())

    fun testAHeadOffersNoReservedNameBefore1_12WithTheExpanderOn() =
        withTheExpanderOn { assertHeadOffers("1.11.4", emptyList()) }

    fun testAHeadOffers1_12sReservedNames() = assertHeadOffers("1.12.0", V1_12)

    fun testAHeadOffers1_12sReservedNamesWithTheExpanderOn() = withTheExpanderOn { assertHeadOffers("1.12.0", V1_12) }

    fun testAHeadOffers1_14sReservedNames() = assertHeadOffers("1.14.0", V1_14)

    fun testAHeadOffers1_14sReservedNamesWithTheExpanderOn() = withTheExpanderOn { assertHeadOffers("1.14.0", V1_14) }

    fun testAHeadOffers1_15sReservedNames() = assertHeadOffers("1.15.0", V1_15)

    fun testAHeadOffers1_15sReservedNamesWithTheExpanderOn() = withTheExpanderOn { assertHeadOffers("1.15.0", V1_15) }

    fun testAHeadOffers1_18sReservedNames() = assertHeadOffers("1.18.0", V1_18)

    fun testAHeadOffers1_18sReservedNamesWithTheExpanderOn() = withTheExpanderOn { assertHeadOffers("1.18.0", V1_18) }

    fun testADefimplHeadOffersForAndProtocolOn1_14() = assertDefimplHeadOffers("1.14.0", V1_14 + IMPLEMENTATION)

    fun testADefimplHeadOffersForAndProtocolOn1_14WithTheExpanderOn() =
        withTheExpanderOn { assertDefimplHeadOffers("1.14.0", V1_14 + IMPLEMENTATION) }

    fun testADefimplHeadOffersForAndProtocolOnceOn1_15() = assertDefimplHeadOffers("1.15.0", V1_15)

    fun testADefimplHeadOffersForAndProtocolOnceOn1_15WithTheExpanderOn() =
        withTheExpanderOn { assertDefimplHeadOffers("1.15.0", V1_15) }

    fun testAHeadWithAPrefixOffersTheReservedNamesItStarts() = assertPrefixed()

    fun testAHeadWithAPrefixOffersTheReservedNamesItStartsWithTheExpanderOn() = withTheExpanderOn { assertPrefixed() }

    fun testTabAtAHeadReplacesTheWholeName() = assertTabbed()

    fun testTabAtAHeadReplacesTheWholeNameWithTheExpanderOn() = withTheExpanderOn { assertTabbed() }

    fun testAReadOffersTheDeclaredNamesOnly() = assertRead()

    fun testAReadOffersTheDeclaredNamesOnlyWithTheExpanderOn() = withTheExpanderOn { assertRead() }

    fun testAnAttributeInAModuleLevelIfOffersTheDeclaredNamesOnly() = assertInIf()

    fun testAnAttributeInAModuleLevelIfOffersTheDeclaredNamesOnlyWithTheExpanderOn() = withTheExpanderOn { assertInIf() }

    fun testANameSpacedFromItsAtOffersNoReservedName() = assertNoReservedName("@ s<caret>paced 1")

    fun testANameSpacedFromItsAtOffersNoReservedNameWithTheExpanderOn() =
        withTheExpanderOn { assertNoReservedName("@ s<caret>paced 1") }

    fun testATypesNameOffersNoReservedName() = assertNoReservedName("@type t<caret>")

    fun testATypesNameOffersNoReservedNameWithTheExpanderOn() = withTheExpanderOn { assertNoReservedName("@type t<caret>") }

    fun testAfterAnAttributesDotNoReservedNameIsOffered() = assertNoReservedName("@timeout.f<caret>")

    fun testAfterAnAttributesDotNoReservedNameIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNoReservedName("@timeout.f<caret>") }

    fun testInAnAttributesStringNoReservedNameIsOffered() = assertNoReservedName("@message \"@mo<caret>x\"")

    fun testInAnAttributesStringNoReservedNameIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNoReservedName("@message \"@mo<caret>x\"") }

    fun testAReadInAnAttributesInterpolationOffersTheDeclaredNamesOnly() = assertReadInInterpolation()

    fun testAReadInAnAttributesInterpolationOffersTheDeclaredNamesOnlyWithTheExpanderOn() =
        withTheExpanderOn { assertReadInInterpolation() }

    private fun assertReadInInterpolation() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("read.ex", "defmodule M do\n  @timeout 1\n  @tally 1\n  @message \"#{@t<caret>}\"\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "tally", "timeout")
    }

    fun testACharactersAtOffersNoAttribute() = assertCharacter()

    fun testACharactersAtOffersNoAttributeWithTheExpanderOn() = withTheExpanderOn { assertCharacter() }

    private fun assertCharacter() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("read.ex", "defmodule M do\n  @timeout 1\n\n  def f, do: ?@<caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "timeout")
    }

    fun testAReadAfterACharacterOffersTheDeclaredNames() = assertReadAfterCharacter()

    fun testAReadAfterACharacterOffersTheDeclaredNamesWithTheExpanderOn() = withTheExpanderOn { assertReadAfterCharacter() }

    private fun assertReadAfterCharacter() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("read.ex", "defmodule M do\n  @timeout 1\n\n  def f, do: [?a, @<caret>]\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "timeout")
    }

    fun testAKeywordBodysAttributeIsAHead() = assertKeywordBodyHead()

    fun testAKeywordBodysAttributeIsAHeadWithTheExpanderOn() = withTheExpanderOn { assertKeywordBodyHead() }

    private fun assertNoReservedName(line: String) = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("head.ex", "defmodule M do\n  @timeout 1\n  $line\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), V1_18)
    }

    private fun assertKeywordBodyHead() = atLanguageLevel(project, "1.18.0") {
        for (body in listOf("@<caret>", "(@<caret>)", "(@<caret>; def f, do: 1)", "(def f, do: 1; @<caret>)", "((@<caret>); def f, do: 1)")) {
            myFixture.configureByText("head.ex", "defmodule M, do: $body\n")

            assertSameElements(body, myFixture.shownLookupStringsOnce(), V1_18)
        }
    }

    private fun assertHeadOffers(elixir: String, reserved: List<String>) = atLanguageLevel(project, elixir) {
        myFixture.configureByText("head.ex", "defmodule M do\n  @timeout 1\n  @<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), reserved + "timeout")
    }

    private fun assertDefimplHeadOffers(elixir: String, names: List<String>) = atLanguageLevel(project, elixir) {
        myFixture.configureByText("head.ex", "defimpl P, for: Map do\n  @<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), names)
    }

    private fun assertPrefixed() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("head.ex", "defmodule M do\n  @mod 1\n  @mo<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "mod", "moduledoc")
    }

    private fun assertTabbed() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("head.ex", "defmodule M do\n  @<caret>attr 1\nend\n")

        assertEquals("defmodule M do\n  @moduledoc 1\nend\n", myFixture.completeCandidateAtCaret("moduledoc"))
    }

    private fun assertRead() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("read.ex", "defmodule M do\n  @timeout 1\n  @tally 1\n\n  def f, do: @t<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "tally", "timeout")
    }

    private fun assertInIf() = atLanguageLevel(project, "1.18.0") {
        myFixture.configureByText("if.ex", "defmodule M do\n  @timeout 1\n  @tally 1\n\n  if true do\n    @t<caret>\n  end\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "tally", "timeout")
    }

    private companion object {
        /** `Module.reserved_attributes/0` at v1.12.0. */
        val V1_12 = listOf(
            "after_compile", "before_compile", "behaviour", "callback", "compile", "deprecated", "derive", "dialyzer",
            "doc", "enforce_keys", "external_resource", "file", "impl", "macrocallback", "moduledoc", "on_definition",
            "on_load", "opaque", "optional_callbacks", "spec", "type", "typedoc", "typep", "vsn",
        )

        /** v1.14.0 reserves `after_verify` and no longer `enforce_keys`. */
        val V1_14 = V1_12 - "enforce_keys" + "after_verify"

        /** The names a `defimpl` reads, `@for` and `@protocol`. */
        val IMPLEMENTATION = listOf("for", "protocol")

        /** v1.15.0 reserves `enforce_keys` again, `fallback_to_any`, `for` and `protocol`. */
        val V1_15 = V1_14 + "enforce_keys" + "fallback_to_any" + IMPLEMENTATION

        /** v1.18.0 reserves `undefined_impl_description`. */
        val V1_18 = V1_15 + "undefined_impl_description"
    }
}
