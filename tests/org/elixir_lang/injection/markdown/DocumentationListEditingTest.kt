package org.elixir_lang.injection.markdown

import org.elixir_lang.PlatformTestCase

/**
 * Backspace, Tab, Shift+Tab and auto-wrap in documentation, whose Markdown editing handlers read the injected file's
 * columns.
 */
class DocumentationListEditingTest : PlatformTestCase() {
    // ---- As in a `.md` file ----

    fun testBackspaceBeforeAContinuationLine() = assertAsMarkdown(BACKSPACE, "* item", "  <caret>more")

    fun testBackspaceBeforeADeeperContinuationLine() = assertAsMarkdown(BACKSPACE, "* item", "    <caret>more")

    fun testBackspaceBeforeANestedItem() = assertAsMarkdown(BACKSPACE, "* item", "  <caret>* nested")

    fun testBackspaceOnABlankLineAfterAnItem() = assertAsMarkdown(BACKSPACE, "* item", "  <caret>")

    fun testBackspaceBeforeTextAfterAList() = assertAsMarkdown(BACKSPACE, "* item", "", "  <caret>Text")

    fun testBackspaceAfterAMarker() = assertAsMarkdown(BACKSPACE, "Text.", "", "* <caret>item")

    fun testBackspaceBeforeAContinuationAfterAParagraph() =
        assertAsMarkdown(BACKSPACE, "Text.", "", "* item", "  <caret>more")

    fun testBackspaceBeforeADeeperLineOfAnItemsFence() =
        assertAsMarkdown(BACKSPACE, "Text.", "", "* item", "", "  ```", "    <caret>deeper", "  ```")

    fun testBackspaceBeforeALineOfAnItemsFence() =
        assertAsMarkdown(BACKSPACE, "Text.", "", "* item", "", "  ```", "  <caret>plain", "  ```")

    fun testBackspaceOnABlankLineOfAnItemsFence() =
        assertAsMarkdown(BACKSPACE, "* item", "", "  ```", "  text", "    <caret>", "  ```")

    fun testTabOnAnItem() = assertAsMarkdown("\t", "* item", "* <caret>second")

    // ---- Known limits: what documentation does, and what the `.md` file does ----

    // The heredoc's indent reads as the item's nesting, so the first press removes it and a second one joins the lines
    fun testBackspaceBeforeATopLevelItem() {
        val lines = listOf("* item", "<caret>* second")
        val joined = "* item<caret>* second"

        assertKnownLimit(BACKSPACE, lines, documentation = "  * item\n<caret>* second", markdown = joined)
        assertEquals(indentedLines(joined), afterInDocumentation(BACKSPACE + BACKSPACE, lines))
    }

    fun testShiftTabOnATopLevelItem() = assertKnownLimit(
        SHIFT_TAB,
        listOf("* item", "* <caret>second"),
        documentation = "  * item\n* <caret>second",
        markdown = "* item\n* <caret>second"
    )

    // In a fence, Backspace takes a documentation line back to the indent of the line above, which the line indent
    // provider answers. What a `.md` file does differs between platform versions
    fun testBackspaceBeforeADeeperLineOfAFence() = assertEquals(
        "  Text.\n\n  ```\n  <caret>deeper\n  ```",
        afterInDocumentation(BACKSPACE, listOf("Text.", "", "```", "    <caret>deeper", "```"))
    )

    fun testBackspaceOnABlankLineOfAFence() = assertEquals(
        "  Text.\n\n  ```\n  text\n  <caret>\n  ```",
        afterInDocumentation(BACKSPACE, listOf("Text.", "", "```", "text", "    <caret>", "```"))
    )

    // The platform places the caret after a wrap as if the wrapped line's indent were not there. From 2026.3 its
    // auto-wrap leaves one more word on the first line, in a `.md` file too
    fun testAutoWrapInAnItem() = assertAutoWrapLimit(
        listOf("Text.", "", "* item aaaa bbbb<caret>", "", "Second."),
        margin = 18,
        before263 = Limit(
            documentation = "  Text.\n\n  * item aaaa \n  bbbbdd<caret> dd\n\n  Second.",
            markdown = "Text.\n\n* item aaaa \n  bbbb dddd<caret>\n\nSecond."
        ),
        from263 = Limit(
            documentation = "  Text.\n\n  * item aaaa bbbb \n dd<caret> dd\n\n  Second.",
            markdown = "Text.\n\n* item aaaa bbbb \n  dddd<caret>\n\nSecond."
        )
    )

