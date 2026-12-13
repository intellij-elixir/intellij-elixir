package org.elixir_lang.spell_checking.literal

import com.intellij.openapi.util.TextRange
import com.intellij.spellchecker.inspections.BaseSplitter
import com.intellij.spellchecker.inspections.PlainTextSplitter
import com.intellij.util.Consumer

object Splitter : BaseSplitter() {
    override fun split(text: String?, range: TextRange, consumer: Consumer<TextRange>) {
        if (text != null && 1 <= range.length && 0 <= range.startOffset) {
            val nonescapedTextRangeList = excludeByPattern(text, range, ESCAPE_SEQUENCE_PATTERN, 0)

            if (nonescapedTextRangeList.isNotEmpty()) {
                val plainTextSplitter = PlainTextSplitter.getInstance()

                nonescapedTextRangeList.forEach {
                    plainTextSplitter.split(text, it, consumer)
                }
            }
        }
    }

    private const val HEX = "[0-9A-Fa-f]"

    private val ESCAPE_SEQUENCE_PATTERN = Regex(
        """(?x)  # comments mode: whitespace is ignored and # starts a comment
          \\+                                       # one or more backslashes, then
          (?:
              e\[ [1-9]?[0-9] m                     # an ANSI colour, \e[31m
            | \\x (?: $HEX{1,2} | \{ $HEX{1,6} } )   # \xFF or \x{FFFF}
            | \\u (?: $HEX{1,4} | \{ $HEX{1,6} } )   # \uFFFF or \u{10FFFF}
            | .                                     # any other escaped character
          )
        | % $HEX{2}                                 # a URL percent-encoding, %20
        """,
    ).toPattern()
}
