package org.elixir_lang.injection.markdown

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.injection.partsOutsideInterpolations
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.decodedTextStart
import java.util.regex.Pattern

internal const val CODE_BLOCK_INDENT = "    "
internal const val CODE_BLOCK_INDENT_LENGTH = CODE_BLOCK_INDENT.length
internal const val IEX_PROMPT = "iex> "
internal const val IEX_PROMPT_LENGTH = IEX_PROMPT.length
internal const val IEX_CONTINUATION = "...> "
internal const val IEX_CONTINUATION_LENGTH = IEX_CONTINUATION.length
internal const val EXCEPTION_PREFIX = "** ("
internal const val DEBUG_PREFIX = "*DBG* "

internal val LIST_START_PATTERN: Pattern =
    Pattern.compile("(?<indent>\\s*)(?<marker>[-*+]|\\d+\\.)(?:(?<text> \\S+.*)|[ \\t]*)\n")
internal val INDENTED_PATTERN: Pattern = Pattern.compile("(?<indent>\\s*).*\n")

/** One `addPlace` of Markdown: [suffix] is text that is not in the host at all. */
internal class MarkdownPlace(val rangeInHost: TextRange, val suffix: String)

/**
 * How the Markdown in a documentation heredoc is injected: the [places] to register, and the host ranges
 * they take their text from.
 *
 * No place may overlap the Elixir injected into a code block, because the platform discards one of two
 * injected documents whose host ranges overlap, and a Markdown place reaching across a code block would
 * cost the whole documentation its Markdown. That is why a code line's indent, `iex> ` prompt and newline
 * ride on the neighbouring place as synthetic text instead of taking a place of their own, and why the runs
 * between code blocks are as long as they are - each place is a shred, and validating the injected document
 * walks every shred on nearly every access.
 *
 * The synthetic text is always a suffix, on an empty place at the body's start where no place precedes it: after
 * an edit, the platform's reparse loses what the escaper drops at the start of a place that has a prefix.
 */
internal class MarkdownInjection(val places: List<MarkdownPlace>, val contentRanges: List<TextRange>)

/**
 * The range, relative to [documentation], covering every heredoc line.
 */
internal fun markdownRangeInHost(documentation: HeredocLiteral): TextRange? =
    documentation.heredocLineList.takeIf { it.isNotEmpty() }?.let { heredocLineList ->
        val hostStartOffset = documentation.textRange.startOffset

        TextRange(
            heredocLineList.first().textRange.startOffset - hostStartOffset,
            heredocLineList.last().textRange.endOffset - hostStartOffset
        )
    }

internal enum class LineKind {
    LIST_START, LIST_CONTINUATION, PROSE, BLANK, CODE;

    /**
     * Whether a line of this kind ends the code block, and the exception output, before it: a paragraph does,
     * in a list item as outside one. A blank line does not, as a code block holds blank lines.
     */
    val endsCodeBlock: Boolean
        get() = this == LIST_START || this == LIST_CONTINUATION || this == PROSE
}

/**
 * One heredoc line's split between Markdown and Elixir, relative to the host documentation heredoc.
 *
 * [markdownLength] is how much of [lineMarkdownText], from its start, Markdown keeps; the rest, when
 * [kind] is [LineKind.CODE] and it is shorter than [lineMarkdownText], is the Elixir a code block owns.
 * Every other kind keeps the whole line, so [markdownLength] equals [lineMarkdownText]'s length.
 */
internal class ClassifiedLine(
    val kind: LineKind,
    val lineStartRelativeToQuote: Int,
    val markdownOffsetRelativeToQuote: Int,
    val lineMarkdownText: String,
    val markdownLength: Int
) {
    /**
     * The Elixir a code block owns on this line, relative to the host documentation heredoc - `null`
     * when Markdown keeps the whole line. The one place this is computed, so the Markdown and Elixir
     * injections can never disagree about where a code line's split falls.
     */
    val elixirRangeRelativeToQuote: TextRange?
        get() = if (markdownLength < lineMarkdownText.length) {
            TextRange.from(markdownOffsetRelativeToQuote + markdownLength, lineMarkdownText.length - markdownLength)
        } else {
            null
        }
}

