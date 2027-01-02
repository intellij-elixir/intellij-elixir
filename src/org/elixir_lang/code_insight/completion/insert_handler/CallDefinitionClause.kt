package org.elixir_lang.code_insight.completion.insert_handler

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.template.Template
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.codeInsight.template.impl.TextExpression
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.Callable
import org.elixir_lang.Arity
import org.elixir_lang.code_insight.completion.OfferedSignature
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.parser.isFollowedBySignedArgument
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.util.ElixirProjectDisposable

/**
 * Inserts a call-definition-clause completion's target as `name(a, b)`, with each parameter a live
 * template placeholder (selectable, tabbable), instead of an empty `name()` - which creates a call at
 * an arity nothing defines, so every code-intelligence feature that resolves the call goes dark. A
 * target with no parameters still gets a bare `()`, and a call a pipe gives its first argument is written without that
 * parameter.
 *
 * Attached by the two remote/BEAM qualified and `defdelegate` sites through [QualifiedName], and for every form
 * unqualified completion offers by [org.elixir_lang.code_insight.completion.unqualifiedLookupElements].
 */
class CallDefinitionClause private constructor(private val arity: Arity?) : InsertHandler<LookupElement> {
    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        val tailOffset = context.tailOffset
        val document = context.document

        val insertParentheses = when (document.charsSequence.getOrNull(tailOffset)) {
            '(', '[' -> false
            // a space starts the arguments of a call without parentheses, as in `name x`
            ' ' -> endsWithItsName(context) && !signedArgumentFollows(context)
            else -> true
        }

        if (insertParentheses) {
            val piped = insertedCall(context)?.let(CallImpl::hasPrimaryPipe) == true
            // The insert runs on the EDT, in a write action, where the signature may not be read: chosen before its
            // row was drawn, the item inserts `()` now and its parameters once they are read off it.
            val unread = item.getUserData(SIGNATURE)?.readableHere() == false
            val parameters = if (unread) emptyList() else parameters(item, piped).orEmpty()

            if (parameters.isEmpty()) {
                document.insertString(tailOffset, "()")
                context.editor.caretModel.moveToOffset(tailOffset + 1)
            } else {
                insertParameterTemplate(context.project, context.editor, tailOffset, parameters)
            }
            if (unread) context.laterRunnable = Runnable { fillIn(context.project, context.editor, tailOffset, item, piped) }

            /* The caret now sits where the first argument goes (or, with a template, the platform has
               already put it at the first placeholder), but nothing has asked for the parameter hint:
               an open lookup consumes the keystroke that accepted the completion, so the platform's
               typed handler - which asks on every `(` and `,` - never runs. Ask here, as the completion
               that inserted the parentheses. */
            AutoPopupController
                .getInstance(context.project)
                .autoPopupParameterInfo(context.editor, null)
        }
    }

    /** Whether the call just inserted ends with its name, so what follows the name is not the call's arguments. */
    private fun endsWithItsName(context: InsertionContext): Boolean =
        insertedCall(context)?.textRange?.endOffset == context.tailOffset

    /** Whether the name just inserted is followed by a signed argument, which the PSI has as an operation. */
    private fun signedArgumentFollows(context: InsertionContext): Boolean =
        isFollowedBySignedArgument(
            context.document.charsSequence,
            context.tailOffset,
            ElixirLanguageLevelResolver.languageLevelFor(context.file),
        )

    /** The call whose name was just inserted. */
    private fun insertedCall(context: InsertionContext): Call? {
        context.commitDocument()

        return PsiTreeUtil.getParentOfType(context.file.findElementAt(context.startOffset), Call::class.java)
    }

    /**
     * Replaces the `()` inserted at [offset] with [item]'s parameters once they are read off the EDT, unless the
     * document or the caret has moved since: what was typed meanwhile stands.
     */
    private fun fillIn(project: Project, editor: Editor, offset: Int, item: LookupElement, piped: Boolean) {
        val document = editor.document
        val stamp = document.modificationStamp

        ReadAction.nonBlocking(Callable { parameters(item, piped) })
            .expireWhen { editor.isDisposed || document.modificationStamp != stamp }
            .expireWith(ElixirProjectDisposable.getInstance(project))
            .finishOnUiThread(ModalityState.defaultModalityState()) { parameters ->
                if (!parameters.isNullOrEmpty() && editor.caretModel.offset == offset + 1) {
                    WriteCommandAction.runWriteCommandAction(project) {
                        document.deleteString(offset, offset + 2)
                        insertParameterTemplate(project, editor, offset, parameters)
                    }
                }
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun insertParameterTemplate(project: Project, editor: Editor, offset: Int, parameters: List<String>) {
        val template: Template = TemplateManager.getInstance(project).createTemplate("", "")
        template.isToReformat = false

        /* Each variable's name (not just its default text) is what the live-template engine keys a
           tab stop's value on: two variables sharing a name are mirrored, not independent - typing
           into one silently overwrites the other on the next recalculation. Elixir parameters collide
           on name legitimately and often (`def area(_, _)`), so the tab stop's identity (`p0`, `p1`,
           ...) is kept distinct from its displayed default (the real parameter name). */
        template.addTextSegment("(")
        parameters.forEachIndexed { index, name ->
            if (index != 0) template.addTextSegment(", ")
            template.addVariable("p$index", TextExpression(name), true)
        }
        template.addTextSegment(")")

        editor.caretModel.moveToOffset(offset)
        TemplateManager.getInstance(project).startTemplate(editor, template)
    }

    /**
     * The parameters to write: less the first where a pipe gives it, [piped]. `null` when nothing here knows this
     * candidate's parameters; the caller then inserts a bare `()`, same as a target already known to take none.
     */
    private fun parameters(item: LookupElement, piped: Boolean): List<String>? =
        item.getUserData(SIGNATURE)
            ?.let { signature -> item.psiElement?.takeIf(PsiElement::isValid)?.let { signature.reaching(it, arity) } }
            ?.drop(if (piped) 1 else 0)

    companion object {
        val WHOLE_HEAD = CallDefinitionClause(null)

        /** The signature a lookup's definition is shown and inserted with. */
        val SIGNATURE: Key<OfferedSignature> = Key.create("org.elixir_lang.code_insight.completion.insert_handler.SIGNATURE")

        fun at(arity: Arity?): CallDefinitionClause = arity?.let(::CallDefinitionClause) ?: WHOLE_HEAD
    }
}
