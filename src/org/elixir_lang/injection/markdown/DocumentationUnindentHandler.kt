package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.actionSystem.EditorWriteActionHandler
import com.intellij.psi.impl.source.tree.injected.InjectedCaret
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil

/**
 * Shift+Tab, which never leaves a line of documentation's Markdown left of the closing indent: where the press would, it
 * changes nothing.
 */
internal class DocumentationUnindentHandler(private val next: EditorActionHandler) :
    EditorWriteActionHandler.ForEachCaret() {
    override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?): Boolean =
        next.isEnabled(editor, caret, dataContext)

    override fun executeWriteAction(editor: Editor, caret: Caret, dataContext: DataContext?) {
        val project = editor.project ?: return next.execute(editor, caret, dataContext)
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val hostCaret = (caret as? InjectedCaret)?.delegate ?: caret
        val offset = hostCaret.offset
        val selectionStart = hostCaret.selectionStart
        val selectionEnd = hostCaret.selectionEnd
        val recorded = RecordedPress(host.document)

        // Markdown's list unindent, having taken an item's lines left of the closing indent, no longer finds the item and
        // throws
        val thrown = try {
            recorded.run { next.execute(editor, caret, dataContext) }
            null
        } catch (e: RuntimeException) {
            if (e is ControlFlowException) throw e
            e
        }

        if (documentationLeftOfItsClosingIndent(project, host, recorded.linesWithChangedIndent()) == null) {
            thrown?.let { throw it }
            return
        }

        recorded.undo()
        hostCaret.moveToOffset(offset)
        hostCaret.setSelection(selectionStart, selectionEnd)
    }
}
