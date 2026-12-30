package org.elixir_lang.injection

import com.intellij.codeInsight.editorActions.SmartBackspaceMode
import com.intellij.injected.editor.EditorWindow
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.impl.EditorImpl
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.enter.textWithCarets
import org.elixir_lang.injection.markdown.CLOSING_INDENTS
import org.elixir_lang.injection.markdown.Path
import org.elixir_lang.injection.markdown.assertNoProblems
import org.elixir_lang.injection.markdown.compare
import org.elixir_lang.injection.markdown.functionHeredocSource
import org.elixir_lang.injection.markdown.perform
import org.elixir_lang.injection.markdown.performOnHost
import org.elixir_lang.injection.markdown.withBackspaceMode
import org.elixir_lang.injection.markdown.withWrapMargin

/**
 * Enter, Start New Line, Split Line, auto-wrap and Backspace in a template sigil's heredoc, which place a line where the
 * same gesture does in a `.heex` file of the heredoc's text, that many columns further in as the closing indent.
 */
class TemplateSigilEnterTest : PlatformTestCase() {
    private var files = 0

    private enum class Gesture(val actionId: String, val inFragment: Boolean = false) {
        ENTER_IN_FRAGMENT(IdeActions.ACTION_EDITOR_ENTER, inFragment = true),
        ENTER(IdeActions.ACTION_EDITOR_ENTER),
        START_NEW_LINE(IdeActions.ACTION_EDITOR_START_NEW_LINE),
        SPLIT_LINE(IdeActions.ACTION_EDITOR_SPLIT)
    }

    fun testEnterAsInAHeexFile() = assertNoProblems {
        asInAHeexFile(listOf("~H"), listOf(Gesture.ENTER_IN_FRAGMENT, Gesture.ENTER), ROWS)
    }

    fun testStartNewLineAsInAHeexFile() = assertNoProblems {
        asInAHeexFile(listOf("~H"), listOf(Gesture.START_NEW_LINE), ROWS)

        // The platform asks nobody before the first line, so it keeps the opening line's indent
        for (closing in CLOSING_INDENTS) {
            val before = heredoc("~H", "ab▮cd", closing)
            val (opening, rest) = before.split("\n").let { it.take(3) to it.drop(3) }
            val wanted = (opening + "    ▮" + rest.map { it.replace("▮", "") }).joinToString("\n")

            compare(
                "Start New Line Before Current, closing indent $closing",
                wanted,
                after(before, "EditorStartNewLineBefore")
            )
        }
    }

    fun testSplitLineAsInAHeexFile() = assertNoProblems {
        asInAHeexFile(listOf("~H"), listOf(Gesture.SPLIT_LINE), ROWS - TAG_PAIRS.toSet())

        // Between two tags the `.heex` makes an empty line as well
        for (body in TAG_PAIRS) {
            for (closing in CLOSING_INDENTS) {
                val (head, tail) = body.split("▮")
                val indent = head.substringAfterLast("\n").takeWhile { it == ' ' }
                val wanted = heredoc("~H", "$head▮\n$indent$tail", closing)

                compare(
                    "Split Line, closing indent $closing, ${visible(body)}",
                    wanted,
                    after(heredoc("~H", body, closing), IdeActions.ACTION_EDITOR_SPLIT)
                )
            }
        }
    }

    fun testAnEexSigilCopiesTheLinesIndent() = assertNoProblems {
        val sigils = listOf("~E", "~L")

        asInAHeexFile(sigils, Gesture.entries - Gesture.SPLIT_LINE, ROWS)
        asInAHeexFile(sigils, listOf(Gesture.SPLIT_LINE), ROWS - TAG_PAIRS.toSet())
    }

