package org.elixir_lang.psi

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.io.IOUtil
import com.intellij.util.text.CharSequenceSubSequence
import org.elixir_lang.annotator.codePointHexadecimal
import org.elixir_lang.annotator.column
import org.elixir_lang.annotator.erlangAtom
import org.elixir_lang.annotator.startsOnlyAnAtom
import org.elixir_lang.annotator.syntaxErrorBefore
import org.elixir_lang.annotator.unexpectedToken
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck.Problem
import org.elixir_lang.language_level.ElixirLanguageFeature.ALIAS_ERROR_COVERS_PUNCTUATION
import org.elixir_lang.language_level.ElixirLanguageFeature.BASED_NUMBER_CONTINUES_INTO_DIGITS
import org.elixir_lang.language_level.ElixirLanguageFeature.DECIMAL_NUMBER_ENDS_BEFORE_WORD
import org.elixir_lang.language_level.ElixirLanguageFeature.NORMALIZED_IDENTIFIERS
import org.elixir_lang.language_level.ElixirLanguageFeature.NUMBER_ERROR_QUOTES_THE_CHARACTER
import org.elixir_lang.language_level.ElixirLanguageFeature.RESTRICTED_IDENTIFIERS
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.identifierAtomName
import org.elixir_lang.parser.isAsciiWordStart
import org.elixir_lang.parser.isBinaryDigit
import org.elixir_lang.parser.isDecimalDigit
import org.elixir_lang.parser.isFollowedByIn
import org.elixir_lang.parser.isHexadecimalDigit
import org.elixir_lang.parser.isOctalDigit
import org.elixir_lang.parser.isWordCharacter
import java.text.Normalizer

/** Whether [element] is a number of its own, which [rejectedNumber] judges: a float, or a whole number outside one. */
internal fun isNumber(element: PsiElement): Boolean =
    element is ElixirDecimalFloat || (element is WholeNumber && !isInFloat(element))

/** Whether [wholeNumber] is a part of a decimal float, not a number of its own. */
private fun isInFloat(wholeNumber: PsiElement): Boolean =
    wholeNumber.parent.let {
        it is ElixirDecimalFloatIntegral || it is ElixirDecimalFloatFractional || it is ElixirDecimalFloatExponent
    }

/**
 * Elixir reads a number's literal and then looks at the next character; the plugin's lexer instead folds letters
 * into the number, and reads `0o9` as octal where Elixir reads `0` followed by `o9`.
 */
internal fun rejectedNumber(number: PsiElement, languageLevel: ElixirLanguageLevel): Problem? {
    val text = number.containingFile.viewProvider.contents
    val start = number.textRange.startOffset
    val baseEnd = baseEnd(text, start)

    val decimalStart = if (baseEnd == null) {
        start
    } else {
        val next = text.getOrNull(baseEnd) ?: return null

        when {
            isDecimalDigit(next) && BASED_NUMBER_CONTINUES_INTO_DIGITS.isSufficient(languageLevel) -> baseEnd
            isDecimalDigit(next) -> {
                val digitsEnd = decimalEnd(text, baseEnd)

                return rejectedWord(text, start, digitsEnd, languageLevel)
                    ?: Problem(
                        TextRange(start, wordEnd(text, digitsEnd) { languageLevel }),
                        syntaxErrorBefore("\"${text.substring(baseEnd, digitsEnd)}\""),
                    )
            }
            isAsciiWordStart(next.code) -> return afterLiteral(text, start, baseEnd, languageLevel)
            else -> return rejectedWord(text, start, baseEnd, languageLevel)
        }
    }

    val end = decimalEnd(text, decimalStart)
    val next = text.getOrNull(end)
    val decimal = text.substring(decimalStart, end)

    // Elixir casts the float before it looks at what follows, and `list_to_float` refuses one past a double's range.
    if (decimalStart == start && '.' in decimal && floatValue(decimal).isInfinite()) {
        return Problem(TextRange(start, end), "invalid float number $decimal")
    }

    if (next != null && isAsciiWordStart(next.code)) {
        val wordEnd = wordEnd(text, end) { languageLevel }
        val range = TextRange(start, wordEnd)

        return when {
            NUMBER_ERROR_QUOTES_THE_CHARACTER.isSufficient(languageLevel) ->
                Problem(
                    range,
                    "invalid character \"$next\" after number $decimal. If you intended to write a number, make sure " +
                        "to separate the number from the character (using comma, space, etc). If you meant to write " +
                        "a function name or a variable, note that identifiers in Elixir cannot start with numbers. " +
                        "Unexpected token: $next",
                )
            !DECIMAL_NUMBER_ENDS_BEFORE_WORD.isSufficient(languageLevel) ->
                Problem(
                    range,
                    "invalid character $next after number $decimal. If you intended to write a number, make sure to " +
                        "add the proper punctuation character after the number (space, comma, etc). If you meant to " +
                        "write an identifier, note that identifiers in Elixir cannot start with numbers. Unexpected " +
                        "token: $next",
                )
            else -> afterLiteral(text, start, end, languageLevel)
        }
    }

    // Elixir's next token starts at a code point above 127 right after the literal.
    rejectedWord(text, start, end, languageLevel)?.let { return it }

    return if (decimalStart != start) {
        Problem(TextRange(start, end), syntaxErrorBefore("\"$decimal\""))
    } else {
        null
    }
}

