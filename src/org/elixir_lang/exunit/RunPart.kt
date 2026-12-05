package org.elixir_lang.exunit

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.ExUnitPart
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.canHaveRunMarker
import org.elixir_lang.declaration.isWrittenNameFirst
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.mix.Test
import org.elixir_lang.psi.call.Call

/**
 * The call [leaf] names and what it is to ExUnit, where [leaf] is the name of a call under test sources that a run
 * marker can be on; otherwise `null`.
 */
@RequiresReadLock
internal fun runPart(leaf: PsiElement): Pair<Call, ExUnitPart>? {
    // The platform asks the run gutter about every element, leaf and composite; only leaves are marked.
    if (leaf !is LeafPsiElement) return null

    val call = leaf.parent?.parent as? Call ?: return null

    if (call.functionNameElement() != leaf.parent || !canHaveRunMarker(call)) return null

    val containingFile = leaf.containingFile ?: return null

    if (!Test.isUnderTestSources(containingFile)) return null

    val part = sourceFor(Feature.EX_UNIT_TESTS).exUnitPart(call)

    // A qualified module definition, such as `Module.create`, gets no marker.
    if (part is ExUnitPart.TestModule && !isWrittenNameFirst(call)) return null

    return call to part
}