    fun testALineLeftOfTheClosingIndent() = assertNoProblems {
        for (sigil in SIGILS) {
            for (closing in listOf(2, 4)) {
                val i = " ".repeat(closing)
                val name = "$sigil, closing indent $closing"
                val source = { lines: List<String> -> functionHeredocSource(sigil, lines, closing, "(assigns)") }

                compare(
                    "Enter after the opening quotes, $name",
                    source(listOf("$i▮", "$i<div>")),
                    after(source(listOf("$i<div>")).replace("$sigil\"\"\"", "$sigil\"\"\"▮"), Gesture.ENTER)
                )

                for (gesture in listOf(Gesture.ENTER_IN_FRAGMENT, Gesture.ENTER)) {
                    compare(
                        "$gesture between two tags, $name",
                        source(listOf("<div>", "$i  ▮", "$i</div>")),
                        after(source(listOf("<div>▮</div>")), gesture)
                    )
                    compare(
                        "$gesture inside it, $name",
                        source(listOf("$i<div>", "c", "$i▮d", "$i</div>")),
                        after(source(listOf("$i<div>", "c▮d", "$i</div>")), gesture)
                    )
                    compare(
                        "$gesture above it, $name",
                        source(listOf("$i<div>", "$i▮", "cd", "$i</div>")),
                        after(source(listOf("$i<div>▮", "cd", "$i</div>")), gesture)
                    )
                }
            }
        }
    }

    // The lines outside the heredoc's text are Elixir's
    fun testTheOpeningAndClosingLines() = assertNoProblems {
        for (closing in CLOSING_INDENTS) {
            val i = " ".repeat(closing)
            val source = functionHeredocSource("~H", listOf("$i<div>"), closing, "(assigns)")
            val onTheClosingLine = source.replace("\n$i\"\"\"\n", "\n$i\"\"\"▮\n")
            val beforeTheSigil = source.replace("    ~H", "    ▮~H")

            compare(
                "Enter after the closing quotes, closing indent $closing",
                source.replace("\n$i\"\"\"\n", "\n$i\"\"\"\n    ▮\n"),
                after(onTheClosingLine, Gesture.ENTER)
            )
            compare(
                "Enter before the sigil, closing indent $closing",
                source.replace("    ~H", "    \n    ▮~H"),
                after(beforeTheSigil, Gesture.ENTER)
            )
        }
    }

    fun testAutoWrap() = assertNoProblems {
        // From 2026.3 auto-wrap keeps 3 columns free before the margin in a `~H`, wrapped as Elixir, and none in a `.heex`,
        // so no row's last space may fall between the two limits
        val rows = listOf(
            "<div>\n  aaaa bbbb cccc▮\n</div>" to " dddddd",
            "<div>\n  <p a=\"bb\"▮>\n</div>" to " dddddddddd"
        )

        for ((body, typed) in rows) {
            for (closing in CLOSING_INDENTS) {
                val heex = heexAfter(body, margin = 20) { typeOnHost(typed) }

                compareText(
                    "closing indent $closing, ${visible(body)}",
                    movedIn("~H", heex, closing),
                    after(heredoc("~H", body, closing), margin = 20 + closing) { typeOnHost(typed) }
                )
            }
        }
    }

    fun testBackspaceInALinesIndent() = assertNoProblems {
        for (body in BACKSPACE_ROWS) {
            for (closing in CLOSING_INDENTS) {
                val heex = heexAfter(body) { performEditorAction(IdeActions.ACTION_EDITOR_BACKSPACE) }

                for (sigil in SIGILS) {
                    for (path in Path.entries) {
                        compareText(
                            "$sigil, $path, closing indent $closing, ${visible(body)}",
                            movedIn(sigil, heex, closing),
                            after(heredoc(sigil, body, closing)) { perform(path, IdeActions.ACTION_EDITOR_BACKSPACE) }
                        )
                    }
                }
            }
        }

        // Where the text of a `.heex` would end up left of the closing indent, or the line is indented further
        for (row in BACKSPACE_PINNED) {
            for (closing in row.closings) {
                for (sigil in SIGILS) {
                    for (path in Path.entries) {
                        val source = { lines: List<String> -> functionHeredocSource(sigil, lines, closing, "(assigns)") }

                        compare(
                            "$sigil, $path, closing indent $closing, ${row.name}",
                            source(row.wanted(" ".repeat(closing))),
                            after(source(row.before(" ".repeat(closing)))) { perform(path, IdeActions.ACTION_EDITOR_BACKSPACE) }
                        )
                    }
                }
            }
        }
    }

