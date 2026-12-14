package org.elixir_lang

typealias ArityRange = IntRange

data class NameArityRange(val name: Name, val arityRange: ArityRange)
