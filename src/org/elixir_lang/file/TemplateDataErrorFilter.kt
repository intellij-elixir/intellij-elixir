package org.elixir_lang.file

import com.intellij.codeInsight.highlighting.TemplateLanguageErrorFilter
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.eex.psi.Types as EEx
import org.elixir_lang.heex.psi.Types as HEEx

/**
 * Hides an error in a template's CSS or JavaScript that the template doesn't have: one beside a tag or a `{...}`, where a
 * stand-in is read as code, and one in a component's attribute, which isn't HTML's attribute of that name.
 */
internal class TemplateDataErrorFilter : TemplateLanguageErrorFilter(
    TokenSet.create(EEx.OPENING, EEx.CLOSING, HEEx.OPENING, HEEx.CLOSING, HEEx.BRACE_OPENING, HEEx.BRACE_CLOSING),
    TemplateViewProvider::class.java,
) {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean =
        super.shouldHighlightErrorElement(element) && !isInComponentAttribute(element)

    private fun isInComponentAttribute(element: PsiErrorElement): Boolean {
        if (!isKnownSubLanguage(element.parent.language)) return false
        val place = InjectedLanguageManager.getInstance(element.project).getInjectionHost(element) ?: element
        val tag = PsiTreeUtil.getParentOfType(place, XmlAttribute::class.java)?.parent ?: return false
        return tag.isInHeex() && ComponentTagName.parse(tag.name) != null
    }

    override fun isTemplateViewProvider(viewProvider: FileViewProvider): Boolean = viewProvider is TemplateViewProvider
}
