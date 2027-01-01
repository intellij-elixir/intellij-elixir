package org.elixir_lang.heex.xml

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.xml.XmlDescriptorUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.intellij.xml.XmlAttributeDescriptor
import com.intellij.xml.XmlDeprecationOwnerDescriptor
import com.intellij.xml.XmlElementDescriptor
import com.intellij.xml.XmlElementsGroup
import com.intellij.xml.XmlNSDescriptor
import com.intellij.xml.impl.schema.AnyXmlAttributeDescriptor
import org.elixir_lang.declaration.Feature

/**
 * Describes a HEEx-owned tag (component or slot) to the platform's XML plumbing: any content and any
 * attribute (`attr`/`slot` validation is out of scope). It lists no attribute, as HEEx's own
 * completion offers them.
 *
 * [getDeclaration] is the tag itself where nothing declares it. Returning `null` from a non-`Any` descriptor makes
 * `TagNameReference` a failed reference, which `XmlHighlightVisitor` reports as "Cannot resolve
 * symbol" from the annotator, out of reach of any `InspectionSuppressor`.
 */
@Suppress("UnstableApiUsage")
abstract class HeexTagDescriptor(protected val tag: XmlTag) : XmlElementDescriptor, XmlDeprecationOwnerDescriptor {
    abstract override fun getDeclaration(): PsiElement

    /** A comment before a tag deprecates nothing. Unless told so, the platform's inspection reads one there. */
    override fun isDeprecated(): Boolean = false

    override fun getName(context: PsiElement): String = getName()
    override fun getName(): String = tag.name
    override fun init(element: PsiElement) {}
    override fun getQualifiedName(): String = tag.name
    override fun getDefaultName(): String = tag.name

    /** The page's own HTML tags, which the tag name list inside this tag offers. */
    override fun getElementsDescriptors(context: XmlTag): Array<XmlElementDescriptor> =
        XmlDescriptorUtil.getElementsDescriptors(context)
    override fun getElementDescriptor(childTag: XmlTag, contextTag: XmlTag): XmlElementDescriptor? = null

    override fun getAttributesDescriptors(context: XmlTag?): Array<XmlAttributeDescriptor> = XmlAttributeDescriptor.EMPTY
    override fun getAttributeDescriptor(attributeName: String, context: XmlTag?): XmlAttributeDescriptor =
        HeexAttributeDescriptor(attributeName, tag)
    override fun getAttributeDescriptor(attribute: XmlAttribute): XmlAttributeDescriptor =
        HeexAttributeDescriptor(attribute.name, tag)

    override fun getNSDescriptor(): XmlNSDescriptor? = null
    override fun getTopGroup(): XmlElementsGroup? = null
    override fun getContentType(): Int = XmlElementDescriptor.CONTENT_TYPE_ANY
    override fun getDefaultValue(): String? = null
}

/** The attribute [name] is on [tag], declared by the name its `attr` writes, where it has one. */
@Suppress("UnstableApiUsage")
private class HeexAttributeDescriptor(name: String, private val tag: XmlTag) : AnyXmlAttributeDescriptor(name), XmlDeprecationOwnerDescriptor {
    override fun getDeclaration(): PsiElement? = HeexComponentResolver.attribute(tag, name, Feature.SYMBOL_REFERENCES)?.nameElement

    /** An `attr` deprecates nothing. Unless told so, the platform's inspection resolves the declaration of every attribute. */
    override fun isDeprecated(): Boolean = false
}
