package org.elixir_lang.injection

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.CopyPastePreProcessor
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.LogicalPosition
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.testFramework.ExtensionTestUtil
import org.elixir_lang.ElixirFileType
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.injection.markdown.CLOSING_INDENTS
import org.elixir_lang.injection.markdown.addLinesLeftOfClosing
import org.elixir_lang.injection.markdown.assertNoProblems
import org.elixir_lang.injection.markdown.compare
import org.elixir_lang.injection.markdown.documentationSource
import org.elixir_lang.injection.markdown.performOnHost

/**
 * Pasted lines in a heredoc keep the indent they have, counted from the column the first one lands at, as a file of the
 * heredoc's text does from its column 0.
 */
class HeredocPasteTest : PlatformTestCase() {
    private var files = 0
    private var reformatOnPaste = 0

    override fun setUp() {
        super.setUp()
        reformatOnPaste = CodeInsightSettings.getInstance().REFORMAT_ON_PASTE
    }

    override fun tearDown() {
        try {
            CodeInsightSettings.getInstance().REFORMAT_ON_PASTE = reformatOnPaste
        } finally {
            super.tearDown()
        }
    }

    fun testATemplateAsItsFile() = assertNoProblems {
        for (choice in INDENTING_CHOICES) {
            CodeInsightSettings.getInstance().REFORMAT_ON_PASTE = choice

            for (place in PLACES) {
                for (clip in CLIPS) {
                    val file = afterPaste("html.heex", place + "\n", clip)

                    for (sigil in listOf("~H", "~E")) {
                        for (closing in CLOSING_INDENTS) {
                            val source = heredoc(sigil, place, closing)

                            compareText(
                                "$choice, $sigil, closing indent $closing, ${visible(place)}, ${visible(clip)}",
                                unformatted(source, place, clip)
                                    ?: movedIn(sigil, file, closing, bareCaretStays = hasEmptyCaretLine(place)),
                                afterPaste("ex", source, clip)
                            )
                        }
                    }
                }
            }
        }
    }

    fun testOtherHeredocsAsText() = assertNoProblems {
        for (place in PLACES) {
            for (clip in CLIPS) {
                val file = afterPaste("txt", place + "\n", clip)

                for ((open, quotes) in OTHER_HEREDOCS) {
                    for (closing in CLOSING_INDENTS) {
                        val source = heredoc("x = $open", place, closing, quotes)

                        compareText(
                            "$open$quotes, closing indent $closing, ${visible(place)}, ${visible(clip)}",
                            unformatted(source, place, clip)
                                ?: movedIn("x = $open", file, closing, hasEmptyCaretLine(place), quotes),
                            afterPaste("ex", source, clip)
                        )
                    }
                }
            }
        }
    }

    fun testDocumentationKeepsThePastedBlock() = assertNoProblems {
        for (row in DOCUMENTATION_ROWS) {
            val source = documentationSource(row.before.map { it.closedAt(2) }, 2)
            val wanted = documentationSource(row.wanted.map { it.closedAt(2) }, 2)
            val actual = afterPaste("ex", source, row.clip)
            val name = "${row.name}, ${visible(row.clip)}"

            compareText(name, wanted, actual)
            // Without the caret, which whole lines pasted at column 0 leave there
            addLinesLeftOfClosing(name, actual.replace("▮", ""), 2)
        }
    }

