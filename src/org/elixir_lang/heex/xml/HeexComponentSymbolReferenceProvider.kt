package org.elixir_lang.heex.xml

import com.intellij.lang.ASTNode
import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.heex.markupNames
import org.elixir_lang.model.psi.component.ComponentPartSymbol
import org.elixir_lang.model.psi.function.NavigationOnlySymbol

/**
 * References each part of a HEEx component tag's name to what it names, as the parts of a call's are: each segment of an
 * alias to a module, or to the `as:` that binds it, and the function's name to its `def`/`defp`, so Rename works with
 * the caret on the tag. [HeexComponentDescriptor]'s legacy `TagNameReference` only gives navigation: `def`/`defp`
 * clauses belong to the Symbol API ([org.elixir_lang.TargetElementEvaluator] excludes them from legacy rename), so the
 * tag needs a Symbol reference for the rename pipeline to find a target at its position. The name of a slot's tag, and of
 * an attribute of either's, references what its `slot` or `attr` declares.
 */
@Suppress("UnstableApiUsage")
internal class HeexComponentSymbolReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        if (!element.isInHeex()) return emptyList()
        val offset = hints.offsetInElement
        // The platform asks each element around the caret, and drops what doesn't contain it.
        val names = element.markupNames().filter { offset < 0 || it.textRange.containsOffset(element.textRange.startOffset + offset) }
        val component = (element as? XmlTag)?.let { ComponentTagName.parse(it.name) as? ComponentTagName.Component }

        return if (component != null) component(element, component, names, offset) else names.mapNotNull { part(element, it.psi) }
    }

    private fun component(tag: XmlTag, component: ComponentTagName.Component, names: List<ASTNode>, offset: Int): List<PsiSymbolReference> {
        val ranges = names.map { it.textRange.shiftLeft(tag.textRange.startOffset) }
        val parts = component.parts
            .filter { part -> offset < 0 || ranges.any { part.range.shiftRight(it.startOffset).containsOffset(offset) } }
            .map { it.range to HeexComponentResolver.resolveSymbols(tag, it) }
            .filter { (_, symbols) -> symbols.isNotEmpty() }

        return ranges.flatMap { name ->
            parts.map { (range, symbols) -> HeexComponentSymbolReference(tag, range.shiftRight(name.startOffset), symbols) }
        }
    }

    /**
     * The reference of [name], a slot's or an attribute's, which [named] writes: navigable only where the usage search doesn't
     * find it to name the same, as Find Usages would start from it and leave [name] out.
     */
    private fun part(named: PsiElement, name: PsiElement): PsiSymbolReference? {
        val part = HeexComponentResolver.partNamedBy(name, Feature.SYMBOL_REFERENCES) ?: return null
        val symbol = ComponentPartSymbol.of(part)
        val searched = HeexComponentResolver.partNamedBy(name, Feature.FIND_USAGES_AND_RENAME)?.let(ComponentPartSymbol::of)
        val range = ComponentPartSymbol.rangeInUse(part, name).shiftRight(name.startOffsetInParent)

        return HeexComponentSymbolReference(named, range, listOf(if (symbol == searched) symbol else NavigationOnlySymbol(symbol)))
    }

    // Symbol -> tag usages is served by ElixirSymbolUsageSearcher's word search; a request here
    // would double-count them.
    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}
