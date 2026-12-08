package org.elixir_lang.util

/** These as a sentence lists them, the last two joined by [conjunction]: "a", "a and b", "a, b and c". */
fun List<String>.inSentence(conjunction: String = "and"): String =
    if (size < 2) joinToString() else dropLast(1).joinToString(", ") + " $conjunction " + last()
