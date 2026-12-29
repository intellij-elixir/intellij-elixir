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

/**
 * The [functions] [atom] names: those a macro calls by the name it gives, as `plug :fetch_session` calls
 * `fetch_session/2`, or the clauses of a Phoenix route's action.
 */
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
 * Whether [atom] runs in a module's body, and not in completion's copy of a file: where a macro may make a function's
 * name or a route of it. Asked first, as asking the expansion runs the file.
 */
@RequiresReadLock
internal fun runsInModuleBody(atom: ElixirAtom): Boolean {
    val file = atom.containingFile

    return file.originalFile === file &&
        innermostQuoteOrModular(atom, SyntacticCall::of) != null &&
        DeclaringForm.enclosing(atom) == null
}
