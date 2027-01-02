package org.elixir_lang.parser

import org.elixir_lang.annotator.unicode_security.IdentifierTable
import org.elixir_lang.language_level.ElixirLanguageFeature.AMBIGUOUS_DUAL_OPERATOR_CALL
import org.elixir_lang.language_level.ElixirLanguageFeature.ESCAPED_NEWLINE_AS_SPACE
import org.elixir_lang.language_level.ElixirLanguageFeature.RESERVED_WORD_BEFORE_TYPE_OPERATOR
import org.elixir_lang.language_level.ElixirLanguageFeature.SIGN_KEYWORD_KEY_AFTER_CALL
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
    val offset = spacesEnd(text, end)

    return offset > end && text.startsWith("in", offset) && !continuesWordAfter(text, offset + 2, languageLevel)
}

/**
 * Whether the name ending at [nameEnd] is followed by the `+` or `-` of its first argument, written without parentheses, as
 * in `foo -1`: a space parts the sign from the name and none parts it from what follows. Until 1.16 a `+` or `-` before a
 * bracket is an operator, as in `foo -[1]`, and from 1.12 to 1.16 so is one before a `:`.
 */
fun isFollowedBySignedArgument(text: CharSequence, nameEnd: Int, languageLevel: ElixirLanguageLevel): Boolean {
    if (text.getOrNull(nameEnd) != ' ' && text.getOrNull(nameEnd) != '\t') return false
    val signOffset = spacesEnd(text, nameEnd)
    val sign = text.getOrNull(signOffset)?.takeIf { it == '+' || it == '-' } ?: return false
    val next = text.getOrNull(signOffset + 1) ?: return false
    val escapedNewlineIsSpace = ESCAPED_NEWLINE_AS_SPACE.isSufficient(languageLevel)

    return when {
        !escapedNewlineIsSpace && (nameEnd until signOffset).any { text[it] == '\\' } -> false
        next.isWhitespace() -> false
        next == '\\' -> !escapedNewlineIsSpace
        AMBIGUOUS_DUAL_OPERATOR_CALL.isSufficient(languageLevel) ->
            // `foo -: 1` has the key `-:`
            next != sign && next !in "/>" && !(next == ':' && text.getOrNull(signOffset + 2)?.isWhitespace() == true)
        next == ':' -> !SIGN_KEYWORD_KEY_AFTER_CALL.isSufficient(languageLevel)
        else -> next !in "([<{%+-/>"
    }
}

/** Where the spaces, tabs and escaped newlines from [start] end. */
private fun spacesEnd(text: CharSequence, start: Int): Int {
    var offset = start

    while (true) {
        offset = when {
            text.getOrNull(offset) == ' ' || text.getOrNull(offset) == '\t' -> offset + 1
            text.startsWith("\\\n", offset) -> offset + 2
            text.startsWith("\\\r\n", offset) -> offset + 3
            else -> return offset
        }
    }
}
