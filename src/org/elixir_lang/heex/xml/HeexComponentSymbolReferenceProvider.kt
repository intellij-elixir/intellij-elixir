package org.elixir_lang.heex.xml

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.heex.isInHeex

/**
 * References each part of a HEEx component tag's name to what it names, as the parts of a call's are: each segment of an
 * alias to a module, or to the `as:` that binds it, and the function's name to its `def`/`defp`, so Rename works with
 * the caret on the tag. [HeexComponentDescriptor]'s legacy `TagNameReference` only gives navigation: `def`/`defp`
 * clauses belong to the Symbol API ([org.elixir_lang.TargetElementEvaluator] excludes them from legacy rename), so the
 * tag needs a Symbol reference for the rename pipeline to find a target at its position.
 */
@Suppress("UnstableApiUsage")
internal class HeexComponentSymbolReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        val tag = element as? XmlTag ?: return emptyList()
        if (!tag.isInHeex()) return emptyList()
        val offset = hints.offsetInElement
        val names = tag.node.getChildren(null)
            .filter { it.elementType == XmlTokenType.XML_NAME }
            .map { it.textRange.shiftLeft(tag.textRange.startOffset) }
        val parts = (ComponentTagName.parse(tag.name) as? ComponentTagName.Component)?.parts.orEmpty()
            // The platform asks each tag around the caret, and drops what doesn't contain it.
            .filter { part -> offset < 0 || names.any { part.range.shiftRight(it.startOffset).containsOffset(offset) } }
            .map { it.range to HeexComponentResolver.resolveSymbols(tag, it) }
            .filter { (_, symbols) -> symbols.isNotEmpty() }

        return names.flatMap { name ->
            parts.map { (range, symbols) -> HeexComponentSymbolReference(tag, range.shiftRight(name.startOffset), symbols) }
        }
    }

    // Symbol -> tag usages is served by ElixirSymbolUsageSearcher's word search; a request here
    // would double-count them.
    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}
