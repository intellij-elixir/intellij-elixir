package org.elixir_lang.heex.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.CharFilter
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import org.elixir_lang.heex.isInHeex

/** Opens the list of slots as `<:` is typed; the platform opens one for a `.`, and for a `:` none. */
internal class HeexSlotTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped == ':' && file.isInHeex() && startsTag(editor)) AutoPopupController.getInstance(project).scheduleAutoPopup(editor)

        return Result.CONTINUE
    }
}

/**
 * Closes the list open after `<` when a `.` or a `:` makes the name a component's or a slot's, so that the one it opens is
 * of those.
 */
internal class HeexTagNameCharFilter : CharFilter() {
    override fun acceptChar(c: Char, prefixLength: Int, lookup: Lookup): Result? =
        if ((c == '.' || c == ':') && lookup.psiFile?.isInHeex() == true && startsTag(lookup.editor)) Result.HIDE_LOOKUP else null
}

private fun startsTag(editor: Editor): Boolean =
    editor.document.charsSequence.getOrNull(editor.caretModel.offset - 1) == '<'
