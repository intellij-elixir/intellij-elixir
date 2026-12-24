package org.elixir_lang.heex

import com.intellij.codeInsight.editorActions.TabOutScopesTracker
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil

private const val QUOTES = "\"'"
private val EQUALS_TYPED = Key.create<RangeMarker>("elixir.heex.equalsTyped")
private val LAST_TYPED = Key.create<Char>("elixir.heex.lastTyped")

/**
 * A `{` typed between the quotes the editor wrote after an attribute's `=` replaces them, so `class={@x}` isn't
 * written as `class="{@x}"`. Quotes the user typed stay.
 */
class AttributeBraceHandler : TypedHandlerDelegate() {
    override fun beforeCharTyped(
        c: Char,
        project: Project,
        editor: Editor,
        file: PsiFile,
        fileType: FileType,
    ): Result {
        if (!file.isInHeex()) return Result.CONTINUE

        val top = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        // Called once for each caret, each with its own quotes.
        val caret = top.caretModel.currentCaret
        val offset = caret.offset

        if (c == '{' && isBetweenQuotesAfterEquals(top, offset) && isEditorWritten(top, caret)) {
            top.document.deleteString(offset - 1, offset + 1)
        }

        caret.getUserData(EQUALS_TYPED)?.dispose()
        caret.putUserData(EQUALS_TYPED, if (c == '=') markAt(top.document, caret.offset) else null)
        caret.putUserData(LAST_TYPED, c)

        return Result.CONTINUE
    }

    private fun isBetweenQuotesAfterEquals(editor: Editor, offset: Int): Boolean {
        val text = editor.document.charsSequence

        return offset >= 2 && offset < text.length && text[offset - 2] == '=' &&
                text[offset - 1] in QUOTES && text[offset] == text[offset - 1]
    }

    /**
     * The platform writes quotes when `=` is typed, and when an attribute's name is accepted from the list. The
     * latter registers a tab-out scope, but so does a quote the user types.
     */
    private fun isEditorWritten(editor: Editor, caret: Caret): Boolean {
        val offset = caret.offset
        val equals = caret.getUserData(EQUALS_TYPED)

        return (equals != null && equals.isValid && equals.startOffset == offset - 2 && equals.endOffset >= offset) ||
                (caret.getUserData(LAST_TYPED)?.let { it !in QUOTES } != false &&
                        TabOutScopesTracker.getInstance().hasScopeEndingAt(editor, offset))
    }

    /** Grows to cover the `=` about to be typed and what is written after it. */
    private fun markAt(document: Document, offset: Int): RangeMarker =
        document.createRangeMarker(offset, offset).apply { isGreedyToRight = true }
}
