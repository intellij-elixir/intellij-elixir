package org.elixir_lang.file

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.templateLanguages.OuterLanguageElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.childrenOfType
import com.intellij.psi.util.startOffset
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlText
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.psi.ElixirEexTag
import org.elixir_lang.eex.psi.Types as EExTypes
import org.elixir_lang.heex.psi.Types as HEExTypes

/** Whether [opening] starts a template part whose value is written: `{...}` and `<%= ... %>`, not `<% ... %>` or a comment. */
internal fun writesOutput(opening: IElementType?): Boolean =
    opening == HEExTypes.BRACE_OPENING || opening == HEExTypes.EQUALS_MARKER || opening == EExTypes.EQUALS_MARKER

/** Whether the value of [statement] is written. */
internal fun writesOutput(statement: ElixirEexTag): Boolean =
    outputRanges(statement).binarySearchBy(statement.startOffset) { it.startOffset } >= 0

/** Whether Elixir writes part of what [tag] holds, so that its HTML children aren't all in the file. */
internal fun elixirWritesInto(tag: XmlTag): Boolean =
    tag.childrenOfType<XmlText>().any { text -> text.childrenOfType<OuterLanguageElement>().any(::holdsOutput) } ||
        tag.isInHeex() && tag.subTags.any { ComponentTagName.parse(it.name) != null }

/** Whether [tag] takes attributes from an expression, as `<img {@rest}>` in HEEx and `<img <%= @rest %>>` in EEx do. */
internal fun elixirWritesAttributesOf(tag: XmlTag): Boolean =
    tag.attributes.any { attribute ->
        // An expression that is a value comes after the attribute's name.
        val first = attribute.firstChild

        first is OuterLanguageElement && holdsOutput(first)
    }

/** [outer] is one element for all the parts that touch; the template's own tree has them apart. */
private fun holdsOutput(outer: OuterLanguageElement): Boolean {
    val range = outer.textRange
    val written = outputRanges(outer)
    // The first one that ends after `range` starts.
    val index = written.binarySearch { if (it.endOffset > range.startOffset) 1 else -1 }.inv()

    return index < written.size && written[index].intersectsStrict(range)
}

/** The parts of the template [element] is in that write a value, in file order. */
private fun outputRanges(element: PsiElement): List<TextRange> {
    val provider = element.containingFile.viewProvider
    val template = provider.getPsi(provider.baseLanguage) ?: return emptyList()

    return CachedValuesManager.getCachedValue(template) {
        val ranges = template.children
            .filter { part -> part.node.getChildren(null).any { writesOutput(it.elementType) } }
            .map { it.textRange }

        CachedValueProvider.Result.create(ranges, template)
    }
}
