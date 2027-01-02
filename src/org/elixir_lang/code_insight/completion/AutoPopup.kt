package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.completion.contributor.inCode
import org.elixir_lang.code_insight.completion.contributor.offersModifiers
import org.elixir_lang.psi.ElixirFile

/** [scheduleAutoPopup] where [typed], which is about to be inserted at [editor]'s caret, may end what the list opens after. */
@RequiresEdt
fun scheduleAutoPopup(typed: Char, project: Project, editor: Editor) {
    val opens = when (typed) {
        '{', '%', '@', '~' -> true
        ':' -> editor.document.immutableCharSequence.getOrNull(editor.caretModel.offset - 1) == ':'
        else -> false
    }

    if (opens) scheduleAutoPopup(project, editor)
}

/** Opens completion at [editor]'s caret, once its document is committed, where the list opens by itself ([opensAt]). */
@RequiresEdt
fun scheduleAutoPopup(project: Project, editor: Editor) {
    AutoPopupController.getInstance(project).scheduleAutoPopup(editor) { file -> opensAt(file, editor.caretModel.offset) }
}

/**
 * Whether the list opens by itself at [offset] in [file]: in code, where completion offers a struct's fields, or, in an
 * Elixir file with nothing typed yet, names after a struct's `%`, an `@` or a `~`, or modifiers after a bitstring
 * segment's `::`.
 */
@RequiresReadLock
private fun opensAt(file: PsiFile, offset: Int): Boolean {
    if (!inCode(file, offset)) return false
    if (offersFieldsAt(file, offset)) return true

    return file is ElixirFile && when (val context = CaretContext.at(file, offset)) {
        CaretContext.Struct(CaretContext.StructName("")), CaretContext.ModuleAttribute(""), CaretContext.Sigil("") -> true
        is CaretContext.Operator -> offersModifiers(context, CaretContext.leafBefore(file, offset))
        else -> false
    }
}
