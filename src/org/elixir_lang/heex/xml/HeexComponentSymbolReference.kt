package org.elixir_lang.heex.xml

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** The part at [rangeInElement] of the name of [named], a tag (`<.button>` or `</Layouts.app>`) or an attribute, referencing [symbols]. */
@Suppress("UnstableApiUsage")
class HeexComponentSymbolReference(
    private val named: PsiElement,
    private val rangeInElement: TextRange,
    private val symbols: List<Symbol>,
) : PsiSymbolReference {
    override fun getElement(): PsiElement = named

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> = symbols
}