    /**
     * The platform puts a `#` before each line pasted after text on a line that starts with `#`, as one that starts with
     * an interpolation does. Without that, the column shows.
     */
    fun testPasteOnALineThatStartsWithAnInterpolation() = assertNoProblems {
        ExtensionTestUtil.maskExtensions(
            CopyPastePreProcessor.EP_NAME,
            CopyPastePreProcessor.EP_NAME.extensionList
                .filterNot { it.javaClass.simpleName == "LineCommentCopyPastePreProcessor" },
            testRootDisposable
        )

        for (indent in listOf("", "  ")) {
            val before = listOf("```", "$indent#{@a} = 1▮", "```")
            val wanted = listOf("```", "$indent#{@a} = 1b = 2", "${indent}c = 3▮", "```")

            compareText(
                "in a fence, ${indent.length} columns in",
                documentationSource(wanted.map { it.closedAt(2) }, 2),
                afterPaste("ex", documentationSource(before.map { it.closedAt(2) }, 2), "b = 2\nc = 3")
            )
        }

        // The Markdown holds nothing of a line that is all interpolation, so the list above it doesn't place what follows
        for ((name, before, wanted) in listOf(
            Triple("an interpolation after a list", listOf("- item", "", "#{@a}▮"), listOf("#{@a}b = 2", "c = 3▮")),
            Triple("one of two lines after a list", listOf("- item", "", "#{f(", "  1)}▮"), listOf("  1)}b = 2", "c = 3▮")),
            Triple("an interpolation right below a list", listOf("- item", "#{@a}▮"), listOf("#{@a}b = 2", "c = 3▮")),
            Triple("an interpolation in an item", listOf("- item", "", "  #{@a}▮"), listOf("  #{@a}b = 2", "  c = 3▮"))
        )) {
            compareText(
                name,
                documentationSource((before.dropLast(1) + wanted).map { it.closedAt(2) }, 2),
                afterPaste("ex", documentationSource(before.map { it.closedAt(2) }, 2), "b = 2\nc = 3")
            )
        }

        compareText(
            "after an item behind an interpolation",
            documentationSource(listOf("#{@a} - bcone", "", "   two", "   three▮").map { it.closedAt(2) }, 2),
            afterPaste("ex", documentationSource(listOf("#{@a} - bc▮".closedAt(2)), 2), PARAGRAPHS)
        )
    }

    /** A line left of the closing indent counts its columns from it, as the text Elixir reads does. */
    fun testPasteOnALineLeftOfTheClosingIndent() = assertNoProblems {
        compareText(
            "a list item",
            documentationSource(listOf("- aone", "", "    two", "    three▮"), 2),
            afterPaste("ex", documentationSource(listOf("- a▮"), 2), PARAGRAPHS)
        )
        // What the line below a paste ending in a line break had before the caret is not left of it either
        compareText(
            "a line break at the end",
            documentationSource(listOf("ax", "  ▮cd"), 2),
            afterPaste("ex", documentationSource(listOf("a▮cd"), 2), "x\n")
        )
        val template = { lines: String -> "defmodule T do\n  def f(assigns) do\n    ~H\"\"\"\n$lines\n    \"\"\"\n  end\nend\n" }
        compareText("~H, after text", template("  abx\n      y▮"), afterPaste("ex", template("  ab▮"), "x\ny"))
    }

    /**
     * With only blanks before the caret, every line starts with them, filled up to the closing indent, as Elixir takes
     * one character for each column of it.
     */
    fun testLinesRepeatTheBlanksBeforeTheCaret() = assertNoProblems {
        val doc = { indent: String, closing: String, lines: String ->
            "defmodule Doc do\n$indent@moduledoc \"\"\"\n$lines\n$closing\"\"\"\nend\n"
        }
        val template = { indent: String, closing: String, lines: String ->
            "defmodule T do\n${indent}def f(assigns) do\n$indent$indent~H\"\"\"\n$lines\n$closing\"\"\"\n${indent}end\nend\n"
        }

        for ((kind, source) in listOf("documentation" to doc, "~H" to template)) {
            fun row(
                name: String,
                indent: String,
                closing: String,
                before: String,
                clip: String,
                wanted: String,
                after: String = ""
            ) = compareText(
                "$kind, $name",
                source(indent, closing, wanted),
                afterPaste("ex", source(indent, closing, "$before▮$after"), clip)
            )

            row("a tab after spaces", "  ", "  ", "  \t", "a\nb", "  \ta\n  \tb▮")
            row("indented with tabs", "\t", "\t", "\t", "a\nb", "\ta\n\tb▮")
            row("indented with tabs, a line break last", "\t", "\t\t", "\t\t", "a\n", "\t\ta\n\t\t▮")
            row("blanks short of the closing indent", "  ", "    ", "  ", "a\nb", "    a\n    b▮")
            row("a tab short of the closing indent", "  ", "    ", "\t", "a\nb", "\t   a\n\t   b▮")
            // Text after the caret goes to the new line, which is not left of the closing indent
            row("short of it, text after", "  ", "    ", "  ", "a\n", "    a\n    ▮cd", "cd")
            row("a tab short of it, text after", "  ", "    ", "\t", "a\n", "\t   a\n\t   ▮cd", "cd")
        }
    }

