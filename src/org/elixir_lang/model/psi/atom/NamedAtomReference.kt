package org.elixir_lang.model.psi.atom

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.__module__.innermostQuoteOrModular
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/** What [atom] leads to ([functions]), as `plug :fetch_session` leads to `fetch_session/2`. */
@Suppress("UnstableApiUsage")
internal class NamedAtomReference(
    private val atom: ElixirAtom,
    private val functions: List<Symbol>,
) : PsiSymbolReference {
    override fun getElement(): PsiElement = atom

    override fun getRangeInElement(): TextRange = contentTextRange(atom)

    override fun resolveReference(): Collection<Symbol> = functions
}

/**
 * Whether [name], an atom or an alias, runs in a module's body, and not in completion's copy of a file: where a macro may
 * make a function's name or a route of it. Asked first, as asking the expansion runs the file.
 */
@RequiresReadLock
internal fun runsInModuleBody(name: PsiElement): Boolean {
    val file = name.containingFile

    return file.originalFile === file &&
        innermostQuoteOrModular(name, SyntacticCall::of) != null &&
        DeclaringForm.enclosing(name) == null
}
