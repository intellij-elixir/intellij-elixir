package org.elixir_lang.annotator

import org.elixir_lang.annotator.unicode_security.IdentifierTable

/** Erlang's `~4.16.0B` fills a code point that needs more than four hexadecimal digits with stars. */
internal fun codePointHexadecimal(codePoint: Int): String = if (codePoint > 0xFFFF) "****" else "%04X".format(codePoint)

/** What Elixir's tokenizer reports for a character that cannot stand where it does. */
internal fun unexpectedToken(codePoint: Int, column: Int): String {
    val character = String(Character.toChars(codePoint))

    return "unexpected token: \"$character\" (column $column, code point U+${codePointHexadecimal(codePoint)})"
}

/** Elixir starts only an atom or a keyword key with a non-ASCII uppercase or titlecase letter, in any release. */
internal fun startsOnlyAnAtom(codePoint: Int): Boolean =
    codePoint > 127 && (IdentifierTable.union.classesOf(codePoint) and IdentifierTable.UPPER) != 0
