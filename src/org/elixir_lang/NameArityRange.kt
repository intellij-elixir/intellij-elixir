package org.elixir_lang

typealias ArityRange = IntRange

fun ArityRange.overlaps(other: ArityRange): Boolean =
        this.contains(other.first) || this.contains(other.last) || other.contains(this.first)

data class NameArityRange(val name: Name, val arityRange: ArityRange)
