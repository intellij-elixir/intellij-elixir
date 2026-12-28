package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.atom.NamedAtomReference
import org.elixir_lang.psi.ElixirAtom

/**
 * Attaches a [NamedAtomReference] to an atom only where it has a target: any Symbol reference hides the atom's own
 * declaration and `PsiReference`.
 */
@Suppress("UnstableApiUsage")
internal class RouteActionReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(element: PsiExternalReferenceHost, hints: PsiSymbolReferenceHints): Collection<PsiSymbolReference> {
        val atom = element as? ElixirAtom ?: return emptyList()
        val functions = RouteAction.functions(atom).ifEmpty { return emptyList() }

        return listOf(NamedAtomReference(atom, functions))
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}
