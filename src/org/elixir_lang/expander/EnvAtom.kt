package org.elixir_lang.expander

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.QualifiedAlias
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.__module__.enclosingQuote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.rootward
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
     * reach it, names in [env] ([inEnv]); `null` where it expands to no atom, or where it was not reached and [env] is
     * `null`. The expansion records the qualifier inside any parentheses.
     *
     * @param indexed what [written]'s file's expansion recorded; `null` for a template's file, which no expansion enters
     * @param asker the file whose loaded modules the expansion sees
     */
    @RequiresReadLock
    fun receiver(
        written: PsiElement,
        indexed: ProjectModules.Indexed?,
        env: Env?,
        lowering: Lowering,
        inputs: ProjectModules.Inputs,
        holder: ProjectModules,
        asker: PsiFile = written.containingFile,
    ): String? {
        val qualifier = written.stripAccessExpressionAndParentheses()

        return when (val receiver = indexed?.receivers?.at(qualifier.textRange) ?: ReceiverIndex.Receiver.Unreached) {
            is ReceiverIndex.Receiver.Module -> receiver.name
            ReceiverIndex.Receiver.Unknown -> null
            ReceiverIndex.Receiver.Unreached -> env?.let { inEnv(qualifier, it, indexed?.envs, lowering, inputs, holder, asker) }
        }
    }

    /**
     * The module [qualifier] names in [env]. Where it is named from an `unquote(x)`, `x` runs where the `quote` is written,
     * in the env [envs] recorded at `x`, which an earlier `unquote` in the same `quote` may have changed, else in [env], so
     * `x` names the module, and the alias segments written after the `unquote` join onto it. An `x` that is still quoted
     * code, as a `quote` with `unquote: false` or `bind_quoted:` or a nested `quote` keeps it, runs where that code is
     * injected.
     */
    private fun inEnv(
        qualifier: PsiElement,
        env: Env,
        envs: EnvIndex?,
        lowering: Lowering,
        inputs: ProjectModules.Inputs,
        holder: ProjectModules,
        asker: PsiFile,
    ): String? {
        val path = qualifier.rootward().toList()
        val unquote = path.indexOfFirst { it is Call && Unquote.`is`(it) }
        if (unquote < 0) return of(qualifier, env, lowering, inputs, holder, asker)
        val segments = path.subList(0, unquote).asReversed().map { (it as? QualifiedAlias)?.getAlias()?.text ?: return null }

        return path.getOrNull(unquote + 1)
            ?.takeIf { enclosingQuote(it) == null }
            ?.let { of(it, envs?.atReached(it.textRange) ?: env, lowering, inputs, holder, asker) }
            ?.let { module -> if (segments.isEmpty()) module else concat(listOf(module) + segments) }
    }
}