private const val TAB_WIDTH = 4

/** The Markdown column after [char] at [column]: a tab advances to the next multiple of [TAB_WIDTH]. */
private fun advance(column: Int, char: Char): Int =
    if (char == '\t') column + TAB_WIDTH - column % TAB_WIDTH else column + 1

private fun columns(text: CharSequence): Int = text.fold(0, ::advance)

/**
 * The offset in [text] where Markdown column [column] begins: that of the character a tab reaching past it starts at,
 * or `null` when [text] ends before it.
 */
private fun offsetAtColumn(text: String, column: Int): Int? {
    var current = 0

    for ((offset, char) in text.withIndex()) {
        val next = advance(current, char)

        if (current >= column || next > column) return offset

        current = next
    }

    return text.length.takeIf { current >= column }
}

/** A list item of the Markdown being classified: [indent] is its marker's column and [contentIndent] the column after it. */
private class ListItem(val indent: Int, val contentIndent: Int) {
    /** The column a code block in the item starts at. */
    val codeColumn: Int
        get() = contentIndent + CODE_BLOCK_INDENT_LENGTH
}

private val CLASSIFIED_LINES: Key<CachedValue<List<ClassifiedLine>>> = Key.create("ELIXIR_MARKDOWN_CLASSIFIED_LINES")

/**
 * Walks [documentation] once, classifying every heredoc line for both the Markdown and the Elixir
 * injection, so the two agree on where a code block starts and ends and where `** (`'s exception output
 * stops. The open list items and `inException` used to be tracked separately by each injection's own walk; kept
 * only here, they cannot drift out of step between them.
 *
 * A line contributes the text Elixir decodes from it, which starts after the heredoc prefix, or after the
 * line's own whitespace when that is shorter, so that the heredoc's own indentation does not read as an
 * indented code block. No line Elixir keeps is skipped, blank lines included. A code block's lines
 * contribute the four-space indent - plus the `iex> ` prompt, which is prose
 * to Markdown - because their code is injected as Elixir instead. Exception and `*DBG*` output is not
 * code, so it is contributed whole.
 *
 * The open list items are kept outermost first, so that a line indented back to an outer item's content
 * returns to it. After a blank line, a line stays in the innermost item it is indented to the content of, the
 * column after its marker (CommonMark); directly after a line of the item, anything indented past the item's
 * own indent continues it. A line four columns past an item's content after a blank line opens a code block
 * inside the item, which is code like any other, cut at its own indent: it, the lines as far in as it and the
 * blank lines between them are classified as the code lines below.
 *
 * Cached per [documentation]: `LiteralTextEscaper.decode` calls into this by way of [markdownInjection] on
 * nearly every access to the injected document - once per shred, per `DocumentWindowImpl.isValid()` call -
 * so an uncached walk costs O(shreds x lines) per access rather than O(lines) once.
 */
internal fun classifyLines(documentation: HeredocLiteral): List<ClassifiedLine> =
    CachedValuesManager.getCachedValue(documentation, CLASSIFIED_LINES) {
        CachedValueProvider.Result.create(computeClassifiedLines(documentation), documentation)
    }

