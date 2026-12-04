package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.IdeActions
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.injection.markdown.AsMarkdown.FROM_263

/**
 * Backspace in documentation's indented lines, typed into the injected editor and performed on the host. A row is what a
 * `.md` file gives, shifted by the closing indent, unless it is pinned.
 */
class DocumentationBackspaceTest : PlatformTestCase() {
    private var files = 0

    // ---- As in a `.md` file in a heredoc ----

    fun testBeforeAContinuationLine() = assertBackspace(listOf("* item", "  <caret>more"))

    fun testBeforeADeeperContinuationLine() = assertBackspace(listOf("* item", "    <caret>more"))

    fun testBeforeANestedItem() = assertBackspace(listOf("* item", "  <caret>* nested"))

    fun testOnABlankLineAfterAnItem() =
        assertBackspace(listOf("* item", "  <caret>"), string = Pinned("* item", " <caret>"))

    fun testBeforeTextAfterAList() = assertBackspace(listOf("* item", "", "  <caret>Text"))

    fun testAfterAMarker() = assertBackspace(listOf("Text.", "", "* <caret>item"))

    fun testBeforeAContinuationAfterAParagraph() = assertBackspace(listOf("Text.", "", "* item", "  <caret>more"))

    fun testBeforeADeeperLineOfAnItemsFence() =
        assertBackspace(listOf("Text.", "", "* item", "", "  ```", "    <caret>deeper", "  ```"))

    fun testBeforeALineOfAnItemsFence() =
        assertBackspace(listOf("Text.", "", "* item", "", "  ```", "  <caret>plain", "  ```"))

    fun testOnABlankLineOfAnItemsFence() = assertBackspace(listOf("* item", "", "  ```", "  text", "    <caret>", "  ```"))

    fun testBeforeALineAfterABlankLineOfAQuote() = assertBackspace(listOf("Text.", "", "> a", "", "  <caret>b"))

    fun testBeforeADeeperLineOfAQuotesFence() =
        assertBackspace(listOf("Text.", "", "  > ```", "  >     <caret>x", "  > ```"))

    // ---- Known limits ----

    // The heredoc's indent reads as the item's nesting, so the press removes it
    fun testBeforeATopLevelItem() = assertBackspace(
        listOf("* item", "<caret>* second"),
        heredoc2 = Pinned("  * item", "<caret>* second", leftOfClosing = true),
        heredoc4 = Pinned("    * item", "<caret>* second", leftOfClosing = true)
    )

    // Before 2026.3, Backspace takes a fence's line back to the indent of the line above it, and a `.md` file does not
    fun testBeforeADeeperLineOfAFence() = assertBackspace(
        listOf("Text.", "", "```", "    <caret>deeper", "```"),
        heredoc2 = Pinned("  Text.", "", "  ```", "  <caret>deeper", "  ```", asMarkdown = FROM_263),
        heredoc4 = Pinned("    Text.", "", "    ```", "    <caret>deeper", "    ```", asMarkdown = FROM_263),
        string = Pinned("Text.", "", "```", "<caret>deeper", "```", asMarkdown = FROM_263)
    )

    fun testOnABlankLineOfAFence() = assertBackspace(
        listOf("Text.", "", "```", "text", "    <caret>", "```"),
        heredoc2 = Pinned("  Text.", "", "  ```", "  text", "  <caret>", "  ```", asMarkdown = FROM_263),
        heredoc4 = Pinned("    Text.", "", "    ```", "    text", "    <caret>", "    ```", asMarkdown = FROM_263),
        string = Pinned("Text.", "", "```", "text", "<caret>", "```", asMarkdown = FROM_263)
    )

    // At closing indent 4 the platform's answer is left of the closing indent, so smart Backspace deletes one character
    // and does not reach the quote's column, which a `.md` file's does

    fun testBeforeAQuotesLazyLine() = assertBackspace(
        listOf("Text.", "", "> a", "  <caret>lazy"),
        heredoc4 = Pinned("    Text.", "", "    > a", "     <caret>lazy"),
        string = Pinned("Text.", "", "> a", " <caret>lazy")
    )

