package org.elixir_lang.heex.xml

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.xml.XmlTagNameProvider
import org.elixir_lang.heex.completion.HeexTagNames
import org.elixir_lang.heex.isInHeex

/** Offers the components a local call reaches beside HTML's tags after a bare `<`, each with the `.` that calls it. */
class HeexComponentTagNameProvider : XmlTagNameProvider {
    @RequiresReadLock
    override fun addTagNameVariants(elements: MutableList<LookupElement>, tag: XmlTag, prefix: String) {
        if (!tag.isInHeex()) return

        HeexTagNames.components(tag, alias = null, prefix = "")
            .mapTo(elements) { LookupElementBuilder.create(".${it.lookupString}").withPsiElement(it.psiElement) }
    }
}
