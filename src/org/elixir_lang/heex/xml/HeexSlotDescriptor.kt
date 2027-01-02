package org.elixir_lang.heex.xml

import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.declaration.Feature

/**
 * Describes a HEEx slot tag (`<:col>`, `<:action>`). Left to the platform's HTML lookup,
 * `XmlTag.getLocalName()` strips everything up to the first `:`, so `<:col>` is validated as the
 * void HTML `<col>` element and `<:action>` as an unknown tag. Its declaration is the name its `slot`
 * writes, or the tag itself where none declares it.
 */
class HeexSlotDescriptor(tag: XmlTag) : HeexTagDescriptor(tag) {
    override fun getDeclaration(): PsiElement = HeexComponentResolver.slot(tag, Feature.SYMBOL_REFERENCES)?.nameElement ?: tag
}
