package org.elixir_lang.psi

import com.intellij.psi.PsiReference
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.moduleAttributeRead
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Prefix
import org.jetbrains.annotations.Contract

/**
 * `atPrefixOperator !numeric ...`
 */
interface AtOperation : ModuleAttributeNameable, Prefix {
    @Contract(pure = true)
    override fun getReference(): PsiReference?
}

/** Whether [this] is the name an `@` reads, `@limit` or `@limit()`: a [moduleAttributeRead]. */
@RequiresReadLock
fun Call.isModuleAttributeNameElement(): Boolean =
        (withAccessExpressionAndParentheses().parent as? AtOperation)?.let(::moduleAttributeRead) == this
