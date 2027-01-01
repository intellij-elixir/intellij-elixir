package org.elixir_lang

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ecto.query.API
import org.elixir_lang.ecto.query.WindowAPI
import org.elixir_lang.expander.specialFormCallArity
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.name.Module.KERNEL_SPECIAL_FORMS

data class NameArityInterval(val name: Name, val arityInterval: ArityInterval) {
    /**
     * This interval, which [definition] declares in the module [module] gives, at the arities a call of it may have: a
     * special form's as the compiler takes them, and those Ecto's macros take `fragment` and `over` at, which their
     * heads don't write.
     */
    @RequiresReadLock
    fun adjusted(definition: PsiElement, module: () -> String?): NameArityInterval {
        val (owner, arities) = when (name) {
            "fragment" -> API.name to API.arities(name)
            "over" -> WindowAPI.name to WindowAPI.arities(name)
            else -> KERNEL_SPECIAL_FORMS to
                specialFormCallArity(name) { ElixirLanguageLevelResolver.languageLevelFor(definition) }?.arityInterval()
        }

        return if (arities != null && module() == owner) copy(arityInterval = arities) else this
    }
}
