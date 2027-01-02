package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.completionStringsAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What basic completion offers where the copy's dummy decides what the code around the caret parses as: the dummy is
 * chosen before either source is asked. In a struct's braces the expander offers the fields not yet given, as IEx
 * does, where the walk offers module names.
 */
class CaretDummyCompletionTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject(
            "lib/unique_struct.ex",
            """
            defmodule UniqueStruct do
              defstruct [:a, :b]
            end
            """.trimIndent()
        )
        myFixture.addFileToProject("lib/unique_other.ex", "defmodule UniqueOther do\nend\n")
    }

    fun testBeforeADefinitionsNameNoModuleNameIsOffered() = assertBeforeADefinitionsNameNoModuleNameIsOffered()

    fun testBeforeADefinitionsNameNoModuleNameIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBeforeADefinitionsNameNoModuleNameIsOffered)

    fun testInAStructsBracesModuleNamesAreOffered() = assertOffered(STRUCT_BRACES, "UniqueStruct")

    fun testInAStructsBracesItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES, "a", "b")
    }

    fun testInAMapsBracesModuleNamesAreOffered() = assertInAMapsBracesModuleNamesAreOffered()

    fun testInAMapsBracesModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesModuleNamesAreOffered)

    fun testInAMapsBracesAfterAFormFeedModuleNamesAreOffered() = assertInAMapsBracesAfterAFormFeedModuleNamesAreOffered()

    fun testInAMapsBracesAfterAFormFeedModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesAfterAFormFeedModuleNamesAreOffered)

    fun testInAMapsBracesBeforeAFormFeedModuleNamesAreOffered() = assertInAMapsBracesBeforeAFormFeedModuleNamesAreOffered()

    fun testInAMapsBracesBeforeAFormFeedModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesBeforeAFormFeedModuleNamesAreOffered)

    fun testInAStructsBracesAfterAFormFeedModuleNamesAreOffered() =
        assertOffered(STRUCT_BRACES_AFTER_A_FORM_FEED, "UniqueStruct")

    fun testInAStructsBracesAfterAFormFeedItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES_AFTER_A_FORM_FEED, "a", "b")
    }

    fun testInAStructsBracesOnTheirOwnLineModuleNamesAreOffered() =
        assertOffered(STRUCT_BRACES_ON_THEIR_OWN_LINE, "UniqueStruct")

    fun testInAStructsBracesOnTheirOwnLineItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES_ON_THEIR_OWN_LINE, "a", "b")
    }

    fun testInAStructsBracesAfterAPairOnTheLineBeforeModuleNamesAreOffered() =
        assertOffered(STRUCT_BRACES_AFTER_A_PAIR, "UniqueStruct")

    fun testInAStructsBracesAfterAPairOnTheLineBeforeTheFieldsNotGivenAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES_AFTER_A_PAIR, "b")
    }

    fun testInAStructsBracesAfterAHeredocModuleNamesAreOffered() =
        assertOffered(STRUCT_BRACES_AFTER_A_HEREDOC, "UniqueStruct")

    fun testInAStructsBracesAfterAHeredocItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES_AFTER_A_HEREDOC, "a", "b")
    }

    fun testInAMapsBracesOnTheirOwnLineModuleNamesAreOffered() = assertInAMapsBracesOnTheirOwnLineModuleNamesAreOffered()

    fun testInAMapsBracesOnTheirOwnLineModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesOnTheirOwnLineModuleNamesAreOffered)

    fun testInAStructsBracesAfterACommentLineModuleNamesAreOffered() =
        assertOffered(STRUCT_BRACES_AFTER_A_COMMENT_LINE, "UniqueStruct")

    fun testInAStructsBracesAfterACommentLineItsFieldsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertFieldsOffered(STRUCT_BRACES_AFTER_A_COMMENT_LINE, "a", "b")
    }

    fun testInAMapsBracesAfterACommentLineModuleNamesAreOffered() = assertInAMapsBracesAfterACommentLineModuleNamesAreOffered()

    fun testInAMapsBracesAfterACommentLineModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesAfterACommentLineModuleNamesAreOffered)

    fun testInAMapsBracesBeforeACommentLineModuleNamesAreOffered() = assertInAMapsBracesBeforeACommentLineModuleNamesAreOffered()

    fun testInAMapsBracesBeforeACommentLineModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMapsBracesBeforeACommentLineModuleNamesAreOffered)

    fun testAtAMapsValueNamesAreOffered() = assertAtAMapsValueNamesAreOffered()

    fun testAtAMapsValueNamesAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAtAMapsValueNamesAreOffered)

    fun testAtAStructsValueNamesAreOffered() = assertAtAStructsValueNamesAreOffered()

    fun testAtAStructsValueNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAtAStructsValueNamesAreOffered)

    fun testAtAStructsValueAfterAnArrowNamesAreOffered() = assertAtAStructsValueAfterAnArrowNamesAreOffered()

    fun testAtAStructsValueAfterAnArrowNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAtAStructsValueAfterAnArrowNamesAreOffered)

    fun testAtAStructsValueInAnUpdateNamesAreOffered() = assertAtAStructsValueInAnUpdateNamesAreOffered()

    fun testAtAStructsValueInAnUpdateNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAtAStructsValueInAnUpdateNamesAreOffered)

    fun testBeforeAStructsValueNamesAreOffered() = assertBeforeAStructsValueNamesAreOffered()

    fun testBeforeAStructsValueNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBeforeAStructsValueNamesAreOffered)

    fun testAfterAPipeInAStructsValueOnTheNextLineNamesAreOffered() = assertAfterAPipeInAStructsValueOnTheNextLineNamesAreOffered()

    fun testAfterAPipeInAStructsValueOnTheNextLineNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAPipeInAStructsValueOnTheNextLineNamesAreOffered)

    fun testAtAStructsValueATypedModulesNameIsOffered() = assertAtAStructsValueATypedModulesNameIsOffered()

    fun testAtAStructsValueATypedModulesNameIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAtAStructsValueATypedModulesNameIsOffered)

    fun testAfterAliasOnlyModuleNamesAreOffered() = assertAfterAliasOnlyModuleNamesAreOffered()

    fun testAfterAliasOnlyModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAliasOnlyModuleNamesAreOffered)

    fun testInAnAliasCallAfterACommentLineOnlyModuleNamesAreOffered() =
        assertInAnAliasCallAfterACommentLineOnlyModuleNamesAreOffered()

    fun testInAnAliasCallAfterACommentLineOnlyModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAnAliasCallAfterACommentLineOnlyModuleNamesAreOffered)

    fun testAfterImportOnlyModuleNamesAreOffered() = assertAfterImportOnlyModuleNamesAreOffered()

    fun testAfterImportOnlyModuleNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterImportOnlyModuleNamesAreOffered)

    fun testInsideAnAliasModuleNamesStartingWithItsTypedPartAreOffered() =
        assertInsideAnAliasModuleNamesStartingWithItsTypedPartAreOffered()

    fun testInsideAnAliasModuleNamesStartingWithItsTypedPartAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAnAliasModuleNamesStartingWithItsTypedPartAreOffered)

    fun testInsideAnAttributesNameAttributesAreOffered() = assertInsideAnAttributesNameAttributesAreOffered()

    fun testInsideAnAttributesNameAttributesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAnAttributesNameAttributesAreOffered)

    fun testInsideAVariablesNameAfterAnAccentVariablesAreOffered() =
        assertInsideAVariablesNameAfterAnAccentVariablesAreOffered()

    fun testInsideAVariablesNameAfterAnAccentVariablesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAVariablesNameAfterAnAccentVariablesAreOffered)

    fun testInsideAKeywordsKeyNamesAreOffered() = assertInsideAKeywordsKeyNamesAreOffered()

    fun testInsideAKeywordsKeyNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAKeywordsKeyNamesAreOffered)

    fun testInsideAKeywordsKeyBeforeACombiningMarkNamesAreOffered() = assertInsideAKeywordsKeyBeforeACombiningMarkNamesAreOffered()

    fun testInsideAKeywordsKeyBeforeACombiningMarkNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideAKeywordsKeyBeforeACombiningMarkNamesAreOffered)

    fun testBeforeAKeywordsColonNamesAreOffered() = assertBeforeAKeywordsColonNamesAreOffered()

    fun testBeforeAKeywordsColonNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertBeforeAKeywordsColonNamesAreOffered)

    fun testInsideANameBeforeAColonAndAFormFeedNamesAreOffered() = assertInsideANameBeforeAColonAndAFormFeedNamesAreOffered()

    fun testInsideANameBeforeAColonAndAFormFeedNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideANameBeforeAColonAndAFormFeedNamesAreOffered)

    fun testBeforeAListNamesAreOffered() = assertBeforeAListNamesAreOffered()

    fun testBeforeAListNamesAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertBeforeAListNamesAreOffered)

    fun testAfterALocalNameEndingInAnExclamationMarkThatNameIsOffered() =
        assertAfterALocalNameEndingInAnExclamationMarkThatNameIsOffered()

    fun testAfterALocalNameEndingInAnExclamationMarkThatNameIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterALocalNameEndingInAnExclamationMarkThatNameIsOffered)

    fun testAfterAnAliasExclamationMarkNothingIsOffered() = assertAfterAnAliasExclamationMarkNothingIsOffered()

    fun testAfterAnAliasExclamationMarkNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasExclamationMarkNothingIsOffered)

    fun testAfterAStructsExclamationMarkNothingIsOffered() = assertAfterAStructsExclamationMarkNothingIsOffered()

    fun testAfterAStructsExclamationMarkNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAStructsExclamationMarkNothingIsOffered)

    fun testAfterAnAliasQuestionMarkNothingIsOffered() = assertAfterAnAliasQuestionMarkNothingIsOffered()

    fun testAfterAnAliasQuestionMarkNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasQuestionMarkNothingIsOffered)

    fun testAfterAnAliasExclamationMarksDotNothingIsOffered() = assertAfterAnAliasExclamationMarksDotNothingIsOffered()

    fun testAfterAnAliasExclamationMarksDotNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasExclamationMarksDotNothingIsOffered)

    fun testInsideACaptureOfAnOperatorNothingIsOffered() = assertInsideACaptureOfAnOperatorNothingIsOffered()

    fun testInsideACaptureOfAnOperatorNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideACaptureOfAnOperatorNothingIsOffered)

    fun testInsideARemoteOperatorNothingIsOffered() = assertInsideARemoteOperatorNothingIsOffered()

    fun testInsideARemoteOperatorNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInsideARemoteOperatorNothingIsOffered)

    fun testAfterANumbersExclamationMarkNothingIsOffered() = assertAfterANumbersExclamationMarkNothingIsOffered()

    fun testAfterANumbersExclamationMarkNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterANumbersExclamationMarkNothingIsOffered)

    fun testAfterAPairNoNameThatCannotStandThereIsOffered() = assertNamesOffered(AFTER_A_PAIR, emptyList())

    fun testAfterAPairNoNameThatCannotStandThereIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNamesOffered(AFTER_A_PAIR, emptyList()) }

    fun testWhereACommaIsNotAPairsNamesAreOffered() = assertNamesOffered(NOT_AFTER_A_PAIR, listOf("abc1", "abv"))

    fun testWhereACommaIsNotAPairsNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNamesOffered(NOT_AFTER_A_PAIR, listOf("abc1", "abv")) }

    fun testAKeyConfigReadsAfterAPairIsWrittenWithItsColon() = assertConfigKeyWritten()

    fun testAKeyConfigReadsAfterAPairIsWrittenWithItsColonWithTheExpanderOn() = withTheExpanderOn(::assertConfigKeyWritten)

    /** At each of [expressions], of the function `abc1` and the variable `abv`, those [expected] are offered. */
    private fun assertNamesOffered(expressions: List<String>, expected: List<String>) =
        assertEquals(
            expressions.joinToString("\n") { "$it => $expected" },
            expressions.joinToString("\n") { expression ->
                configure("  def abc1(x), do: x\n  def f(abv, m, x) do\n    $expression\n  end")

                "$expression => ${myFixture.shownLookupStrings().filter { it == "abc1" || it == "abv" }.distinct().sorted()}"
            },
        )

    private fun assertConfigKeyWritten() {
        myFixture.addFileToProject(
            "lib/shop.ex",
            "defmodule Shop do\n  def a, do: Application.get_env(:shop, :retries)\n" +
                "  def b, do: Application.get_env(:shop, :region)\nend\n"
        )
        assertConfigKeyWritten("a: 1, re<caret>", "a: 1, region: ")
        assertConfigKeyWritten("a: 1, re<caret>: 2", "a: 1, region: 2")
    }

    private fun assertConfigKeyWritten(typed: String, written: String) {
        myFixture.configureByText("config.exs", "import Config\n\nconfig :shop, $typed\n")
        assertContainsElements(myFixture.shownLookupStrings(), "retries", "region")
        myFixture.chooseItem(null, "region")

        assertEquals("import Config\n\nconfig :shop, $written\n", myFixture.editor.document.text)
    }

    private fun assertBeforeADefinitionsNameNoModuleNameIsOffered() {
        configure("  def <caret>f(x), do: x")

        assertDoesntContain(offered(), "UniqueStruct")
    }

    private fun assertInAMapsBracesModuleNamesAreOffered() =
        assertOffered("  def f, do: %{<caret>}", "UniqueStruct")

    private fun assertInAMapsBracesOnTheirOwnLineModuleNamesAreOffered() =
        assertOffered("  def f do\n    %{\n      <caret>\n    }\n  end", "UniqueStruct")

    /** The lexer reads a form feed as white space, so the caret is still all the braces hold. */
    private fun assertInAMapsBracesAfterAFormFeedModuleNamesAreOffered() =
        assertOffered("  def f do\n    %{\u000C\n      <caret>\n    }\n  end", "UniqueStruct")

    private fun assertInAMapsBracesBeforeAFormFeedModuleNamesAreOffered() =
        assertOffered("  def f do\n    %{\n      <caret>\u000C\n    }\n  end", "UniqueStruct")

    private fun assertInAMapsBracesAfterACommentLineModuleNamesAreOffered() =
        assertOffered("  def f do\n    %{\n      # note\n      <caret>\n    }\n  end", "UniqueStruct")

    private fun assertInAMapsBracesBeforeACommentLineModuleNamesAreOffered() =
        assertOffered("  def f do\n    %{\n      <caret>\n      # note\n    }\n  end", "UniqueStruct")

    private fun assertAtAMapsValueNamesAreOffered() =
        assertOffered("  def abc1(x), do: x\n  def f, do: %{a: <caret>1}", "abc1")

    private fun assertAtAStructsValueNamesAreOffered() = assertOffered(atAStructsValue("a: <caret>"), "abc1", "s")

    private fun assertAtAStructsValueAfterAnArrowNamesAreOffered() =
        assertOffered(atAStructsValue("\"a\" => <caret>"), "abc1", "s")

    private fun assertAtAStructsValueInAnUpdateNamesAreOffered() =
        assertOffered(atAStructsValue("s | a: <caret>"), "abc1", "s")

    // The copy reads a call taking `1`, so no variable is offered.
    private fun assertBeforeAStructsValueNamesAreOffered() = assertOffered(atAStructsValue("a: <caret>1"), "abc1")

    private fun assertAfterAPipeInAStructsValueOnTheNextLineNamesAreOffered() =
        assertOffered(atAStructsValue("a: s |\n    <caret>1"), "abc1")

    private fun assertAtAStructsValueATypedModulesNameIsOffered() =
        assertOffered(atAStructsValue("a: Uniq<caret>"), "UniqueStruct", "UniqueOther")

    private fun assertAfterAliasOnlyModuleNamesAreOffered() =
        assertOnlyModuleNamesOffered("  alias <caret>UniqueStruct\n  def abc1(x), do: x")

    private fun assertInAnAliasCallAfterACommentLineOnlyModuleNamesAreOffered() =
        assertOnlyModuleNamesOffered("  alias(\n    # note\n    <caret>UniqueStruct\n  )\n  def abc1(x), do: x")

    private fun assertAfterImportOnlyModuleNamesAreOffered() =
        assertOnlyModuleNamesOffered("  import <caret>UniqueStruct\n  def abc1(x), do: x")

    private fun assertOnlyModuleNamesOffered(body: String) {
        configure(body)

        val offered = offered()
        assertContainsElements(offered, "UniqueStruct")
        assertDoesntContain(offered, "abc1", "is_atom")
    }

    private fun assertOffered(body: String, vararg names: String) {
        configure(body)

        assertContainsElements(offered(), *names)
    }

    /** A module whose `f/1` takes `s` and is a `%UniqueStruct{}` holding [written], beside an `abc1/1`. */
    private fun atAStructsValue(written: String): String =
        "  def abc1(x), do: x\n  def f(s), do: %UniqueStruct{$written}"

    /** At [body]'s caret, in `%UniqueStruct{}`, [fields] are offered, and neither another field nor a module name. */
    private fun assertFieldsOffered(body: String, vararg fields: String) {
        configure(body)

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, *fields)
        assertDoesntContain(offered, listOf("a", "b", "UniqueStruct", "UniqueOther") - fields.toSet())
    }

    private fun assertInsideAnAliasModuleNamesStartingWithItsTypedPartAreOffered() =
        assertOffered("  def f, do: [Uniq<caret>ueStruct]", "UniqueStruct", "UniqueOther")

    private fun assertInsideAnAttributesNameAttributesAreOffered() =
        assertOffered("  @attr1 1\n  @attr2 2\n  def f, do: [@at<caret>tr1]", "attr1", "attr2")

    private fun assertInsideAVariablesNameAfterAnAccentVariablesAreOffered() =
        assertOffered("  def f(café_noir, café_au_lait), do: caf<caret>é_noir", "café_noir", "café_au_lait")

    private fun assertInsideAKeywordsKeyNamesAreOffered() =
        assertOffered("  def abc1(x), do: x\n  def abc2(x), do: x\n  def f, do: foo(ab<caret>c: 1)", "abc1", "abc2")

    // The key is `café` written decomposed, the caret before its combining acute accent.
    private fun assertInsideAKeywordsKeyBeforeACombiningMarkNamesAreOffered() =
        assertOffered("  def cafe1(x), do: x\n  def cafe2(x), do: x\n  def f, do: foo(cafe<caret>\u0301: 1)", "cafe1", "cafe2")

    private fun assertBeforeAKeywordsColonNamesAreOffered() =
        assertOffered("  def abc1(x), do: x\n  def abc2(x), do: x\n  def f, do: foo(ab<caret>: 1)", "abc1", "abc2")

    // A colon before a form feed is no keyword key's: Elixir wants a space after one.
    private fun assertInsideANameBeforeAColonAndAFormFeedNamesAreOffered() =
        assertOffered("  def abc1(x), do: x\n  def abc2(x), do: x\n  def f, do: foo(ab<caret>c:\u000c1)", "abc1", "abc2")

    private fun assertBeforeAListNamesAreOffered() =
        assertOffered("  def abc1(x), do: x\n  def f, do: x = <caret>[1]", "abc1")

    private fun assertAfterALocalNameEndingInAnExclamationMarkThatNameIsOffered() {
        configure("  def run!(x), do: x\n  def runner(x), do: x\n  def f(x), do: run!<caret>(x)")

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, "run!")
        assertDoesntContain(offered, "runner")
    }

    // No module's name ends in `!` or `?`, and nothing typed after one joins it.
    private fun assertAfterAnAliasExclamationMarkNothingIsOffered() {
        configure("  def f, do: x = UniqueStruct!<caret>")

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertAfterAStructsExclamationMarkNothingIsOffered() {
        configure("  def f, do: %UniqueStruct!<caret>")

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertAfterAnAliasQuestionMarkNothingIsOffered() {
        configure("  def f, do: x = UniqueOther?<caret>")

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertAfterAnAliasExclamationMarksDotNothingIsOffered() {
        configure("  def f, do: UniqueStruct!.<caret>")

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertInsideACaptureOfAnOperatorNothingIsOffered() {
        configure("  def f, do: &+<caret>/2")

        assertEmpty(myFixture.shownLookupStrings())
    }

    private fun assertInsideARemoteOperatorNothingIsOffered() {
        configure("  def f, do: Kernel.~<caret>~~(1)")

        assertEmpty(myFixture.shownLookupStrings())
    }

    // Elixir reads `1!` as one name, which is no name.
    private fun assertAfterANumbersExclamationMarkNothingIsOffered() {
        configure("  def abc1(x), do: x\n  def f(n), do: 1!<caret>= n")

        assertEmpty(myFixture.shownLookupStrings())
    }

    /** What completion offers at the caret. */
    private fun offered(): List<String> = myFixture.completionStringsAtCaret().orEmpty()

    private fun configure(body: String) {
        myFixture.configureByText("caret.ex", "defmodule Caret do\n$body\nend\n")
    }

    private companion object {
        /** Where only another pair can stand. */
        val AFTER_A_PAIR = listOf(
            "foo(a: 1, ab<caret>)",
            "foo(a: 1, <caret>)",
            "[a: 1, ab<caret>]",
            "[a: 1, <caret>]",
            "{:x, a: 1, ab<caret>}",
            "{:x, a: 1, <caret>}",
            "%{a: 1, ab<caret>}",
            "%{a: 1, <caret>}",
            "%{m | a: 1, ab<caret>}",
            "foo a: 1, ab<caret>",
            "foo a: 1, <caret>",
            "foo a: 1,\n      ab<caret>",
            "foo.(a: 1, ab<caret>)",
            "m[a: 1, ab<caret>]",
            "x |> foo(a: 1, ab<caret>)",
            "foo(a: 1, b: 2, ab<caret>)",
            "foo(a: 1, ab<caret>, b: 2)",
            "if x, do: 1, ab<caret>",
            "foo a: bar(2), ab<caret>",
            "foo a: bar - 1, ab<caret>",
            "foo a: bar[1], ab<caret>",
            "foo a: Mod.bar, ab<caret>",
            "foo a: not x, ab<caret>",
            "foo a: x not in m, ab<caret>",
            "foo a: bar.(1), ab<caret>",
            "foo a: bar b: 1, ab<caret>",
            "foo a: bar 1, b: 2, ab<caret>",
            "foo a: bar b: baz(1), ab<caret>",
            "foo a: bar b: baz c: 1, ab<caret>",
            "foo a: x when x, ab<caret>",
            "foo a: (bar 2), ab<caret>",
            "foo a: fn -> 1 end, ab<caret>",
            "foo(a: fn x, y -> x end, ab<caret>)",
            "foo(a: \"x, y\", ab<caret>)",
        )

        /** Where the `,` is another call's, or follows no pair, so any argument can stand. */
        val NOT_AFTER_A_PAIR = listOf(
            "foo(a: ab<caret>",
            "foo(1, ab<caret>)",
            "foo a: bar 2, ab<caret>",
            "foo a: bar -1, ab<caret>",
            "foo a: bar [1], ab<caret>",
            "foo a: bar !x, ab<caret>",
            "foo a: bar not x, ab<caret>",
            "foo a: bar ^x, ab<caret>",
            "foo a: bar &1, ab<caret>",
            "foo a: bar @x, ab<caret>",
            "foo a: bar {1}, ab<caret>",
            "foo a: Mod.bar 2, ab<caret>",
            "foo a: m.bar 2, ab<caret>",
            "foo a: :lists.seq 1, ab<caret>",
            "foo a: @bar 2, ab<caret>",
            "foo a: x |> bar 1, ab<caret>",
            "foo a: 1 + bar 2, ab<caret>",
            "foo a: not bar 2, ab<caret>",
            "foo a: x = bar 2, ab<caret>",
            "foo a: bar b: baz 1, ab<caret>",
            "foo a: bar 1, b: baz 2, ab<caret>",
            "foo a: bar b: 1, c: baz 1, ab<caret>",
            "foo(a: fn -> bar 1, ab<caret> end)",
            "%UniqueStruct{a: bar 2, <caret>}",
            "%UniqueStruct{a: bar 2, ab<caret>}",
            "foo(a: 1)\n    ab<caret>",
            "foo a: 1\n    ab<caret>",
        )

        const val STRUCT_BRACES = "  def f, do: %UniqueStruct{<caret>}"
        const val STRUCT_BRACES_ON_THEIR_OWN_LINE = "  def f do\n    %UniqueStruct{\n      <caret>\n    }\n  end"
        const val STRUCT_BRACES_AFTER_A_PAIR = "  def f do\n    %UniqueStruct{a: 1,\n      <caret>}\n  end"
        const val STRUCT_BRACES_AFTER_A_HEREDOC =
            "  def f do\n    %UniqueStruct{\n      doc: \"\"\"\n      text\n      \"\"\",\n      <caret>\n    }\n  end"

        /** The lexer reads a form feed as white space, so the line still ends in the braces' `{`. */
        const val STRUCT_BRACES_AFTER_A_FORM_FEED = "  def f do\n    %UniqueStruct{\u000C # note\n      <caret>\n    }\n  end"
        const val STRUCT_BRACES_AFTER_A_COMMENT_LINE = "  def f do\n    %UniqueStruct{\n      # note\n      <caret>\n    }\n  end"
    }
}
