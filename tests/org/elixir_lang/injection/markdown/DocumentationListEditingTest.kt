package org.elixir_lang.injection.markdown

import org.elixir_lang.PlatformTestCase

/** Backspace and Tab in documentation, whose Markdown editing handlers read the injected file's columns. */
class DocumentationListEditingTest : PlatformTestCase() {
    // ---- As in a `.md` file ----

    fun testTabOnAnItem() = assertAsMarkdown("\t", "* item", "* <caret>second")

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

    private fun assertAsMarkdown(typed: String, vararg lines: String) {
        val source = lines.toList()
        val markdown = myFixture.textAfterInMarkdown(typed, source).split("\n")

        for (closing in CLOSINGS) {
            val expected = indentedInEditor(markdown, closing).joinToString("\n")

            assertEquals("closing indent $closing", expected, afterInDocumentation(typed, source, closing))
        }
    }

    private fun afterInDocumentation(typed: String, lines: List<String>, closing: Int = 2): String {
        val source = documentationSource(indented(lines, closing), closing)
        val all = myFixture.textAfter(typed) { myFixture.configureByText("list.ex", source) }.split("\n")

        return all.subList(2, all.indexOfLast { it == " ".repeat(closing) + "\"\"\"" }).joinToString("\n")
    }

    private companion object {
        const val BACKSPACE = "\b"
    }
}
