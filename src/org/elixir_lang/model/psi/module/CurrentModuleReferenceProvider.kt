package org.elixir_lang.model.psi.module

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
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.psi.__MODULE__

/**
 * `__MODULE__` refers to the module [LexicalAliases] says it names where it is written, and to none where it names
 * none. A module with no [ModuleSymbol], as a `defimpl` defines, gets no reference, so the classic one stays.
 */
@Suppress("UnstableApiUsage")
internal class CurrentModuleReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        if (!__MODULE__.isUse(element)) return emptyList()

        val module = LexicalAliases.moduleNamedBy(element) ?: return emptyList()
        val targets = ModuleReference.resolve(element, ModuleReference.moduleName(module)).ifEmpty { return emptyList() }

        return listOf(CurrentModuleReference(element, targets))
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}

@Suppress("UnstableApiUsage")
private class CurrentModuleReference(
    private val element: PsiElement,
    private val targets: List<ModuleSymbol>
) : PsiSymbolReference {
    override fun getElement(): PsiElement = element

    override fun getRangeInElement(): TextRange = TextRange(0, element.textLength)

    override fun resolveReference(): Collection<Symbol> = targets
}
