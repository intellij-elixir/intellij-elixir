package org.elixir_lang.heex.xml

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** The part of a component tag's name (`<.button>` or `</Layouts.app>`) at [rangeInElement], referencing [symbols]. */
@Suppress("UnstableApiUsage")
class HeexComponentSymbolReference(
    private val tag: XmlTag,
    private val rangeInElement: TextRange,
    private val symbols: List<Symbol>,
) : PsiSymbolReference {
    override fun getElement(): PsiElement = tag

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> = symbols
}
