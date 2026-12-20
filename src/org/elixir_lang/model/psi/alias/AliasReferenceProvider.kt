package org.elixir_lang.model.psi.alias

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
import org.elixir_lang.model.psi.module.segmentRange
import org.elixir_lang.psi.QualifiableAlias

/** A use of the name an `as:` binds, bare `R` or the head `R` of `R.Sub`, refers to that `as:`'s [AliasSymbol]. */
@Suppress("UnstableApiUsage")
internal class AliasReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        if (element !is QualifiableAlias) return emptyList()

        val (head, symbol) = AliasSymbol.usedAt(element) ?: return emptyList()

        return listOf(AliasReference(element, segmentRange(head).shiftLeft(element.textRange.startOffset), symbol))
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}

@Suppress("UnstableApiUsage")
private class AliasReference(
    private val host: QualifiableAlias,
    private val rangeInElement: TextRange,
    private val symbol: AliasSymbol,
) : PsiSymbolReference {
    override fun getElement(): PsiElement = host

    override fun getRangeInElement(): TextRange = rangeInElement

    override fun resolveReference(): Collection<Symbol> = listOf(symbol)
}