/** The double Elixir's `list_to_float` reads from a float literal's text. */
internal fun floatValue(literal: String): Double = literal.replace("_", "").toDouble()

private fun afterLiteral(
    text: CharSequence,
    numberStart: Int,
    wordStart: Int,
    languageLevel: ElixirLanguageLevel
): Problem? {
    rejectedWord(text, numberStart, wordStart, languageLevel)?.let { return it }

    val wordEnd = wordEnd(text, wordStart) { languageLevel }
    val word = identifierAtomName(text.substring(wordStart, wordEnd)) { languageLevel }

    return when {
        text.getOrNull(wordEnd) == ':' && text.getOrNull(wordEnd + 1)?.let(::isElixirSpace) == true ->
            Problem(
                TextRange(numberStart, wordEnd + 1),
                if (word == "do") {
                    "unexpected keyword: do:. In case you wanted to write a \"do\" expression, you must either use " +
                        "do-blocks or separate the keyword argument with comma."
                } else {
                    syntaxErrorBefore("'$word:'")
                },
            )
        word in KEYWORDS || (word == "not" && isFollowedByIn(text, wordEnd, languageLevel)) -> null
        else -> Problem(TextRange(numberStart, wordEnd), syntaxErrorBefore(erlangAtom(word, languageLevel)))
    }
}

/** Elixir tokenizes the word after a number before parsing, so a word it rejects reports its own error. */
private fun rejectedWord(
    text: CharSequence,
    numberStart: Int,
    wordStart: Int,
    languageLevel: ElixirLanguageLevel
): Problem? =
    rejectedWordAt(text, wordStart) { languageLevel }?.let { problem ->
        val end = maxOf(problem.range.endOffset, wordEnd(text, wordStart) { languageLevel })

        problem.copy(range = TextRange(numberStart, end))
    }

/**
 * The checks of Elixir's tokenizer on a word, in its order: its code points and scripts, from the word's start to
 * wherever Elixir's check stops; then a keyword with a space after the colon is left alone, so `[foo@bar: 1]` is valid
 * while `foo@bar:1` is only a missing space.
 */
internal fun rejectedWordAt(
    text: CharSequence,
    start: Int,
    languageLevel: () -> ElixirLanguageLevel,
): Problem? {
    if (!startsWordAt(text, start)) return null

    val first = Character.codePointAt(text, start)
    val end = wordEnd(text, start, languageLevel)
    val word = text.substring(start, end)
    // An ASCII word before ASCII passes the Unicode check, so it needs no language level.
    if (isAbove127At(text, end) || !IOUtil.isAscii(word)) {
        unicodeProblem(text, start, languageLevel)?.let { return it }
    }
    if (end == start || failsNfc(word, languageLevel)) return null
    val range = TextRange(start, end)
    // Elixir's messages name the word as its tokenizer read it.
    fun name() = identifierAtomName(word, languageLevel)

    if (text.getOrNull(end) == ':') {
        val after = text.getOrNull(end + 1)

        when {
            after == null || after == ':' -> Unit
            isElixirSpace(after) -> return null
            else -> return Problem(
                TextRange(start, end + 1),
                "keyword argument must be followed by space after: ${name()}:",
            )
        }
    }

    // A word read from the text may start with a letter the lexer starts no word with.
    if (startsOnlyAnAtom(first)) {
        return letterThatStartsOnlyAnAtom(text, start, first, name())
    }

    val kind = if (word[0] in 'A'..'Z') "alias" else "identifier"

    return when {
        '@' in word -> Problem(range, invalidCharacter('@'.code, kind, name()))
        word == "__aliases__" || word == "__block__" -> Problem(range, "reserved token: $word")
        kind == "alias" -> aliasProblem(name(), languageLevel)?.let { Problem(range, it) }
        else -> null
    } ?: nextToken(text, start, end, languageLevel)
}

