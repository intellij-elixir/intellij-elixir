package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.PlatformTestCase

class DocumentationEnterTest : PlatformTestCase() {
    private var enterOnHost = false

    fun testEnterAfterATextLine() = assertMarkdownEnter(
        listOf("First paragraph.<caret>", "", "Second."),
        listOf("First paragraph.", "<caret>", "", "Second.")
    )

    fun testEnterOnABlankLine() = assertMarkdownEnter(
        listOf("First paragraph.", "<caret>", "Second."),
        listOf("First paragraph.", "", "<caret>", "Second.")
    )

    // Markdown writes no marker here, so the new line is any other blank line of the documentation
    fun testEnterOnABlankLineAfterAListItem() = assertMarkdownEnter(
        listOf("Text.", "", "* item", "<caret>", "Second."),
        listOf("Text.", "", "* item", "", "<caret>", "Second.")
    )

    fun testEnterOnABlankLineAfterANestedListItem() = assertMarkdownEnter(
        listOf("* item", "  * nested", "<caret>", "Second."),
        listOf("* item", "  * nested", "", "<caret>", "Second.")
    )

    fun testEnterAfterTheLastTextLine() = assertMarkdownEnter(
        listOf("First paragraph.", "", "Second.<caret>"),
        listOf("First paragraph.", "", "Second.", "<caret>")
    )

    fun testEnterAfterAListItem() = assertMarkdownEnter(
        listOf("* item<caret>", "", "Second."),
        listOf("* item", "* <caret>", "", "Second.")
    )

    fun testEnterAfterAListItemThatFollowsAParagraph() = assertMarkdownEnter(
        listOf("Text.", "", "* item<caret>", "", "Second."),
        listOf("Text.", "", "* item", "* <caret>", "", "Second.")
    )

    fun testEnterAfterASecondListItem() = assertMarkdownEnter(
        listOf("* item", "* other<caret>", "", "Second."),
        listOf("* item", "* other", "* <caret>", "", "Second.")
    )

    fun testEnterAfterANestedListItem() = assertMarkdownEnter(
        listOf("* item", "  * nested<caret>", "", "Second."),
        listOf("* item", "  * nested", "  * <caret>", "", "Second.")
    )

    fun testEnterAfterAThirdLevelListItem() = assertMarkdownEnter(
        listOf("* item", "  * nested", "    * deep<caret>", "", "Second."),
        listOf("* item", "  * nested", "    * deep", "    * <caret>", "", "Second.")
    )

    fun testEnterAfterATabLedListItem() = assertMarkdownEnter(
        listOf("* item", "\t* nested<caret>", "", "Second."),
        listOf("* item", "\t* nested", "    * <caret>", "", "Second.")
    )

    fun testEnterAfterAFirstListItemWithALeadingSpace() = assertMarkdownEnter(
        listOf("  * item<caret>", "", "Second."),
        listOf("  * item", "  * <caret>", "", "Second.")
    )

    fun testEnterOnAWhitespaceLineDirectlyAfterACodeLine() = assertMarkdownEnter(
        listOf("Text.", "", "    Enum.", "    <caret>", "", "More."),
        listOf("Text.", "", "    Enum.", "    ", "<caret>", "", "More.")
    )

    // ---- Enter on the line after a code line, which is Markdown's ----

    fun testEnterOnTheBlankLineAfterAnIncompleteCodeLine() =
        assertEnterAfterCode(listOf("Text.", "", "    Enum.", "<caret>", "More."))

