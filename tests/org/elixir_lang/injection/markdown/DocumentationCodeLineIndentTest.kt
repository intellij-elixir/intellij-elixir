package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.extensions.LoadingOrder
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.ElixirFileType
import org.elixir_lang.PlatformTestCase
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.plugins.markdown.lang.parser.MarkdownParserManager

/**
 * Where a gesture leaves a line of documentation's Elixir: past the heredoc's closing indent, at the column its code block
 * gives it plus the Elixir indent of the code around it.
 *
 * Each row runs a gesture on the host editor of a documentation heredoc and compares the heredoc's lines, from the one
 * after its opener to its closing, with dots for spaces and `⏎` for newlines.
 */
class DocumentationCodeLineIndentTest : PlatformTestCase() {
    private var files = 0

    fun testACodeLineIsIndentedInItsCodeBlock() =
        assertRows(PLACED_IN_THEIR_CODE_BLOCK + if (isPlatform263OrLater) PLACED_IN_THEIR_CODE_BLOCK_FROM_263 else emptyList())

    // From 2026.3 the platform carries a fragment's indent from before Enter to after it in the data context, which a
    // headless test holds only weakly
    fun testEnterBetweenBracesKeepsItsIndentThroughAGarbageCollection() {
        if (!isPlatform263OrLater) return

        EnterHandlerDelegate.EP_NAME.point.registerExtension(
            GarbageCollectionAfterEnter,
            LoadingOrder.FIRST,
            testRootDisposable
        )

        assertRows(PLACED_IN_THEIR_CODE_BLOCK_FROM_263)
    }

    // A whole-file Reformat moves the closing to the attribute's indent, and the code with it
    fun testAWholeFileReformatMovesTheCodeWithTheHeredoc() = assertRows(MOVED_WITH_THE_HEREDOC)

    fun testEnterAtACodeLinesStartKeepsTheLineInItsCodeBlock() = assertRows(AT_A_CODE_LINES_START)

    fun testLinesThatAreNotDocumentationsElixirKeepTheirPlace() = assertRows(NOT_DOCUMENTATIONS_ELIXIR)

    fun testACodeLineAlreadyInItsCodeBlockStays() = assertRows(ALREADY_IN_ITS_CODE_BLOCK)

    fun testEnterAtTheStartOfAContinuationPromptAtClosingIndentZero() = assertRows(
        enters("continuation", 0, "Text.⏎⏎····iex>·1·+⏎····⏎····<caret>...>·1⏎····2⏎⏎Second.⏎\"\"\"").toList()
    )

    // ---- Reformat Code over a selection that takes the opener's line but not the closing ----

    // A known limit: the code is placed from the opener's indent as the document stands before the Reformat, so it is
    // as far from where it belongs as the Reformat moves the opener
    fun testReformatOfTheOpenerWithTheClosingAtFour() = assertSelectionReformat(opener = 4, closing = 4, code = 6)

    fun testReformatOfTheOpenerWithTheClosingAtTwo() = assertSelectionReformat(opener = 4, closing = 2, code = 4)

    fun testReformatOfAnOpenerThatStaysWithTheClosingAtFour() = assertSelectionReformat(opener = 2, closing = 4, code = 8)

    /**
     * Reformat Code, with `mix format` off, over a selection from the start of the `@doc` line, written at [opener], to
     * the end of a code block's `end` line, in a heredoc closed at [closing], puts `def f do` at column [code].
     */
    private fun assertSelectionReformat(opener: Int, closing: Int, code: Int) {
        fun source(openerAt: Int, proseAt: Int, codeAt: Int, selected: Boolean): String {
            val (start, end) = if (selected) "<selection>" to "<caret></selection>" else "" to ""

            return "defmodule Doc do\n" +
                "$start${" ".repeat(openerAt)}@doc \"\"\"\n" +
                "${" ".repeat(proseAt)}Text.\n\n" +
                "${" ".repeat(codeAt)}def f do\n" +
                "${" ".repeat(codeAt + 2)}:ok\n" +
                "${" ".repeat(codeAt)}end$end\n\n" +
                "${" ".repeat(closing)}Second.\n" +
                "${" ".repeat(closing)}\"\"\"\n\n  def f(x), do: 1\nend\n"
        }

        withMixFormat(false) {
            myFixture.configureByText("selection${++files}.ex", source(opener, closing, closing + 4, selected = true))
            myFixture.performOnHost(IdeActions.ACTION_EDITOR_REFORMAT)
        }

        val host = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)