/**
 * Elixir's check of the code points of the word or name at [start], whose first code point is at Elixir's
 * [firstColumn].
 */
private fun unicodeProblem(
    text: CharSequence,
    start: Int,
    languageLevel: () -> ElixirLanguageLevel,
    firstColumn: Int = column(text, start),
): Problem? =
    UnicodeSecurityCheck.inIdentifier(CharSequenceSubSequence(text, start, text.length), languageLevel(), firstColumn)
        ?.let { it.copy(range = it.range.shiftRight(start)) }

/**
 * The problem of the atom's name at [start]: Elixir checks only its code points, then the token after it. A first code
 * point no name can start with fails at the atom's [colon], which Elixir names.
 */
internal fun rejectedAtomNameAt(
    text: CharSequence,
    start: Int,
    colon: TextRange?,
    languageLevel: () -> ElixirLanguageLevel,
): Problem? {
    // Elixir counts an atom's columns from its colon.
    val column = column(text, colon?.startOffset ?: start)
    unicodeProblem(text, start, languageLevel, column)?.let { problem ->
        return if (problem.firstLetter && colon != null) Problem(colon, unexpectedToken(':'.code, column)) else problem
    }

    val end = wordEnd(text, start, languageLevel)
    if (failsNfc(text.subSequence(start, end), languageLevel)) return null

    return nextToken(text, start, end, languageLevel)
}

/**
 * Before [RESTRICTED_IDENTIFIERS] a word or an atom's name at [start] ends before a code point above 127 outside its
 * release's classes, where Elixir's next token starts, so that token's problem is the word's. A word ending in `?` or
 * `!` ended there on its own.
 */
private fun nextToken(
    text: CharSequence,
    start: Int,
    end: Int,
    languageLevel: () -> ElixirLanguageLevel,
): Problem? {
    if (end == start || !isAbove127At(text, end) || text[end - 1] == '?' || text[end - 1] == '!') return null

    // From [RESTRICTED_IDENTIFIERS] this is the error `inIdentifier` already gave for the word.
    return unicodeProblem(text, end, languageLevel)
}

/** Whether [text] has a character above 127 at [offset]. */
private fun isAbove127At(text: CharSequence, offset: Int): Boolean = (text.getOrNull(offset)?.code ?: 0) > 127

/**
 * The word at [start] as its release reads it, when Elixir's NFC check rejects it: before [NORMALIZED_IDENTIFIERS] a
 * word not in NFC fails once its code points pass, before any other check. `VersionedSyntax` reports it.
 */
internal fun notNfcWordAt(text: CharSequence, start: Int, languageLevel: () -> ElixirLanguageLevel): TextRange? {
    if (!startsWordAt(text, start)) return null

    val end = wordEnd(text, start, languageLevel)

    return TextRange(start, end).takeIf {
        failsNfc(text.subSequence(start, end), languageLevel) &&
            unicodeProblem(text, start, languageLevel) == null
    }
}

/**
 * Whether Elixir's tokenizer can start a word at [start]: an ASCII character must be a letter or `_`, and any other code
 * point goes on to the word's check. The lexer, like Elixir's tokenizer, makes `@` before `/` an identifier, as in
 * `&@/1`, and `:@` is an operator's atom.
 */
private fun startsWordAt(text: CharSequence, start: Int): Boolean {
    if (start >= text.length) return false
    val first = Character.codePointAt(text, start)

    return first > 127 || isAsciiWordStart(first)
}

/** Whether [word] fails Elixir's NFC check, which before [NORMALIZED_IDENTIFIERS] runs once its code points pass. */
private fun failsNfc(word: CharSequence, languageLevel: () -> ElixirLanguageLevel): Boolean =
    // ASCII is in NFC, and `isNormalized` allocates on every call.
    !IOUtil.isAscii(word) &&
        !NORMALIZED_IDENTIFIERS.isSufficient(languageLevel()) &&
        !Normalizer.isNormalized(word, Normalizer.Form.NFC)

