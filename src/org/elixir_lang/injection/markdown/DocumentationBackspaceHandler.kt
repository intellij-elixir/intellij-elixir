package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.LanguageBackspaceModeOverride
import com.intellij.codeInsight.editorActions.SmartBackspaceMode
import com.intellij.injected.editor.EditorWindow
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.actionSystem.EditorWriteActionHandler
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedCaret
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.injection.templateAt
import org.elixir_lang.psi.HeredocLiteral

/**
 * Backspace with only whitespace before the caret on a line of documentation or of a template sigil's heredoc, which
 * never leaves a line left of the closing indent: where [platformIndent] keeps the indent a one-character delete would
 * leave, it does what a file does at its column 0. Otherwise it passes the press on through [keepingTheFloor].
 */
internal class DocumentationBackspaceHandler(private val next: EditorActionHandler) :
    EditorWriteActionHandler.ForEachCaret() {
    override fun executeWriteAction(editor: Editor, caret: Caret, dataContext: DataContext?) {
        val project = editor.project
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val hostCaret = (caret as? InjectedCaret)?.delegate ?: caret
        val document = host.document
        val offset = hostCaret.offset
        val lineStart = DocumentUtil.getLineStartOffset(offset, document)

        // Past the line's end, the platform's Backspace only moves the caret, as a `.md` file's does
        if (project == null || offset == lineStart || columnsPastTheLineEnd(host, hostCaret) > 0 ||
            !CharArrayUtil.isEmptyOrSpaces(document.charsSequence, lineStart, offset)
        ) {
            return next.execute(editor, caret, dataContext)
        }

        val markdown = documentationMarkdownAt(project, host, offset)
        val heredoc = markdown?.heredoc ?: templateAt(project, host, offset)
            ?: return next.execute(editor, caret, dataContext)
        val answer = " ".repeat(DocumentUtil.getIndentLength(document, offset) - 1)

        if (platformIndent(answer, document, offset) { heredoc } === LineIndentProvider.DO_NOT_ADJUST) {
            atColumnZero(host, hostCaret, heredoc, markdown?.window)
        } else {
            // In documentation a tab reaches Markdown's tab stop, which sets its list levels
            val written = markdown?.window?.document ?: document
            val tabSize = CodeStyle.getSettings(project).getIndentOptionsByDocument(project, written).TAB_SIZE

            keepingTheFloor(host, hostCaret, heredoc, tabSize) { next.execute(editor, caret, dataContext) }
        }
    }

    /**
     * Backspace at the text start of a line of [heredoc] the floor keeps, as a file's own Backspace at its column 0.
     * [markdown] is the window of documentation's Markdown; a template has no formatter to space the joined lines.
     */
    private fun atColumnZero(host: Editor, caret: Caret, heredoc: HeredocLiteral, markdown: EditorWindow?) {
        val document = host.document
        val line = document.getLineNumber(caret.offset)

        // On the first content line there is nothing before it to delete
        if (heredocLineAt(heredoc, document, caret.offset) == 0) return

        val lineStart = document.getLineStartOffset(line)
        val textStart = DocumentUtil.getLineStartIndentedOffset(document, line)
        val previousStart = document.getLineStartOffset(line - 1)
        val previousEnd = CharArrayUtil.shiftBackward(document.charsSequence, lineStart - 2, " \t") + 1

        if (previousEnd == previousStart) {
            document.deleteString(previousStart, lineStart)
            caret.moveToOffset(textStart - (lineStart - previousStart))
            return
        }

        val spacing = markdown?.let { joinedLinesSpacing(it, textStart) }

        if (spacing == null) {
            document.deleteString(lineStart - 1, textStart)
            caret.moveToOffset(lineStart - 1)
        } else {
            document.replaceString(previousEnd, textStart, " ".repeat(spacing))
            caret.moveToOffset(previousEnd + spacing)
        }
    }

    /**
     * The spacing for lines joined at [hostOffset] in the documentation's Markdown, open in [window], as its own
     * Backspace asks for it, or `null` where that Backspace deletes only the line break: where Unindent on Backspace, as
     * the platform's Backspace handlers read it for the file, is not To proper indent position.
     */
    private fun joinedLinesSpacing(window: EditorWindow, hostOffset: Int): Int? {
        val file = window.injectedFile
        val mode = CodeInsightSettings.getInstance().backspaceMode
        val fileMode = LanguageBackspaceModeOverride.INSTANCE.forLanguage(file.language)?.getBackspaceMode(file, mode) ?: mode

        if (fileMode != SmartBackspaceMode.AUTOINDENT) return null

        val offset = window.document.hostToInjected(hostOffset)

        return CodeStyle.getJoinedLinesSpacing(window, file.language, offset, true)
    }

    /**
     * Runs [press] and, where it leaves a line whose indent it changed left of [heredoc]'s closing indent, moves every
     * line whose indent it changed right by one amount: the closing indent where that leaves each of them left of the
     * column it was in, with tab stops every [tabSize], and otherwise what brings the leftmost to it. Markdown's list
     * unindent writes through the window, whose column 0 is the host's, while a `.md` file's column 0 is the closing
     * indent; the platform's smart Backspace can write a column of the host's own.
     */
    private fun keepingTheFloor(host: Editor, caret: Caret, heredoc: HeredocLiteral, tabSize: Int, press: () -> Unit) {
        val document = host.document
        val recorded = RecordedPress(document)

        recorded.run(press)

        val changed = recorded.linesWithChangedIndent()

        if (changed.none { isLeftOfClosingIndent(document, document.getLineStartOffset(it)) { heredoc } }) return

        val closing = closingIndent(heredoc)
        val leftmost = changed.minOf { recorded.indent(it).length }
        val byClosing = " ".repeat(closing)
        val staysLeft = changed.all {
            indentColumns(byClosing + recorded.indent(it), tabSize) < indentColumns(recorded.indentBefore(it), tabSize)
        }
        val shift = if (staysLeft) byClosing else " ".repeat(closing - leftmost)
        val caretLine = document.getLineNumber(caret.offset)
        val fromCaretToLineEnd = document.getLineEndOffset(caretLine) - caret.offset

        for (line in changed) {
            document.insertString(document.getLineStartOffset(line), shift)
        }

        caret.moveToOffset(document.getLineEndOffset(caretLine) - fromCaretToLineEnd)
    }
}
