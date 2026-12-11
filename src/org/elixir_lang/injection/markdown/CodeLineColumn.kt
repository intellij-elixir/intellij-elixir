package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.formatting.FormatterEx
import com.intellij.formatting.FormattingContext
import com.intellij.formatting.FormattingMode
import com.intellij.lang.LanguageFormatting
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.codeStyle.modifier.TransientCodeStyleSettings
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.psi.HeredocLiteral
import java.util.concurrent.ConcurrentHashMap

/**
 * The column past [documentation]'s closing indent where line [line] (an index into its heredoc lines) starts its text,
 * or, with [newLineAfter], where a new line after it starts.
 *
 * - A line with Elixir: the column that puts its Elixir at the code column (where its Elixir starts, past any `iex> ` or
 *   `...> `) plus the Elixir indent its code block gives the line. A `...>` line takes the column of the `iex>` above it.
 * - A new line after a line with Elixir, or a blank line right after one: the code column plus the indent the code block
 *   gives a new line there.
 * - Anything else: `null`.
 *
 * With [window], line [line] is read as the window's line, which an edit has taken out of its code block.
 */
@JvmOverloads
internal fun codeLineHostColumn(
    documentation: HeredocLiteral,
    line: Int,
    newLineAfter: Boolean = false,
    window: WindowLine? = null
): Int? =
    hostColumn(documentation, line, newLineAfter, window)?.minus(closingIndent(documentation))

/** A window line's Elixir as the injection saw it before an edit: its [text] and the host column its Elixir starts at. */
internal class WindowLine(val text: String, val codeColumn: Int)

private fun hostColumn(documentation: HeredocLiteral, line: Int, newLineAfter: Boolean, window: WindowLine?): Int? {
    val lines = classifyLines(documentation)
    val hasElixir = { i: Int -> lines.getOrNull(i)?.elixirRangeRelativeToQuote != null }

    return when {
        // A window line stands in only for a line the edit has taken out of its code block
        window != null -> if (hasElixir(line)) null else CodeLineColumns(documentation, line to window).own(line)
        newLineAfter -> if (hasElixir(line)) codeLineColumns(documentation).newLineAfter(line) else null
        hasElixir(line) -> codeLineColumns(documentation).own(line)
        lines.getOrNull(line)?.kind == LineKind.BLANK && hasElixir(line - 1) ->
            codeLineColumns(documentation).newLineAfter(line - 1)
        else -> null
    }
}

private val CODE_LINE_COLUMNS: Key<CachedValue<CodeLineColumns>> = Key.create("ELIXIR_MARKDOWN_CODE_LINE_COLUMNS")

private fun codeLineColumns(documentation: HeredocLiteral): CodeLineColumns =
    CachedValuesManager.getCachedValue(documentation, CODE_LINE_COLUMNS) {
        // An `.editorconfig` hands the file a transient copy of the settings, whose own tracker never moves
        val settings = CodeStyle.getSettings(documentation.containingFile)
        val style = if (settings is TransientCodeStyleSettings) settings.dependencies else listOf(settings.modificationTracker)

        CachedValueProvider.Result.create(CodeLineColumns(documentation), documentation, *style.toTypedArray())
    }

/** One code block's Elixir as the injection holds it: its text and its Elixir lines. */
private class Fragment(val text: String, val lines: List<FragmentLine>)

/**
 * An Elixir line of a [Fragment]: its heredoc index, start in the fragment's text, code column, leading whitespace and
 * prompt.
 */
private class FragmentLine(val index: Int, val start: Int, val codeColumn: Int, val leading: Int, val prompt: Prompt?)

