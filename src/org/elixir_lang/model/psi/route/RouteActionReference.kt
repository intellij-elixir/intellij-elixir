package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import org.elixir_lang.model.psi.atom.contentTextRange
import org.elixir_lang.psi.ElixirAtom

/** The [functions] a Phoenix route's action [atom] names, each a clause of the action in its controller. */
@Suppress("UnstableApiUsage")
internal class RouteActionReference(
    private val atom: ElixirAtom,
    private val functions: List<Symbol>,
) : PsiSymbolReference {
    override fun getElement(): PsiElement = atom

    override fun getRangeInElement(): TextRange = contentTextRange(atom)

    override fun resolveReference(): Collection<Symbol> = functions
}
