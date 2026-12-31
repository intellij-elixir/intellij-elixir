package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.impl.EditorImpl
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.injection.textThenClose

/**
 * New lines the platform places, from gestures on the host editor, in documentation and around it.
 *
 * A row that is not what the same gesture gives in a `.md` file is pinned, for one of these reasons:
 * - from 2026.3, host auto-wrap moves one more word than a `.md` file's (IJPL-246382);
 * - Markdown's Enter handlers don't act on the host editor's Elixir file, so no list marker, content column or `>`;
 * - before 2026.3, Markdown writes no `>` in documentation;
 * - from 2026.3, a `.md` file's Split Line no longer continues a list (IJPL-245212);
 * - from 2026.3, a quote has no lazy continuation (IJPL-256841);
 * - Split Line keeps the indent on the blank line it makes, which a `.md` file leaves empty;
 * - a `"..."` string strips no indent, so the formatter's indent stands.
 */
class DocumentationHostTypingTest : PlatformTestCase() {
    private var files = 0

    // ---- Auto-wrap, Start New Line and Split Line on a documentation line ----

    fun testTheDocumentationsFirstParagraphLine() = assertGestures(
        listOf("Text aaaa bbbb<caret>", "", "Second."),
        margin = 15,
        wrap = Row(heredoc = 0, string = 2, heredocAsMarkdown = AsMarkdown.BEFORE_263),
        startNewLine = Row(heredoc = 0, string = 2, heredocAsMarkdown = AsMarkdown.ALWAYS),
        splitLine = Row(heredoc = 0, string = 2)
    )

    fun testALaterParagraphLine() = assertGestures(
        listOf("Text.", "", "Para aaaa bbbb<caret>", "", "Second."),
        wrap = Row(heredoc = 0, string = 0, asMarkdown = AsMarkdown.BEFORE_263),
        startNewLine = Row(heredoc = 0, string = 0, asMarkdown = AsMarkdown.ALWAYS),
        splitLine = Row(heredoc = 0, string = 0, stringAsMarkdown = AsMarkdown.ALWAYS)
    )

    fun testAListItemAfterAParagraph() = assertGestures(
        listOf("Text.", "", "* item aaaa bbbb<caret>", "", "Second."),
        margin = 18,
        wrap = Row(heredoc = 0, string = 0),
        startNewLine = Row(heredoc = 0, string = 0),
        splitLine = Row(heredoc = 0, string = 0, stringAsMarkdown = AsMarkdown.FROM_263)
    )

    fun testANestedListItem() = assertGestures(
        listOf("* item", "  * aaaa bbbb<caret>", "", "Second."),
        margin = 14,
        wrap = Row(heredoc = 2, string = 2),
        startNewLine = Row(heredoc = 2, string = 2),
        splitLine = Row(heredoc = 2, string = 2)
    )

    fun testAListItemsContinuationLine() = assertGestures(
        listOf("* item", "  aaaa bbbb cc<caret>"),
        wrap = Row(heredoc = 2, string = 2, asMarkdown = AsMarkdown.BEFORE_263),
        startNewLine = Row(heredoc = 0, string = 2),
        splitLine = Row(heredoc = 0, string = 0, stringAsMarkdown = AsMarkdown.FROM_263)
    )

    fun testALineOfAFence() = assertGestures(
        listOf("Text.", "", "```", "aaaa bbbb<caret>", "```"),
        wrap = Row(heredoc = 0, string = 0, asMarkdown = AsMarkdown.BEFORE_263),
        startNewLine = Row(heredoc = 0, string = 0, asMarkdown = AsMarkdown.ALWAYS),
        splitLine = Row(heredoc = 0, string = 0, stringAsMarkdown = AsMarkdown.ALWAYS)
    )

    fun testALineOfAFenceInAListItem() = assertGestures(
        listOf("* item", "", "  ```", "  aaaa bbbb<caret>", "  ```"),
        margin = 12,
        wrap = Row(heredoc = 2, string = 2, asMarkdown = AsMarkdown.BEFORE_263),
        startNewLine = Row(heredoc = 2, string = 2, asMarkdown = AsMarkdown.ALWAYS),
        splitLine = Row(heredoc = 2, string = 2, asMarkdown = AsMarkdown.ALWAYS)
    )

    fun testABlockQuoteLine() = assertGestures(
        listOf("> aaaa bbbb<caret>"),
        wrap = Row(heredoc = 0, string = 2),
        startNewLine = Row(heredoc = 0, string = 2),
        splitLine = Row(heredoc = 0, string = 0)
    )

