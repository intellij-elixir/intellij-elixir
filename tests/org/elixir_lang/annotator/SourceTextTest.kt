package org.elixir_lang.annotator

import junit.framework.TestCase

/** Elixir's line and column of a place in a text, and the place of a line and column. */
class SourceTextTest : TestCase() {
    fun testAnOffsetIsFoundAgainFromItsLineAndColumn() {
        val text = "a\n\n\t\"é😀😀\" b\nc"

        (0..text.length).filterNot { it > 0 && text[it - 1].isHighSurrogate() }.forEach {
            assertEquals(it, offset(text, line(text, it), column(text, it)))
        }
    }

    fun testAColumnPastItsLinesEndGivesThatEnd() = assertEquals("ab".length, offset("ab\ncd\n", 1, 9))

    fun testALinePastTheTextsEndGivesThatEnd() = assertEquals("ab\n".length, offset("ab\n", 5, 1))
}