        assertEquals(dots(source(2, 2, code, selected = false)), dots(host.document.text))
    }

    // ---- Backspace at a tab-indented code line's start ----

    fun testBackspaceAtTheStartOfATabIndentedCodeLineInAListItem() {
        val source = documentationSource(listOf("* item", "", "\t\t<caret>x = 1", "", "Second."), 0, attribute = "@doc")
        val after = myFixture.textAfter("\b") { myFixture.configureByText("tab.ex", source) }

        assertEquals(
            dots(documentationSource(listOf("* item", "", "\t<caret>x = 1", "", "Second."), 0, attribute = "@doc")),
            dots(after)
        )
    }

    // ---- A closing written left of its attribute ----

    // A known limit: the formatter indents a line no further left than the line it is indented from, so a code line
    // under a closing written left of its attribute stays at the attribute's column, past its code block's
    fun testAutoIndentOfACodeLineUnderAClosingLeftOfItsAttribute() =
        assertAutoIndent("    <caret>y = 2", "      y = 2") { y, blank ->
            "defmodule A do\n  defmodule B do\n    defmodule C do\n      @doc \"\"\"\nText.\n\n    x = 1\n" +
                "$y\n$blank\nSecond.\n\"\"\"\n      def f, do: 1\n    end\n  end\nend\n"
        }

    // ---- Tabs before a heredoc's lines ----

    fun testAutoIndentOfACodeLineUnderAnAttributeIndentedWithATab() =
        assertAutoIndent("          <caret>x = 1", "        x = 1") { x, blank ->
            "defmodule A do\n\t@doc \"\"\"\n    Text.\n\n        w = 0\n$x\n$blank\n    Second.\n    \"\"\"\n\tdef f, do: 1\nend\n"
        }

    // Elixir strips a closing's tab as one character, so the code line takes one space for it
    fun testAutoIndentOfACodeLineUnderAClosingIndentedWithATab() =
        assertAutoIndent("\t          <caret>x = 1", "     x = 1") { x, blank ->
            "defmodule A do\n  @doc \"\"\"\n\tText.\n\n\t    w = 0\n$x\n$blank\n\tSecond.\n\t\"\"\"\n  def f, do: 1\nend\n"
        }

    // ---- Use tab character on for Elixir ----

    // The fragment's formatter indents `x = 1` by one tab, two columns wide. A known limit: the tabs it writes are
    // stripped by Elixir a character at a time and counted by Markdown to its own tab stops, so the row pins only the
    // line's column in the editor
    fun testAutoIndentOfANestedCodeLineWithTabCharacters() = withTabIndents {
        assertAutoIndentColumn("            <caret>x = 1", 8) { x, blank ->
            "defmodule A do\n  @doc \"\"\"\n  Text.\n\n      def f do\n$x\n$blank\n      end\n\n  Second.\n  \"\"\"\n  def f, do: 1\nend\n"
        }
    }

    fun testStartNewLineInsideADefWithTabCharacters() = withTabIndents {
        fun source(caretLine: String) =
            "defmodule A do\n  @doc \"\"\"\n  Text.\n\n      def f do$caretLine\n      end\n\n  Second.\n  \"\"\"\n  def f, do: 1\nend\n"

        myFixture.configureByText("tab_new_line.ex", source("<caret>"))
        perform(Gesture.START_NEW_LINE)

        assertEquals(dots(source("\n        <caret>")), dots(myFixture.topLevelEditorText()))
    }

    // ---- Escapes in the heredoc ----

    // The injection parses `\"""` as Elixir decodes it, `"""`, which closes the example's heredoc, so `end` closes `f`
    fun testAutoIndentAfterAnEscapedHeredocTerminatorInASigilDoc() =
        assertAutoIndent("            <caret>y = 1", "      y = 1") { y, blank ->
            "defmodule Doc do\n  @doc ~S\"\"\"\n  Builds a heredoc:\n\n      def f do\n        text = \\\"\"\"\n        body\n        \\\"\"\"\n      end\n$y\n$blank\n  Second.\n  \"\"\"\n  def f, do: :ok\nend\n"
        }

    /**
     * Auto-Indent of a line written as [before] leaves it as [after], in the text [source] gives with that line and the
     * blank line below it.
     */
    private fun assertAutoIndent(before: String, after: String, source: (line: String, blank: String) -> String) {
        myFixture.configureByText("auto_indent${++files}.ex", source(before, ""))
        perform(Gesture.AUTO_INDENT)

        // Auto-Indent of one line leaves the caret on the next line
        assertEquals(dots(source(after, "<caret>")), dots(myFixture.topLevelEditorText()))
    }

    /**
     * Auto-Indent of a line written as [before] starts its text at editor column [column], whatever whitespace reaches
     * it, and leaves the rest of the text [source] gives as it was.
     */
    private fun assertAutoIndentColumn(before: String, column: Int, source: (line: String, blank: String) -> String) {
        myFixture.configureByText("auto_indent${++files}.ex", source(before, ""))
        perform(Gesture.AUTO_INDENT)

        val index = source(before, "").lines().indexOfFirst { "<caret>" in it }
        val lines = myFixture.topLevelEditorText().lines().toMutableList()
        val indent = lines[index].takeWhile { it == ' ' || it == '\t' }
        val tabSize = CodeStyle.getSettings(project).getIndentOptions(ElixirFileType.INSTANCE).TAB_SIZE
        lines[index] = " ".repeat(EditorUtil.calcColumnNumber(null, indent, 0, indent.length, tabSize)) +
            lines[index].substring(indent.length)

        // Auto-Indent of one line leaves the caret on the next line
        assertEquals(
            dots(source(" ".repeat(column) + before.replace("<caret>", "").trimStart(), "<caret>")),
            dots(lines.joinToString("\n"))
        )
    }

    private fun withTabIndents(body: () -> Unit) =
        CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
            settings.getIndentOptions(ElixirFileType.INSTANCE).apply {
                USE_TAB_CHARACTER = true
                SMART_TABS = false
                TAB_SIZE = 2
                INDENT_SIZE = 2
            }
            body()
        }

    // ---- Prompts and blank lines as the injection reads them ----

    // An `iex>` written past its code block's column is plain code to the injection, so its `...>` line keeps its own place
    fun testReformatOfAnOverIndentedPromptAndItsContinuation() = assertRows(
        listOf(
            Expected("over-indented-prompt", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎······iex>·1·+<caret>⏎······...>·1⏎⏎··Second.⏎··\"\"\""),
            Expected("over-indented-prompt", Gesture.REFORMAT_MIX_OFF, 4, "····Text.⏎⏎········iex>·1·+<caret>⏎········...>·1⏎⏎····Second.⏎····\"\"\"")
        )
    )

    // A no-break space is text, so the line Enter leaves it on is a code line
    fun testEnterBeforeANoBreakSpaceKeepsItInTheCodeBlock() = assertRows(
        listOf(
            *enters("no-break-space-after-code", 2, "··Text.⏎⏎······x·=·1⏎······<caret>\u00A0⏎⏎··Second.⏎··\"\"\""),
            *enters("no-break-space-after-code", 4, "····Text.⏎⏎········x·=·1⏎········<caret>\u00A0⏎⏎····Second.⏎····\"\"\"")
        )
    )

    // ---- The platform's own parse of a quote's lazy line ----

    // From 2026.3 the platform's Markdown turns a quote's lazy continuation off, so the line opens an indented code block,
    // whose lines are documentation's Elixir
    fun testAQuotesLazyLinePastItsColumnIsCodeFrom263() {
        val text = "> a\n    lazy\n"
        val lazy = text.indexOf("lazy")
        val holders = generateSequence(MarkdownParserManager.parseContent(text)) { node ->
            node.children.firstOrNull { lazy >= it.startOffset && lazy < it.endOffset }
        }.map { it.type }.toList()

        assertEquals(isPlatform263OrLater, MarkdownElementTypes.CODE_BLOCK in holders)
        assertEquals(!isPlatform263OrLater, MarkdownElementTypes.PARAGRAPH in holders)
    }

    // ---- Rows ----

    private fun assertRows(rows: List<Expected>) = assertNoProblems {
        for (row in rows) {
            compare("${row.shape} ${row.gesture} closing ${row.closing}", row.region, region(after(row)))
        }
    }

    /** The host's text with its caret and selection after [row]'s gesture. */
    private fun after(row: Expected): String {
        val shape = SHAPES.getValue(row.shape)
        var text = ""

        withMixFormat(row.gesture.mixFormat) {
            myFixture.configureByText("row${++files}.ex", shape.source(row.closing))
            perform(row.gesture)
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            text = myFixture.topLevelEditorText(selections = true)
        }

        return text
    }

    private fun perform(gesture: Gesture) = gesture.perform(myFixture)
}

