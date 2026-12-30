package org.elixir_lang.annotator

import com.intellij.openapi.util.text.StringUtil

/** Elixir's column: code points since the start of the line, a tab counting as one, from 1. */
internal fun column(text: CharSequence, offset: Int): Int {
    var start = offset

    while (start > 0 && text[start - 1] != '\n') start--

    return Character.codePointCount(text, start, offset) + 1
}

/** Elixir's line, from 1. */
internal fun line(text: CharSequence, offset: Int): Int = StringUtil.offsetToLineNumber(text, offset) + 1

/** The offset in [text] of Elixir's [line] and [column]; a column past its line's end gives that end. */
internal fun offset(text: CharSequence, line: Int, column: Int): Int {
    val start = StringUtil.lineColToOffset(text, line - 1, 0)
    if (start < 0) return text.length

    val end = StringUtil.indexOf(text, '\n', start).let { if (it < 0) text.length else it }

    return if (column > Character.codePointCount(text, start, end)) end else Character.offsetByCodePoints(text, start, column - 1)
}

/** [text] with each line continuation, a `\` ending a line, replaced by [replacement]. */
internal fun withoutLineContinuations(text: CharSequence, replacement: String = ""): String =
    text.toString().replace("\\\r\n", replacement).replace("\\\n", replacement)
