package org.elixir_lang.injection

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.CopyPastePostProcessor
import com.intellij.codeInsight.editorActions.DefaultTypingActionsExtension
import com.intellij.codeInsight.editorActions.TextBlockTransferableData
import com.intellij.injected.editor.EditorWindow
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorModificationUtilEx
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.util.parents
import com.intellij.util.DocumentUtil
import org.elixir_lang.injection.markdown.closingIndent
import org.elixir_lang.injection.markdown.documentationPasteColumn
import org.elixir_lang.injection.markdown.heredocAt
import org.elixir_lang.injection.markdown.isBlankLine
import org.elixir_lang.psi.ElixirInterpolation
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.heredocLineTextStart
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable

/** The heredoc whose own text, not its opening line or Elixir interpolated into it, is at [offset] of [file]. */
private fun heredocTextIn(file: PsiFile, offset: Int): HeredocLiteral? =
    (file.findElementAt(offset)
        ?.parents(true)
        // An interpolation holds the offsets past its start: at its start, the heredoc's text before it ends
        ?.firstOrNull { it is HeredocLiteral || it is ElixirInterpolation && offset > it.textRange.startOffset }
        as? HeredocLiteral)
        ?.takeIf { offset > it.textRange.startOffset + it.text.indexOf('\n') }

/** [heredocTextIn] the file of the top-level editor [host], committing it first. */
private fun heredocTextAt(project: Project, host: Editor, offset: Int): HeredocLiteral? =
    heredocAt(project, host, offset)?.let { heredocTextIn(it.containingFile, offset) }

/**
 * Where a paste can put its text: the selection's start, or else the caret, and for a line copied with no selection the
 * start of the caret's line.
 */
private fun pasteOffsets(editor: Editor): List<Int> {
    val selection = editor.selectionModel

    return if (selection.hasSelection()) {
        listOf(selection.selectionStart)
    } else {
        val caret = editor.caretModel.offset

        listOf(caret, EditorUtil.getNotFoldedLineStartOffset(editor, caret))
    }
}

private val PASTE: Key<Paste> = Key.create("elixir.heredocPaste")

/**
 * A paste under way: the heredoc [places] its text can go in, by offset, the [fill] a paste at the caret puts between
 * the line's end and a caret in virtual space, and what was [copied]. All but the last are read before the text goes in,
 * as pasted quotes can end the heredoc.
 */
private class Paste(val places: Map<Int, Place>, val fill: String) {
    var copied: CopiedClosingIndent? = null
}

/** A heredoc's [closing] indent, and the [column] documentation gives pasted lines. */
private class Place(val closing: Int, val column: Int?)

/** How much of its heredoc's closing indent text copied out of a heredoc has, on its [first] line and on the others. */
internal class CopiedClosingIndent(val first: Int, val others: Int) : TextBlockTransferableData {
    override fun getFlavor(): DataFlavor = FLAVOR

    companion object {
        val FLAVOR = DataFlavor(CopiedClosingIndent::class.java, "Elixir closing indent")
    }
}

/** Records [CopiedClosingIndent] for text copied out of one heredoc. */
internal class HeredocCopy : CopyPastePostProcessor<CopiedClosingIndent>() {
    override fun collectTransferableData(
        file: PsiFile,
        editor: Editor,
        startOffsets: IntArray,
        endOffsets: IntArray
    ): List<CopiedClosingIndent> {
        val start = startOffsets.singleOrNull() ?: return emptyList()
        val heredoc = heredocTextIn(file, start)?.takeIf { it == heredocTextIn(file, endOffsets.single()) }
            ?: return emptyList()
        val closing = closingIndent(heredoc)
        val column = start - DocumentUtil.getLineStartOffset(start, editor.document)

        return if (closing == 0) emptyList() else listOf(CopiedClosingIndent(maxOf(0, closing - column), closing))
    }

    override fun extractTransferableData(content: Transferable): List<CopiedClosingIndent> =
        if (content.isDataFlavorSupported(CopiedClosingIndent.FLAVOR)) {
            listOfNotNull(content.getTransferData(CopiedClosingIndent.FLAVOR) as? CopiedClosingIndent)
        } else {
            emptyList()
        }

    // Collecting reads only the file it is given
    override fun requiresAllDocumentsToBeCommitted(editor: Editor, project: Project): Boolean = false

    override fun processTransferableData(
        project: Project,
        editor: Editor,
        bounds: RangeMarker,
        caretOffset: Int,
        indented: Ref<in Boolean>,
        values: List<CopiedClosingIndent>
    ) {
        editor.getUserData(PASTE)?.copied = values.single()
    }
}