/** [shape]'s row at [closing] for Enter on the host and Enter typed, which leave the same [region]. */
private fun enters(shape: String, closing: Int, region: String): Array<Expected> =
    arrayOf(Gesture.ENTER_HOST, Gesture.ENTER_TYPED).map { Expected(shape, it, closing, region) }.toTypedArray()

/** The heredoc's lines in [text], from the one after its opener to its closing, as [Expected.region] shows them. */
private fun region(text: String): String {
    val lines = text.split("\n")
    val open = lines.indexOfFirst { it.trimEnd().endsWith("\"\"\"") && it.replace(MARKERS, "").trim() != "\"\"\"" }
    val close = lines.indexOfLast { it.replace(MARKERS, "").trim() == "\"\"\"" }
    val shown = if (open !in 0..close) text else lines.subList(open + 1, close + 1).joinToString("\n")

    return shown.replace(' ', '·').replace("\n", "⏎").replace("\t", "->")
}

private val MARKERS = Regex("<caret>|</?selection>")

/** Registered first, it collects garbage between every `preprocessEnter` and the post-processor that reads the indent. */
private object GarbageCollectionAfterEnter : EnterHandlerDelegate {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        System.gc()
        System.gc()

        return EnterHandlerDelegate.Result.Continue
    }
}

