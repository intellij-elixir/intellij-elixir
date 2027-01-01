package org.elixir_lang.heex.completion

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.completion.callableWith
import org.elixir_lang.code_insight.completion.unqualifiedLookupElements
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.Visible
import org.elixir_lang.heex.xml.HeexComponentResolver

/** What a HEEx tag's name may be completed to. */
internal object HeexTagNames {
    /**
     * The components [tag] may name, the name typed up to the caret as [prefix]: those a local call there reaches, or,
     * after [alias] as written, those of the module it names.
     */
    @RequiresReadLock
    fun components(tag: XmlTag, alias: String?, prefix: String): List<LookupElement> =
        HeexComponentResolver.place(tag)
            ?.let { unqualifiedLookupElements(CompletionPosition.Component(it, alias, prefix), appendParentheses = false, ::isComponent) }
            .orEmpty()

    private fun isComponent(visible: Visible): Boolean =
        visible.callableWith(1) &&
            visible.declaration?.let { ComponentAttributes.isComponent(visible.element, it, visible.stored) } == true
}
