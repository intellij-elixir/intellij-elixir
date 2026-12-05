package org.elixir_lang.parser

import org.elixir_lang.annotator.unicode_security.IdentifierTable
import org.elixir_lang.language_level.ElixirLanguageFeature.RESERVED_WORD_BEFORE_TYPE_OPERATOR
import org.elixir_lang.language_level.ElixirLanguageLevel

/**
 * A code point the tokenizer of [languageLevel]'s release continues a word with: `_`, an ASCII letter or digit, or one
 * in that release's identifier classes. [languageLevel] is asked only for a code point above 127.
 */
fun isWordCharacter(codePoint: Int, languageLevel: () -> ElixirLanguageLevel): Boolean =
    isWordCharacterIn(codePoint) { IdentifierTable.classesFor(languageLevel()) }

/** A code point some release's tokenizer continues a word with, as the lexer reads words. */
fun isWordCharacterOfAnyRelease(codePoint: Int): Boolean = isWordCharacterIn(codePoint) { IdentifierTable.union }

private inline fun isWordCharacterIn(codePoint: Int, table: () -> IdentifierTable): Boolean =
    if (codePoint <= 127) {
        isAsciiWordCharacter(codePoint)
    } else {
        table().let { it.classesOf(it.normalizeStart(codePoint)) } != 0
    }

fun isAsciiLetter(codePoint: Int): Boolean = codePoint in 'a'.code..'z'.code || codePoint in 'A'.code..'Z'.code

/** `_` or an ASCII letter. */
fun isAsciiWordStart(codePoint: Int): Boolean = codePoint == '_'.code || isAsciiLetter(codePoint)

/** `_`, an ASCII letter or an ASCII digit. */
fun isAsciiWordCharacter(codePoint: Int): Boolean = isAsciiWordStart(codePoint) || codePoint in '0'.code..'9'.code

/** Whether the word ending at [end] goes on. From 1.12 a `::` after a reserved word leaves the word as it is. */
fun continuesWordAfter(text: CharSequence, end: Int, languageLevel: ElixirLanguageLevel): Boolean {
    if (end >= text.length) return false
    val codePoint = Character.codePointAt(text, end)

    return isWordCharacter(codePoint) { languageLevel } ||
        codePoint == '@'.code ||
        codePoint == '?'.code ||
        codePoint == '!'.code ||
        (
            codePoint == ':'.code &&
                (text.getOrNull(end + 1) != ':' || !RESERVED_WORD_BEFORE_TYPE_OPERATOR.isSufficient(languageLevel))
        )
}

/** `not in` may be split by spaces, tabs and escaped newlines, but not by a newline. */
fun isFollowedByIn(text: CharSequence, end: Int, languageLevel: ElixirLanguageLevel): Boolean {
    var offset = end

    while (true) {
        offset = when {
            text.getOrNull(offset) == ' ' || text.getOrNull(offset) == '\t' -> offset + 1
            text.startsWith("\\\n", offset) -> offset + 2
            text.startsWith("\\\r\n", offset) -> offset + 3
            else -> break
        }
    }

    return offset > end && text.startsWith("in", offset) && !continuesWordAfter(text, offset + 2, languageLevel)
}