private enum class Gesture(val perform: CodeInsightTestFixture.() -> Unit, val mixFormat: Boolean = false) {
    ENTER_HOST({ performOnHost(IdeActions.ACTION_EDITOR_ENTER) }),
    ENTER_TYPED({ type('\n') }),
    AUTO_INDENT({ performOnHost(IdeActions.ACTION_EDITOR_AUTO_INDENT_LINES) }),
    REFORMAT_MIX_OFF({ performOnHost(IdeActions.ACTION_EDITOR_REFORMAT) }),
    REFORMAT_MIX_ON({ performOnHost(IdeActions.ACTION_EDITOR_REFORMAT) }, mixFormat = true),
    START_NEW_LINE({ performOnHost(IdeActions.ACTION_EDITOR_START_NEW_LINE) }),
    SMART_ENTER({ performOnHost(IdeActions.ACTION_EDITOR_COMPLETE_STATEMENT) }),
    MOVE_DOWN({ performOnHost(IdeActions.ACTION_MOVE_STATEMENT_DOWN_ACTION) }),
    EMACS_TAB({ performOnHost(IdeActions.ACTION_EDITOR_EMACS_TAB) })
}

/** What [gesture] leaves of the heredoc's lines in [shape] at [closing] indent, shown as [region] shows them. */
private class Expected(val shape: String, val gesture: Gesture, val closing: Int, val region: String)

private enum class Holder { DOC, DOC_SIGIL, MODULEDOC, FUNCTION }

/** Documentation lines written at closing indent 0: [preamble], then [code], held by [host]. */
private class Shape(val code: List<String>, val preamble: List<String> = emptyList(), val host: Holder = Holder.DOC) {
    fun source(closing: Int): String {
        val lines = indented(listOf("Text.", "") + preamble + code + listOf("", "Second."), closing)

        return when (host) {
            Holder.DOC -> documentationSource(lines, closing, attribute = "@doc")
            Holder.DOC_SIGIL -> documentationSource(lines, closing, open = "~S\"\"\"", attribute = "@doc")
            Holder.MODULEDOC -> documentationSource(lines, closing, attribute = "@moduledoc")
            Holder.FUNCTION -> functionHeredocSource("x = ", lines, closing)
        }
    }
}

private val DEF_UNINDENTED = listOf("    def f do", "    :ok", "       end")

/** [lines] with the caret at the end of line [line], or, for `null`, all of them selected. */
private fun marked(lines: List<String>, line: Int?): List<String> = lines.mapIndexed { i, it ->
    when {
        line == null && i == 0 -> it.takeWhile { c -> c == ' ' } + "<selection>" + it.trimStart(' ')
        line == null && i == lines.lastIndex -> "$it<caret></selection>"
        i == line -> "$it<caret>"
        else -> it
    }
}

/** Shapes `<id>-<line>`, the caret at that line's end, and `<id>-all`, every line selected. */
private fun family(id: String, lines: List<String>, host: Holder = Holder.DOC): List<Pair<String, Shape>> =
    lines.indices.map { "$id-$it" to Shape(marked(lines, it), host = host) } +
        ("$id-all" to Shape(marked(lines, null), host = host))