private fun computeClassifiedLines(documentation: HeredocLiteral): List<ClassifiedLine> {
    val indentation = documentation.heredocPrefix.textLength
    val hostStartOffset = documentation.textRange.startOffset
    val items = ArrayList<ListItem>()
    var afterBlank = false
    var inListCode = false
    var inException = false

    val result = mutableListOf<ClassifiedLine>()

    // A line Markdown keeps whole
    fun wholeLine(kind: LineKind, lineStart: Int, markdownOffsetRelativeToQuote: Int, lineMarkdownText: String) {
        if (kind.endsCodeBlock) inException = false

        result.add(
            ClassifiedLine(kind, lineStart, markdownOffsetRelativeToQuote, lineMarkdownText, lineMarkdownText.length)
        )
    }

    // Closes the items whose content [indent] does not reach
    fun closeItemsPast(indent: Int) {
        while (items.isNotEmpty() && indent < items.last().contentIndent) items.removeLast()
    }

    fun continuesList(indent: Int): Boolean =
        items.isNotEmpty() && indent < items.last().codeColumn

    for (line in documentation.heredocLineList) {
        val textStart = line.decodedTextStart(indentation)

        // Only the last line of an unterminated heredoc can be empty
        if (textStart == line.textLength) continue

        val lineMarkdownText = line.text.substring(textStart)

        val lineStart = line.textRange.startOffset - hostStartOffset
        val markdownOffsetRelativeToQuote = lineStart + textStart
        // Markdown's blank line holds only spaces and tabs, so a no-break space is text
        val blank = CharArrayUtil.containsOnlyWhiteSpaces(lineMarkdownText)
        val followsBlank = afterBlank

        afterBlank = blank

        val listStartMatcher = LIST_START_PATTERN.matcher(lineMarkdownText)

        val listIndent = if (listStartMatcher.matches()) columns(listStartMatcher.group("indent")) else null

        // A marker with nothing after it is an empty item of the open list, unless it is deep enough to be the item's code
        if (listIndent != null && (listStartMatcher.group("text") != null || continuesList(listIndent))) {
            // A new item is nested in the items whose content it is indented to, and a sibling of the others
            closeItemsPast(listIndent)

            items.add(ListItem(listIndent, listIndent + listStartMatcher.group("marker").length + 1))
            inListCode = false

            wholeLine(LineKind.LIST_START, lineStart, markdownOffsetRelativeToQuote, lineMarkdownText)
            continue
        }

        // A blank line never ends a list: the next non-blank line's indent decides
        if (items.isNotEmpty() && !blank) {
            val indentedMatcher = INDENTED_PATTERN.matcher(lineMarkdownText)

            if (indentedMatcher.matches()) {
                val indent = columns(indentedMatcher.group("indent"))

                if (followsBlank) {
                    // The line belongs to the innermost item it is indented to the content of
                    closeItemsPast(indent)
                } else if (indent <= items.last().indent) {
                    items.clear()
                }

                inListCode = items.isNotEmpty() && !continuesList(indent) && (followsBlank || inListCode)
            }
        }

        if (items.isNotEmpty() && !inListCode) {
            wholeLine(LineKind.LIST_CONTINUATION, lineStart, markdownOffsetRelativeToQuote, lineMarkdownText)
            continue
        }

        val codeStart = when {
            // A code block in a list item is indented from the item's content, not from the margin
            inListCode -> offsetAtColumn(lineMarkdownText, items.last().codeColumn)
            lineMarkdownText.startsWith(CODE_BLOCK_INDENT) -> CODE_BLOCK_INDENT_LENGTH
            else -> null
        }

        if (codeStart == null) {
            // A line that is not code-indented, but still blank, is not prose - it is a blank line *inside* a
            // code block (CommonMark allows one between two indented-code paragraphs) and must not end an
            // open Elixir code block, the way a real prose line does.
            val kind = if (blank) LineKind.BLANK else LineKind.PROSE

            wholeLine(kind, lineStart, markdownOffsetRelativeToQuote, lineMarkdownText)
            continue
        }

        val lineCodeText = lineMarkdownText.substring(codeStart)

        val markdownLength = when {
            lineCodeText.startsWith(IEX_PROMPT) -> {
                inException = false

                codeStart + IEX_PROMPT_LENGTH
            }

            lineCodeText.startsWith(IEX_CONTINUATION) -> {
                // Resetting here is a deliberate tradeoff, not an oversight: a plain line right after
                // `** (Error)` -> `...> code` now falls to the `else` branch below with `inException`
                // already false, so its own text (past the indent) goes to Elixir instead of staying
                // whole as exception prose - see exception_continuation_plain_line.ex and
                // WalkClassificationInjectionTest.testExceptionThenContinuationThenPlainLineIsCodeNotProse.
                // The alternative - not resetting here - is what caused Markdown and Elixir to disagree
                // about that same plain line's range in the first place (see the test just above that
                // one), which cost the whole documentation its Markdown or its Elixir. A stray syntax
                // squiggle on one sample line is the accepted price for that not happening.
                inException = false

                codeStart + IEX_CONTINUATION_LENGTH
            }

            lineCodeText.startsWith(DEBUG_PREFIX) -> {
                inException = false

                lineMarkdownText.length
            }

            lineCodeText.startsWith(EXCEPTION_PREFIX) -> {
                inException = true

                lineMarkdownText.length
            }

            else -> {
                if (inException) {
                    lineMarkdownText.length
                } else {
                    codeStart
                }
            }
        }

        result.add(
            ClassifiedLine(LineKind.CODE, lineStart, markdownOffsetRelativeToQuote, lineMarkdownText, markdownLength)
        )
    }

    return result
}