/** The columns of [documentation]'s code lines, kept per line, with [window] standing in for one of them. */
private class CodeLineColumns(
    private val documentation: HeredocLiteral,
    private val window: Pair<Int, WindowLine>? = null
) {
    private val ownColumns = ConcurrentHashMap<Int, Int>()
    private val newLineColumns = ConcurrentHashMap<Int, Int>()
    private val heredocLines by lazy { documentation.heredocLineList }
    private val blocks by lazy { codeBlocks(documentation, window?.first) }

    fun own(line: Int): Int? {
        ownColumns[line]?.let { return it }
        val fragment = fragment(line) ?: return null
        val indent = indenter(fragment.text, FormattingMode.ADJUST_INDENT)
        var answer: Int? = null
        var promptColumn: Int? = null

        for (each in fragment.lines) {
            val textColumn = firstTextColumn(each.index)
            if (each.prompt == Prompt.IEX) promptColumn = textColumn
            val column = if (each.prompt == Prompt.CONTINUATION) {
                // doctest reads the text after `...> ` as typed, so the prompt stays under its `iex>`
                promptColumn ?: textColumn
            } else {
                textColumn - each.leading + indent(each.start)
            }
            ownColumns[each.index] = column
            if (each.index == line) answer = column
        }

        return answer
    }

    fun newLineAfter(line: Int): Int? {
        newLineColumns[line]?.let { return it }
        val fragment = fragment(line) ?: return null
        val i = fragment.lines.indexOfFirst { it.index == line }
        val end = fragment.lines.getOrNull(i + 1)?.start ?: fragment.text.length
        val withNewLine = fragment.text.substring(0, end) + "\n" + fragment.text.substring(end)
        val column = fragment.lines[i].codeColumn + indenter(withNewLine, FormattingMode.ADJUST_INDENT_ON_ENTER)(end)
        newLineColumns[line] = column
        return column
    }

    private fun windowLine(line: Int): WindowLine? = window?.takeIf { it.first == line }?.second

    private fun lineText(line: Int): String = windowLine(line)?.text ?: heredocLines[line].text

    /** The host column of [line]'s first character after its leading spaces and tabs. */
    private fun firstTextColumn(line: Int): Int =
        (windowLine(line)?.codeColumn ?: 0) + CharArrayUtil.shiftForward(lineText(line), 0, " \t")

    /** The code block holding [line]'s Elixir, as the injection holds it. */
    private fun fragment(line: Int): Fragment? {
        val block = blocks.firstOrNull { lines -> lines.any { it.index == line } } ?: return null
        val classified = classifyLines(documentation)
        val escaper = documentation.createLiteralTextEscaper()
        val builder = StringBuilder()
        val lines = mutableListOf<FragmentLine>()

        for (each in block) {
            val start = builder.length
            val windowed = windowLine(each.index)
            if (windowed != null) {
                builder.append(windowed.text).append('\n')
            } else {
                for ((place, suffix) in each.places) {
                    // The injection's Elixir is the decoded text, as Elixir reads it
                    escaper.decode(place, builder)
                    builder.append(suffix.orEmpty())
                }
            }
            val classifiedLine = classified[each.index]
            val codeColumn = windowed?.codeColumn
                ?: (classifiedLine.elixirRangeRelativeToQuote!!.startOffset - classifiedLine.lineStartRelativeToQuote)
            val leading = CharArrayUtil.shiftForward(builder, start, " \t") - start

            lines += FragmentLine(each.index, start, codeColumn, leading, classifiedLine.prompt)
        }

        return Fragment(builder.toString(), lines)
    }

    /** The columns of the indent the formatter, in [mode], gives the line of [text] at an offset. */
    private fun indenter(text: String, mode: FormattingMode): (Int) -> Int {
        val fragment = PsiFileFactory.getInstance(documentation.project)
            .createFileFromText("fragment.ex", ElixirLanguage, text)
        val settings = CodeStyle.getSettings(documentation.containingFile)
        val builder = LanguageFormatting.INSTANCE.forContext(fragment) ?: return { 0 }
        val range = TextRange.allOf(text)
        val model = builder.createModel(FormattingContext.create(fragment, range, settings, mode))
        val indentOptions = settings.getIndentOptionsByFile(fragment)

        return { offset ->
            FormatterEx.getInstanceEx().getLineIndent(model, settings, indentOptions, offset, range)
                ?.let { indentColumns(it, indentOptions.TAB_SIZE) }
                ?: 0
        }
    }
}

/** The columns [indent] spans, where a tab reaches the next tab stop [tabSize] columns on. */
internal fun indentColumns(indent: CharSequence, tabSize: Int): Int =
    EditorUtil.calcColumnNumber(null, indent, 0, indent.length, tabSize)