    fun testEnterOnTheBlankLineAfterACodeBlock() =
        assertEnterAfterCode(listOf("Code:", "", "    x = 1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineBetweenTwoCodeParagraphs() =
        assertEnterAfterCode(listOf("Code:", "", "    x = 1", "<caret>", "    y = 2", "", "Second."))

    fun testEnterOnTheBlankLineAfterTwoCodeParagraphs() =
        assertEnterAfterCode(listOf("Code:", "", "    x = 1", "", "    y = 2", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterAListItemsCodeBlock() =
        assertEnterAfterCode(listOf("* item", "", "      x = 1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterASpaceAndTabLedCodeLine() =
        assertEnterAfterCode(listOf("Code:", "", "  \tx = 1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterATabLedCodeLineInAListItem() =
        assertEnterAfterCode(listOf("* item", "", "\t\tx = 1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterATabLedCodeLine() =
        assertEnterAfterCode(listOf("Code:", "", "\tx = 1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterADbgDoctest() =
        assertEnterAfterCode(listOf("    iex> dbg(1)", "    *DBG* 1", "    1", "<caret>", "Second."))

    fun testEnterOnTheBlankLineAfterADoctest() =
        assertEnterAfterCode(listOf("    iex> 1 +", "    ...> 1", "    2", "<caret>", "Second."))

    fun testEnterAtTheStartOfAProseLineDirectlyAfterACodeLine() =
        assertEnterAfterCode(listOf("Code:", "", "    x = 1", "<caret>after", "", "Second."))

    /**
     * Enter at the start of the caret's line in [before], directly after a code line, gives what a `.md` file does. The
     * line it splits off keeps what was left of the caret, the host's indent where the caret's line has text.
     */
    private fun assertEnterAfterCode(before: List<String>) = onBothPaths {
        assertMarkdownEnter(
            before,
            before.flatMap { if ("<caret>" in it) listOf("", it) else listOf(it) },
            CLOSING_INDENTS
        ) { indent ->
            before.zip(indented(before, indent)).flatMap { (line, source) ->
                if ("<caret>" in line) {
                    listOf(source.substringBefore("<caret>"), " ".repeat(indent) + line)
                } else {
                    listOf(source)
                }
            }
        }
    }

    fun testEnterAfterAListItemDirectlyAfterACodeLine() = assertMarkdownEnter(
        listOf("Text.", "", "    x = 1", "* next<caret>", "", "Second."),
        listOf("Text.", "", "    x = 1", "* next", "* <caret>", "", "Second.")
    )

    // Markdown numbers the new item by editing the injected PSI, which writes back to the heredoc
    fun testEnterAfterAnOrderedListItem() = assertMarkdownEnter(
        listOf("1. one<caret>", "", "Second."),
        listOf("1. one", "2. <caret>", "", "Second.")
    )

    fun testEnterAfterAnOrderedListItemThatFollowsAParagraph() = assertMarkdownEnter(
        listOf("Text.", "", "1. one<caret>", "", "Second."),
        listOf("Text.", "", "1. one", "2. <caret>", "", "Second.")
    )

    // ---- Enter in a fenced code block keeps the typed line's indent ----

    // From 2026.3, Markdown's line indent provider answers from the PSI as it was before the Enter, so what a `.md`
    // file does there depends on what that offset holds. Documentation keeps what both do on 2026.1
    fun testEnterOnADeeperLineOfAFence() = assertDocumentationEnter(
        listOf("Text.", "", "```", "  deeper<caret>", "```"),
        listOf("Text.", "", "```", "  deeper", "  <caret>", "```")
    )

    fun testEnterOnATabbedLineOfAFence() = assertDocumentationEnter(
        listOf("Text.", "", "```", "\tdeeper<caret>", "```"),
        listOf("Text.", "", "```", "\tdeeper", "\t<caret>", "```")
    )

    fun testEnterOnATabbedLineOfAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "\t```", "\tplain<caret>", "\t```"),
        listOf("Text.", "", "* item", "", "\t```", "\tplain", "    <caret>", "\t```")
    )

    fun testEnterInAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "  ```", "  plain<caret>", "  ```"),
        listOf("Text.", "", "* item", "", "  ```", "  plain", "  <caret>", "  ```")
    )

    // A fence that opens on its item's line lines up past the marker, where a line further left would end it
    fun testEnterInAFenceOnItsItemsLine() = assertDocumentationEnter(
        listOf("Text.", "", "* ```", "  plain<caret>", "  ```"),
        listOf("Text.", "", "* ```", "  plain", "  <caret>", "  ```")
    )

    fun testEnterAfterTheOpenerOfAFenceOnItsItemsLine() = assertDocumentationEnter(
        listOf("Text.", "", "* ```elixir<caret>"),
        listOf("Text.", "", "* ```elixir", "  <caret>")
    )

    fun testEnterInAFenceOnANumberedItemsLine() = assertDocumentationEnter(
        listOf("Text.", "", "1. ```", "   plain<caret>", "   ```"),
        listOf("Text.", "", "1. ```", "   plain", "   <caret>", "   ```")
    )

    fun testEnterInAFenceOnANestedItemsLine() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "  * ```", "    plain<caret>", "    ```"),
        listOf("Text.", "", "* item", "  * ```", "    plain", "    <caret>", "    ```")
    )

    fun testEnterInAFenceIndentedPastItsItemsText() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "    ```", "    x = 1<caret>", "    ```"),
        listOf("Text.", "", "* item", "", "    ```", "    x = 1", "    <caret>", "    ```")
    )

    fun testEnterInAFenceAfterAnInterpolation() = assertDocumentationEnter(
        listOf("Text.", "", "```", "#{@a} = 1<caret>", "```"),
        listOf("Text.", "", "```", "#{@a} = 1", "<caret>", "```")
    )

    // Closed at column 0, where no closing indent hides the column of the line the interpolation ends on
    fun testEnterInAFenceAfterAnInterpolationOfTwoLines() = assertEnterKept(
        documentationSource(listOf("```", "#{f(", "    1)} = 1<caret>", "```"), 0),
        documentationSource(listOf("```", "#{f(", "    1)} = 1", "<caret>", "```"), 0)
    )

    fun testEnterRightAfterAnInterpolationOfLinesInACodeLine() = assertEnterKept(
        documentationSource(indented(listOf("Text.", "", "    foo(#{", "  a", "})<caret>"), 2), 2),
        documentationSource(indented(listOf("Text.", "", "    foo(#{", "  a", "})", "    <caret>"), 2), 2)
    )

    fun testEnterInAFenceInAnItemAfterAnInterpolationOfLines() = assertEnterKept(
        documentationSource(indented(listOf("- item", "", "  ```", "  #{f(", "      1)} = 1<caret>", "  ```"), 2), 2),
        documentationSource(
            indented(listOf("- item", "", "  ```", "  #{f(", "      1)} = 1", "  <caret>", "  ```"), 2), 2
        )
    )

    fun testEnterAfterAnInterpolationAfterAList() = assertEnterKept(
        documentationSource(indented(listOf("- item", "", "#{@a}<caret>"), 2), 2),
        documentationSource(indentedInEditor(listOf("- item", "", "#{@a}", "<caret>"), 2), 2)
    )

    fun testEnterAfterAnInterpolationRightBelowAList() = assertEnterKept(
        documentationSource(indented(listOf("- item", "#{@a}<caret>"), 2), 2),
        documentationSource(indentedInEditor(listOf("- item", "#{@a}", "<caret>"), 2), 2)
    )

    fun testEnterInAFenceAfterAnIndentedInterpolation() = assertDocumentationEnter(
        listOf("Text.", "", "```", "  #{@a} = 1<caret>", "```"),
        listOf("Text.", "", "```", "  #{@a} = 1", "  <caret>", "```")
    )

    fun testEnterInAFenceOnAnIndentedLine() = assertDocumentationEnter(
        listOf("Text.", "", "```", "  x = 1<caret>", "```"),
        listOf("Text.", "", "```", "  x = 1", "  <caret>", "```")
    )

    // The first line of a `"..."` string follows its quote, so the indent of that line of the file is not the line's
    fun testEnterAfterAFenceOpenerOnAStringsFirstLine() =
        assertStringDocumentationAsMarkdown("```<caret>", "x = 1", "```")

    fun testEnterOnADeeperLineOfAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "  ```", "    deeper<caret>", "  ```"),
        listOf("Text.", "", "* item", "", "  ```", "    deeper", "  <caret>", "  ```")
    )

    fun testEnterAfterTheOpenerOfAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "  ```<caret>", "  plain", "  ```"),
        listOf("Text.", "", "* item", "  ```", "  <caret>", "  plain", "  ```")
    )

    fun testEnterOnABlankLineOfAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "  ```", "    deeper", "  <caret>", "  ```"),
        listOf("Text.", "", "* item", "", "  ```", "    deeper", "  ", "  <caret>", "  ```")
    )

    fun testEnterAfterTheCloserOfAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "  ```", "  plain", "  ```<caret>", "", "Second."),
        listOf("Text.", "", "* item", "", "  ```", "  plain", "  ```", "  <caret>", "", "Second.")
    )

    fun testEnterInAFenceThatOpensTheDocumentation() = assertDocumentationEnter(
        listOf("```", "  deeper<caret>", "```"),
        listOf("```", "  deeper", "  <caret>", "```")
    )

    // Not in the fence, but from 2026.3 Markdown's Enter handler looks back to it
    fun testEnterOnABlankLineAfterAFence() = assertDocumentationEnter(
        listOf("Text.", "", "```", "x", "```", "<caret>", "", "Second."),
        listOf("Text.", "", "```", "x", "```", "", "<caret>", "", "Second.")
    )

    fun testEnterOnABlankLineAfterAFenceInAListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "", "  ```", "  x", "  ```", "<caret>", "", "Second."),
        listOf("Text.", "", "* item", "", "  ```", "  x", "  ```", "", "<caret>", "", "Second.")
    )

    fun testEnterInAFenceInANestedListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "  * sub", "", "    ```", "    plain<caret>", "    ```"),
        listOf("Text.", "", "* item", "  * sub", "", "    ```", "    plain", "    <caret>", "    ```")
    )

    fun testEnterOnABlankLineAfterAFenceInANestedListItem() = assertDocumentationEnter(
        listOf("Text.", "", "* item", "  * sub", "", "    ```", "    x", "    ```", "<caret>", "", "Second."),
        listOf("Text.", "", "* item", "  * sub", "", "    ```", "    x", "    ```", "", "<caret>", "", "Second.")
    )

    fun testEnterAfterTheCloserOfAFenceThatEndsTheDocumentation() = assertDocumentationEnter(
        listOf("Text.", "", "```", "x", "```<caret>"),
        listOf("Text.", "", "```", "x", "```", "<caret>")
    )

    fun testEnterOnABlankLineAfterAFenceThatEndsTheDocumentation() = assertDocumentationEnter(
        listOf("Text.", "", "```", "x", "```", "<caret>"),
        listOf("Text.", "", "```", "x", "```", "", "<caret>")
    )

    fun testEnterAtTheEndOfAnUnclosedFence() = assertDocumentationEnter(
        listOf("Text.", "", "```", "  deeper<caret>"),
        listOf("Text.", "", "```", "  deeper", "  <caret>")
    )

    // ---- Enter in a `"..."` string's documentation ----

    fun testEnterAfterAParagraphOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "more<caret>", "", "Second."
    )

    fun testEnterOnABlankLineOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "<caret>", "", "Second."
    )

    fun testEnterAfterAListItemOfStringDocumentation() = assertStringDocumentationAsMarkdown("Text.", "", "* item<caret>")

    fun testEnterAfterAListItemsSecondParagraphOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "* item", "", "  more<caret>", "", "Second."
    )

    fun testEnterInAFenceInAListItemOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "* item", "", "  ```", "    deeper<caret>", "  ```"
    )

    fun testEnterAfterTheCloserOfAFenceInAListItemOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "* item", "", "  ```", "  x", "  ```<caret>", "", "Second."
    )

    fun testEnterOnABlankLineAfterAFenceInAListItemOfStringDocumentation() = assertStringDocumentationAsMarkdown(
        "Text.", "", "* item", "", "  ```", "  x", "  ```", "<caret>", "", "Second."
    )

    // ---- Backspace and undo after Enter ----

    fun testBackspaceInAFenceRightAfterAnEnter() {
        for (indent in CLOSINGS) {
            val lines = listOf("Text.", "", "```", "  deeper<caret>", "```")
            val source = documentationSource(indented(lines, indent), indent)

            myFixture.configureByText("enter$indent.ex", source)
            myFixture.type("\n\b")

            assertEquals("closing indent $indent", dots(source), dots(myFixture.topLevelEditorText()))
        }
    }

    // The indent written over Markdown's is part of the Enter's own command
    fun testUndoAfterAnEnterInAFence() {
        val source = documentationSource(indented(listOf("Text.", "", "```", "  deeper<caret>", "```"), 2), 2)

        myFixture.configureByText("enter.ex", source)
        myFixture.type("\n")
        myFixture.performEditorAction(IdeActions.ACTION_UNDO)

        assertEquals(dots(source), dots(myFixture.topLevelEditorText()))
    }

    // ---- Enter after a list item, with Markdown writing no marker or its indent provider silent ----

    fun testEnterAfterAListItemWithSmartEnterOff() = withMarkdownSettings(smartEnter = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* item<caret>", "", "Second."),
            listOf("Text.", "", "* item", "<caret>", "", "Second.")
        )
    }

    fun testEnterInsideAListItemWithSmartEnterOff() = withMarkdownSettings(smartEnter = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* it<caret>em", "", "Second."),
            listOf("Text.", "", "* it", "<caret>em", "", "Second.")
        )
    }

    fun testEnterAfterAnEmptyListItemWithSmartEnterOff() = withMarkdownSettings(smartEnter = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* item", "* <caret>", "", "Second."),
            listOf("Text.", "", "* item", "* ", "<caret>", "", "Second.")
        )
    }

    fun testEnterAfterANestedListItemWithSmartEnterOff() = withMarkdownSettings(smartEnter = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* item", "  * sub<caret>", "", "Second."),
            listOf("Text.", "", "* item", "  * sub", "<caret>", "", "Second.")
        )
    }

    fun testEnterAfterAListItemWithoutListIndentAdjustment() = withMarkdownSettings(adjustIndentation = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* item<caret>", "", "Second."),
            listOf("Text.", "", "* item", "* <caret>", "", "Second.")
        )
    }

    fun testEnterInsideAListItemWithoutListIndentAdjustment() = withMarkdownSettings(adjustIndentation = false) {
        assertMarkdownEnter(
            listOf("Text.", "", "* it<caret>em", "", "Second."),
            listOf("Text.", "", "* it", "* <caret>em", "", "Second.")
        )
    }

    // ---- Enter on a quote's line ----

    fun testEnterAfterABlockQuoteInAListItem() = assertQuoteEnter("* item", "  > quote<caret>")

    fun testEnterAfterAnIndentedQuotesSecondLine() = assertQuoteEnter("  > a", "  > b<caret>")

    fun testEnterAfterAnIndentedQuotesLazyLine() = assertQuoteEnter("  > a", "  lazy<caret>")

    fun testEnterAfterANestedQuote() = assertQuoteEnter("  > > a", "  > > b<caret>")

    fun testEnterInAFenceInAQuote() = onBothPaths { assertQuoteEnter("  > ```", "  > x<caret>", "  > ```") }

    fun testEnterInAFenceInAListItemInAQuote() =
        onBothPaths { assertQuoteEnter("  > * a", "  >", "  >   ```", "  >   x<caret>", "  >   ```") }

    fun testEnterAfterAQuoteInAListItemsSecondParagraph() =
        assertQuoteEnter("* item", "", "  > a", "  > b<caret>")

    fun testEnterAfterALazyLineOfAQuoteInAListItem() = assertQuoteEnter("* item", "", "  > a", "  lazy<caret>")

    fun testEnterAfterAQuoteThatOpensOnAListItemsLine() = assertQuoteEnter("* > a", "  > b<caret>")

    fun testEnterAfterAListItemInAQuote() {
        val before = quoteDocumentation(listOf("  > * a<caret>"))

        assertDocumentationEnter(before, myFixture.textAfterInMarkdown("\n", before).split("\n"))
    }

    fun testEnterAfterAMoreIndentedQuoteLine() =
        assertQuoteNewLine(if (isPlatform263OrLater) "  > " else "  ", listOf("> a", "  > b<caret>"))

    // A known limit from 2026.3: the platform's Markdown reads the lazy line as an indented code block, so a heredoc's
    // new line is at the code's column. `"..."` gives what `.md` does
    fun testEnterAfterAMoreIndentedLazyLine() {
        val before = quoteDocumentation(listOf("> a", "    lazy<caret>"))

        for (indent in CLOSINGS) {
            val newLine = " ".repeat(indent + if (isPlatform263OrLater) 4 else 2)

            assertEnterKept(
                documentationSource(indented(before, indent), indent),
                documentationSource(addingLine(indented(before, indent), newLine), indent)
            )
        }

        val newLine = if (isPlatform263OrLater) "" else "    "

        assertEnterKept(
            stringDocumentationSource(before.joinToString("\n")),
            stringDocumentationSource(addingLine(before, newLine).joinToString("\n"))
        )
    }

    fun testEnterAfterAQuoteThatOpensTheDocumentation() = assertOpeningQuoteEnter("> aaaa bbbb<caret>")

    fun testEnterAfterALazyLineOfAQuoteThatOpensTheDocumentation() =
        assertOpeningQuoteEnter("> a", "lazy aaaa bbbb<caret>")

    /**
     * Enter in [quote] at closing indent 4. From 2026.3 it gives what a `.md` file gives. Before that Markdown writes no
     * `>` in documentation, and the new line is at the closing indent.
     */
    private fun assertOpeningQuoteEnter(vararg quote: String) {
        val before = quote.toList()
        val after = if (isPlatform263OrLater) {
            myFixture.textAfterInMarkdown("\n", before).split("\n")
        } else {
            addingLine(before, "")
        }

        assertEnterKept(
            documentationSource(indented(before, 4), 4),
            documentationSource(indentedInEditor(after, 4), 4)
        )
    }

    /**
     * Enter in [quote]. From 2026.3 it gives what a `.md` file gives. Before that only a `.md` file's Enter writes the
     * `>`, a known limit, and the new line is at column 2.
     */
    private fun assertQuoteEnter(vararg quote: String) {
        if (isPlatform263OrLater) {
            val before = quoteDocumentation(quote.toList())

            assertEnterInEveryHost(before, myFixture.textAfterInMarkdown("\n", before).split("\n"))
        } else {
            assertQuoteNewLine("  ", quote.toList())
        }
    }

    /** Enter in [quote] adds [newLine]. */
    private fun assertQuoteNewLine(newLine: String, quote: List<String>) {
        val before = quoteDocumentation(quote)

        assertEnterInEveryHost(before, addingLine(before, newLine))
    }

    /** [lines] with [newLine] after the caret's line, and the caret at its end. */
    private fun addingLine(lines: List<String>, newLine: String) = lines.flatMap {
        if ("<caret>" in it) listOf(it.replace("<caret>", ""), "$newLine<caret>") else listOf(it)
    }

    private fun assertEnterInEveryHost(before: List<String>, after: List<String>) {
        assertDocumentationEnter(before, after)
        assertEnterKept(
            stringDocumentationSource(before.joinToString("\n")),
            stringDocumentationSource(after.joinToString("\n"))
        )
    }

    private fun quoteDocumentation(quote: List<String>) =
        listOf("Text.", "", *quote.toTypedArray(), "", "Second.")

    fun testEnterInsideTheIndentOfAListItemsSecondLine() = assertMarkdownEnter(
        listOf("Text.", "", "* item", "  <caret>more"),
        listOf("Text.", "", "* item", "  ", "* <caret>more")
    )

    fun testEnterInsideTheIndentOfALineAfterABlankLine() = assertMarkdownEnter(
        listOf("Text.", "", "* item", "", "  <caret>more"),
        listOf("Text.", "", "* item", "", "  ", "<caret>more")
    )

    /**
     * [before] and [after] are the documentation's own lines. A line [after] adds is at the closing indent; the empty line
     * it was typed on stays empty. [wanted], the host's lines per closing indent, overrides that.
     */
    private fun assertMarkdownEnter(
        before: List<String>,
        after: List<String>,
        closings: List<Int> = CLOSINGS,
        wanted: (indent: Int) -> List<String> = { indentedInEditor(after, it) }
    ) {
        assertEquals(
            "the same Enter in a `.md` file", after.joinToString("\n"), myFixture.textAfterInMarkdown("\n", before)
        )
        assertDocumentationEnter(before, after, closings, wanted)
    }

    // A `"..."` string strips no indent, so a `.md` file of its lines is the oracle however far they are indented
    private fun assertStringDocumentationAsMarkdown(vararg lines: String) = assertNoProblems {
        for (indent in listOf(0, 2)) {
            val content = lines.mapIndexed { i, line ->
                if (i == 0 || line.isEmpty()) line else " ".repeat(indent) + line
            }
            val wanted = stringDocumentationSource(myFixture.textAfterInMarkdown("\n", content))
            val (actual, errors) = hostAfterEnter(stringDocumentationSource(content.joinToString("\n")), indent)

            errors.firstOrNull()?.let { add("indented $indent: logged $it") }
            compare("indented $indent", wanted, actual)
        }
    }

    /** Enter in [before], at each of [closings], gives the host's lines [wanted], by default [after] in an editor. */
    private fun assertDocumentationEnter(
        before: List<String>,
        after: List<String>,
        closings: List<Int> = CLOSINGS,
        wanted: (indent: Int) -> List<String> = { indentedInEditor(after, it) }
    ) {
        assertNoProblemsInEveryDocumentationHost(closings) { indent, open, run ->
            val (actual, errors) = hostAfterEnter(documentationSource(indented(before, indent), indent, open), run)

            buildList {
                errors.firstOrNull()?.let { add("logged $it") }
                compare("Enter", documentationSource(wanted(indent), indent, open), actual)
            }
        }
    }

    // ---- Enter on a fence's line, in the injected editor and on the host ----

    fun testEnterOnALineOfAFence() = assertFenceEnter(
        listOf("Text.", "", "```", "aaaa bbbb<caret>", "```"),
        listOf("Text.", "", "```", "aaaa bbbb", "<caret>", "```")
    )

    fun testEnterOnAnIndentedLineOfAFenceInAListItem() = assertFenceEnter(
        listOf("* item", "", "  ```", "  aaaa bbbb<caret>", "  ```"),
        listOf("* item", "", "  ```", "  aaaa bbbb", "  <caret>", "  ```")
    )

    private fun assertFenceEnter(before: List<String>, after: List<String>) = onBothPaths {
        assertEquals(
            "the same Enter in a `.md` file", after.joinToString("\n"), myFixture.textAfterInMarkdown("\n", before)
        )
        assertEnterInEveryHost(before, after)
    }

    /** [test] with its Enters typed into the injected editor, then performed on the host. */
    private fun onBothPaths(test: () -> Unit) {
        test()
        enterOnHost = true
        test()
    }

    // ---- Enter that the documentation's indent does not decide, kept as it is ----

    fun testEnterInACodeHeredocAtClosingIndentTwo() = assertCodeHeredocEnterKept(2)

    fun testEnterInACodeHeredocAtClosingIndentFour() = assertCodeHeredocEnterKept(4)

    // The injected template logs on this Enter, so only the host's text is compared in the next two

    fun testEnterInHeexSigilDocumentation() = assertHostKept(
        documentationSource(listOf("  <p>a</p><caret>"), 2, "~H\"\"\"", "@doc"),
        documentationSource(listOf("  <p>a</p>", "  <caret>"), 2, "~H\"\"\"", "@doc")
    )

    fun testEnterInCommentInjectedDocumentation() = assertHostKept(
        documentationSource(listOf("  <p>a</p><caret>"), 2, attribute = COMMENTED_DOC),
        documentationSource(listOf("  <p>a</p>", "  <caret>"), 2, attribute = COMMENTED_DOC)
    )

    fun testEnterAfterACodeLineOfDocumentationAtClosingIndentTwo() = assertCodeLineEnter(2, "x = 1", 4)

    fun testEnterAfterACodeLineOfDocumentationAtClosingIndentFour() = assertCodeLineEnter(4, "x = 1", 4)

    fun testEnterAfterAPromptLineOfDocumentationAtClosingIndentTwo() = assertCodeLineEnter(2, "iex> 1 + 1", 9)

    fun testEnterAfterAPromptLineOfDocumentationAtClosingIndentFour() = assertCodeLineEnter(4, "iex> 1 + 1", 9)

    private fun assertCodeLineEnter(indent: Int, line: String, column: Int) {
        val i = " ".repeat(indent)

        assertEnterKept(
            documentationSource(listOf("${i}Text.", "", "$i    $line<caret>"), indent),
            documentationSource(listOf("${i}Text.", "", "$i    $line", "${" ".repeat(indent + column)}<caret>"), indent)
        )
    }

    // The new line is at the indent of code inside `def`, whatever the closing delimiter's indent is
    private fun assertCodeHeredocEnterKept(indent: Int) {
        val i = " ".repeat(indent)

        assertEnterKept(
            functionHeredocSource("x = ", listOf("${i}text<caret>"), indent),
            functionHeredocSource("x = ", listOf("${i}text", "    <caret>"), indent)
        )
    }

    private fun assertEnterKept(before: String, after: String) {
        val (actual, errors) = hostAfterEnter(before, 0)

        assertEmpty(errors.joinToString("\n"), errors)
        assertEquals(dots(after), dots(actual))
    }

    private fun assertHostKept(before: String, after: String) {
        assertEquals(dots(after), dots(hostAfterEnter(before, 0).first))
    }

    /** The host's text with its caret after an Enter in [source], and what was logged on the way. */
    private fun hostAfterEnter(source: String, run: Int): Pair<String, List<String>> {
        val path = if (enterOnHost) "host" else "injected"

        myFixture.configureByText("enter$path$run.ex", source)
        val (_, errors) = captureLoggedErrors {
            if (enterOnHost) {
                myFixture.performOnHost(IdeActions.ACTION_EDITOR_ENTER)
            } else {
                myFixture.type("\n")
            }

            PsiDocumentManager.getInstance(project).commitAllDocuments()
        }

        return myFixture.topLevelEditorText() to errors.map { "$path: ${it.message.lineSequence().first()}" }
    }
}