    fun testBeforeAQuotesLazyLinePastItsColumn() = assertBackspace(
        listOf("Text.", "", "> a", "    <caret>lazy"),
        heredoc4 = Pinned("    Text.", "", "    > a", "       <caret>lazy"),
        string = Pinned("Text.", "", "> a", "   <caret>lazy")
    )

    fun testBeforeAnIndentedQuotesLazyLine() = assertBackspace(
        listOf("Text.", "", "  > a", "  <caret>lazy"),
        heredoc2 = Pinned("  Text.", "", "    > a", "  <caret>lazy", asMarkdown = FROM_263),
        heredoc4 = Pinned("    Text.", "", "      > a", "     <caret>lazy"),
        string = Pinned("Text.", "", "  > a", " <caret>lazy")
    )

    // ---- Where the documentation's indent is not Markdown's ----

    fun testInTheIndentThatElixirStrips() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val plain = documentationSource(indented(listOf("Text.", "", "More."), closing), closing)
            val caret = plain.indexOf("${i}More.") + closing - 1
            val source = plain.substring(0, caret) + "<caret>" + plain.substring(caret)
            val wanted = documentationSource(listOf("${i}Text.", "$i<caret>More."), closing)

            for (path in Path.entries) {
                compare("$path, closing indent $closing", wanted, afterBackspace(path, source))
            }
        }
    }

    fun testInACodeHeredoc() = assertBackspaceOnHost(
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n      <caret>more\n    \"\"\"\n    x\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n    <caret>more\n    \"\"\"\n    x\n  end\nend\n"
    )

    fun testInPlainCode() = assertBackspaceOnHost(
        "defmodule T do\n  def f do\n    x = 1\n        <caret>y = 2\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = 1\n    <caret>y = 2\n  end\nend\n"
    )

    private enum class Path { INJECTED, HOST }

    /**
     * A row that is not the `.md` file's: the documentation's [lines] as the host holds them, or the lines of a `"..."`
     * string. [asMarkdown] says when the row is the `.md` file's instead.
     */
    private class Pinned(
        vararg val lines: String,
        val leftOfClosing: Boolean = false,
        val asMarkdown: AsMarkdown = AsMarkdown.NEVER
    )

    private fun assertBackspace(
        lines: List<String>,
        heredoc2: Pinned? = null,
        heredoc4: Pinned? = null,
        string: Pinned? = null
    ) {
        val markdown = myFixture.textAfterInMarkdown("\b", lines)

        assertNoProblems {
            for (path in Path.entries) {
                for ((closing, pinned) in CLOSINGS.zip(listOf(heredoc2, heredoc4))) {
                    val name = "$path, closing indent $closing"
                    val wanted = pinned?.takeUnless { it.asMarkdown.applies }?.lines?.toList()
                        ?: indentedInEditor(markdown.split("\n"), closing)
                    val actual = afterBackspace(path, documentationSource(indented(lines, closing), closing))

                    compare(name, documentationSource(wanted, closing), actual)

                    if (pinned?.leftOfClosing != true) {
                        addLinesLeftOfClosing(name, actual, closing)
                    }
                }

                val wanted = string?.takeUnless { it.asMarkdown.applies }?.lines?.joinToString("\n") ?: markdown

                compare(
                    "$path, \"...\"",
                    stringDocumentationSource(wanted),
                    afterBackspace(path, stringDocumentationSource(lines.joinToString("\n")))
                )
            }
        }
    }

    private fun assertBackspaceOnHost(source: String, wanted: String) =
        assertEquals(dots(wanted), dots(afterBackspace(Path.HOST, source)))

    /** The host's text and caret after a Backspace in [source]. */
    private fun afterBackspace(path: Path, source: String): String {
        myFixture.configureByText("backspace${++files}.ex", source)

        when (path) {
            Path.INJECTED -> myFixture.type('\b')
            Path.HOST -> myFixture.performOnHost(IdeActions.ACTION_EDITOR_BACKSPACE)
        }

        return myFixture.topLevelEditorText()
    }
}