/** The problem of [alias], an alias as Elixir's tokenizer read it. */
private fun aliasProblem(alias: String, languageLevel: () -> ElixirLanguageLevel): String? {
    val punctuation = alias.last().takeIf { it == '?' || it == '!' }
    if (punctuation == null && IOUtil.isAscii(alias)) return null
    val nonAscii = alias.codePoints().filter { it > 127 }.findFirst()

    return when {
        ALIAS_ERROR_COVERS_PUNCTUATION.isSufficient(languageLevel()) ->
            invalidCharacter(
                alias.codePoints().filter { it < 'A'.code || it > 127 }.findFirst().asInt,
                "alias (only ASCII characters, without punctuation, are allowed)",
                alias
            )
        nonAscii.isPresent -> invalidCharacter(nonAscii.asInt, "alias (only ASCII characters are allowed)", alias)
        else -> invalidCharacter(punctuation!!.code, "alias", alias)
    }
}

/**
 * Words that may directly follow a based number, and before 1.12 any number, as in `1and 2`; `not` only as `not in`.
 */
private val KEYWORDS = setOf("after", "and", "catch", "do", "else", "end", "in", "or", "rescue", "when")

private fun isElixirSpace(character: Char): Boolean =
    character == ' ' || character == '\t' || character == '\r' || character == '\n'

private fun baseEnd(text: CharSequence, start: Int): Int? {
    if (text.getOrNull(start) != '0') return null

    val isDigit: (Char) -> Boolean = when (text.getOrNull(start + 1)) {
        'x' -> ::isHexadecimalDigit
        'o' -> ::isOctalDigit
        'b' -> ::isBinaryDigit
        else -> return null
    }

    return if (text.getOrNull(start + 2)?.let(isDigit) == true) digitsEnd(text, start + 2, isDigit) else null
}

private fun decimalEnd(text: CharSequence, start: Int): Int {
    var end = digitsEnd(text, start, ::isDecimalDigit)

    if (text.getOrNull(end) == '.' && text.getOrNull(end + 1)?.let(::isDecimalDigit) == true) {
        end = digitsEnd(text, end + 1, ::isDecimalDigit)

        if (text.getOrNull(end) == 'e' || text.getOrNull(end) == 'E') {
            val digits = if (text.getOrNull(end + 1) == '+' || text.getOrNull(end + 1) == '-') end + 2 else end + 1

            if (text.getOrNull(digits)?.let(::isDecimalDigit) == true) {
                end = digitsEnd(text, digits, ::isDecimalDigit)
            }
        }
    }

    return end
}

private fun digitsEnd(text: CharSequence, start: Int, isDigit: (Char) -> Boolean): Int {
    var end = start

    while (end < text.length) {
        end = when {
            isDigit(text[end]) -> end + 1
            text[end] == '_' && text.getOrNull(end + 1)?.let(isDigit) == true -> end + 2
            else -> return end
        }
    }

    return end
}

/** Elixir keeps reading a word through `@`, and ends it after a `?` or `!`. */
private fun wordEnd(text: CharSequence, start: Int, languageLevel: () -> ElixirLanguageLevel): Int {
    var end = start

    while (end < text.length) {
        val codePoint = Character.codePointAt(text, end)

        end = when {
            codePoint == '?'.code || codePoint == '!'.code -> return end + 1
            codePoint == '@'.code || isWordCharacter(codePoint, languageLevel) -> end + Character.charCount(codePoint)
            else -> return end
        }
    }

    return end
}

private fun invalidCharacter(codePoint: Int, kind: String, word: String): String {
    val character = String(Character.toChars(codePoint))

    return "invalid character \"$character\" (code point U+${codePointHexadecimal(codePoint)}) in $kind: $word"
}

/** Elixir reads the [word] starting with [codePoint] through `@` and reports that first. */
private fun letterThatStartsOnlyAnAtom(text: CharSequence, start: Int, codePoint: Int, word: String): Problem {
    val message = if ('@' in word) {
        invalidCharacter('@'.code, "atom", word)
    } else {
        unexpectedToken(codePoint, column(text, start))
    }

    return Problem(TextRange(start, start + Character.charCount(codePoint)), message)
}
