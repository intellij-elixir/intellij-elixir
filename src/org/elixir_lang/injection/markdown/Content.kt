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
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.plugins.markdown.lang.parser.MarkdownParserManager
import java.util.regex.Pattern

internal const val CODE_BLOCK_INDENT_LENGTH = 4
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
 * The range, relative to [heredoc], covering every heredoc line.
 */
internal fun heredocLinesRangeInHost(heredoc: HeredocLiteral): TextRange? =
    heredoc.heredocLineList.takeIf { it.isNotEmpty() }?.let { heredocLineList ->
        val hostStartOffset = heredoc.textRange.startOffset

        TextRange(
            heredocLineList.first().textRange.startOffset - hostStartOffset,
            heredocLineList.last().textRange.endOffset - hostStartOffset
        )
    }

/** Whether [line] is blank to Markdown: it holds only spaces and tabs, so a no-break space is text. */
internal fun isBlankLine(line: CharSequence): Boolean = CharArrayUtil.containsOnlyWhiteSpaces(line)

/** A doctest prompt: `iex> ` starts an expression, and `...> ` goes on with it. */
internal enum class Prompt { IEX, CONTINUATION }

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
    val markdownLength: Int,
    /** The doctest prompt Markdown keeps before a code line's Elixir, if any. */
    val prompt: Prompt?
) {
    /**
     * The Elixir a code block owns on this line before its newline, relative to the host documentation heredoc - `null`
     * when Markdown keeps the whole line, and empty when the Elixir owns only the newline. The one place this is
     * computed, so the Markdown and Elixir injections can never disagree about where a code line's split falls.
     */
    val elixirRangeRelativeToQuote: TextRange?
        get() = if (ownsElixir) {
            TextRange(
                markdownOffsetRelativeToQuote + markdownLength,
                markdownOffsetRelativeToQuote + lineMarkdownText.length - (if (elixirOwnsNewline) 1 else 0)
            )
        } else {
            null
        }

    /** Whether the line's newline is the Elixir's: a code line's, but for an unterminated heredoc's last line. */
    val elixirOwnsNewline: Boolean
        get() = ownsElixir && lineMarkdownText.endsWith('\n')

    private val ownsElixir: Boolean
        get() = markdownLength < lineMarkdownText.length
}

private const val TAB_WIDTH = 4

/** The Markdown column after [char] at [column]: a tab advances to the next multiple of [TAB_WIDTH]. */
private fun advance(column: Int, char: Char): Int =
    if (char == '\t') column + TAB_WIDTH - column % TAB_WIDTH else column + 1

internal fun columns(text: CharSequence): Int = text.fold(0, ::advance)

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

/**
 * The column a list item's text starts at, as CommonMark counts it: past its marker, which ends at [markerEnd] of [line],
 * and 1 to 4 columns of blanks, or 1 after more of them or where no text follows. [line] is without the heredoc's
 * indentation, as tab stops count from the text's column 0.
 */
internal fun listContentColumn(line: CharSequence, markerEnd: Int): Int {
    val markerColumn = columns(line.subSequence(0, markerEnd))
    val textStart = CharArrayUtil.shiftForward(line, markerEnd, " \t")
    val gap = columns(line.subSequence(0, textStart)) - markerColumn
    val hasText = textStart < line.length && line[textStart] != '\n'

    return markerColumn + if (hasText && gap <= CODE_BLOCK_INDENT_LENGTH) gap else 1
}

/** A list item of the Markdown being classified: [indent] is its marker's column and [contentIndent] the column after it. */
private class ListItem(val indent: Int, val contentIndent: Int) {
    /** The column a code block in the item starts at. */
    val codeColumn: Int
        get() = contentIndent + CODE_BLOCK_INDENT_LENGTH
}

/**
 * A heredoc line starting at [lineStart] in the host documentation heredoc, whose decoded [text] is at [textOffset], before
 * it is classified.
 */