    fun testAQuotesLazyLine() = assertGestures(
        listOf("> a", "lazy aaaa bbbb<caret>"),
        wrap = Row(heredoc = 0, string = 0),
        startNewLine = Row(heredoc = 0, string = 2, heredocAsMarkdown = AsMarkdown.FROM_263),
        splitLine = Row(heredoc = 0, string = 0, stringAsMarkdown = AsMarkdown.FROM_263)
    )

    // A known limit from 2026.3: the platform's Markdown reads the lazy line as an indented code block, so a new line
    // after it is at the code's column
    fun testAQuotesLazyLinePastItsColumn() = assertGestures(
        listOf("> a", "    lazy aaaa bbbb<caret>"),
        wrap = Row(heredoc = 4, string = 4),
        startNewLine = Row(heredoc = if (isPlatform263OrLater) 4 else 0, string = 2),
        splitLine = Row(heredoc = if (isPlatform263OrLater) 4 else 0, string = 0, stringAsMarkdown = AsMarkdown.FROM_263)
    )

    fun testABlockQuoteInAListItem() = assertGestures(
        listOf("* item", "  > aaaa bbbb<caret>"),
        wrap = Row(heredoc = 2, string = 2),
        startNewLine = Row(heredoc = 0, string = 2),
        splitLine = Row(heredoc = 0, string = 0)
    )

    // ---- A line holding less than the platform's indent ----

    // A known limit at closing indent 4 in the rows below: the platform's indent, column 2, is left of the closing one,
    // and deeper than what the line would keep

    fun testNewLinesAfterAQuoteLeftOfTheClosingIndent() = assertNoProblems {
        val line = "> aaaaaaaa bbbb"
        val before = belowAParagraph("$line<caret>")

        row(Gesture.ENTER, before, belowAParagraph(line, "  $enterQuoteMarker<caret>"))
        row(Gesture.START_NEW_LINE, before, belowAParagraph(line, "  <caret>"))
        row(Gesture.SPLIT_LINE, before, belowAParagraph("$line<caret>", "  "))
        row(Gesture.AUTO_WRAP, before, belowAParagraph("> aaaaaaaa ", "  bbbb dddd<caret>"))
    }

    fun testNewLinesAfterAParagraphLineLeftOfTheClosingIndent() = assertNoProblems {
        val line = "aaaaaaaa bbbb"
        val before = belowAParagraph("$line<caret>")

        row(Gesture.START_NEW_LINE, before, belowAParagraph(line, "  <caret>"))
        row(Gesture.SPLIT_LINE, before, belowAParagraph("$line<caret>", "  "))
        row(Gesture.AUTO_WRAP, before, belowAParagraph("aaaaaaaa ", "  bbbb dddd<caret>"))
    }

    // The injected line after an interpolation that opens the documentation does not hold the host line's indent
    fun testEnterAfterAnInterpolationThatOpensTheDocumentation() = assertNoProblems {
        row(
            Gesture.ENTER,
            listOf("    #{x} > aaaa bbbb<caret>"),
            listOf("    #{x} > aaaa bbbb", "  $enterQuoteMarker<caret>")
        )
        row(Gesture.ENTER, listOf("    #{x}<caret>> q"), listOf("    #{x}", "  $enterQuoteMarker<caret>> q"))

        // From 2026.3 Markdown's Enter handler adds the fence's prefix, which `DocumentationFenceEnterHandler` trims
        val fenceIndent = if (isPlatform263OrLater) "    " else "  "

        row(
            Gesture.ENTER,
            listOf("    #{x}<caret>> ```", "    > x", "    > ```"),
            listOf("    #{x}", "$fenceIndent<caret>> ```", "    > x", "    > ```")
        )
    }

    // ---- The heredoc's edges, and a code block ----

    // The line after the closing delimiter is not documentation, so it is at the attribute's column
    fun testEnterAfterTheClosingDelimiter() = assertEdge { plain ->
        val at = plain.lastIndexOf("\"\"\"\n") + 3

        plain.substring(0, at) + "<caret>" + plain.substring(at)
    }

    // A known limit at closing indent 4: Enter copies the opening line's indent, which is left of the closing one
    fun testEnterAfterTheOpeningDelimiter() = assertEdge { plain -> plain.replaceFirst("\"\"\"\n", "\"\"\"<caret>\n") }

