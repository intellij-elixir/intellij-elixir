package org.elixir_lang.heex.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.completion.XmlAttributeInsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.util.TextRange
import com.intellij.patterns.StandardPatterns
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.html.dtd.HtmlNSDescriptorImpl
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlAttributeValue
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.xml.util.HtmlUtil
import org.elixir_lang.code_insight.completion.typedBefore
import org.elixir_lang.declaration.ComponentAttribute
import org.elixir_lang.declaration.Feature
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.heex.xml.HeexComponentResolver
import org.elixir_lang.heex.xml.specialAttributes

/**
 * Completes what only HEEx writes in a tag: a component's name, after `<.` or `<Layouts.`, a slot's, after `<:`, the
 * attributes either takes and the strings those take. It runs before the platform's HTML completion.
 */
internal class HeexCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        if (!position.isInHeex()) return

        when (val parent = position.parent) {
            is XmlTag ->
                if (HeexComponentResolver.tagNamedBy(position) != null && !isEndName(position)) {
                    tagName(parent, typedIn(position, parameters), result)
                }
            is XmlAttribute -> attributeName(parent, typedIn(position, parameters), result)
            is XmlAttributeValue ->
                if (parent.firstChild.node.elementType == XmlTokenType.XML_ATTRIBUTE_VALUE_START_DELIMITER) {
                    value(parent, typedBefore(parent, ElementManipulators.getValueTextRange(parent), parameters.offset), result)
                }
        }
    }

    private fun typedIn(name: PsiElement, parameters: CompletionParameters): String =
        typedBefore(name, TextRange(0, name.textLength), parameters.offset)

    private fun isEndName(position: PsiElement): Boolean =
        position.prevSibling?.node?.elementType == XmlTokenType.XML_END_TAG_START

    private fun tagName(tag: XmlTag, typed: String, result: CompletionResultSet) {
        when (val name = ComponentTagName.typed(typed) ?: return) {
            is ComponentTagName.Component -> {
                val prefix = name.functionName
                val matching = result.withPrefixMatcher(prefix)
                // The name index is read only for a typed prefix, so the list opened without one lacks what it adds.
                matching.restartCompletionOnPrefixChange(StandardPatterns.string().withLength(1))
                matching.addAllElements(HeexTagNames.components(tag, name.alias, prefix))
            }
            is ComponentTagName.Slot -> result.withPrefixMatcher(name.slotName).addAllElements(HeexTagNames.slots(tag))
        }
        result.stopHere()
    }

    /** Offers the attributes the tag of [attribute] takes and lacks: on an HTML tag, the ones only HEEx knows. */
    private fun attributeName(attribute: XmlAttribute, typed: String, result: CompletionResultSet) {
        val tag = attribute.parent ?: return
        val name = ComponentTagName.parse(tag.name)
        val special = specialAttributes(name).map { LookupElementBuilder.create(it).withInsertHandler(BRACES) }
        val declared = HeexComponentResolver.declared(tag, Feature.COMPLETION)?.attributes.orEmpty()
        val ofHtml = if (declared.any { it.isGlobal }) htmlAttributes(tag) else emptyList()
        val written = tag.attributes.filter { it !== attribute }.mapTo(HashSet()) { it.name }

        val offered = (special + declared.sortedBy { it.isGlobal }.flatMap(::lookupElements) + ofHtml)
            .distinctBy { it.lookupString }
            .filter { it.lookupString !in written }

        result.withPrefixMatcher(typed).addAllElements(offered)
        if (name != null) result.stopHere()
    }

    /** The attributes any HTML tag has, listed after the component's own. */
    private fun htmlAttributes(tag: XmlTag): List<LookupElement> =
        HtmlNSDescriptorImpl.getCommonAttributeDescriptors(tag).map { descriptor ->
            val element = LookupElementBuilder.create(descriptor.getName(tag))
                .withInsertHandler(if (HtmlUtil.isBooleanAttribute(descriptor, tag)) NAME else QUOTES)

            PrioritizedLookupElement.withPriority(element, -1.0)
        }

    /** [attribute], or where it is a `:global` one, the names it takes beside HTML's. */
    private fun lookupElements(attribute: ComponentAttribute): List<LookupElementBuilder> {
        val insertHandler = when (attribute.typeName) {
            "string" -> QUOTES
            "boolean" -> NAME
            else -> BRACES
        }

        return (if (attribute.isGlobal) attribute.include?.strings.orEmpty() else listOf(attribute.name)).map { name ->
            LookupElementBuilder.create(name)
                .withPsiElement(attribute.call)
                .withTypeText(attribute.type?.text)
                .withTailText(if (attribute.required) " (required)" else null, true)
                .withInsertHandler(insertHandler)
        }
    }

    /** Offers the strings [value]'s attribute lists: a quoted value is one, and the compiler warns of it where the list has none. */
    private fun value(value: XmlAttributeValue, typed: String, result: CompletionResultSet) {
        val name = (value.parent as? XmlAttribute)?.name ?: return
        val tag = value.parent.parent as? XmlTag ?: return
        val attribute = HeexComponentResolver.attribute(tag, name, Feature.COMPLETION) ?: return
        // HEEx ends a quoted value at the next such quote, and has no escape for one.
        val strings = (attribute.values ?: attribute.examples)?.strings.orEmpty().filter { value.text.first() !in it }
        if (strings.isEmpty()) return

        result.withPrefixMatcher(typed).addAllElements(strings.map(LookupElementBuilder::create))
        result.stopHere()
    }
}

/** Writes the quotes a string goes in, where it has no value, and puts the caret in them. */
private val QUOTES = InsertHandler<LookupElement> { context, item ->
    if (context.makeRoomForValue() || context.isFollowedBy(QUOTED)) XmlAttributeInsertHandler.INSTANCE.handleInsert(context, item)
}

/** Writes the braces an expression goes in, where it has no value, and puts the caret in them. */
private val BRACES = InsertHandler<LookupElement> { context, _ ->
    if (context.makeRoomForValue()) {
        val end = context.tailOffset
        context.document.insertString(end, "={}")
        context.editor.caretModel.moveToOffset(end + 2)
        AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
    }
}

/** A boolean's name needs no value. An `=` that chooses it opens one, where it has none. */
private val NAME = InsertHandler<LookupElement> { context, _ ->
    if (context.isFollowedBy(EQUALS)) context.takeEqualsSign()
}

private val EQUALS = Regex("""\s*=""")
private val VALUE = Regex("""\s*=\s*["'{]""")
private val QUOTED = Regex("""=["']""")

/** Whether a value can be written after the name: not where one is. An `=` with none, and one that chose the name, go. */
private fun InsertionContext.makeRoomForValue(): Boolean {
    takeEqualsSign()
    if (isFollowedBy(VALUE)) return false

    EQUALS.matchAt(document.charsSequence, tailOffset)?.let { document.deleteString(tailOffset, it.range.last + 1) }

    return true
}

private fun InsertionContext.isFollowedBy(regex: Regex): Boolean = regex.matchesAt(document.charsSequence, tailOffset)

private fun InsertionContext.takeEqualsSign() {
    if (completionChar == '=') setAddCompletionChar(false)
}
