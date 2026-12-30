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
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QualifiedAlias
import org.elixir_lang.psi.impl.namesAModule
import org.elixir_lang.psi.qualifier

@Suppress("UnstableApiUsage")
internal class ModuleReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(
        element: PsiExternalReferenceHost,
        hints: PsiSymbolReferenceHints
    ): Collection<PsiSymbolReference> {
        if (element !is QualifiableAlias) return emptyList()
        // Only the node that names the module hosts the references: the per-segment references below
        // cover the inner nodes, and firing on every nested node would duplicate the reference set.
        if (!element.namesAModule()) return emptyList()

        val hostStartOffset = element.textRange.startOffset
        // The head an `as:` binds is that `as:`'s name, which `AliasReferenceProvider` refers to.
        val local = AliasSymbol.usedAt(element)?.first

        return chainNodes(element).filter { it !== local }.map { node ->
            ModuleReference(element, node, segmentRange(node).shiftLeft(hostStartOffset))
        }
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()
}

/**
 * Every [QualifiableAlias] node in the qualifier chain of [alias]: the full chain plus each prefix
 * reachable by descending through Alias qualifiers, e.g. `MyApp.Module.SubModule` yields
 * [`MyApp.Module.SubModule`, `MyApp.Module`, `MyApp`].
 */
internal fun chainNodes(alias: QualifiableAlias): List<QualifiableAlias> =
    generateSequence(alias) { node -> (node as? QualifiedAlias)?.qualifier() as? QualifiableAlias }
        .toList()

/**
 * The final Alias segment of [node] - `Module` in `MyApp.Module`, matching
 * [org.elixir_lang.reference.Module]'s range convention.
 *
 * Each chain node's reference must cover only its own segment, not the whole chain: goto-declaration
 * keeps only the minimal-range items containing the offset, and every segment word also carries a
 * platform-synthesized named-element declaration exactly that wide. A whole-chain range strictly
 * contains that declaration, so the reference would be discarded and Ctrl+Click on any segment word
 * would degrade to show-usages of the bogus declaration instead of navigating.
 */
internal fun segmentRange(node: QualifiableAlias): TextRange = segment(node).textRange

private fun segment(node: QualifiableAlias): PsiElement = (node as? QualifiedAlias)?.getAlias() ?: node

/** The text of [name], an alias's without the space Elixir allows around its dots: `B.C` for `B . C`. */
@RequiresReadLock
internal fun writtenName(name: PsiElement): String {
    if (name !is QualifiableAlias) return name.text

    val nodes = chainNodes(name)
    val qualifier = (nodes.last() as? QualifiedAlias)?.qualifier()

    return (listOfNotNull(qualifier) + nodes.asReversed().map(::segment)).joinToString(".") { it.text }
}
