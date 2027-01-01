package org.elixir_lang.heex.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.openapi.util.TextRange
import com.intellij.patterns.StandardPatterns
import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlTokenType
import org.elixir_lang.code_insight.completion.typedBefore
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.heex.xml.HeexComponentResolver

/**
 * Completes a component's name in its tag, after `<.` or `<Layouts.`, and a slot's, after `<:`. It runs before the
 * platform's HTML completion, and stops it there, where no HTML name can stand.
 */
internal class HeexCompletionContributor : CompletionContributor() {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val tag = HeexComponentResolver.tagNamedBy(position) ?: return
        if (isEndName(position)) return

        val typed = typedBefore(position, TextRange(0, position.textLength), parameters.offset)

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

    private fun isEndName(position: PsiElement): Boolean =
        position.prevSibling?.node?.elementType == XmlTokenType.XML_END_TAG_START
}