private class WholeLine(val lineStart: Int, val textOffset: Int, val text: String) {
    /** This line as [kind], of which Markdown keeps [markdownLength], by default all of it. */
    fun classified(kind: LineKind, markdownLength: Int = text.length, prompt: Prompt? = null) =
        ClassifiedLine(kind, lineStart, textOffset, text, markdownLength, prompt)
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
 * contribute the indent - plus the `iex> ` prompt, which is prose to Markdown - because their code is
 * injected as Elixir instead. Exception and `*DBG*` output is not code, so it is contributed whole.
 *
 * The open list items are kept outermost first, so that a line indented back to an outer item's content
 * returns to it. After a blank line, a line stays in the innermost item it is indented to the content of, the
 * column after its marker (CommonMark); directly after a line of the item, anything indented past the item's
 * own indent continues it. A code block inside an item, four columns past the item's content, is code like any
 * other, cut at its own indent: its lines, the lines as far in as it and the blank lines between them are
 * classified as the code lines below.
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

    // Closes the items whose content [indent] does not reach
    fun closeItemsPast(indent: Int) {
        while (items.isNotEmpty() && indent < items.last().contentIndent) items.removeLast()
    }

    fun continuesList(indent: Int): Boolean =
        items.isNotEmpty() && indent < items.last().codeColumn

    // Every line whole, as a `.md` file of the documentation holds it, before any is classified
    val wholeLines = documentation.heredocLineList.mapNotNull { line ->
        val textStart = line.decodedTextStart(indentation)

        // Only the last line of an unterminated heredoc can be empty
        if (textStart == line.textLength) return@mapNotNull null

        val lineStart = line.textRange.startOffset - hostStartOffset

        WholeLine(lineStart, lineStart + textStart, line.text.substring(textStart))
    }
    val isCodeInMarkdown by lazy { readAsIndentedCode(documentation, wholeLines) }

    fun addWhole(line: WholeLine, kind: LineKind) {
        if (kind.endsCodeBlock) inException = false

        result.add(line.classified(kind))
    }

    for ((index, whole) in wholeLines.withIndex()) {
        val lineMarkdownText = whole.text
        val blank = isBlankLine(lineMarkdownText)
        val followsBlank = afterBlank

        afterBlank = blank

        val listStartMatcher = LIST_START_PATTERN.matcher(lineMarkdownText)

        val listIndent = if (listStartMatcher.matches()) columns(listStartMatcher.group("indent")) else null

        // A marker with nothing after it is an empty item of the open list, unless it is deep enough to be the item's code
        if (listIndent != null && (listStartMatcher.group("text") != null || continuesList(listIndent))) {
            // A new item is nested in the items whose content it is indented to, and a sibling of the others
            closeItemsPast(listIndent)

            val contentIndent = listContentColumn(lineMarkdownText, listStartMatcher.end("marker"))

            items.add(ListItem(listIndent, contentIndent))
            inListCode = false

            addWhole(whole, LineKind.LIST_START)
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

                inListCode = items.isNotEmpty() && !continuesList(indent) && isCodeInMarkdown[index]
            }
        }

        if (items.isNotEmpty() && !inListCode) {
            addWhole(whole, LineKind.LIST_CONTINUATION)
            continue
        }

        val codeStart = if (inListCode) {
            // A code block in a list item is indented from the item's content, not from the margin
            offsetAtColumn(lineMarkdownText, items.last().codeColumn)
        } else {
            offsetAtColumn(lineMarkdownText.takeWhile { it == ' ' || it == '\t' }, CODE_BLOCK_INDENT_LENGTH)
        }?.takeIf { isCodeInMarkdown[index] }

        if (codeStart == null) {
            addWhole(whole, if (blank) LineKind.BLANK else LineKind.PROSE)
            continue
        }

        val lineCodeText = lineMarkdownText.substring(codeStart)
        val prompt = when {
            lineCodeText.startsWith(IEX_PROMPT) -> Prompt.IEX
            lineCodeText.startsWith(IEX_CONTINUATION) -> Prompt.CONTINUATION
            else -> null
        }

