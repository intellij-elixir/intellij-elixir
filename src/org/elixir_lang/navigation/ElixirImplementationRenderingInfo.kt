package org.elixir_lang.navigation

import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.line_marker_provider.SymbolRenderingInfo
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/**
 * Concise rows for the protocol gutter icon's *Go To Implementation* chooser.
 *
 * The chooser lists rows from [com.intellij.ide.util.PsiElementRenderingInfo] and never consults
 * [ElixirGotoTargetPresentationProvider], so this reuses [ElixirClausePresentation] to match the Ctrl+Alt+B popup:
 * clause head + implementing type.
 *
 * Targets that declare nothing (e.g. decompiled `.beam` definitions) fall back to [SymbolRenderingInfo].
 */
internal class ElixirImplementationRenderingInfo : SymbolRenderingInfo() {
    override fun getPresentableText(element: PsiElement): String =
        (element as? Call)?.let(ElixirClausePresentation::headText)
            ?: super.getPresentableText(element)

    override fun getContainerText(element: PsiElement): String? =
        element.asDeclaringCall()?.let(ElixirClausePresentation::containerText)
            ?: super.getContainerText(element)

    private fun PsiElement.asDeclaringCall(): Call? = (this as? Call)?.takeIf { DeclaringForm.shapedForm(it) != null }
}
