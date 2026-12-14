package org.elixir_lang.beam.assembly

object Language: com.intellij.lang.Language("BEAM.ASSEMBLY") {
    @Suppress("unused")
    private fun readResolve(): Any = Language
}
