package org.elixir_lang.model.psi.atom

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Use
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.ElixirAtom

/**
 * Attaches a reference to an atom that names a function: an [AtomReference] in an MFA, and a [NamedAtomReference] only
 * where it has a target, as any Symbol reference hides the atom's own declaration.
 */
@Suppress("UnstableApiUsage")
internal class AtomReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        val atom = element as? ElixirAtom ?: return emptyList()
        val context = atom.mfaReferenceDecision().context

        return if (context != null) {
            listOf(AtomReference(atom, context.moduleElement, contentTextRange(atom)))
        } else {
            functions(atom).takeIf(List<Symbol>::isNotEmpty)?.let { listOf(NamedAtomReference(atom, it)) }.orEmpty()
        }
    }

    /** The functions macros, or Phoenix for a route, call by [atom]'s name. */
    @RequiresReadLock
    private fun functions(atom: ElixirAtom): List<Symbol> =
        UseSymbols.of(Use.atom(atom, Feature.SYMBOL_REFERENCES).filterIsInstance<Use.Link>())

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}
