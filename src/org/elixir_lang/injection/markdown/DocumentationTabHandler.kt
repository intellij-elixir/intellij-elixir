package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.actionSystem.EditorWriteActionHandler
import com.intellij.openapi.editor.actions.EditorActionUtil
import com.intellij.psi.impl.source.tree.injected.InjectedCaret
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil

/**
 * Tab with only whitespace before the caret on a line of documentation's Markdown, which inserts what [textToTabStop]
 * gives. The platform's would count them from the host's column 0, which the Markdown's window holds.
 */
internal class DocumentationTabHandler(private val next: EditorActionHandler) : EditorWriteActionHandler.ForEachCaret() {
    override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?): Boolean =
        next.isEnabled(editor, caret, dataContext)

    override fun executeWriteAction(editor: Editor, caret: Caret, dataContext: DataContext?) {
        val project = editor.project
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val hostCaret = (caret as? InjectedCaret)?.delegate ?: caret
        val document = host.document
        val offset = hostCaret.offset
        val lineStart = DocumentUtil.getLineStartOffset(offset, document)

        if (project == null || hostCaret.hasSelection() ||
            !CharArrayUtil.isEmptyOrSpaces(document.charsSequence, lineStart, offset)
        ) {
            return next.execute(editor, caret, dataContext)
        }

        val markdown = documentationMarkdownAt(project, host, offset) ?: return next.execute(editor, caret, dataContext)
        val indent = document.charsSequence.subSequence(lineStart, offset)
        // Tab fills the virtual space the caret stands in past the line's end
        val text = " ".repeat(columnsPastTheLineEnd(host, hostCaret)) +
            textToTabStop(project, markdown, offset, indent, columnsRightOfTheOffset(host, hostCaret))

        // As the platform's Tab, so presses in a row undo as one
        CommandProcessor.getInstance().currentCommandGroupId = EditorActionUtil.EDIT_COMMAND_GROUP
        document.insertString(offset, text)
        hostCaret.moveToOffset(offset + text.length)
    }
}
