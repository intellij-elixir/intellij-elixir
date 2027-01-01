package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.RouteReader
import org.elixir_lang.expander.VerifiedRoutes
import org.elixir_lang.model.psi.generic_server.ClauseTarget
import org.elixir_lang.psi.Sigil

/** Refers each piece of a `~p`'s path to the calls that write the routes it reaches, where it reaches any. */
@Suppress("UnstableApiUsage")
internal class VerifiedRouteReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(element: PsiExternalReferenceHost, hints: PsiSymbolReferenceHints): Collection<PsiSymbolReference> {
        val sigil = element as? Sigil ?: return emptyList()
        // Every basic completion asks its copy of the file, which `reached` would expand, and drops these references.
        if (sigil.containingFile.let { it.originalFile !== it }) return emptyList()
        val reached = VerifiedRoutes.reached(sigil) as? VerifiedRoutes.Reached.Routes ?: return emptyList()
        val router = reached.router.text
        val routes = reached.routes.mapNotNull(RouteReader.Route::call).distinct()
            .map { call -> ClauseTarget(reached.router, call, call.substring(router).lineSequence().first()) }
            .ifEmpty { return emptyList() }

        return reached.written.map { Reference(sigil, it.shiftLeft(sigil.textRange.startOffset), routes) }
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()

    private class Reference(
        private val sigil: Sigil,
        private val written: TextRange,
        private val routes: List<ClauseTarget>,
    ) : PsiSymbolReference {
        override fun getElement(): PsiElement = sigil

        override fun getRangeInElement(): TextRange = written

        override fun resolveReference(): Collection<Symbol> = routes
    }
}
