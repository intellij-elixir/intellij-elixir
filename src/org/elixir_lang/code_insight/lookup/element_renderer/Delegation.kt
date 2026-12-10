package org.elixir_lang.code_insight.lookup.element_renderer

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.psi.PsiElement
import org.elixir_lang.psi.call.Call

/**
 * Renders a `defdelegate` like an ordinary clause: name, the [parameters] given for it where any are, then where it is
 * declared.
 *
 * Its own item presentation reads `defdelegate append_first: false, to: Mod`, which yields no tail and
 * so reads as a missing signature.
 */
class Delegation(
    private val name: String,
    private val parameters: (PsiElement) -> List<String>?
) : LookupElementRenderer<LookupElement>() {
    override fun renderElement(element: LookupElement, lookupElementPresentation: LookupElementPresentation) {
        lookupElementPresentation.itemText = name
        lookupElementPresentation.isItemTextBold = true

        val delegationCall = element.psiElement as? Call ?: return
        val itemPresentation = org.elixir_lang.structure_view.element.Delegation
            .fromCall(delegationCall)
            ?.presentation

        lookupElementPresentation.putItemPresentation(itemPresentation, parameters(delegationCall))
    }
}
