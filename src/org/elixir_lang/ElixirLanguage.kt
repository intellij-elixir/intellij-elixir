package org.elixir_lang

import com.intellij.lang.Language
import org.elixir_lang.injection.fragmentLanguageHashCode

object ElixirLanguage: Language("Elixir") {
    @Suppress("unused")
    private fun readResolve(): Any = ElixirLanguage
    override fun isCaseSensitive(): Boolean = true
    override fun hashCode(): Int = fragmentLanguageHashCode(1)
}
