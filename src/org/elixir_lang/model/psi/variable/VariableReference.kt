package org.elixir_lang.model.psi.variable

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.psi.UnqualifiedBracketOperation
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.operation.Match
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.psi.scope.variable.MultiResolve
import org.elixir_lang.psi.scope.variable.Variables

@Suppress("UnstableApiUsage")
class VariableReference(
    private val element: PsiElement,
    private val rangeInElement: TextRange
) : PsiSymbolReference {
    override fun getElement(): PsiElement = element

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> = resolveSymbols(element)

    companion object {
        @RequiresReadLock
        fun resolveSymbols(element: PsiElement): Collection<VariableSymbol> {
            if (!VariableSymbol.isOccurrence(element)) return emptyList()
            val name = VariableSymbol.variableName(element) ?: return emptyList()

            return Variables.kept(element, SYMBOLS) { computeSymbols(element, name) }
        }

        private val SYMBOLS = Variables.keptKey<VariableSymbol>("${VariableReference::class.java.name}.SYMBOLS")

        @RequiresReadLock
        private fun computeSymbols(element: PsiElement, name: String): List<VariableSymbol> {
            val entrances = sequenceOf(
                (element as? Call) ?: (element as? UnqualifiedBracketOperation) ?: (element.parent as? Call),
                generateSequence(element) { it.parent }.filterIsInstance<Match>().firstOrNull()
            ).filterNotNull().distinct()

            for (entrance in entrances) {
                ProgressManager.checkCanceled()
                val variables =
                    if (entrance === element && entrance is Call) Variables.of(entrance, false)
                    else MultiResolve.resolveResultList(name, false, entrance)
                val symbols = variables
                    .filter { it.isValidResult }
                    .map { it.element }
                    .mapNotNull(VariableSymbol::fromDeclaration)
                if (symbols.isNotEmpty()) return symbols
            }

            return pinMatchRightSideSymbols(element, name)
        }

        @RequiresReadLock
        private fun pinMatchRightSideSymbols(element: PsiElement, name: String): List<VariableSymbol> {
            val match = generateSequence(element) { it.parent }
                .filterIsInstance<Match>()
                .firstOrNull()
                ?: return emptyList()
            val fromRightOperand = match.rightOperand()?.let { right ->
                PsiTreeUtil.isAncestor(right, element, false)
            } == true
            if (!fromRightOperand) return emptyList()

            val pinnedLeftVariable = sequenceOf(match.leftOperand())
                .filterNotNull()
                .flatMap { left ->
                    PsiTreeUtil.findChildrenOfType(left, Call::class.java).asSequence()
                }
                .firstOrNull { leftCall ->
                    VariableSymbol.variableName(leftCall) == name && BindingPattern.pinOf(leftCall) != null
                }
                ?: return emptyList()

            return MultiResolve.resolveResultList(name, false, pinnedLeftVariable)
                .filter { it.isValidResult }
                .map { it.element }
                .mapNotNull(VariableSymbol::fromDeclaration)
        }
    }
}