/**
 * Places the lines pasted into a heredoc's text, counting columns from its closing indent, as a file of that text counts
 * from its column 0: they keep the indent they have, from the first line's column, or after text in documentation from
 * the column [documentationPasteColumn] gives. With only blanks before the caret, each line repeats them. "Reformat on
 * paste" set to None pastes as is.
 */
// TypingActionsExtension is experimental, and the platform offers no other way to say where a paste's lines go
@Suppress("UnstableApiUsage")
internal class HeredocPaste : DefaultTypingActionsExtension() {
    // A paste gets the host editor: a fragment's editor asks only for a typed closing brace
    override fun isSuitableContext(project: Project, editor: Editor): Boolean =
        editor !is EditorWindow && pasteOffsets(editor).any { heredocTextAt(project, editor, it) != null }

    override fun startPaste(project: Project, editor: Editor) {
        val places = pasteOffsets(editor).mapNotNull { offset ->
            heredocTextAt(project, editor, offset)?.let {
                offset to Place(closingIndent(it), documentationPasteColumn(project, editor, offset))
            }
        }
        val fill = if (editor.selectionModel.hasSelection()) {
            ""
        } else {
            EditorModificationUtilEx.calcStringToFillVirtualSpace(editor)
        }

        editor.putUserData(PASTE, Paste(places.toMap(), fill))
    }

    override fun endPaste(project: Project, editor: Editor) = editor.putUserData(PASTE, null)

    override fun format(
        project: Project,
        editor: Editor,
        howtoReformat: Int,
        startOffset: Int,
        endOffset: Int,
        anchorColumn: Int,
        indentBeforeReformat: Boolean,
        formatInjected: Boolean
    ) {
        val paste = editor.getUserData(PASTE)
        val place = paste?.places?.get(startOffset)

        if (paste == null || place == null) {
            // A typed closing brace, which asks as well, or a paste that goes in outside a heredoc's text
            super.format(project, editor, howtoReformat, startOffset, endOffset, anchorColumn, indentBeforeReformat, formatInjected)
        } else if (howtoReformat != CodeInsightSettings.NO_REFORMAT) {
            val document = editor.document
            val lineStart = DocumentUtil.getLineStartOffset(startOffset, document)
            val lineEnd = DocumentUtil.getLineEndOffset(endOffset, document)
            // Blanks filled into virtual space stand before the caret, as any others do. Only a paste at the caret
            // fills it, and leaves the caret at the text's end
            val atCaret = editor.caretModel.logicalPosition == editor.offsetToLogicalPosition(endOffset)
            val fill = if (atCaret) paste.fill else ""
            val text = document.getText(TextRange(startOffset, endOffset)).removePrefix(fill)
            val textStart = endOffset - text.length
            val lines = PastedLines(
                before = document.getText(TextRange(lineStart, textStart)),
                text = text,
                after = document.getText(TextRange(endOffset, lineEnd))
            )

            // [anchorColumn] counts the columns a tab spans, and Elixir one for each character of the closing indent
            val indentEnd = lineStart + heredocLineTextStart(lines.before, 0, place.closing)
            val column = place.column
                ?: (place.closing + anchorColumn - editor.offsetToLogicalPosition(indentEnd).column)

            // One change: a change for each line takes seconds in a long paste
            document.replaceString(
                textStart,
                endOffset,
                lines.placed(place.closing, column, paste.copied)
            )
        }
    }
}

/** Pasted [text], and what its first line has [before] it and its last [after] it. */
private class PastedLines(val before: String, val text: String, val after: String) {
    fun placed(closing: Int, column: Int, copied: CopiedClosingIndent?): String {
        val startsWithText = !text.startsWith('\n')
        val onlyBlanksBefore = isBlankLine(before)
        val indent = when {
            !startsWithText -> " ".repeat(closing)
            // Repeated, tabs and all: Elixir takes one character for each column of the closing indent
            onlyBlanksBefore -> before + " ".repeat(maxOf(0, closing - before.length))
            else -> " ".repeat(maxOf(closing, column))
        }
        val lines = text.split('\n')

        return lines.withIndex().joinToString("\n") { (index, line) ->
            val own = line.substring(heredocLineTextStart(line, 0, (if (index == 0) copied?.first else copied?.others) ?: 0))
            val added = when {
                index == 0 -> if (startsWithText && onlyBlanksBefore) indent.substring(before.length) else ""
                // What is left of the line after a paste ending in a line break: its blanks, filled so that text after
                // them is not left of the closing indent, or after text the closing indent
                index == lines.lastIndex && own.isEmpty() -> when {
                    !onlyBlanksBefore -> " ".repeat(closing)
                    isBlankLine(after) -> before.take(closing)
                    else -> before.take(closing).padEnd(closing - heredocLineTextStart(after, 0, closing))
                }
                isBlankLine(if (index == lines.lastIndex) own + after else own) -> ""
                else -> indent
            }

            added + own
        }
    }
}
