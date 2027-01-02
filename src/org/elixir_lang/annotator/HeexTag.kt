package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.ElixirSyntaxHighlighter
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.heex.markupNames
import org.elixir_lang.heex.xml.ComponentTagName

/** Colours the name of a component's tag and of a slot's, at both ends. */
class HeexTag : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is XmlTag || !element.isInHeex()) return
        val key = when (ComponentTagName.parse(element.name)) {
            is ComponentTagName.Component -> ElixirSyntaxHighlighter.HEEX_COMPONENT
            is ComponentTagName.Slot -> ElixirSyntaxHighlighter.HEEX_SLOT
            null -> return
        }

        for (name in element.markupNames()) Highlighter.highlight(holder, name, key)
    }
}
