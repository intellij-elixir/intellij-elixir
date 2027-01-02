package org.elixir_lang.injection

import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirNoParenthesesKeywords
import org.elixir_lang.psi.ModuleAttribute.DOCUMENTATION_NAME_SET
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses

object PsiLanguageInjectionHost {
    @JvmStatic
    fun isValidHost(psiElement: PsiElement): Boolean = psiElement is Sigil || isDocumentation(psiElement)

    /** Returns `true` when [psiElement] is the value of a documentation attribute, such as `@doc`. */
    internal fun isDocumentation(psiElement: PsiElement): Boolean {
        val attribute = PsiTreeUtil.getParentOfType(psiElement, AtUnqualifiedNoParenthesesCall::class.java)

        return if (attribute?.argument == psiElement) {
            isDocumentationHost(attribute)
        } else {
            (psiElement.withAccessExpressionAndParentheses().parent?.parent as? ElixirNoParenthesesKeywords)
                ?.parent
                ?.parent
                ?.let { it as? AtUnqualifiedNoParenthesesCall<*> }
                ?.let(::isDocumentationHost)
                ?: false
        }
    }

    /**
     * Returns `true` when [atUnqualifiedNoParenthesesCall] is an `@doc`, `@moduledoc`, `@typedoc`,
     * or other documentation attribute whose value may contain markdown.
     *
     * This is the single source of truth for the documentation-host check, used by both the
     * [PsiLanguageInjectionHost] `isValidHost` path and the markdown [org.elixir_lang.injection.markdown.Injector].
     */
    internal fun isDocumentationHost(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>): Boolean =
        atUnqualifiedNoParenthesesCall.atIdentifier.lastChild?.text in DOCUMENTATION_NAME_SET

    @JvmStatic
    fun createLiteralTextEscaper(parent: Parent): LiteralTextEscaper<Parent> =
        org.elixir_lang.injection.markdown.LiteralTextEscaper(parent)
}
