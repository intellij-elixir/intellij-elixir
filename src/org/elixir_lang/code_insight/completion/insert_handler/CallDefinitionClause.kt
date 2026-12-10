package org.elixir_lang.code_insight.completion.insert_handler

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.template.Template
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.codeInsight.template.impl.TextExpression
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.Arity
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.generatedArguments
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code_insight.Signature
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Form
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.structure_view.element.Callback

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
            val parameters = parameters(item).orEmpty()

            if (parameters.isEmpty()) {
                document.insertString(tailOffset, "()")
                context.editor.caretModel.moveToOffset(tailOffset + 1)
            } else {
                insertParameterTemplate(context, tailOffset, parameters)
            }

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

    private fun insertParameterTemplate(context: InsertionContext, offset: Int, parameters: List<String>) {
        val template: Template = TemplateManager.getInstance(context.project).createTemplate("", "")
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

        context.editor.caretModel.moveToOffset(offset)
        TemplateManager.getInstance(context.project).startTemplate(context.editor, template)
    }

    /**
     * `null` when nothing here knows this candidate's parameters; the caller then inserts a bare `()`,
     * same as a target already known to take none.
     */
    private fun parameters(item: LookupElement): List<String>? =
        item.getUserData(PLACED)?.let(::placedAtArity)
            ?: item.getUserData(DECLARATION)?.let { declaration -> item.psiElement?.let { declaredParameters(it, declaration) } }

    /** The parameters [element] writes [declaration] with. */
    private fun declaredParameters(element: PsiElement, declaration: Declaration): List<String>? =
        when (val declared = declaration.declared) {
            is Declared.Compiled -> (element as? BeamCallDefinition)?.let(Signature::parametersAt)
            is Declared.Source -> (element as? Call)?.let { call ->
                if (declared.form == Form.CALLBACK) {
                    callbackParameters(call)
                } else {
                    Signature.declaredBy(call, declaration)?.parameters?.let(::atArity)
                }
            }
        }

    /**
     * The head's parameters at this handler's arity, each without its `name \\ default` default: that text inserted
     * verbatim at a call site is a syntax error, as `\\` is only legal in a definition head.
     */
    private fun atArity(parameters: List<String>): List<String> =
        ParameterText.reaching(parameters, arity ?: parameters.size)

    /**
     * A placed head's [parameters] at this handler's arity, without their defaults, where their defaults reach it; else
     * the stub at it, as a stub's names, which mark no default, say nothing of another arity.
     */
    private fun placedAtArity(parameters: List<String>): List<String> {
        val target = arity ?: parameters.size

        return ParameterText.covered(parameters, target) ?: generatedArguments(target)
    }

    /**
     * The `@callback`/`@macrocallback` spec head's own arguments, stripped of a `name :: type`
     * annotation down to `name` - the developer is about to write a value where the spec wrote a type.
     */
    private fun callbackParameters(call: Call): List<String>? =
        (call as? AtUnqualifiedNoParenthesesCall<*>)
            ?.let { Callback.headCall(it) }
            ?.finalArguments()
            ?.map { argument -> (argument as? Type)?.leftOperand()?.text ?: argument.text }

    companion object {
        val WHOLE_HEAD = CallDefinitionClause(null)

        /**
         * The parameters of a placed head's signature at its function's full arity, for a lookup whose element writes no
         * head naming it.
         */
        val PLACED: Key<List<String>> = Key.create("org.elixir_lang.code_insight.completion.insert_handler.PLACED")

        /** The declaration of a lookup's [org.elixir_lang.declaration.Visible], whose element writes its parameters. */
        val DECLARATION: Key<Declaration> = Key.create("org.elixir_lang.code_insight.completion.insert_handler.DECLARATION")

        fun at(arity: Arity?): CallDefinitionClause = arity?.let(::CallDefinitionClause) ?: WHOLE_HEAD
    }
}
