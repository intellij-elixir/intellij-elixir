package org.elixir_lang.expander

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/** The atom an element names in an env. */
internal object EnvAtom {
    /**
     * The atom [element] expands to in [env]; `null` where it expands to none, or where the expander may not run on this
     * thread, which queues a re-read.
     *
     * @param asker the file whose loaded modules the expansion sees
     */
    @RequiresReadLock
    fun of(
        element: PsiElement,
        env: Env,
        lowering: Lowering,
        inputs: ProjectModules.Inputs,
        holder: ProjectModules,
        asker: PsiFile = element.containingFile,
    ): String? {
        val file = asker as? ElixirFile ?: return null
        if (!ExpanderThreads.mayExpand()) {
            ExpanderWarmUp.getInstance(file.project).declined()

            return null
        }
        val expansion = holder.hop {
            Expander.expand(
                lowering.lower(element),
                ExState.empty(inputs.level),
                env,
                inputs.level,
                { holder.exports(file, it, inputs) },
                { holder.struct(file, it, inputs) },
                holder.appEnv(inputs, file),
            )
        }

        return ((expansion as? Expansion.Expanded)?.value as? Term.Atom)?.name
    }

    /**
     * The module [written], a remote call's qualifier, expanded to in its file's expansion, or where the expansion didn't
     * reach it, expands to in [env]; `null` where it expands to no atom, or where it was not reached and [env] is `null`.
     * The expansion records the qualifier inside any parentheses. An `unquote(x)` names what `x` does: in a `quote` it runs
     * where the `quote` is written, whose env [env] is.
     *
     * @param receivers the receivers [written]'s file's expansion recorded; `null` for a template's file, which no
     * expansion enters
     * @param asker the file whose loaded modules the expansion sees
     */
    @RequiresReadLock
    fun receiver(
        written: PsiElement,
        receivers: ReceiverIndex?,
        env: Env?,
        lowering: Lowering,
        inputs: ProjectModules.Inputs,
        holder: ProjectModules,
        asker: PsiFile = written.containingFile,
    ): String? {
        val qualifier = written.stripAccessExpressionAndParentheses().let(::unquoted)

        return when (val receiver = receivers?.at(qualifier.textRange) ?: ReceiverIndex.Receiver.Unreached) {
            is ReceiverIndex.Receiver.Module -> receiver.name
            ReceiverIndex.Receiver.Unknown -> null
            ReceiverIndex.Receiver.Unreached -> env?.let { of(qualifier, it, lowering, inputs, holder, asker) }
        }
    }

    /** `x` of [qualifier] where it is `unquote(x)`, else [qualifier]. */
    private fun unquoted(qualifier: PsiElement): PsiElement =
        (qualifier as? Call)?.takeIf(Unquote::`is`)?.let(Unquote::unquotedArgument)?.stripAccessExpressionAndParentheses() ?: qualifier
}
