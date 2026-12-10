package org.elixir_lang.code_insight.lookup.element_renderer

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.psi.PsiElement

/**
 * Renders a function a macro defines with no head of its own, as `defexception` and `Mix.Generator`'s `embed_template`
 * and `embed_text` do: its name, then the [parameters] given for it where any are.
 */
class Generated(
    private val name: String,
    private val parameters: (PsiElement) -> List<String>?
) : LookupElementRenderer<LookupElement>() {
    override fun renderElement(element: LookupElement, lookupElementPresentation: LookupElementPresentation) {
        lookupElementPresentation.itemText = name
        lookupElementPresentation.putItemPresentation(null, element.psiElement?.let(parameters))
    }
}
