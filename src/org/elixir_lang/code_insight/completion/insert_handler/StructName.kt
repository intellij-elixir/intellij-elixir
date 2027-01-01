package org.elixir_lang.code_insight.completion.insert_handler

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupEvent
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.elementType
import org.elixir_lang.annotator.endsLine
import org.elixir_lang.annotator.hasNewlineBetween
import org.elixir_lang.annotator.isCode
import org.elixir_lang.annotator.nextCodeLeaf
import org.elixir_lang.code_insight.completion.StructBraces
import org.elixir_lang.code_insight.completion.scheduleFieldsPopup
import org.elixir_lang.psi.ElixirTypes

/**
 * Inserts the name of a module whose struct's fields are known, and, where it is accepted by a select character, then
 * its braces where the line gives the struct none yet, with the caret inside them, and opens completion there where it
 * offers the fields.
 */
object StructName : InsertHandler<LookupElement> {
    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        // A character typed to accept the name, as `.` or a space, is what the user writes next, after the name alone.
        if (!LookupEvent.isSpecialCompletionChar(context.completionChar)) return

        val end = context.tailOffset
        context.commitDocument()
        val brace = openingBrace(context.file, end) ?: end.also { context.document.insertString(it, "{}") }

        context.editor.caretModel.moveToOffset(brace + 1)
        scheduleFieldsPopup(context.project, context.editor)
    }

    /**
     * The offset of the `{` after [offset] on its line that opens the struct named before it. Elixir reads one on a later
     * line as the struct's too, but it is more likely the next expression's, as a tuple's is.
     */
    private fun openingBrace(file: PsiFile, offset: Int): Int? =
        file.findElementAt(offset)
            ?.let { leaf ->
                if (isCode(leaf)) leaf else nextCodeLeaf(leaf)?.takeUnless { endsLine(leaf) || hasNewlineBetween(leaf, it) }
            }
            ?.takeIf { it.elementType == ElixirTypes.OPENING_CURLY && StructBraces.at(it) != null }
            ?.let(PsiElement::getTextOffset)
}
