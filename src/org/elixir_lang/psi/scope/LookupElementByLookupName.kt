package org.elixir_lang.psi.scope

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiElement

/**
 * Keeps track of the best `PsiElement` to use for a given `LookupElement` `lookupName`.
 */
class LookupElementByLookupName {
    fun contains(lookupName: String): Boolean = lookupElementByLookupName.contains(lookupName)

    fun put(lookupName: String, element: PsiElement) {
        lookupElementByLookupName.computeIfAbsent(lookupName) {
            LookupElementBuilder.createWithSmartPointer(it, element)
        }
    }

    /** Puts an item for [lookupObject] under [lookupName], unless one is there already. */
    fun put(lookupName: String, lookupObject: Any) {
        lookupElementByLookupName.computeIfAbsent(lookupName) { LookupElementBuilder.create(lookupObject, it) }
    }

    fun lookupElements(): Collection<LookupElement> = lookupElementByLookupName.values

    private val lookupElementByLookupName = mutableMapOf<String, LookupElement>()
}
