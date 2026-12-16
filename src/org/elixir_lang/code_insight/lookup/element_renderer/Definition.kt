package org.elixir_lang.code_insight.lookup.element_renderer

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.PsiElement
import org.elixir_lang.psi.call.Call

/**
 * Renders a definition by its [name], [bold] where asked, then the [parameters] given for its element where any are,
 * with the icon and location [presentation] gives for its call where it gives one.
 */
class Definition(
    private val name: String,
    private val bold: Boolean = false,
    private val presentation: (Call) -> ItemPresentation? = { null },
    private val parameters: (PsiElement) -> List<String>?
) : LookupElementRenderer<LookupElement>() {
    override fun renderElement(element: LookupElement, lookupElementPresentation: LookupElementPresentation) {
        lookupElementPresentation.itemText = name
        lookupElementPresentation.isItemTextBold = bold
        val psiElement = element.psiElement
        lookupElementPresentation.putItemPresentation(
            (psiElement as? Call)?.let(presentation),
            psiElement?.let(parameters)
        )
    }
}