    fun testEnterOnACodeBlocksSecondLine() = assertNoProblems {
        for (closing in CLOSINGS) {
            val source = documentationSource(indented(CODE_BLOCK, closing), closing)
            val i = " ".repeat(closing)
            val wanted = documentationSource(
                listOf("${i}Text.", "", "$i    x = 1", "$i    y = 2", "$i    <caret>", "", "${i}Second."),
                closing
            )

            compare("closing indent $closing", wanted, afterOnHost(Gesture.ENTER, source))
        }
    }

    // Enter in a code block writes its column without the heredoc's and the code block's indent, so these rows hold
    // the new line only to the closing indent
    fun testEnterOnAnOverIndentedCodeBlockLine() = assertNoProblems {
        val rows = listOf(
            listOf("    def f do", "      :ok", "          <caret>end") to CLOSINGS,
            listOf("    if x do", "      1", "        end<caret>") to listOf(4),
            listOf("* item", "", "      x = 1", "          y)<caret>") to listOf(4)
        )

        for ((lines, closings) in rows) {
            for (closing in closings) {
                val documentation = listOf("Text.", "") + lines + listOf("", "Second.")
                val source = documentationSource(indented(documentation, closing), closing)
                val actual = afterOnHost(Gesture.ENTER, source)
                val name = "closing indent $closing, ${lines.last()}"

                compare(
                    "$name, without spaces",
                    source.replace("<caret>", "\n<caret>").replace(" ", ""),
                    actual.replace(" ", "")
                )
                addLinesLeftOfClosing(name, actual, closing)
            }
        }
    }

    // The wrapped `2` is a continuation of `y =`, so it is indented past the code's column
    fun testAutoWrapOnACodeBlocksSecondLine() = assertNoProblems {
        for (closing in CLOSINGS) {
            val source = documentationSource(indented(CODE_BLOCK, closing), closing)
            val i = " ".repeat(closing)
            val wanted = documentationSource(
                listOf(
                    "${i}Text.", "", "$i    x = 1", "$i    y =", "$i      2", "$i    dddd<caret>", "", "${i}Second."
                ),
                closing
            )
            val margin = "    y = 2".length + 1 + closing

            compare("closing indent $closing", wanted, afterOnHost(Gesture.AUTO_WRAP, source, margin))
        }
    }

    // A paragraph split before a space keeps that space after the copied indent
    fun testSplittingAParagraphLineBeforeASpace() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val wrap = documentationSource(listOf("${i}Text.", "", "${i}Para aaaa x = 2<caret>"), closing)
            val wrapped = documentationSource(listOf("${i}Text.", "", "${i}Para aaaa x =", "$i 2 dddd<caret>"), closing)
            val split = documentationSource(listOf("${i}Text.", "", "${i}Para aaaa<caret> bbbb"), closing)
            val splitLines = documentationSource(listOf("${i}Text.", "", "${i}Para aaaa<caret>", "$i bbbb"), closing)
            val margin = "Para aaaa x = 2".length + 1 + closing

