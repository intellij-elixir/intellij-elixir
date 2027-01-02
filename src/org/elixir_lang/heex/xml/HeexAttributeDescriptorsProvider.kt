package org.elixir_lang.heex.xml

import com.intellij.psi.xml.XmlTag
import com.intellij.xml.XmlAttributeDescriptor
import com.intellij.xml.XmlAttributeDescriptorsProvider
import com.intellij.xml.impl.schema.AnyXmlAttributeDescriptor
import org.elixir_lang.heex.isInHeex

/**
 * Describes the attributes HEEx allows on any tag but no HTML schema knows: the special attributes
 * `Phoenix.LiveView.TagEngine` strips before HTML output (`:let`, `:if`, `:for`, `:key`, `:type`)
 * and the `phx-*` bindings. Without a descriptor, `HtmlUnknownAttributeInspection` reports each as
 * "not allowed here" on plain HTML tags.
 *
 * [AnyXmlAttributeDescriptor] adds no value validation and is the type
 * `HtmlUnknownBooleanAttributeInspectionBase` already exempts, so a valueless `:if` is not flagged
 * either. `phx-*` is matched by prefix because `phx-value-*` is open-ended; which tags may carry
 * which attribute is `attr`/`slot` validation, out of scope, so completion, which offers a tag only
 * what it takes, asks [specialAttributes].
 */
class HeexAttributeDescriptorsProvider : XmlAttributeDescriptorsProvider {
    override fun getAttributeDescriptor(attributeName: String?, context: XmlTag?): XmlAttributeDescriptor? =
        if (attributeName != null && isHeexAttributeName(attributeName) && context?.isInHeex() == true) {
            AnyXmlAttributeDescriptor(attributeName)
        } else {
            null
        }

    override fun getAttributeDescriptors(context: XmlTag?): Array<XmlAttributeDescriptor> = XmlAttributeDescriptor.EMPTY
}

private val OF_COMPONENT = listOf(":let", ":if", ":for", ":key")
private val OF_SLOT = listOf(":let", ":if", ":for")
private val OF_HTML_TAG = listOf(":if", ":for", ":key", ":type")
private val SPECIAL_ATTRIBUTE_NAMES = (OF_COMPONENT + OF_SLOT + OF_HTML_TAG).toSet()
private const val BINDING_PREFIX = "phx-"

private fun isHeexAttributeName(attributeName: String): Boolean =
    attributeName in SPECIAL_ATTRIBUTE_NAMES || attributeName.startsWith(BINDING_PREFIX)

/** The special attributes a tag of this [name] takes, an HTML one's being `null`. */
internal fun specialAttributes(name: ComponentTagName?): List<String> = when (name) {
    is ComponentTagName.Component -> OF_COMPONENT
    is ComponentTagName.Slot -> OF_SLOT
    null -> OF_HTML_TAG
}
