package org.elixir_lang.util

/** The most names a sentence that can have very many gives; it counts the rest. */
const val MOST_NAMED: Int = 5

/** These as a sentence lists them, the last two joined by [conjunction]: "a", "a and b", "a, b and c". */
fun List<String>.inSentence(conjunction: String = "and"): String =
    if (size < 2) joinToString() else dropLast(1).joinToString(", ") + " $conjunction " + last()

/** As [inSentence], but past [MOST_NAMED] only the first of these, then how many more: "a, b, c, d, e and 57 more". */
fun List<String>.firstInSentence(): String =
    if (size <= MOST_NAMED) inSentence() else (take(MOST_NAMED) + "${size - MOST_NAMED} more").inSentence()