        val markdownLength = when {
            prompt == Prompt.IEX -> {
                inException = false

                codeStart + IEX_PROMPT_LENGTH
            }

            prompt == Prompt.CONTINUATION -> {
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

        result.add(whole.classified(LineKind.CODE, markdownLength, prompt))
    }

    return result
}

/** The ranges, relative to [documentation], that Markdown reads of what it keeps of [line]. */
private fun markdownParts(documentation: HeredocLiteral, line: ClassifiedLine): List<TextRange> =
    partsOutsideInterpolations(documentation, TextRange.from(line.markdownOffsetRelativeToQuote, line.markdownLength))

/** The text Markdown is given for [line]. */
private fun markdownText(documentation: HeredocLiteral, line: ClassifiedLine): String =
    if (line.elixirRangeRelativeToQuote != null) {
        // The line's newline is the Elixir's, so Markdown is owed one, or the next line joins this one
        line.lineMarkdownText.substring(0, line.markdownLength) + if (line.elixirOwnsNewline) "\n" else ""
    } else {
        markdownParts(documentation, line).joinToString("") {
            it.shiftLeft(line.markdownOffsetRelativeToQuote).substring(line.lineMarkdownText)
        }
    }

/**
 * Whether Markdown reads each of [wholeLines], all of [documentation]'s, as part of an indented code block. They are read
 * together, as the lines after a whitespace line decide whether it is in one.
 */
private fun readAsIndentedCode(documentation: HeredocLiteral, wholeLines: List<WholeLine>): BooleanArray {
    val markdown = StringBuilder()
    val textStarts = IntArray(wholeLines.size) { index ->
        val lineStart = markdown.length
        // Every kind but code is kept whole, so the kind does not change the text
        markdown.append(markdownText(documentation, wholeLines[index].classified(LineKind.PROSE)))
        // Past the line's indent, which a list item the line is in takes part of
        CharArrayUtil.shiftForward(markdown, lineStart, " \t")
    }
    val isCode = BooleanArray(textStarts.size)
    var line = 0

    // The code blocks are met in the order of the lines, so one pass over each matches them
    fun markCodeBlocks(node: ASTNode) {
        if (node.type == MarkdownElementTypes.CODE_BLOCK) {
            while (line < textStarts.size && textStarts[line] < node.startOffset) line++
            while (line < textStarts.size && textStarts[line] < node.endOffset) isCode[line++] = true
        } else {
            node.children.forEach(::markCodeBlocks)
        }
    }
    markCodeBlocks(MarkdownParserManager.parseContent(markdown))

    return isCode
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
            ?: heredocLinesRangeInHost(documentation)?.startOffset?.let { MarkdownPlace(TextRange(it, it), "") }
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
        // A non-null elixirRangeRelativeToQuote is what marks a code line: the rest of it is the Elixir
        if (classifiedLine.elixirRangeRelativeToQuote != null) {
            if (runStartOffset >= 0) closeRun()

            pending.append(markdownText(documentation, classifiedLine))
        } else {
            if (runStartOffset < 0) {
                // From the line's start, so that every line's column in the injected document is its column in the host,
                // which Markdown's editing handlers read. The indentation still decodes to nothing
                runStartOffset = classifiedLine.lineStartRelativeToQuote
                runContentStart = contentRanges.size
                // The code lines' text rides on the place before this run, as no place of its own
                addPending()
            }

            contentRanges.addAll(markdownParts(documentation, classifiedLine))

            runEndOffset = classifiedLine.markdownOffsetRelativeToQuote + classifiedLine.markdownLength
        }
    }

    if (runStartOffset >= 0) closeRun()

    // Documentation ending in a code block, or of code lines only, still owes Markdown the block's indent
    addPending()

    return MarkdownInjection(places, contentRanges)
}