private val MARKDOWN_INJECTION: Key<CachedValue<MarkdownInjection>> = Key.create("ELIXIR_MARKDOWN_INJECTION")

/**
 * Splits [documentation] into the Markdown to inject and the [MarkdownPlace]s that carry it, from the
 * shared [classifyLines] walk.
 *
 * Cached per [documentation] for the same reason [classifyLines] is: [LiteralTextEscaper.decode] calls
 * this once per shred on nearly every access to the injected document.
 */
internal fun markdownInjection(documentation: HeredocLiteral): MarkdownInjection =
    CachedValuesManager.getCachedValue(documentation, MARKDOWN_INJECTION) {
        CachedValueProvider.Result.create(computeMarkdownInjection(documentation), documentation)
    }

private fun computeMarkdownInjection(documentation: HeredocLiteral): MarkdownInjection {
    val places = mutableListOf<MarkdownPlace>()
    val contentRanges = mutableListOf<TextRange>()
    val pending = StringBuilder()
    var runStartOffset = -1
    var runContentStart = 0
    var runEndOffset = -1

    // Puts the pending text, which is not in the host, after the places so far
    fun addPending() {
        if (pending.isEmpty()) return

        val last = places.removeLastOrNull()
            ?: markdownRangeInHost(documentation)?.startOffset?.let { MarkdownPlace(TextRange(it, it), "") }
            ?: return

        places.add(MarkdownPlace(last.rangeInHost, last.suffix + pending))
        pending.setLength(0)
    }

    fun closeRun() {
        val content = contentRanges.subList(runContentStart, contentRanges.size)

        partsOutsideInterpolations(documentation, TextRange(runStartOffset, runEndOffset))
            // One holding none of the run's content is indentation alone, before an interpolation
            .filter { part ->
                // The content is in order: only the first range ending past the part's start can be in it
                val first = -content.binarySearch { if (it.endOffset <= part.startOffset) -1 else 1 } - 1

                content.getOrNull(first)?.intersectsStrict(part) == true
            }
            .forEach { places.add(MarkdownPlace(it, "")) }

        runStartOffset = -1
    }

    for (classifiedLine in classifyLines(documentation)) {
        val lineMarkdownText = classifiedLine.lineMarkdownText
        val markdownOffsetRelativeToQuote = classifiedLine.markdownOffsetRelativeToQuote
        val lineMarkdownTextLength = classifiedLine.markdownLength

        // A non-null elixirRangeRelativeToQuote is what marks a code line: the rest of it is the Elixir
        if (classifiedLine.elixirRangeRelativeToQuote != null) {
            if (runStartOffset >= 0) closeRun()

            // The line's newline is the Elixir's, so Markdown is owed one, or the next line joins this one
            pending.append(lineMarkdownText, 0, lineMarkdownTextLength).append('\n')
        } else {
            if (runStartOffset < 0) {
                // From the line's start, so that every line's column in the injected document is its column in the host,
                // which Markdown's editing handlers read. The indentation still decodes to nothing
                runStartOffset = classifiedLine.lineStartRelativeToQuote
                runContentStart = contentRanges.size
                // The code lines' text rides on the place before this run, as no place of its own
                addPending()
            }

            contentRanges.addAll(
                partsOutsideInterpolations(documentation, TextRange.from(markdownOffsetRelativeToQuote, lineMarkdownTextLength))
            )

            runEndOffset = markdownOffsetRelativeToQuote + lineMarkdownTextLength
        }
    }

    if (runStartOffset >= 0) closeRun()

    // Documentation ending in a code block, or of code lines only, still owes Markdown the block's indent
    addPending()

    return MarkdownInjection(places, contentRanges)
}
