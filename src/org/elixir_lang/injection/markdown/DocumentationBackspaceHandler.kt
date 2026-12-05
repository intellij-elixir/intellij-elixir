package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.LanguageBackspaceModeOverride
import com.intellij.codeInsight.editorActions.SmartBackspaceMode
import com.intellij.injected.editor.EditorWindow
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.actionSystem.EditorWriteActionHandler
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedCaret
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil

/**
 * Backspace with only whitespace before the caret on a documentation line, which never leaves a line left of the
 * closing indent: where [platformIndent] keeps the indent a one-character delete would leave, it does what a `.md` file
 * does, and otherwise it passes the press on through [keepingTheFloor].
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

        if (project == null || offset == lineStart ||
            !CharArrayUtil.isEmptyOrSpaces(document.charsSequence, lineStart, offset)
        ) {
            return next.execute(editor, caret, dataContext)
        }

        val markdown = documentationMarkdownAt(project, host, offset) ?: return next.execute(editor, caret, dataContext)
        val answer = " ".repeat(DocumentUtil.getIndentLength(document, offset) - 1)

        if (platformIndent(answer, document, offset) { markdown.heredoc } === LineIndentProvider.DO_NOT_ADJUST) {
            asMarkdown(host, hostCaret, markdown)
        } else {
            keepingTheFloor(project, host, hostCaret) { next.execute(editor, caret, dataContext) }
        }
    }

    /** Backspace at the text start of a line the floor keeps, as a `.md` file's Backspace at its column 0. */
    private fun asMarkdown(host: Editor, caret: Caret, markdown: DocumentationMarkdown) {
        val document = host.document
        val line = document.getLineNumber(caret.offset)

        // On the first content line there is nothing before it to delete
        if (document.getLineNumber(markdown.heredoc.textRange.startOffset) == line - 1) return

        val lineStart = document.getLineStartOffset(line)
        val textStart = DocumentUtil.getLineStartIndentedOffset(document, line)
        val previousStart = document.getLineStartOffset(line - 1)
        val previousEnd = CharArrayUtil.shiftBackward(document.charsSequence, lineStart - 2, " \t") + 1

        if (previousEnd == previousStart) {
            document.deleteString(previousStart, lineStart)
            caret.moveToOffset(textStart - (lineStart - previousStart))
            return
        }

        val spacing = joinedLinesSpacing(markdown.window, textStart)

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
     * Runs [press] and, where it leaves a line whose indent it changed left of the closing indent, moves every line whose
     * indent it changed right by the closing indent: Markdown's list unindent and the platform's smart Backspace write
     * through the window, whose column 0 is the host's, while a `.md` file's column 0 is the closing indent.
     */
    private fun keepingTheFloor(project: Project, host: Editor, caret: Caret, press: () -> Unit) {
        val document = host.document
        val lineCount = document.lineCount
        val indentsBefore = mutableMapOf<Int, Int>()
        val listening = Disposer.newDisposable()

        document.addDocumentListener(object : DocumentListener {
            override fun beforeDocumentChange(event: DocumentEvent) {
                val first = document.getLineNumber(event.offset)
                val last = document.getLineNumber(event.offset + event.oldLength)

                for (line in first..last) {
                    indentsBefore.getOrPut(line) { indentLength(document, line) }
                }
            }
        }, listening)

        try {
            press()
        } finally {
            Disposer.dispose(listening)
        }

        // A press that joins lines unindents none
        if (document.lineCount != lineCount) return

        val changed = indentsBefore.filter { (line, before) -> indentLength(document, line) != before }.keys
        val documentation = changed.firstNotNullOfOrNull { line ->
            val lineStart = document.getLineStartOffset(line)

            documentationMarkdownAt(project, host, lineStart)?.heredoc?.takeIf { heredoc ->
                platformIndent(" ".repeat(indentLength(document, line)), document, lineStart) { heredoc } ===
                    LineIndentProvider.DO_NOT_ADJUST
            }
        } ?: return

        val shift = " ".repeat(closingIndent(documentation))
        val caretLine = document.getLineNumber(caret.offset)
        val fromCaretToLineEnd = document.getLineEndOffset(caretLine) - caret.offset

        for (line in changed) {
            document.insertString(document.getLineStartOffset(line), shift)
        }

        caret.moveToOffset(document.getLineEndOffset(caretLine) - fromCaretToLineEnd)
    }

    private fun indentLength(document: Document, line: Int): Int =
        DocumentUtil.getIndentLength(document, document.getLineStartOffset(line))
}