    fun testAutoWrapInANestedItem() = assertAutoWrapLimit(
        listOf("* item", "  * aaaa bbbb<caret>", "", "Second."),
        margin = 14,
        before263 = Limit(
            documentation = "  * item\n    * aaaa \nbbbb ddd<caret>d\n\n  Second.",
            markdown = "* item\n  * aaaa \n    bbbb dddd<caret>\n\nSecond."
        ),
        from263 = Limit(
            documentation = "  * item\n    * aaaa bbbb \nddd<caret>d\n\n  Second.",
            markdown = "* item\n  * aaaa bbbb \n    dddd<caret>\n\nSecond."
        )
    )

    fun testAutoWrapInAParagraph() = assertAutoWrapLimit(
        listOf("Text aaaa bbbb<caret>", "", "Second."),
        margin = 15,
        before263 = Limit(
            documentation = "  Text aaaa \n  bbbddd<caret>b d\n\n  Second.",
            markdown = "Text aaaa \nbbbb dddd<caret>\n\nSecond."
        ),
        from263 = Limit(
            documentation = "  Text aaaa bbbb \nddd<caret>  d\n\n  Second.",
            markdown = "Text aaaa bbbb \ndddd<caret>\n\nSecond."
        )
    )

    fun testAutoWrapInAnItemsFence() = assertAutoWrapLimit(
        listOf("* item", "", "  ```", "  aaaa bbbb<caret>", "  ```"),
        margin = 12,
        before263 = Limit(
            documentation = "  * item\n\n    ```\n    aaaa \n    bddd<caret>bbb d\n    ```",
            markdown = "* item\n\n  ```\n  aaaa \n  bbbb dddd<caret>\n  ```"
        ),
        from263 = Limit(
            documentation = "  * item\n\n    ```\n    aaaa bbbb \nddd<caret>    d\n    ```",
            markdown = "* item\n\n  ```\n  aaaa bbbb \n  dddd<caret>\n  ```"
        )
    )

    private fun assertAsMarkdown(typed: String, vararg lines: String) {
        for (closing in listOf(2, 4)) {
            val expected = indentedLines(myFixture.textAfterInMarkdown(typed, lines.toList()), closing)

            assertEquals("closing indent $closing", expected, afterInDocumentation(typed, lines.toList(), closing))
        }
    }

    /** [documentation] is written as the heredoc's lines, at closing indent 2; [markdown] as the `.md` file's. */
    private fun assertKnownLimit(
        typed: String,
        lines: List<String>,
        documentation: String,
        markdown: String,
        margin: Int? = null
    ) {
        assertEquals("the `.md` file", markdown, myFixture.textAfterInMarkdown(typed, lines, margin))
        assertEquals("documentation", documentation, afterInDocumentation(typed, lines, margin = margin?.plus(2)))
    }

    private class Limit(val documentation: String, val markdown: String)

    private fun assertAutoWrapLimit(lines: List<String>, margin: Int, before263: Limit, from263: Limit) {
        val limit = if (isPlatform263OrLater) from263 else before263

        assertKnownLimit(" dddd", lines, limit.documentation, limit.markdown, margin)
    }

    /** The editor's [text] at [indent]. */
    private fun indentedLines(text: String, indent: Int = 2): String =
        indentedInEditor(text.split("\n"), indent).joinToString("\n")

    private fun afterInDocumentation(typed: String, lines: List<String>, closing: Int = 2, margin: Int? = null): String {
        val source = documentationSource(indented(lines, closing), closing)
        val all = myFixture.textAfter(typed, margin) { myFixture.configureByText("list.ex", source) }.split("\n")

        return all.subList(2, all.indexOfLast { it == " ".repeat(closing) + "\"\"\"" }).joinToString("\n")
    }

    private companion object {
        const val BACKSPACE = "\b"
    }
}
