package org.elixir_lang.code_insight.completion

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.impl.outermostEndingHere

/** The head of a definition the caret is in, read from the caret's [CaretContext] and the call the head belongs to. */
internal sealed interface HeadAtCaret {
    /** The name [call], a `defmodule` or `defprotocol`, declares: [alias], the name to the end of the segment the caret is in. */
    class ModuleName(val alias: QualifiableAlias, val call: Call) : HeadAtCaret

    companion object {
        /**
         * The [HeadAtCaret] the caret is in, where [context] is its [CaretContext] and [position] the leaf at it, in completion's
         * copy or the file; `null` where it is in none.
         */
        @RequiresReadLock
        fun at(context: CaretContext, position: PsiElement): HeadAtCaret? = when (context) {
            is CaretContext.Alias, is CaretContext.Dot, is CaretContext.InsideAlias -> moduleName(position)

            CaretContext.Expr,
            CaretContext.None,
            is CaretContext.AnonymousCall,
            is CaretContext.BlockKeywordOrBinaryOperator,
            is CaretContext.CaptureArg,
            is CaretContext.DotArity,
            is CaretContext.DotCall,
            is CaretContext.LocalArity,
            is CaretContext.LocalCall,
            is CaretContext.LocalOrVar,
            is CaretContext.ModuleAttribute,
            is CaretContext.Operator,
            is CaretContext.OperatorArity,
            is CaretContext.OperatorCall,
            is CaretContext.Sigil,
            is CaretContext.Struct,
            is CaretContext.UnquotedAtom,
            -> null
        }

        /**
         * The name holding [position], to the end of its segment, as the module reference takes it, where a module's
         * declaring call declares it.
         */
        private fun moduleName(position: PsiElement): ModuleName? {
            val alias = (position.parent as? QualifiableAlias)?.outermostEndingHere() ?: return null

            return declaringModuleCall(alias)?.let { ModuleName(alias, it) }
        }
    }
}
