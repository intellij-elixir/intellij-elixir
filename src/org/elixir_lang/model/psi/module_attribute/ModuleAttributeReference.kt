package org.elixir_lang.model.psi.module_attribute

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.module_attribute.MultiResolve

@Suppress("UnstableApiUsage")
class ModuleAttributeReference(
    private val call: Call,
    private val rangeInElement: TextRange
) : PsiSymbolReference {
    override fun getElement(): PsiElement = call

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> =
        resolveSymbols(call)

    companion object {
        @RequiresReadLock
        fun resolveSymbols(call: Call): List<ModuleAttributeSymbol> {
            val declaration = resolveDeclaration(call) ?: return emptyList()
            return ModuleAttributeSymbol.fromDeclaration(declaration)?.let { listOf(it) } ?: emptyList()
        }

        /**
         * The nearest write of the attribute [call] reads that does not hold [call], as a write's value is evaluated
         * before the attribute is set; else the write holding it.
         */
        @RequiresReadLock
        fun resolveDeclaration(call: Call): AtUnqualifiedNoParenthesesCall<*>? {
            ThreadingAssertions.assertReadAccess()

            val name = call.functionName() ?: return null
            val writes = MultiResolve.resolveResultOrderedSet("@$name", call).toList().filter { it.isValidResult }

            return (writes.firstOrNull { !holds(it.element, call) } ?: writes.firstOrNull())
                ?.element as? AtUnqualifiedNoParenthesesCall<*>
        }

        /** Whether [read] is inside [write], the attribute's write, so reads the value set before it. */
        internal fun holds(write: PsiElement, read: PsiElement): Boolean = PsiTreeUtil.isAncestor(write, read, true)
    }
}
