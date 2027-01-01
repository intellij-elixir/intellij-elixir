package org.elixir_lang.psi.scope

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiElement

/**
 * Keeps track of the best `PsiElement` to use for a given `LookupElement` `lookupName`, and hands each item to [offer] as
 * it is put.
 */
class LookupElementByLookupName(private val offer: (LookupElement) -> Unit = {}) {
    fun contains(lookupName: String): Boolean = lookupElementByLookupName.contains(lookupName)

    /** Puts [element] under [lookupName], inserted by [insertHandler] where one is given, unless one is there already. */
    fun put(lookupName: String, element: PsiElement, insertHandler: InsertHandler<LookupElement>? = null) {
        lookupElementByLookupName.computeIfAbsent(lookupName) {
            LookupElementBuilder.createWithSmartPointer(it, element).withInsertHandler(insertHandler).also(offer)
        }
    }

    /** Puts an item for [lookupObject] under [lookupName], inserted by [insertHandler], unless one is there already. */
    fun put(lookupName: String, lookupObject: Any, insertHandler: InsertHandler<LookupElement>?) {
        lookupElementByLookupName.computeIfAbsent(lookupName) {
            LookupElementBuilder.create(lookupObject, it).withInsertHandler(insertHandler).also(offer)
        }
    }

    fun lookupElements(): Collection<LookupElement> = lookupElementByLookupName.values

    private val lookupElementByLookupName = mutableMapOf<String, LookupElement>()
}