    /** "To nearest indent position" counts from the file's column 0, which for a heredoc is left of the closing indent. */
    fun testBackspaceToTheNearestIndentPosition() = withBackspaceMode(SmartBackspaceMode.INDENT) {
        assertNoProblems {
            for ((closing, before, wanted) in listOf(
                Triple(2, "  ▮ab", "▮ab"),
                Triple(2, "    ▮ab", "  ▮ab"),
                Triple(6, "  ▮ab", "▮ab")
            )) {
                for (sigil in SIGILS) {
                    for (path in Path.entries) {
                        compare(
                            "$sigil, $path, closing indent $closing, ${visible(before)}",
                            heredoc(sigil, "<div>\n$wanted\n</div>", closing),
                            after(heredoc(sigil, "<div>\n$before\n</div>", closing)) {
                                perform(path, IdeActions.ACTION_EDITOR_BACKSPACE)
                            }
                        )
                    }
                }
            }
        }
    }

    fun testBackspaceOnTheFirstLineClosedAtColumnZero() = assertNoProblems {
        for (sigil in SIGILS) {
            for (path in Path.entries) {
                val before = heredoc(sigil, "▮ab", 0)

                compare(
                    "$sigil, $path",
                    before.replace("\n▮", "▮"),
                    after(before) { perform(path, IdeActions.ACTION_EDITOR_BACKSPACE) }
                )
            }
        }
    }

    fun testATypedClosingBracket() = assertAsWritten("typed_brackets.txt") {
        for (sigil in SIGILS) {
            for ((typed, body) in listOf(">" to "<div▮>", "}" to "<div id={@a▮}>", "}" to "{@a▮}", ">" to "<p>a</p▮>")) {
                for (closing in CLOSING_INDENTS) {
                    row(
                        "$sigil, closing indent $closing, ${visible(body)}",
                        after(heredoc(sigil, body, closing)) { typeOnHost(typed) }
                    )
                }
                row("$sigil, one line, ${visible(body)}", after(oneLine(sigil, body)) { typeOnHost(typed) })
            }
        }
    }

    fun testATypedClosingQuote() = assertAsWritten("typed_quotes.txt") {
        val delimiters = listOf("\"" to "\"", "'" to "'", "(" to ")", "[" to "]", "{" to "}", "<" to ">", "/" to "/", "|" to "|")

        for (sigil in SIGILS) {
            for ((open, close) in delimiters) {
                val source = "defmodule T do\n  def f, do: $sigil${open}abc▮$close\nend\n"

                row("$sigil$open", after(source) { typeOnHost(close) })
            }

            row("$sigil\" typed by hand", after("defmodule T do\n  def f, do: ▮\nend\n") { typeOnHost("$sigil\"") })

            for (quote in listOf("\"", "'")) {
                for (body in listOf("a ▮", "a $quote▮$quote")) {
                    for (closing in CLOSING_INDENTS) {
                        row(
                            "$sigil, $quote in the heredoc, closing indent $closing, ${visible(body)}",
                            after(heredoc(sigil, body, closing)) { typeOnHost(quote) }
                        )
                    }
                }
            }
        }
    }

    // At closing indent 0 three quotes leave six where they left five, an error either way
    fun testThreeQuotesBeforeTheClosingQuotes() = assertAsWritten("three_quotes.txt") {
        for (sigil in SIGILS) {
            for (quote in listOf("\"", "'")) {
                for (closing in CLOSING_INDENTS - 0) {
                    val i = " ".repeat(closing)
                    val terminator = quote.repeat(3)
                    val source = "defmodule T do\n  def f(assigns) do\n    $sigil$terminator\n" +
                        "$i<div>\n$i▮$terminator\n  end\nend\n"

                    row("$sigil$terminator, closing indent $closing", after(source) { typeOnHost(terminator) })
                }
            }
        }
    }