private val SHAPES: Map<String, Shape> = mapOf(
    "one-line" to Shape(listOf("    x = 1<caret>")),
    "inside-def" to Shape(listOf("    def f do", "      :ok<caret>", "    end")),
    "def-head" to Shape(listOf("    def f do<caret>", "    end")),
    "between-braces" to Shape(listOf("    x = %{<caret>}")),
    "open-brace" to Shape(listOf("    x = %{<caret>")),
    "prompt" to Shape(listOf("    iex> 1 + 1<caret>")),
    "prompt-def-head" to Shape(listOf("    iex> def f do<caret>", "    ...> end")),
    "continuation" to Shape(listOf("    iex> 1 +", "    <caret>...> 1", "    2")),
    "in-a-list-item" to Shape(listOf("      x = 1<caret>"), preamble = listOf("* item", "")),
    "inside-def-mid-word" to Shape(listOf("    def f do", "      :o<caret>k", "    end", "    x = 1")),
    "one-line-at-start" to Shape(listOf("    <caret>x = 1")),
    "inside-def-at-start" to Shape(listOf("    def f do", "      <caret>:ok", "    end")),
    "prompt-at-start" to Shape(listOf("    iex> <caret>1 + 1")),
    "over-indented-prompt" to Shape(listOf("      iex> 1 +<caret>", "    ...> 1")),
    "no-break-space-after-code" to Shape(listOf("    x = 1<caret>\u00A0"))
) + family("unindented-def", DEF_UNINDENTED) +
    family("unindented-def-in-a-sigil", DEF_UNINDENTED, Holder.DOC_SIGIL) +
    family("unindented-def-in-a-function-heredoc", DEF_UNINDENTED, Holder.FUNCTION) +
    family("list-item-text", listOf("* item", "    more text")) +
    family("fenced-def", listOf("```", "    def f do", "    :ok", "```")) +
    family("lazy-line", listOf("Text", "    lazy")) +
    family("unindented-def-in-moduledoc", DEF_UNINDENTED, Holder.MODULEDOC) +
    family("def-around-a-blank-line", listOf("    def f do", "", "    :ok", "       end")) +
    family("doctest-exception", listOf("    iex> raise \"x\"", "    ** (RuntimeError) x"))

