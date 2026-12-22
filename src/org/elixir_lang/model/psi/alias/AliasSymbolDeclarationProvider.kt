package org.elixir_lang.model.psi.alias

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolDeclaration
import com.intellij.model.psi.PsiSymbolDeclarationProvider
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** The `as:` value of an `alias` or `require` declares the name it gives ([AliasSymbol]). */
@Suppress("UnstableApiUsage")
internal class AliasSymbolDeclarationProvider : PsiSymbolDeclarationProvider {
    @RequiresReadLock
    override fun getDeclarations(element: PsiElement, offsetInElement: Int): Collection<PsiSymbolDeclaration> {
        val symbol = AliasSymbol.declaredBy(element) ?: return emptyList()

        return listOf(
            object : PsiSymbolDeclaration {
                override fun getDeclaringElement(): PsiElement = element
                override fun getRangeInDeclaringElement(): TextRange = TextRange(0, element.textLength)
                override fun getSymbol(): Symbol = symbol
            }
        )
    }
}