    fun testUndo() = assertNoProblems {
        for (gesture in Gesture.entries) {
            for (closing in CLOSING_INDENTS) {
                val before = heredoc("~H", "<div>\n  ab▮cd\n</div>", closing)

                configure("ex", before)
                myFixture.perform(gesture)
                myFixture.performOnHost(IdeActions.ACTION_UNDO)

                compare("$gesture, closing indent $closing", before, myFixture.textThenClose())
            }
        }
    }

    fun testAOneLineSigil() = assertAsWritten("one_line_sigil.txt") {
        for (sigil in SIGILS) {
            for (text in listOf("<p>ab▮cd</p>", "<p>abcd</p>▮", "<p>▮</p>", "<div id=\"a\"▮ class=\"b\">", "{f(▮@a)}")) {
                for (lines in listOf(text, "<b>\n  $text")) {
                    val source = oneLine(sigil, lines)

                    for (actionId in ONE_LINE_ACTIONS) {
                        row("$sigil, $actionId, ${visible(lines)}", after(source, actionId))
                    }
                }
            }
        }
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/injection/template_sigil_enter"

    /** Compares the rows [write] makes with the golden [file], for gestures that a fix must leave as they are. */
    private fun assertAsWritten(file: String, write: StringBuilder.() -> Unit) =
        assertSameLinesWithFile("$testDataPath/$file", buildString(write))

    private fun StringBuilder.row(name: String, result: String) {
        append("=== $name\n$result\n")
    }

    private fun MutableList<String>.asInAHeexFile(sigils: List<String>, gestures: List<Gesture>, rows: List<String>) {
        for (body in rows) {
            for (gesture in gestures) {
                val heex = heexAfter(body) { performEditorAction(gesture.actionId) }

                for (sigil in sigils) {
                    for (closing in CLOSING_INDENTS) {
                        compareText(
                            "$sigil, $gesture, closing indent $closing, ${visible(body)}",
                            movedIn(sigil, heex, closing, bareCaretStays = gesture == Gesture.SPLIT_LINE && hasEmptyCaretLine(body)),
                            after(heredoc(sigil, body, closing), gesture)
                        )
                    }
                }
            }
        }
    }

    /** The text and caret of a `.heex` file of [body] after [gesture]. */
    private fun heexAfter(body: String, margin: Int? = null, gesture: CodeInsightTestFixture.() -> Unit): String =
        myFixture.withWrapMargin(margin) {
            configure("html.heex", "$body\n")
            myFixture.gesture()
            myFixture.textThenClose()
        }

    private fun after(source: String, margin: Int? = null, gesture: CodeInsightTestFixture.() -> Unit): String =
        myFixture.withWrapMargin(margin) {
            configure("ex", source)
            myFixture.gesture()
            myFixture.textThenClose()
        }

    private fun after(source: String, actionId: String): String = after(source) { performOnHost(actionId) }

    private fun after(source: String, gesture: Gesture): String = after(source) { perform(gesture) }

    private fun CodeInsightTestFixture.perform(gesture: Gesture) {
        if (gesture.inFragment) {
            // Without a fragment's editor the row would repeat the host's
            assertInstanceOf(editor, EditorWindow::class.java)
            performEditorAction(gesture.actionId)
        } else {
            performOnHost(gesture.actionId)
        }
    }

    private fun CodeInsightTestFixture.typeOnHost(text: String) = text.forEach {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        (InjectedLanguageEditorUtil.getTopLevelEditor(editor) as EditorImpl).type(it.toString())
    }

    private fun configure(extension: String, text: String) {
        myFixture.configureByText("template${++files}.$extension", text.replace("▮", "<caret>"))
    }

    private companion object {
        val SIGILS = listOf("~H", "~E", "~L")

        val TAG_PAIRS = listOf("<p>▮</p>", "<b>▮</i>", "<pre>▮</pre>", "<textarea>▮</textarea>").map { "<div>\n  $it\n</div>" }

        val ROWS = listOf(
            // In text
            "<div>\n  ab▮cd\n</div>",
            "<div>\n  ab ▮cd\n</div>",
            "<div>\n▮abcd\n</div>",
            "<div>\n  ▮abcd\n</div>",
            "<div>\n▮  abcd\n</div>",
            "<div>\n ▮ abcd\n</div>",
            "  ab▮cd\n<p></p>",
            "  ab▮cd",
            "<div>\n        ab▮cd\n</div>",
            "<div>\n\tab▮cd\n</div>",
            "<div>\n  \\\"\"\"\n  ab▮cd\n</div>",
            "<div>\n  ab▮cd \\\"\"\" ef\n</div>",
            "<div>\n  ab \\\"\"\" cd▮ef\n</div>",
            // At a line's end
            "<div>\n  abcd▮\n</div>",
            "<div>\n  abcd▮",
            "<div>\n  <p>a</p>▮",
            "<div>\n  <%= @a %>▮",
            "<div>\n    ▮\n</div>",
            "<div>\n▮\n</div>",
            // In a tag
            "<div>\n  <div class=\"a\"▮ id=\"b\"></div>\n</div>",
            "<div>\n  <div class=\"a\" ▮id=\"b\">\n</div>",
            "<div>\n  <div ▮class=\"a\" id=\"b\">\n</div>",
            "<div\n  class=\"a\"▮\n  id=\"b\"\n>\n</div>",
            "<div\n  class=\"a\"\n  ▮id=\"b\">\n</div>",
            "<div>\n  <div class=\"a▮b\"></div>\n</div>",
            // Round tags
            "<div>\n  <p>ab▮</p>\n</div>",
            "<div>\n  <p>▮ab</p>\n</div>",
            "<div>\n  <p>▮</p>\n</div>",
            "<div>\n  <pre>▮</pre>\n</div>",
            "<div>\n  <textarea>▮</textarea>\n</div>",
            "<div>\n  <b>▮</i>\n</div>",
            "<div>\n  <%= if @a do %>▮<% end %>\n</div>",
            "<div>\n  <p>▮\n\n</div>",
            // In Elixir
            "<div>\n  {f(▮@a)}\n</div>",
            "<div>\n  {f(@a, ▮@b)}\n</div>",
            "<div>\n  <p class={f(▮@a)}>\n</div>",
            "<div>\n  <%= f(▮@a) %>\n</div>",
            "<div>\n  <%= if @a do %>▮\n</div>",
            "<div>\n  <%= if @a do %>▮x\n</div>",
            "<div>\n  {@a}▮ {@b}\n</div>",
            // In comments, `<script>` and `<style>`
            "<div>\n  <!-- ab▮cd -->\n</div>",
            "<div>\n  <%!-- ab▮cd --%>\n</div>",
            "<div>\n  <%# ab▮cd %>\n</div>",
            "<div>\n  <script>\n    let a = 1;▮ let b = 2;\n  </script>\n</div>",
            "<div>\n  <style>\n    a {▮ color: red }\n  </style>\n</div>"
        )

        val BACKSPACE_ROWS = listOf(
            "<div>\n    ▮ab\n</div>",
            "<div>\n  ▮  ab\n</div>",
            "<div>\n    ▮\n</div>",
            "<div>\n\t▮ab\n</div>",
            "    ▮ab\n</div>",
            "<div>\n▮ab\n</div>",
            "<div>\n\n▮ab\n</div>",
            "<div>  \n▮ab\n</div>",
            "<div>\n▮a \\\"\"\" b\n</div>",
            "<div>\n\\\"\"\"\n▮ab\n</div>"
        )

        class Pinned(
            val name: String,
            val closings: List<Int>,
            val before: (indent: String) -> List<String>,
            val wanted: (indent: String) -> List<String>
        )

        val BACKSPACE_PINNED = listOf(
            // It takes one column, and doesn't join
            Pinned(
                "at the closing indent of a line indented further",
                listOf(2, 4),
                { i -> listOf("$i<div>", "$i▮    ab") },
                { i -> listOf("$i<div>", "${i.drop(1)}▮    ab") }
            ),
            // It deletes the line of blanks
            Pinned(
                "below a line of blanks",
                listOf(2, 4),
                { i -> listOf("$i<div>", "$i    ", "$i▮ab") },
                { i -> listOf("$i<div>", "$i▮ab") }
            )
        )

        val ONE_LINE_ACTIONS = listOf(
            IdeActions.ACTION_EDITOR_ENTER,
            IdeActions.ACTION_EDITOR_START_NEW_LINE,
            IdeActions.ACTION_EDITOR_SPLIT,
            IdeActions.ACTION_EDITOR_BACKSPACE,
            IdeActions.ACTION_EDITOR_DELETE
        )
    }
}

/** The host's text and caret, after which the file is closed and saved, or a table's files pile up open and unsaved. */
internal fun CodeInsightTestFixture.textThenClose(): String {
    val text = textWithCarets()
    val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
    val documents = PsiDocumentManager.getInstance(project)

    documents.commitAllDocuments()
    FileDocumentManager.getInstance().getFile(host.document)
        ?.let { FileEditorManager.getInstance(project).closeFile(it) }
    // Past 100 unsaved documents the platform saves them all later, and what that strips is uncommitted again
    FileDocumentManager.getInstance().saveDocument(host.document)
    documents.commitAllDocuments()

    return text
}

/** [text] with its spaces as dots and its line breaks as `⏎`, for a row's name. */
internal fun visible(text: String): String = text.replace(' ', '·').replace("\n", "⏎").replace("\t", "->")

/**
 * A heredoc opened by [open] and [quotes] holding [body], each line of it that holds more than the caret moved in by
 * [closing].
 */
internal fun heredoc(open: String, body: String, closing: Int, quotes: String = "\"\"\""): String =
    functionHeredocSource(
        open,
        body.split("\n").map { if (it.replace("▮", "").isEmpty()) it else " ".repeat(closing) + it },
        closing,
        "(assigns)",
        quotes
    )

/**
 * A heredoc opened by [open] and [quotes] holding the lines of [file], a file's text and caret, each moved in by
 * [closing]: a line with nothing on it but the caret as well, unless [bareCaretStays].
 */
internal fun movedIn(
    open: String,
    file: String,
    closing: Int,
    bareCaretStays: Boolean = false,
    quotes: String = "\"\"\""
): String =
    functionHeredocSource(
        open,
        file.removeSuffix("\n").split("\n").map {
            if (it.isBlank() || it == "▮" && bareCaretStays) it else " ".repeat(closing) + it
        },
        closing,
        "(assigns)",
        quotes
    )

/** Whether [body] has the caret on a line with nothing else on it, which moving a file into a heredoc may leave alone. */
internal fun hasEmptyCaretLine(body: String): Boolean = "▮" in body.split("\n")

/** [compare] taking no account of the blanks on a line with nothing else, unless the caret is on it. */
internal fun MutableList<String>.compareText(name: String, wanted: String, actual: String) {
    fun String.withBlankLinesEmpty() = split("\n").joinToString("\n") { it.ifBlank { "" } }

    compare(name, wanted.withBlankLinesEmpty(), actual.withBlankLinesEmpty())
}

/** [sigil] written as `"..."` holding [body]. */
internal fun oneLine(sigil: String, body: String): String =
    "defmodule T do\n  def f(assigns) do\n    $sigil\"${body.replace("\"", "'")}\"\n  end\nend\n"
