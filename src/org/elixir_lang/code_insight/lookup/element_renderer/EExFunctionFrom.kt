package org.elixir_lang.code_insight.lookup.element_renderer

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.psi.PsiElement
import org.elixir_lang.psi.call.Call

/**
 * Renders a function an `EEx.function_from_*` call defines: its name, the [parameters] given for it where any are,
 * then the structure view's icon and location for it.
 */
class EExFunctionFrom(
    private val name: String,
    private val parameters: (PsiElement) -> List<String>?
) : LookupElementRenderer<LookupElement>() {
    override fun renderElement(element: LookupElement, lookupElementPresentation: LookupElementPresentation) {
        lookupElementPresentation.itemText = name
        lookupElementPresentation.isItemTextBold = true

        val call = element.psiElement as? Call ?: return
        val itemPresentation = org.elixir_lang.structure_view.element.EExFunctionFrom
            .fromCall(call)
            ?.children
            ?.firstOrNull()
            ?.presentation

        lookupElementPresentation.putItemPresentation(itemPresentation, parameters(call))
    }
}