    /** A tab of the closing indent counts once in the column of the later lines, as Elixir takes one character for it. */
    fun testATabOfTheClosingIndentCountsOnce() = assertNoProblems {
        val template = { lines: String -> "defmodule T do\n\tdef f(assigns) do\n\t\t~H\"\"\"\n$lines\n\t\"\"\"\n\tend\nend\n" }

        compareText("~H", template("\tabx\n   y▮"), afterPaste("ex", template("\tab▮"), "x\ny"))
    }

    /** With the caret past the line's end, whose columns up to it the paste fills, or inside a tab. */
    fun testPasteInVirtualSpace() = assertNoProblems {
        for ((place, column) in listOf("<div>\n▮\n</div>" to 6, "<div>\n  ab▮\n</div>" to 8)) {
            for (clip in listOf("<p>\n  a\n</p>", "ab\ncd", "ab")) {
                val name = "column $column, ${visible(place)}, ${visible(clip)}"
                val template = afterPaste("html.heex", "$place\n", clip, column)
                val text = afterPaste("txt", "$place\n", clip, column)

                for (closing in CLOSING_INDENTS) {
                    for (sigil in listOf("~H", "~E")) {
                        compareText(
                            "$sigil, closing indent $closing, $name",
                            movedIn(sigil, template, closing),
                            afterPaste("ex", heredoc(sigil, place, closing), clip, column + closing)
                        )
                    }

                    compareText(
                        "text, closing indent $closing, $name",
                        movedIn("x = ", text, closing),
                        afterPaste("ex", heredoc("x = ", place, closing), clip, column + closing)
                    )
                }
            }
        }

        compareText(
            "documentation",
            documentationSource(listOf("      a", "      b▮"), 2),
            afterPaste("ex", documentationSource(listOf("▮"), 2), "a\nb", 6)
        )

        // With the caret inside a tab the paste fills nothing, so the clip's own blanks are its lines'
        compareText(
            "documentation, inside a tab",
            documentationSource(listOf("    x", "  y▮\t"), 2),
            // Column 1 of a tab two columns wide
            afterPaste("ex", documentationSource(listOf("▮\t"), 2), "  x\ny", 1)
        )

        // The paste fills with tabs where the code style indents with them
        CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
            settings.getIndentOptions(ElixirFileType.INSTANCE).USE_TAB_CHARACTER = true

            for (open in listOf("~H", "x = ")) {
                val pasted = afterPaste("ex", heredoc(open, "▮", 2), "a\nb", 8)
                val blanksBefore = { text: String ->
                    pasted.lines().single { it.trim().removeSuffix("▮") == text }.takeWhile { it == ' ' || it == '\t' }
                }

                compare("$open, filled with tabs: ${visible(pasted)}", blanksBefore("a"), blanksBefore("b"))
            }
        }
    }

    fun testCopiedWithinAHeredoc() = assertNoProblems {
        val body = "<div>\n  <ul>\n    <li>a</li>\n  </ul>\n</div>"
        val selections = listOf(
            "whole lines" to "<div>\n⟦  <ul>\n    <li>a</li>\n  </ul>\n⟧</div>",
            "from the text" to "<div>\n  ⟦<ul>\n    <li>a</li>\n  </ul>⟧\n</div>",
            "from inside the indent" to "<div>\n ⟦ <ul>\n    <li>a</li>\n  </ul>⟧\n</div>",
            "from the middle of a line" to "<div>\n  <ul>⟦\n    <li>a</li>\n  </ul>⟧\n</div>",
            "one line" to "<div>\n  <ul>\n    ⟦<li>a</li>⟧\n  </ul>\n</div>"
        )
        val targets = listOf(
            "<p>\n  ▮\n</p>",
            "<p>\n▮\n</p>",
            "<p>\n  b▮\n</p>",
            "<p>\n      ▮\n</p>",
            "<p>▮\n</p>"
        )

        for ((name, selection) in selections) {
            check(selection.replace("⟦", "").replace("⟧", "") == body)

            for (target in targets) {
                val file = copiedAndPasted("html.heex", "$selection\n$target\n")

                for (closing in CLOSING_INDENTS) {
                    compareText(
                        "$name, closing indent $closing, ${visible(target)}",
                        movedIn("~H", file, closing, bareCaretStays = hasEmptyCaretLine(target)),
                        copiedAndPasted("ex", heredoc("~H", "$selection\n$target", closing))
                    )
                }
            }
        }
    }

    // The text right before an interpolation is still the heredoc's
    fun testAPasteAndACopyBeforeAnInterpolation() = assertNoProblems {
        for (place in listOf("ab ▮#{x}", "  ▮#{x}", "▮#{x}")) {
            for (clip in listOf("<p>\n  a\n</p>", "ab\ncd")) {
                val file = afterPaste("txt", "$place\n", clip)

                for (closing in CLOSING_INDENTS) {
                    compareText(
                        "closing indent $closing, ${visible(place)}, ${visible(clip)}",
                        movedIn("x = ", file, closing),
                        afterPaste("ex", heredoc("x = ", place, closing), clip)
                    )
                }
            }
        }

        val selections = listOf("copied from there" to "a ⟦#{x}\n  b⟧", "copied up to there" to "⟦a\n  b ⟧#{x}")

        for ((name, selection) in selections) {
            for (target in listOf("<p>\n  ▮\n</p>", "c▮")) {
                val file = copiedAndPasted("txt", "$selection\n$target\n")

                for (closing in CLOSING_INDENTS) {
                    compareText(
                        "$name, closing indent $closing, ${visible(target)}",
                        movedIn("x = ", file, closing),
                        copiedAndPasted("ex", heredoc("x = ", "$selection\n$target", closing))
                    )
                }
            }
        }
    }

    // The text goes in at the selection's start, whichever of its ends holds the caret
    fun testASelectionPastTheClosingQuotes() = assertNoProblems {
        val source = "defmodule T do\n  def f(assigns) do\n    ~H\"\"\"\n    <div>\n      ab⟦cd\n    </div>\n" +
            "    \"\"\"⟧\n  end\nend\n"
        val wanted = "defmodule T do\n  def f(assigns) do\n    ~H\"\"\"\n    <div>\n      abx\n          y▮\n  end\nend\n"

        // In a list item, which only the heredoc's paste counts from
        val documentation = "defmodule T do\n  @moduledoc \"\"\"\n  - item ⟦x\n  \"\"\"⟧\nend\n"

        for (choice in INDENTING_CHOICES) {
            CodeInsightSettings.getInstance().REFORMAT_ON_PASTE = choice

            for ((name, selected) in listOf("caret last" to source, "caret first" to source.replace("⟦", "▮⟦"))) {
                compare("$choice, $name", wanted, afterPaste("ex", selected, "x\n  y"))
            }

            compare(
                "$choice, documentation",
                "defmodule T do\n  @moduledoc \"\"\"\n  - item one\n\n    two▮\nend\n",
                afterPaste("ex", documentation, "one\n\ntwo")
            )
        }
    }

    // A line copied with no selection goes in above the caret's line, whatever column the caret is at
    fun testACopiedLinePastedAboveTheCaretsLine() = assertNoProblems {
        val body = "<div>\n      a▮\n\n</div>"

        // Line 2 is empty, where the caret's offset is the line's start
        for ((line, column) in listOf(2 to 10, 2 to 2, 3 to 10, 3 to 0)) {
            val file = copiedLinePasted("txt", "$body\n", line, column)

            for (closing in CLOSING_INDENTS) {
                compareText(
                    "closing indent $closing, line $line, column $column",
                    movedIn("x = ", file, closing),
                    copiedLinePasted("ex", heredoc("x = ", body, closing), line + 3, column + closing)
                )
            }
        }

        val heredoc = "defmodule T do\n  def f do\n    x = \"\"\"\n      a▮\n  \"\"\"\n  end\nend\n"

        compare(
            "after the closing quotes",
            heredoc.replace("▮\n", "\n      a\n"),
            copiedLinePasted("ex", heredoc, 4, 5).replace("▮", "")
        )
    }

    fun testNoneInsertsTheText() = assertNoProblems {
        CodeInsightSettings.getInstance().REFORMAT_ON_PASTE = CodeInsightSettings.NO_REFORMAT

        for (place in PLACES.filterNot { "⟦" in it }) {
            for (clip in CLIPS) {
                val source = heredoc("~H", place, 4)

                compare(
                    "${visible(place)}, ${visible(clip)}",
                    source.replace("▮", "$clip▮"),
                    afterPaste("ex", source, clip)
                )
            }
        }
    }

    fun testAPasteElsewhere() {
        val rows = StringBuilder()

        for (choice in ALL_CHOICES) {
            CodeInsightSettings.getInstance().REFORMAT_ON_PASTE = choice

            for ((name, source) in ELSEWHERE) {
                for (clip in CLIPS + "def g do\n:ok\nend") {
                    rows.append("=== $choice, $name, ${visible(clip)}\n")
                    rows.append(afterPaste("ex", source, clip)).append('\n')
                }
            }
        }

        assertSameLinesWithFile("$testDataPath/elsewhere.txt", rows.toString())
    }

    fun testUndo() = assertNoProblems {
        val long = (1..150).joinToString("\n") { "<p>\n  $it\n</p>" }

        for (clip in listOf("<p>\n  a\n</p>", long)) {
            for (closing in CLOSING_INDENTS) {
                val before = heredoc("~H", "<div>\n  ab▮cd\n</div>", closing)

                configure("ex", before)
                paste(clip)
                myFixture.performOnHost(IdeActions.ACTION_UNDO)

                compare("closing indent $closing, ${clip.lines().size} lines", before, myFixture.textThenClose())
            }
        }
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/injection/heredoc_paste"

    /**
     * [source] with [clip] as it is, for a clip of blanks on an empty line: the editor formats no such paste, so the
     * line isn't where moving a file in would put it.
     */
    private fun unformatted(source: String, place: String, clip: String): String? =
        if (clip.isBlank() && hasEmptyCaretLine(place)) source.replace("▮", "$clip▮") else null

    /** Whole lines pasted at column 0 of an empty line leave the caret at column 0. */
    private fun afterPaste(extension: String, source: String, clip: String, virtualColumn: Int? = null): String {
        configure(extension, source)

        if (virtualColumn != null) {
            val host = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)

            host.settings.isVirtualSpace = true
            host.settings.isCaretInsideTabs = true
            host.caretModel.moveToLogicalPosition(LogicalPosition(host.caretModel.logicalPosition.line, virtualColumn))
        }

        paste(clip)

        return myFixture.textThenClose()
    }

    /** `⟦...⟧` is copied and pasted at `▮`. */
    private fun copiedAndPasted(extension: String, source: String): String {
        configure(extension, source)
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)
        val selected = host.selectionModel.run { selectionStart to selectionEnd }
        val caret = host.document.createRangeMarker(host.caretModel.offset, host.caretModel.offset)

        myFixture.performOnHost(IdeActions.ACTION_EDITOR_COPY)
        check(selected.first < selected.second)
        host.selectionModel.removeSelection()
        host.caretModel.moveToOffset(caret.startOffset)
        myFixture.performOnHost(IdeActions.ACTION_EDITOR_PASTE)

        return myFixture.textThenClose()
    }

    /** The line holding `▮` is copied with no selection, and pasted with the caret at [column] of line [line]. */
    private fun copiedLinePasted(extension: String, source: String, line: Int, column: Int): String {
        configure(extension, source)
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)

        myFixture.performOnHost(IdeActions.ACTION_EDITOR_COPY)
        host.selectionModel.removeSelection()
        host.settings.isVirtualSpace = true
        host.caretModel.moveToLogicalPosition(LogicalPosition(line, column))
        myFixture.performOnHost(IdeActions.ACTION_EDITOR_PASTE)

        return myFixture.textThenClose()
    }

    /** `▮` is the caret, and `⟦...⟧` a selection, whose end holds the caret unless `▮` says otherwise. */
    private fun configure(extension: String, text: String) {
        val marked = if ("⟦" in text && "▮" !in text) {
            text.replace("⟦", "<selection>").replace("⟧", "<caret></selection>")
        } else {
            text.replace("⟦", "<selection>").replace("⟧", "</selection>").replace("▮", "<caret>")
        }

        myFixture.configureByText("paste${++files}.$extension", marked)
    }

    private fun paste(clip: String) {
        CopyPasteManager.copyTextToClipboard(clip)
        myFixture.performOnHost(IdeActions.ACTION_EDITOR_PASTE)
    }

    private class Row(val name: String, val before: List<String>, val clip: String, val wanted: List<String>)

    private companion object {
        val INDENTING_CHOICES = listOf(
            CodeInsightSettings.INDENT_BLOCK,
            CodeInsightSettings.INDENT_EACH_LINE,
            CodeInsightSettings.REFORMAT_BLOCK
        )

        val ALL_CHOICES = listOf(CodeInsightSettings.NO_REFORMAT) + INDENTING_CHOICES

        val OTHER_HEREDOCS = listOf("" to "'''") + listOf("", "~s", "~S", "~w", "~r").map { it to "\"\"\"" }

        val PLACES = listOf(
            "<div>\n  ab▮cd\n</div>",
            "<div>\n  ▮abcd\n</div>",
            "<div>\n▮  abcd\n</div>",
            "<div>\n    ▮\n</div>",
            "<div>\n▮\n</div>",
            "  ab▮\n<p></p>",
            "<p></p>\n  ab▮",
            "  ab▮",
            "<div>\n        ab▮\n</div>",
            "<div>\n  a⟦bc⟧d\n</div>",
            "<div>\n  ab⟦cd\n  ef⟧gh\n</div>",
            "<div>\n  a \\\"\"\" ▮b\n</div>"
        )

        val CLIPS = listOf(
            "<p>\n  a\n</p>",
            "<p>\n  a\n</p>\n",
            "    <p>\n      a\n    </p>",
            "<p>\n      a\n    </p>",
            "<p>\n\n  a\n</p>",
            "\n<p>\n  a\n</p>",
            "<p>\n\ta\n</p>",
            "ab\ncd",
            "<%= if @a do %>\n  a\n<% end %>",
            "a\n\"\"\"\nb",
            "ab",
            "   "
        )

        const val LIST = "- x\n  - y\n- z"
        const val FENCE = "```elixir\nf(\n  a\n)\n```"
        const val PARAGRAPHS = "one\n\ntwo\nthree"
        const val INDENTED_PARAGRAPH = "one\n\n  two"

        /** Each line of `before` and of `wanted` is written without the closing indent, but one that starts with `⇤`. */
        val DOCUMENTATION_ROWS = listOf(
            Row("in a paragraph", listOf("cd▮"), PARAGRAPHS, listOf("cdone", "", "two", "three▮")),
            Row("in a paragraph", listOf("cd▮"), INDENTED_PARAGRAPH, listOf("cdone", "", "  two▮")),
            Row("on a blank line", listOf("▮"), LIST, listOf("- x", "  - y", "- z▮")),
            Row("after a marker", listOf("- ▮"), LIST, listOf("- - x", "    - y", "  - z▮")),
            Row("after a marker", listOf("- ▮"), FENCE, listOf("- ```elixir", "  f(", "    a", "  )", "  ```▮")),
            Row("after an item's text", listOf("- bc▮"), PARAGRAPHS, listOf("- bcone", "", "  two", "  three▮")),
            // Five blanks after a marker make the item's text a code block, so its column is one past the marker
            Row("after an item's code", listOf("-     bc▮"), PARAGRAPHS, listOf("-     bcone", "", "  two", "  three▮")),
            // The tab counts from the text's column 0, not from the closing indent's
            Row("after a marker's tab", listOf("-\tb▮"), PARAGRAPHS, listOf("-\tbone", "", "    two", "    three▮")),
            Row(
                "after a nested item's text", listOf("- a", "  - bc▮"), PARAGRAPHS,
                listOf("- a", "  - bcone", "", "    two", "    three▮")
            ),
            Row(
                "after a tab-nested item's text", listOf("- a", "\t- bc▮"), PARAGRAPHS,
                listOf("- a", "\t- bcone", "", "      two", "      three▮")
            ),
            Row(
                "after a nested item past an interpolation", listOf("- #{@a} - bc▮"), PARAGRAPHS,
                listOf("- #{@a} - bcone", "", "     two", "     three▮")
            ),
            Row(
                "after an item that starts with an interpolation", listOf("- #{@a} bc▮"), PARAGRAPHS,
                listOf("- #{@a} bcone", "", "  two", "  three▮")
            ),
            Row(
                "in a fence, on a tab-indented line", listOf("```", "\tab▮", "```"), "b = 2\nc = 3",
                listOf("```", "\tabb = 2", "    c = 3▮", "```")
            ),
            Row(
                "in a tab-indented fence in an item", listOf("- item", "", "\t```", "\tab▮", "\t```"), "b = 2\nc = 3",
                listOf("- item", "", "\t```", "\tabb = 2", "    c = 3▮", "\t```")
            ),
            Row(
                "in a fence on its item's line", listOf("- ```", "  ab▮", "  ```"), "b = 2\nc = 3",
                listOf("- ```", "  abb = 2", "  c = 3▮", "  ```")
            ),
            Row(
                "in a fence indented past its item's text", listOf("- item", "", "    ```", "    ab▮", "    ```"),
                "b = 2\nc = 3", listOf("- item", "", "    ```", "    abb = 2", "    c = 3▮", "    ```")
            ),
            Row(
                "in a fence that starts right of the caret", listOf("- item", "", "    ```", "  a▮", "    ```"),
                "b = 2\nc = 3", listOf("- item", "", "    ```", "  ab = 2", "    c = 3▮", "    ```")
            ),
            Row("after a numbered marker", listOf("2. ▮"), LIST, listOf("2. - x", "     - y", "   - z▮")),
            Row("on a blank line in an item", listOf("- item", "", "  ▮"), LIST, listOf("- item", "", "  - x", "    - y", "  - z▮")),
            Row("on a blank line in a paragraph's place", listOf("    ▮"), LIST, listOf("    - x", "      - y", "    - z▮")),
            Row(
                "on a blank line in a paragraph's place", listOf("    ▮"), FENCE,
                listOf("    ```elixir", "    f(", "      a", "    )", "    ```▮")
            ),
            Row("left of the closing indent", listOf("⇤▮"), LIST, listOf("- x", "  - y", "- z▮")),
            Row("left of the closing indent", listOf("⇤▮"), FENCE, listOf("```elixir", "f(", "  a", ")", "```▮")),
            Row("left of the closing indent", listOf("⇤▮"), "one\n\ntwo\n", listOf("one", "", "two", "⇤▮")),
            Row("at the margin after an item", listOf("- item", "▮"), LIST, listOf("- item", "- x", "  - y", "- z▮")),
            Row("in a fence", listOf("```", "ab▮", "```"), INDENTED_PARAGRAPH, listOf("```", "abone", "", "  two▮", "```")),
            Row(
                "in a fence in an item", listOf("- item", "", "  ```", "  ab▮", "  ```"), "b = 2\nc = 3",
                listOf("- item", "", "  ```", "  abb = 2", "  c = 3▮", "  ```")
            ),
            Row("in a code block", listOf("    a = 1▮"), LIST, listOf("    a = 1- x", "      - y", "    - z▮")),
            Row(
                "below an `iex>` line", listOf("    iex> a = 1", "    ▮"), PARAGRAPHS,
                listOf("    iex> a = 1", "    one", "", "    two", "    three▮")
            ),
            Row(
                "after an `iex>` line", listOf("    iex> a = 1▮"), PARAGRAPHS,
                listOf("    iex> a = 1one", "", "         two", "         three▮")
            ),
            Row(
                "in a code block", listOf("Text.", "", "    x do▮"), PARAGRAPHS,
                listOf("Text.", "", "    x doone", "", "      two", "      three▮")
            ),
            // The new line's column is right of the caret
            Row(
                "in a code block, before its line's `do`", listOf("Text.", "", "    x▮ do"), PARAGRAPHS,
                listOf("Text.", "", "    xone", "", "      two", "      three▮ do")
            ),
            Row(
                "in a code block, after a lone opening bracket", listOf("    [▮", "      a", "    ]"), "1,\n2,",
                listOf("    [1,", "      2,▮", "      a", "    ]")
            ),
            Row(
                "after an `iex>` line's opening bracket", listOf("    iex> [▮", "    ...>   a", "    ...> ]"), "1,\n2,",
                listOf("    iex> [1,", "           2,▮", "    ...>   a", "    ...> ]")
            ),
            Row("in a quote", listOf("> ab▮"), PARAGRAPHS, listOf("> abone", "", "two", "three▮")),
            Row("after an item in a quote", listOf("> - ab▮"), PARAGRAPHS, listOf("> - abone", "", "two", "three▮")),
            Row("after a quote in an item", listOf("- > ab▮"), PARAGRAPHS, listOf("- > abone", "", "  two", "  three▮")),
            Row("before an interpolation", listOf("cd ▮#{@a}"), PARAGRAPHS, listOf("cd one", "", "two", "three▮#{@a}")),
            Row("before an interpolation", listOf("▮#{@a}"), PARAGRAPHS, listOf("one", "", "two", "three▮#{@a}")),
            Row(
                "before an interpolation", listOf("- bc ▮#{@a}"), PARAGRAPHS,
                listOf("- bc one", "", "  two", "  three▮#{@a}")
            ),
            Row(
                "on a line an interpolation starts", listOf("a #{", "    x", "} cd▮"), PARAGRAPHS,
                listOf("a #{", "    x", "} cdone", "", "two", "three▮")
            ),
            Row(
                "in a code block, after an interpolation of lines", listOf("    foo(#{", "  a", "}) b▮"), "b = 2\nc = 3",
                listOf("    foo(#{", "  a", "}) bb = 2", "    c = 3▮")
            ),
            // The text before the caret on the file's line is shorter than the code's column
            Row(
                "in a code block, right after an interpolation of lines", listOf("    foo(#{", "  a", "})▮"),
                "b = 2\nc = 3", listOf("    foo(#{", "  a", "})b = 2", "    c = 3▮")
            ),
            Row(
                "in a fence in an item, after an interpolation of lines",
                listOf("- item", "", "  ```", "  #{f(", "      1)} = 1▮", "  ```"), "b = 2\nc = 3",
                listOf("- item", "", "  ```", "  #{f(", "      1)} = 1b = 2", "  c = 3▮", "  ```")
            ),
            Row(
                "after an item's interpolation of lines", listOf("- a #{", "  x", "}▮"), "b = 2\nc = 3",
                listOf("- a #{", "  x", "}b = 2", "  c = 3▮")
            )
        )

        val ELSEWHERE = listOf(
            "the module's body" to "defmodule T do\n  ▮\nend\n",
            "a function" to "defmodule T do\n  def f do\n    ▮\n  end\nend\n",
            "after a heredoc" to "defmodule T do\n  def f do\n    x = \"\"\"\n    a\n    \"\"\"\n    ▮\n  end\nend\n",
            "before the opening quotes" to "defmodule T do\n  def f do\n    x = ▮\"\"\"\n    a\n    \"\"\"\n  end\nend\n",
            "a one-line string" to "defmodule T do\n  def f do\n    x = \"a▮b\"\n  end\nend\n",
            "a one-line ~H" to "defmodule T do\n  def f(assigns) do\n    ~H\"<p>▮</p>\"\n  end\nend\n",
            "an interpolation" to "defmodule T do\n  def f do\n    x = \"\"\"\n    a #{▮}\n    \"\"\"\n  end\nend\n",
            "an interpolation on one line" to
                "defmodule T do\n  def f do\n    x = ~s\"\"\"\n    a #{▮b}\n    \"\"\"\n  end\nend\n",
            "an interpolation in documentation" to
                "defmodule T do\n  @doc \"\"\"\n  a #{\n    ▮\n  }\n  \"\"\"\n  def f, do: 1\nend\n"
        )

        /** This line of a [DOCUMENTATION_ROWS] text in a heredoc closed at [closing]. */
        fun String.closedAt(closing: Int): String = when {
            startsWith("⇤") -> removePrefix("⇤")
            isEmpty() -> this
            else -> " ".repeat(closing) + this
        }
    }
}
