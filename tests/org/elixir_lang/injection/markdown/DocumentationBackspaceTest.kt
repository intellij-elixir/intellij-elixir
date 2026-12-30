package org.elixir_lang.injection.markdown

import com.intellij.codeInsight.editorActions.SmartBackspaceMode
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.injection.markdown.AsMarkdown.BEFORE_263
import org.elixir_lang.injection.markdown.AsMarkdown.FROM_263
import org.elixir_lang.junit.logs.expectErrors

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

    fun testBeforeANestedItemUnderAnItemAfterAnInterpolation() =
        assertBackspaceAfterAnInterpolation(listOf("* item", "  <caret>* nested", "    * deeper"))

    // At closing indent 2 the press writes the closing indent's column, so it leaves no line to move
    fun testBeforeATabIndentedItemAfterAnInterpolation() =
        assertBackspaceAfterAnInterpolation(listOf("* item", "\t<caret>* nested"), closings = listOf(4))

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

    // A `"..."` string's first line follows the quote, which Backspace deletes as in any string
    fun testOnTheFirstLine() = assertBackspace(listOf("<caret># Head", "", "Text."), inString = false)

    fun testBeforeATopLevelItem() = assertBackspace(listOf("* item", "<caret>* second"))

    fun testBeforeAnItemAfterABlankLine() = assertBackspace(listOf("Text.", "", "<caret>- one"))

    fun testBeforeAnIndentedItem() = assertBackspace(listOf("  * one", "  <caret>* two"))

    // ---- With Unindent on Backspace disabled or set to the nearest indent position ----

    // A paragraph's next line, as `lib/elixir/lib/enum.ex:10`, where a `.md` file's Backspace at column 0 deletes only
    // the line break
    fun testBeforeTextAfterTextWithoutSmartBackspace() =
        withBackspaceMode(SmartBackspaceMode.OFF) { assertBackspace(listOf("Text.", "<caret>More.")) }

    fun testBeforeTextAfterTextWithBackspaceToTheNearestIndent() =
        withBackspaceMode(SmartBackspaceMode.INDENT) { assertBackspace(listOf("Text.", "<caret>More.")) }

    fun testBeforeADeeperLineWithBackspaceToTheNearestIndent() = withBackspaceMode(SmartBackspaceMode.INDENT) {
        assertBackspaceAtEachClosing(closings = CLOSINGS + 6) { closing ->
            documentationSource(indented(listOf("Text.", "", "  <caret>More."), closing), closing) to
                documentationSource(indented(listOf("Text.", "", "<caret>More."), closing), closing)
        }
    }

    fun testBeforeAnItemAfterABlankLineWithoutSmartBackspace() =
        withBackspaceMode(SmartBackspaceMode.OFF) { assertBackspace(listOf("Text.", "", "<caret>- one")) }

    fun testOnTheFirstLineWithoutSmartBackspace() = withBackspaceMode(SmartBackspaceMode.OFF) {
        assertBackspace(listOf("<caret># Head", "", "Text."), inString = false)
    }

    // ---- With After the end of line virtual space ----

    // As `lib/iex/lib/iex.ex:24-26`'s blank line before its code, left at the closing indent by Enter, with the caret
    // placed 6 columns past its end, where Backspace only moves the caret
    fun testPastTheEndOfALineOfTheClosingIndent() = myFixture.assertAtColumn(
        listOf("Code:", "", "<caret>", "    Enum."),
        6,
        IdeActions.ACTION_EDITOR_BACKSPACE,
        ::indentedInEditor
    )

    // ---- Known limits ----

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

    // A known limit from 2026.3: the platform's Markdown reads the lazy line as an indented code block, whose line
    // Backspace joins to the one above
    fun testBeforeAQuotesLazyLinePastItsColumn() = assertBackspace(
        listOf("Text.", "", "> a", "    <caret>lazy"),
        heredoc2 = if (isPlatform263OrLater) Pinned("  Text.", "", "  > a<caret>lazy") else null,
        heredoc4 = if (isPlatform263OrLater) {
            Pinned("    Text.", "", "    > a<caret>lazy")
        } else {
            Pinned("    Text.", "", "    > a", "       <caret>lazy")
        },
        string = Pinned("Text.", "", "> a", "   <caret>lazy")
    )

    fun testBeforeAnIndentedQuotesLazyLine() = assertBackspace(
        listOf("Text.", "", "  > a", "  <caret>lazy"),
        heredoc2 = Pinned("  Text.", "", "    > a", "  <caret>lazy", asMarkdown = FROM_263),
        heredoc4 = Pinned("    Text.", "", "      > a", "     <caret>lazy"),
        string = Pinned("Text.", "", "  > a", " <caret>lazy")
    )

    // Without Markdown's list indent adjusting, a `.md` file's Backspace joins the lines from 2026.3, and documentation's
    // leaves the item at the closing indent
    fun testBeforeAnIndentedItemWithoutAdjustingListIndents() = withMarkdownSettings(adjustIndentation = false) {
        assertBackspace(
            listOf("  * one", "  <caret>* two"),
            heredoc2 = Pinned("    * one", "  <caret>* two", asMarkdown = BEFORE_263),
            heredoc4 = Pinned("      * one", "    <caret>* two", asMarkdown = BEFORE_263),
            string = Pinned("  * one", "<caret>* two", asMarkdown = BEFORE_263)
        )
    }

    // ---- Where the documentation's indent is not Markdown's ----

    fun testInTheIndentThatElixirStrips() = assertBackspaceAtEachClosing { closing ->
        val i = " ".repeat(closing)

        documentationSource(listOf("${i}Text.", "", " ".repeat(closing - 1) + "<caret> More."), closing) to
            documentationSource(listOf("${i}Text.", "$i<caret>More."), closing)
    }

    // An interpolation's lines are Elixir, whose indent the heredoc doesn't strip, so Backspace there is Elixir's: at the
    // proper indent it joins the line onto the one above with Elixir's spacing. As `timex/lib/interval/interval.ex:312-314`
    fun testBeforeAnInterpolationsEnd() = assertBackspaceAtEachClosing { closing ->
        beforeAnInterpolationsEnd(closing) to
            documentationSource(indented(listOf("Text #{", "  __MODULE__<caret>}."), closing), closing)
    }

    fun testBeforeAnInterpolationsEndWithoutSmartBackspace() = withBackspaceMode(SmartBackspaceMode.OFF) {
        assertBackspaceAtEachClosing { closing ->
            beforeAnInterpolationsEnd(closing) to beforeAnInterpolationsEnd(closing, endIndent = closing - 1)
        }
    }

    // Documentation a `# language=` comment gives another language has no Markdown, so Backspace there is that
    // language's, as #4839's EEx template
    fun testInDocumentationOfAnotherLanguageWithoutSmartBackspace() = withBackspaceMode(SmartBackspaceMode.OFF) {
        // A line left of the closing indent decodes to other text than the template's window holds
        expectErrors("#com.intellij.psi.impl.DocumentCommitThread", Regex("^Before patch")) {
            assertBackspaceAtEachClosing { closing ->
                val i = " ".repeat(closing)

                eexDocumentationSource(listOf("${i}Text.", "$i<caret>More."), closing) to
                    eexDocumentationSource(listOf("${i}Text.", " ".repeat(closing - 1) + "<caret>More."), closing)
            }
            PsiDocumentManager.getInstance(project).commitAllDocuments()
        }
    }

    fun testInACodeHeredoc() = assertBackspaceOnHost(
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n      <caret>more\n    \"\"\"\n    x\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n    <caret>more\n    \"\"\"\n    x\n  end\nend\n"
    )

    fun testWithASelection() = assertBackspaceAtEachClosing { closing ->
        val i = " ".repeat(closing)

        documentationSource(listOf("${i}Text.", "", "<selection>$i</selection>More."), closing) to
            documentationSource(listOf("${i}Text.", "", "<caret>More."), closing)
    }

    // ---- On the closing line, as `lib/elixir/lib/enum.ex:56`, which is not the documentation's Markdown ----

    fun testBeforeTheClosingDelimiterRightOfTheAttribute() =
        assertBackspaceOnHost(closingLineSource(4, caret = 4), closingLineSource(4, caret = 3))

    fun testBeforeTheClosingDelimiterWithoutSmartBackspace() = withBackspaceMode(SmartBackspaceMode.OFF) {
        assertBackspaceAtEachClosing(listOf(Path.HOST)) { closing ->
            closingLineSource(closing, caret = closing) to closingLineSource(closing, caret = closing - 1)
        }
    }

    fun testInPlainCode() = assertBackspaceOnHost(
        "defmodule T do\n  def f do\n    x = 1\n        <caret>y = 2\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = 1\n    <caret>y = 2\n  end\nend\n"
    )

    /**
     * A row that is not the `.md` file's: the documentation's [lines] as the host holds them, or the lines of a `"..."`
     * string. [asMarkdown] says when the row is the `.md` file's instead.
     */
    private class Pinned(
        vararg val lines: String,
        val asMarkdown: AsMarkdown = AsMarkdown.NEVER
    )

    private fun assertBackspace(
        lines: List<String>,
        heredoc2: Pinned? = null,
        heredoc4: Pinned? = null,
        string: Pinned? = null,
        inString: Boolean = true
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
                    addLinesLeftOfClosing(name, actual, closing)
                }

                if (!inString) continue

                val wanted = string?.takeUnless { it.asMarkdown.applies }?.lines?.joinToString("\n") ?: markdown

                compare(
                    "$path, \"...\"",
                    stringDocumentationSource(wanted),
                    afterBackspace(path, stringDocumentationSource(lines.joinToString("\n")))
                )
            }
        }
    }

    /**
     * Asserts that Backspace in documentation of [lines] with an interpolation before the first gives what a `.md` file of
     * [lines] does. The interpolation hides that line's indent, so the window holds it at column 0, and Markdown's list
     * unindent takes the lines below it further left than in the `.md` file.
     */
    private fun assertBackspaceAfterAnInterpolation(lines: List<String>, closings: List<Int> = CLOSINGS) {
        val markdown = myFixture.textAfterInMarkdown("\b", lines).split("\n")
        val after = { text: List<String> -> listOf("#{1}" + text.first()) + text.drop(1) }

        assertBackspaceAtEachClosing(closings = closings) { closing ->
            documentationSource(indented(after(lines), closing), closing) to
                documentationSource(indentedInEditor(after(markdown), closing), closing)
        }
    }

    /** Asserts that Backspace in each of [closings]' source gives its wanted text, on each of [paths]. */
    private fun assertBackspaceAtEachClosing(
        paths: List<Path> = Path.entries,
        closings: List<Int> = CLOSINGS,
        sourceAndWanted: (closing: Int) -> Pair<String, String>
    ) = assertNoProblems {
        for (closing in closings) {
            val (source, wanted) = sourceAndWanted(closing)

            for (path in paths) {
                compare("$path, closing indent $closing", wanted, afterBackspace(path, source))
            }
        }
    }

    private fun assertBackspaceOnHost(source: String, wanted: String) =
        assertEquals(dots(wanted), dots(afterBackspace(Path.HOST, source)))

    /**
     * A documentation heredoc closed at column [closing] whose one line has text, with the caret before the closing
     * delimiter, moved to column [caret].
     */
    private fun closingLineSource(closing: Int, caret: Int): String =
        documentationSource(indented(listOf("Text."), closing), closing)
            .replace("\n" + " ".repeat(closing) + "\"\"\"\n", "\n" + " ".repeat(caret) + "<caret>\"\"\"\n")

    /**
     * A documentation heredoc closed at column [closing] whose text's interpolation spans lines, with the caret before
     * its `}` at column [endIndent].
     */
    private fun beforeAnInterpolationsEnd(closing: Int, endIndent: Int = closing): String =
        documentationSource(
            indented(listOf("Text #{", "  __MODULE__"), closing) + (" ".repeat(endIndent) + "<caret>}."),
            closing
        )

    /** A `@doc` heredoc closed at column [closing] that a `# language=eex` comment makes an EEx template. */
    private fun eexDocumentationSource(lines: List<String>, closing: Int): String =
        documentationSource(lines, closing, attribute = COMMENTED_DOC)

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
