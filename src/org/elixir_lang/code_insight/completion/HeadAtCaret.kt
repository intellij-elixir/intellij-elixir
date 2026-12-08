package org.elixir_lang.code_insight.completion

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Definer
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.__module__.currentModularAt
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.oneLinerDoValue
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.impl.outermostEndingHere
import org.elixir_lang.psi.impl.stripAccessExpression

/** The head of a definition the caret is in, read from the caret's [CaretContext] and the call the head belongs to. */
internal sealed interface HeadAtCaret {
    /** The name [call], a `defmodule` or `defprotocol`, declares: [alias], the name to the end of the segment the caret is in. */
    class ModuleName(val alias: QualifiableAlias, val call: Call) : HeadAtCaret

    /**
     * An attribute's name, where its `@` form is a statement of its module's own `do` block: [name], the call holding
     * it, `@`'s operand or, with arguments, the whole form.
     */
    class Attribute(val name: Call) : HeadAtCaret

    /** The name of a function or macro [call], a `def`, `defp`, `defmacro` or `defmacrop`, declares. */
    class Definition(val call: Call) : HeadAtCaret

    companion object {
        /**
         * The [HeadAtCaret] the caret is in, where [context] is its [CaretContext] and [position] the leaf at it, in completion's
         * copy or the file; `null` where it is in none.
         */
        @RequiresReadLock
        fun at(context: CaretContext, position: PsiElement): HeadAtCaret? = when (context) {
            is CaretContext.Alias, is CaretContext.Dot, is CaretContext.InsideAlias -> moduleName(position)
            is CaretContext.ModuleAttribute -> attribute(position)
            is CaretContext.LocalCall, is CaretContext.LocalOrVar -> definition(position)

            CaretContext.Expr,
            CaretContext.None,
            is CaretContext.AnonymousCall,
            is CaretContext.BlockKeywordOrBinaryOperator,
            is CaretContext.CaptureArg,
            is CaretContext.DotArity,
            is CaretContext.DotCall,
            is CaretContext.LocalArity,
            is CaretContext.Operator,
            is CaretContext.OperatorArity,
            is CaretContext.OperatorCall,
            is CaretContext.Sigil,
            is CaretContext.Struct,
            is CaretContext.UnquotedAtom,
            -> null
        }

        /**
         * The `@` form whose name holds [position] where it is a statement of the body of the module it is in, its `do`
         * block or its `do:`, not one in a block nested in that body, nor in a `quote`.
         */
        private fun attribute(position: PsiElement): Attribute? {
            val form = PsiTreeUtil.getParentOfType(position, AtOperation::class.java, AtUnqualifiedNoParenthesesCall::class.java)
                ?: return null
            val formName = when (form) {
                is AtUnqualifiedNoParenthesesCall<*> -> form.atIdentifier
                is AtOperation -> form.operand()
                else -> null
            } ?: return null
            if (!PsiTreeUtil.isAncestor(formName, position, false)) return null
            val modular = currentModularAt(form) ?: return null
            val name = PsiTreeUtil.getParentOfType(position, Call::class.java) ?: return null
            val statement = when (val parent = form.parent) {
                is ElixirStabBody -> modular.doBlock?.stab?.stabBody == parent
                else -> modular.oneLinerDoValue()?.stripAccessExpression() == form
            }

            return Attribute(name).takeIf { statement }
        }

        /**
         * The clause whose head's name holds [position], where it is written with one of [DEFINERS] in a module, not in a
         * `quote`.
         */
        private fun definition(position: PsiElement): Definition? =
            CallDefinitionClause.namedAt(position)
                ?.takeIf { CallDefinitionClause.definer(it) in DEFINERS && currentModularAt(it) != null }
                ?.let(::Definition)

        /**
         * The name holding [position], to the end of its segment, as the module reference takes it, where a module's
         * declaring call declares it.
         */
        private fun moduleName(position: PsiElement): ModuleName? {
            val alias = (position.parent as? QualifiableAlias)?.outermostEndingHere() ?: return null

            return declaringModuleCall(alias)?.let { ModuleName(alias, it) }
        }

        private val DEFINERS = setOf(Definer.DEF, Definer.DEFP, Definer.DEFMACRO, Definer.DEFMACROP)
    }
}