private val PLACED_IN_THEIR_CODE_BLOCK: List<Expected> = listOf(
    *enters("one-line", 2, "··Text.⏎⏎······x·=·1⏎······<caret>⏎⏎··Second.⏎··\"\"\""),
    *enters("one-line", 4, "····Text.⏎⏎········x·=·1⏎········<caret>⏎⏎····Second.⏎····\"\"\""),
    *enters("inside-def", 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎········<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    *enters("inside-def", 4, "····Text.⏎⏎········def·f·do⏎··········:ok⏎··········<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    *enters("def-head", 2, "··Text.⏎⏎······def·f·do⏎········<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    *enters("def-head", 4, "····Text.⏎⏎········def·f·do⏎··········<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    *enters("open-brace", 2, "··Text.⏎⏎······x·=·%{⏎······<caret>⏎⏎··Second.⏎··\"\"\""),
    *enters("open-brace", 4, "····Text.⏎⏎········x·=·%{⏎········<caret>⏎⏎····Second.⏎····\"\"\""),
    *enters("prompt", 2, "··Text.⏎⏎······iex>·1·+·1⏎···········<caret>⏎⏎··Second.⏎··\"\"\""),
    *enters("prompt", 4, "····Text.⏎⏎········iex>·1·+·1⏎·············<caret>⏎⏎····Second.⏎····\"\"\""),
    *enters("prompt-def-head", 2, "··Text.⏎⏎······iex>·def·f·do⏎·············<caret>⏎······...>·end⏎⏎··Second.⏎··\"\"\""),
    *enters("prompt-def-head", 4, "····Text.⏎⏎········iex>·def·f·do⏎···············<caret>⏎········...>·end⏎⏎····Second.⏎····\"\"\""),
    *enters("in-a-list-item", 2, "··Text.⏎⏎··*·item⏎⏎········x·=·1⏎········<caret>⏎⏎··Second.⏎··\"\"\""),
    *enters("in-a-list-item", 4, "····Text.⏎⏎····*·item⏎⏎··········x·=·1⏎··········<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎·········<caret>end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎··········:ok⏎···········<caret>end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······<selection>def·f·do⏎········:ok⏎······end<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········<selection>def·f·do⏎··········:ok⏎········end<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎······def·f·do⏎········:ok<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-1", Gesture.REFORMAT_MIX_OFF, 4, "····Text.⏎⏎········def·f·do⏎··········:ok<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    Expected("one-line", Gesture.START_NEW_LINE, 2, "··Text.⏎⏎······x·=·1⏎······<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("one-line", Gesture.START_NEW_LINE, 4, "····Text.⏎⏎········x·=·1⏎········<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("inside-def", Gesture.START_NEW_LINE, 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎········<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("inside-def", Gesture.START_NEW_LINE, 4, "····Text.⏎⏎········def·f·do⏎··········:ok⏎··········<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    Expected("def-head", Gesture.SMART_ENTER, 2, "··Text.⏎⏎······def·f·do⏎········<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("def-head", Gesture.SMART_ENTER, 4, "····Text.⏎⏎········def·f·do⏎··········<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    Expected("inside-def-mid-word", Gesture.MOVE_DOWN, 2, "··Text.⏎⏎······def·f·do⏎······end⏎······:o<caret>k⏎······x·=·1⏎⏎··Second.⏎··\"\"\""),
    Expected("inside-def-mid-word", Gesture.MOVE_DOWN, 4, "····Text.⏎⏎········def·f·do⏎········end⏎········:o<caret>k⏎········x·=·1⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎······end<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎········end<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎········<caret>⏎······:ok⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎··········<caret>⏎········:ok⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎······<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎········<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-2", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎·········end⏎·········<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-2", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········end⏎···········<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎·········<caret>end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎··········:ok⏎···········<caret>end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······<selection>def·f·do⏎········:ok⏎······end<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········<selection>def·f·do⏎··········:ok⏎········end<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎······def·f·do⏎········:ok<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-1", Gesture.REFORMAT_MIX_OFF, 4, "····Text.⏎⏎········def·f·do⏎··········:ok<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-sigil-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎······end<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-sigil-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎········end<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎········<caret>⏎······:ok⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎··········<caret>⏎········:ok⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎······<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎········<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-2", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎·········end⏎·········<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-2", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········end⏎···········<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎·········<caret>end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎··········:ok⏎···········<caret>end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······<selection>def·f·do⏎········:ok⏎······end<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········<selection>def·f·do⏎··········:ok⏎········end<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎······def·f·do⏎········:ok<caret>⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-1", Gesture.REFORMAT_MIX_OFF, 4, "····Text.⏎⏎········def·f·do⏎··········:ok<caret>⏎········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-moduledoc-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎······end<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-moduledoc-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎········end<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎········<caret>⏎⏎······:ok⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎··········<caret>⏎⏎········:ok⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-2", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎⏎······:ok⏎······<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-2", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎⏎········:ok⏎········<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-3", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎⏎······:ok⏎·········end⏎·········<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-3", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎⏎········:ok⏎···········end⏎···········<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······<selection>def·f·do⏎⏎········:ok⏎······end<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········<selection>def·f·do⏎⏎··········:ok⏎········end<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎⏎········:ok<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎⏎··········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("def-around-a-blank-line-3", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎⏎······:ok⏎······end<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-3", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎⏎········:ok⏎········end<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("doctest-exception-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······iex>·raise·\"x\"⏎···········<caret>⏎······**·(RuntimeError)·x⏎⏎··Second.⏎··\"\"\""),
    Expected("doctest-exception-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········iex>·raise·\"x\"⏎·············<caret>⏎········**·(RuntimeError)·x⏎⏎····Second.⏎····\"\"\""),
)

private val PLACED_IN_THEIR_CODE_BLOCK_FROM_263: List<Expected> = listOf(
    *enters("between-braces", 2, "··Text.⏎⏎······x·=·%{⏎········<caret>⏎······}⏎⏎··Second.⏎··\"\"\""),
    *enters("between-braces", 4, "····Text.⏎⏎········x·=·%{⏎··········<caret>⏎········}⏎⏎····Second.⏎····\"\"\""),
)

private val MOVED_WITH_THE_HEREDOC: List<Expected> = listOf(
    Expected("def-around-a-blank-line-1", Gesture.REFORMAT_MIX_OFF, 4, "··Text.⏎⏎······def·f·do⏎<caret>⏎········:ok⏎······end⏎⏎··Second.⏎··\"\"\""),
    Expected("def-around-a-blank-line-1", Gesture.REFORMAT_MIX_ON, 4, "··Text.⏎⏎······def·f·do⏎<caret>⏎········:ok⏎······end⏎⏎··Second.⏎··\"\"\""),
)

private val AT_A_CODE_LINES_START: List<Expected> = listOf(
    *enters("one-line-at-start", 2, "··Text.⏎⏎······⏎······<caret>x·=·1⏎⏎··Second.⏎··\"\"\""),
    *enters("one-line-at-start", 4, "····Text.⏎⏎········⏎········<caret>x·=·1⏎⏎····Second.⏎····\"\"\""),
    *enters("inside-def-at-start", 2, "··Text.⏎⏎······def·f·do⏎········⏎········<caret>:ok⏎······end⏎⏎··Second.⏎··\"\"\""),
    *enters("inside-def-at-start", 4, "····Text.⏎⏎········def·f·do⏎··········⏎··········<caret>:ok⏎········end⏎⏎····Second.⏎····\"\"\""),
    *enters("prompt-at-start", 2, "··Text.⏎⏎······iex>·⏎···········<caret>1·+·1⏎⏎··Second.⏎··\"\"\""),
    *enters("prompt-at-start", 4, "····Text.⏎⏎········iex>·⏎·············<caret>1·+·1⏎⏎····Second.⏎····\"\"\""),
)

private val NOT_DOCUMENTATIONS_ELIXIR: List<Expected> = listOf(
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎····<caret>⏎······:ok⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎······<caret>⏎········:ok⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎····<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎······<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.ENTER_HOST, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎·········end⏎····<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.ENTER_HOST, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········end⏎······<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎········def·f·do⏎······:ok<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······def·f·do⏎········:ok⏎·········<caret>end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········<caret>end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎···········end⏎<caret>⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········end⏎<caret>⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎········<selection>def·f·do⏎········:ok⏎···········end<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎········<selection>def·f·do⏎········:ok⏎···········end<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.REFORMAT_MIX_OFF, 2, "····Text.⏎⏎········def·f·do⏎········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.REFORMAT_MIX_OFF, 4, "····Text.⏎⏎········def·f·do⏎········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.REFORMAT_MIX_ON, 2, "··Text.⏎⏎······def·f·do⏎······:ok<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.REFORMAT_MIX_ON, 4, "····Text.⏎⏎········def·f·do⏎········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.EMACS_TAB, 2, "··Text.⏎⏎········def·f·do<caret>⏎······:ok⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-0", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do<caret>⏎········:ok⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎········:ok<caret>⏎·········end⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-1", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎········:ok<caret>⏎···········end⏎⏎····Second.⏎····\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎······def·f·do⏎······:ok⏎···········end<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("unindented-def-in-a-function-heredoc-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎········def·f·do⏎········:ok⏎···········end<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··*·item⏎··*·<caret>⏎······more·text⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····*·item⏎····*·<caret>⏎········more·text⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··*·item⏎······more·text⏎··*·<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····*·item⏎········more·text⏎····*·<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-0", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··*·item⏎······mo<caret>re·text⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-0", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··*·item⏎········mo<caret>re·text⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··*·item⏎······more·text⏎<caret>⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎····*·item⏎······more·text⏎<caret>⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··<selection>*·item⏎······more·text<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··<selection>*·item⏎······more·text<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎··*·item⏎······more·text<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.REFORMAT_MIX_OFF, 4, "··Text.⏎⏎··*·item⏎······more·text<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.REFORMAT_MIX_ON, 2, "··Text.⏎⏎··*·item⏎······more·text<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.REFORMAT_MIX_ON, 4, "··Text.⏎⏎··*·item⏎······more·text<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-0", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··*·item<caret>⏎······more·text⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-0", Gesture.EMACS_TAB, 4, "····Text.⏎⏎··*·item<caret>⏎········more·text⏎⏎····Second.⏎····\"\"\""),
    Expected("list-item-text-1", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··*·item⏎······more·text<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("list-item-text-1", Gesture.EMACS_TAB, 4, "····Text.⏎⏎····*·item⏎······more·text<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··```⏎··<caret>⏎······def·f·do⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····```⏎····<caret>⏎········def·f·do⏎········:ok⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····```⏎········def·f·do⏎········<caret>⏎········:ok⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-2", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok⏎······<caret>⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-2", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····```⏎········def·f·do⏎········:ok⏎········<caret>⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-3", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok⏎··```⏎··<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-3", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····```⏎········def·f·do⏎········:ok⏎····```⏎····<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-0", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··```⏎·····<caret>·def·f·do⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-0", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··```⏎·······<caret>·def·f·do⏎········:ok⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok<caret>⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎····```⏎······def·f·do⏎········:ok<caret>⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-2", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok⏎··```<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-2", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎····```⏎········def·f·do⏎······:ok⏎····```<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-3", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok⏎··```⏎<caret>⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-3", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎····```⏎········def·f·do⏎········:ok⏎··```⏎<caret>⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··<selection>```⏎······def·f·do⏎······:ok⏎··```<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··<selection>```⏎······def·f·do⏎······:ok⏎··```<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎··```⏎······def·f·do<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.REFORMAT_MIX_OFF, 4, "··Text.⏎⏎··```⏎······def·f·do<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.REFORMAT_MIX_ON, 2, "··Text.⏎⏎··```⏎······def·f·do<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.REFORMAT_MIX_ON, 4, "··Text.⏎⏎··```⏎······def·f·do<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-0", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··```<caret>⏎······def·f·do⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-0", Gesture.EMACS_TAB, 4, "····Text.⏎⏎··```<caret>⏎········def·f·do⏎········:ok⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-1", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··```⏎······def·f·do<caret>⏎······:ok⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-1", Gesture.EMACS_TAB, 4, "····Text.⏎⏎····```⏎······def·f·do<caret>⏎········:ok⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-2", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok<caret>⏎··```⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-2", Gesture.EMACS_TAB, 4, "····Text.⏎⏎····```⏎········def·f·do⏎······:ok<caret>⏎····```⏎⏎····Second.⏎····\"\"\""),
    Expected("fenced-def-3", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··```⏎······def·f·do⏎······:ok⏎··```<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("fenced-def-3", Gesture.EMACS_TAB, 4, "····Text.⏎⏎····```⏎········def·f·do⏎········:ok⏎··```<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-0", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··Text⏎··<caret>⏎······lazy⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-0", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····Text⏎····<caret>⏎········lazy⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-1", Gesture.ENTER_HOST, 2, "··Text.⏎⏎··Text⏎······lazy⏎··<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.ENTER_HOST, 4, "····Text.⏎⏎····Text⏎········lazy⏎····<caret>⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-0", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··Text⏎······<caret>lazy⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-0", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··Text⏎········<caret>lazy⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-1", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··Text⏎······lazy⏎<caret>⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎····Text⏎······lazy⏎<caret>⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-all", Gesture.AUTO_INDENT, 2, "··Text.⏎⏎··<selection>Text⏎······lazy<caret></selection>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-all", Gesture.AUTO_INDENT, 4, "····Text.⏎⏎··<selection>Text⏎······lazy<caret></selection>⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-1", Gesture.REFORMAT_MIX_OFF, 2, "··Text.⏎⏎··Text⏎······lazy<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.REFORMAT_MIX_OFF, 4, "··Text.⏎⏎··Text⏎······lazy<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.REFORMAT_MIX_ON, 2, "··Text.⏎⏎··Text⏎······lazy<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.REFORMAT_MIX_ON, 4, "··Text.⏎⏎··Text⏎······lazy<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-0", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··Text<caret>⏎······lazy⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-0", Gesture.EMACS_TAB, 4, "····Text.⏎⏎··Text<caret>⏎········lazy⏎⏎····Second.⏎····\"\"\""),
    Expected("lazy-line-1", Gesture.EMACS_TAB, 2, "··Text.⏎⏎··Text⏎······lazy<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("lazy-line-1", Gesture.EMACS_TAB, 4, "····Text.⏎⏎····Text⏎······lazy<caret>⏎⏎····Second.⏎····\"\"\""),
)

private val ALREADY_IN_ITS_CODE_BLOCK: List<Expected> = listOf(
    *enters("continuation", 2, "··Text.⏎⏎······iex>·1·+⏎······⏎······<caret>...>·1⏎······2⏎⏎··Second.⏎··\"\"\""),
    *enters("continuation", 4, "····Text.⏎⏎········iex>·1·+⏎········⏎········<caret>...>·1⏎········2⏎⏎····Second.⏎····\"\"\""),
    Expected("doctest-exception-1", Gesture.REFORMAT_MIX_OFF, 4, "··Text.⏎⏎······iex>·raise·\"x\"⏎······**·(RuntimeError)·x<caret>⏎⏎··Second.⏎··\"\"\""),
    Expected("doctest-exception-1", Gesture.REFORMAT_MIX_ON, 4, "··Text.⏎⏎······iex>·raise·\"x\"⏎······**·(RuntimeError)·x<caret>⏎⏎··Second.⏎··\"\"\""),
)