            compare("auto-wrap, closing indent $closing", wrapped, afterOnHost(Gesture.AUTO_WRAP, wrap, margin))
            compare("Split Line, closing indent $closing", splitLines, afterOnHost(Gesture.SPLIT_LINE, split))
        }
    }

    // ---- Code, which documentation's indent does not reach ----

    fun testNewLinesInCode() = assertCodeKept(
        "defmodule T do\n  def f do\n    x = foo(aaaa, bbbb<caret>)\n  end\nend\n",
        enter = "defmodule T do\n  def f do\n    x = foo(aaaa, bbbb\n    <caret>)\n  end\nend\n",
        startNewLine = "defmodule T do\n  def f do\n    x = foo(aaaa, bbbb)\n    <caret>\n  end\nend\n",
        wrap = "defmodule T do\n  def f do\n    x = foo(aaaa, \n      bbbb dddd<caret>)\n  end\nend\n"
    )

    fun testNewLinesInACodeHeredocAtClosingIndentTwo() = assertCodeHeredocKept(2)

    fun testNewLinesInACodeHeredocAtClosingIndentFour() = assertCodeHeredocKept(4)

    fun testNewLinesInAMultiLineStringThatIsNotDocumentation() = assertCodeKept(
        "defmodule T do\n  @usage \"first\n    aaaa bbbb<caret>\n    \"\nend\n",
        enter = "defmodule T do\n  @usage \"first\n    aaaa bbbb\n    <caret>\n    \"\nend\n",
        startNewLine = "defmodule T do\n  @usage \"first\n    aaaa bbbb\n    <caret>\n    \"\nend\n",
        wrap = "defmodule T do\n  @usage \"first\n    aaaa \n    bbbb dddd<caret>\n    \"\nend\n"
    )

    fun testNewLinesInHeexSigilDocumentation() = assertCodeKept(
        documentationSource(listOf("    <p>aaaa bbbb</p><caret>"), 4, "~H\"\"\"", "@doc"),
        enter = documentationSource(listOf("    <p>aaaa bbbb</p>", "    <caret>"), 4, "~H\"\"\"", "@doc"),
        startNewLine = documentationSource(listOf("    <p>aaaa bbbb</p>", "    <caret>"), 4, "~H\"\"\"", "@doc"),
        wrap = documentationSource(listOf("    <p>aaaa ", "    bbbb</p> dddd<caret>"), 4, "~H\"\"\"", "@doc")
    )

    fun testEnterInAnInterpolationOfDocumentation() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val source = documentationSource(listOf("${i}Text.", "", "$i#{<caret>}"), closing)
            val wanted = documentationSource(listOf("${i}Text.", "", "$i#{", "$i<caret>", "$i}"), closing)

            compare("closing indent $closing", wanted, afterOnHost(Gesture.ENTER, source))
        }
    }

    // A line inside an interpolation is Elixir's, whose indent the heredoc doesn't strip, as
    // `timex/lib/interval/interval.ex:312-314`
    fun testEnterOnALineInsideAnInterpolationOfDocumentation() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val source = documentationSource(listOf("${i}Text #{", "$i  __MODULE__<caret>", "$i}."), closing)
            val wanted = documentationSource(listOf("${i}Text #{", "$i  __MODULE__", "$i  <caret>", "$i}."), closing)

            compare("closing indent $closing", wanted, afterOnHost(Gesture.ENTER, source))
        }
    }

    // A code line's interpolation is Elixir's too
    fun testANewLineInAnInterpolationOfACodeLine() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val source = documentationSource(listOf("$i    foo(#{", "$i  a<caret>", "$i})"), closing)
            val wanted = documentationSource(listOf("$i    foo(#{", "$i  a", "$i  <caret>", "$i})"), closing)

            for (gesture in listOf(Gesture.ENTER, Gesture.START_NEW_LINE)) {
                compare("$gesture, closing indent $closing", wanted, afterOnHost(gesture, source))
            }
        }
    }

    // Markdown reads the text after the interpolation as the code line's
    fun testEnterAfterAnInterpolationThatEndsInACodeLine() = assertNoProblems {
        for (closing in CLOSINGS) {
            val i = " ".repeat(closing)
            val lines = listOf("$i    foo(#{", "$i  a")
            myFixture.configureByText("window${++files}.ex", documentationSource(lines + "$i}) b<caret>", closing))
            myFixture.type('\n')

            compare(
                "closing indent $closing",
                documentationSource(lines + listOf("$i}) b", "$i    ▮"), closing),
                myFixture.textThenClose()
            )
        }
    }

    // ---- Enter between braces in documentation's code, kept as it is ----

    fun testEnterBetweenBracesInAFence() = assertBracesKept(
        listOf("Text.", "", "```elixir", "x = %{<caret>}", "```")
    ) { i -> listOf("${i}Text.", "", "$i```elixir", "${i}x = %{", "$i<caret>}", "$i```") }

    // A known limit before 2026.3: the `}` is at column 2, left of closing indent 4, as it is placed by a formatter call
    // that asks no line indent provider
    fun testEnterBetweenBracesInACodeBlock() = assertBracesKept(listOf("Text.", "", "    x = %{<caret>}")) { i ->
        if (isPlatform263OrLater) {
            listOf("${i}Text.", "", "$i    x = %{", "$i      <caret>", "$i    }")
        } else {
            listOf("${i}Text.", "", "$i    x = %{", "$i    <caret>", "  }")
        }
    }

    fun testEnterBetweenBracketsInAFenceInAListItem() = assertBracesKept(
        listOf("* item", "", "  ```elixir", "  x = [<caret>]", "  ```")
    ) { i -> listOf("$i* item", "", "$i  ```elixir", "$i  x = [", "$i  <caret>]", "$i  ```") }

    private enum class Gesture { ENTER, AUTO_WRAP, START_NEW_LINE, SPLIT_LINE }

    /**
     * Where a gesture's new line is: [heredoc] columns past the closing indent, and at column [string] in a `"..."`
     * string. [heredocAsMarkdown] and [stringAsMarkdown], both [asMarkdown] unless given, say when the row is compared
     * with the `.md` file instead.
     */
    private class Row(
        val heredoc: Int,
        val string: Int,
        asMarkdown: AsMarkdown = AsMarkdown.NEVER,
        val heredocAsMarkdown: AsMarkdown = asMarkdown,
        val stringAsMarkdown: AsMarkdown = asMarkdown
    )

    /**
     * Each gesture at the end of the caret's line of [lines], in heredocs closed at columns 2 and 4 and in a `"..."`
     * string. [margin] is the `.md` file's auto-wrap margin.
     */
    private fun assertGestures(
        lines: List<String>,
        margin: Int = marginPastCaret(lines),
        wrap: Row,
        startNewLine: Row,
        splitLine: Row
    ) = assertNoProblems {
        val rows =
            listOf(Gesture.AUTO_WRAP to wrap, Gesture.START_NEW_LINE to startNewLine, Gesture.SPLIT_LINE to splitLine)

        for ((gesture, row) in rows) {
            val wrapMargin = margin.takeIf { gesture == Gesture.AUTO_WRAP }
            val markdown by lazy { afterInMarkdown(gesture, lines, wrapMargin) }

            for (closing in CLOSINGS) {
                val source = documentationSource(indented(lines, closing), closing)
                val wanted = if (row.heredocAsMarkdown.applies) {
                    documentationSource(indentedInEditor(markdown.split("\n"), closing), closing)
                } else {
                    documentationSource(pinned(gesture, indented(lines, closing), closing + row.heredoc), closing)
                }
                val actual = afterOnHost(gesture, source, wrapMargin?.plus(closing))
                val name = "$gesture, closing indent $closing"

                compare(name, wanted, actual)
                addLinesLeftOfClosing(name, actual, closing)
            }

            val source = stringDocumentationSource(lines.joinToString("\n"))
            val wanted = when {
                row.stringAsMarkdown.applies -> stringDocumentationSource(markdown)
                // Start New Line on the string's last line puts the new line after the closing quote
                gesture == Gesture.START_NEW_LINE && "<caret>" in lines.last() -> stringDocumentationSource(
                    lines.joinToString("\n").replace("<caret>", "")
                ).replace("\"\n\n", "\"\n${" ".repeat(row.string)}<caret>\n\n")

                else -> stringDocumentationSource(pinned(gesture, lines, row.string).joinToString("\n"))
            }
            // The first line of the string is after `  @moduledoc "`
            val shift = if ("<caret>" in lines.first()) "  @moduledoc \"".length else 0

            compare("$gesture, \"...\"", wanted, afterOnHost(gesture, source, wrapMargin?.plus(shift)))
        }
    }

    /** [lines] after [gesture] on the caret's line, with the new line at column [column]. */
    private fun pinned(gesture: Gesture, lines: List<String>, column: Int): List<String> = lines.flatMap { line ->
        if ("<caret>" !in line) return@flatMap listOf(line)

        val i = " ".repeat(column)
        val text = line.removeSuffix("<caret>")

        when (gesture) {
            // The wrap moves the line's last word, and `dddd` is typed after it
            Gesture.AUTO_WRAP -> listOf(
                text.substringBeforeLast(' ') + " ",
                "$i${text.substringAfterLast(' ')} dddd<caret>"
            )

            Gesture.START_NEW_LINE -> listOf(text, "$i<caret>")
            Gesture.SPLIT_LINE -> listOf(line, i)
            Gesture.ENTER -> error("No row pins Enter this way")
        }
    }

    /** Enter and Start New Line where [at] puts the caret in a heredoc leave the new line at column 2. */
    private fun assertEdge(at: (String) -> String) = assertNoProblems {
        for (closing in CLOSINGS) {
            val source = at(documentationSource(indented(listOf("Text.", "", "Second."), closing), closing))

            for (gesture in listOf(Gesture.ENTER, Gesture.START_NEW_LINE)) {
                compare(
                    "$gesture, closing indent $closing",
                    source.replace("<caret>", "\n  <caret>"),
                    afterOnHost(gesture, source)
                )
            }
        }
    }

    /** The quote marker Enter writes: from 2026.3 Markdown's Enter handler continues a quote with its `>`. */
    private val enterQuoteMarker: String
        get() = if (isPlatform263OrLater) "> " else ""

    /** The lines of documentation closed at column 4 where [lines] follow a paragraph and a blank line. */
    private fun belowAParagraph(vararg lines: String) = listOf("    Text.", "", *lines)

    /** [gesture] at the caret of [lines], in documentation closed at column 4, leaves [wanted]. */
    private fun MutableList<String>.row(gesture: Gesture, lines: List<String>, wanted: List<String>) {
        val margin = marginPastCaret(lines)
        val source = { text: List<String> -> documentationSource(text + listOf("", "    Second."), 4) }
        val actual = afterOnHost(gesture, source(lines), margin.takeIf { gesture == Gesture.AUTO_WRAP })

        compare("$gesture, ${lines.single { "<caret>" in it }}", source(wanted), actual)
    }

    private fun assertCodeHeredocKept(closing: Int) {
        val i = " ".repeat(closing)

        assertCodeKept(
            functionHeredocSource("x = ", listOf("${i}aaaa bbbb<caret>"), closing),
            enter = functionHeredocSource("x = ", listOf("${i}aaaa bbbb", "    <caret>"), closing),
            startNewLine = functionHeredocSource("x = ", listOf("${i}aaaa bbbb", "    <caret>"), closing),
            wrap = functionHeredocSource("x = ", listOf("${i}aaaa ", "${i}bbbb dddd<caret>"), closing)
        )
    }

    /** Enter, Start New Line and auto-wrap in [source], whose auto-wrap margin is one past the caret's line. */
    private fun assertCodeKept(source: String, enter: String, startNewLine: String, wrap: String) = assertNoProblems {
        compare("Enter", enter, afterOnHost(Gesture.ENTER, source))
        compare("Start New Line", startNewLine, afterOnHost(Gesture.START_NEW_LINE, source))
        compare("auto-wrap", wrap, afterOnHost(Gesture.AUTO_WRAP, source, marginPastCaret(source.split("\n"))))
    }

    /** The auto-wrap margin one past the end of the caret's line of [lines]. */
    private fun marginPastCaret(lines: List<String>): Int =
        lines.single { "<caret>" in it }.length - "<caret>".length + 1

    /**
     * Enter in [lines] as documentation, in the injected editor and on the host, leaves [wanted]'s lines, given the
     * closing indent's spaces.
     */
    private fun assertBracesKept(lines: List<String>, wanted: (indent: String) -> List<String>) = assertNoProblems {
        for (closing in CLOSINGS) {
            val source = documentationSource(indented(lines, closing), closing)
            val after = documentationSource(wanted(" ".repeat(closing)), closing)
            val injected = myFixture.textAfter("\n") { myFixture.configureByText("braces${++files}.ex", source) }

            compare("injected editor, closing indent $closing", after, injected)
            compare("host, closing indent $closing", after, afterOnHost(Gesture.ENTER, source))
        }
    }

    private fun afterOnHost(gesture: Gesture, source: String, margin: Int? = null): String =
        myFixture.withWrapMargin(margin) {
            myFixture.configureByText("host${++files}.ex", source)
            val host = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)

            perform(gesture) { (host as EditorImpl).type(it.toString()) }
        }

    private fun afterInMarkdown(gesture: Gesture, lines: List<String>, margin: Int?): String =
        myFixture.withWrapMargin(margin) {
            myFixture.configureByText("oracle${++files}.md", lines.joinToString("\n"))

            perform(gesture) { myFixture.type(it) }
        }

    /** The top-level editor's text and caret after [gesture] on it, where [type] types into it. */
    private fun perform(gesture: Gesture, type: (Char) -> Unit): String {
        when (gesture) {
            Gesture.ENTER -> myFixture.performOnHost(IdeActions.ACTION_EDITOR_ENTER)
            Gesture.AUTO_WRAP -> " dddd".forEach(type)
            Gesture.START_NEW_LINE -> myFixture.performOnHost(IdeActions.ACTION_EDITOR_START_NEW_LINE)
            Gesture.SPLIT_LINE -> myFixture.performOnHost(IdeActions.ACTION_EDITOR_SPLIT)
        }

        return myFixture.topLevelEditorText()
    }

    private companion object {
        val CODE_BLOCK = listOf("Text.", "", "    x = 1", "    y = 2<caret>", "", "Second.")
    }
}
