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
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.generatedArguments
import org.elixir_lang.code_insight.completion.OfferedSignature
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.util.ElixirProjectDisposable

/**
 * Inserts a call-definition-clause completion's target as `name(a, b)`, with each parameter a live
 * template placeholder (selectable, tabbable), instead of an empty `name()` - which creates a call at
 * an arity nothing defines, so every code-intelligence feature that resolves the call goes dark. A
 * target with no parameters still gets a bare `()`.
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
            // a space starts the arguments of a call without parentheses, as in `name x`, but not an operator's
            ' ' -> leftOperand(context)
            else -> true
        }

        if (insertParentheses) {
            // The insert runs on the EDT, in a write action, where the signature may not be read: chosen before its
            // row was drawn, the item inserts `()` now and its parameters once they are read off it.
            val unread = item.getUserData(SIGNATURE)?.readableHere() == false
            val parameters = if (unread) emptyList() else parameters(item).orEmpty()

            if (parameters.isEmpty()) {
                document.insertString(tailOffset, "()")
                context.editor.caretModel.moveToOffset(tailOffset + 1)
            } else {
                insertParameterTemplate(context.project, context.editor, tailOffset, parameters)
            }
            if (unread) context.laterRunnable = Runnable { fillIn(context.project, context.editor, tailOffset, item) }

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

    /** Whether the name just inserted is an operator's left operand, as `name` is in `name / x`. */
    private fun leftOperand(context: InsertionContext): Boolean {
        context.commitDocument()
        val call = PsiTreeUtil.getParentOfType(context.file.findElementAt(context.startOffset), Call::class.java)

        return call != null && (call.parent as? Infix)?.leftOperand() == call
    }

    /**
     * Replaces the `()` inserted at [offset] with [item]'s parameters once they are read off the EDT, unless the
     * document or the caret has moved since: what was typed meanwhile stands.
     */
    private fun fillIn(project: Project, editor: Editor, offset: Int, item: LookupElement) {
        val document = editor.document
        val stamp = document.modificationStamp

        ReadAction.nonBlocking(Callable { parameters(item) })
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
     * `null` when nothing here knows this candidate's parameters; the caller then inserts a bare `()`,
     * same as a target already known to take none.
     */
    private fun parameters(item: LookupElement): List<String>? =
        item.getUserData(PLACED)?.let(::placedAtArity)
            ?: item.getUserData(SIGNATURE)
                ?.let { signature -> item.psiElement?.takeIf(PsiElement::isValid)?.let { signature.reaching(it, arity) } }

    /**
     * A placed head's [parameters] at this handler's arity, without their defaults, where their defaults reach it; else
     * the stub at it, as a stub's names, which mark no default, say nothing of another arity.
     */
    private fun placedAtArity(parameters: List<String>): List<String> {
        val target = arity ?: parameters.size

        return ParameterText.covered(parameters, target) ?: generatedArguments(target)
    }

    companion object {
        val WHOLE_HEAD = CallDefinitionClause(null)

        /**
         * The parameters of a placed head's signature at its function's full arity, for a lookup whose element writes no
         * head naming it.
         */
        val PLACED: Key<List<String>> = Key.create("org.elixir_lang.code_insight.completion.insert_handler.PLACED")

        /** The signature a lookup's definition is shown and inserted with. */
        val SIGNATURE: Key<OfferedSignature> = Key.create("org.elixir_lang.code_insight.completion.insert_handler.SIGNATURE")

        fun at(arity: Arity?): CallDefinitionClause = arity?.let(::CallDefinitionClause) ?: WHOLE_HEAD
    }
}
