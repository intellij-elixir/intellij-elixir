package org.elixir_lang.expander

/** [assertNoReadMisled] at each depth from 100 to 30000 by quarters. */
class MacroOutputDepthSweepTest : MacroOutputDepthTestCase() {
    fun testAMacroOutputTooDeepToExpandMisleadsNoReadAfterIt() =
        assertNoReadMisled(generateSequence(100) { it + it / 4 }.takeWhile { it <= 30000 }.toList())
}
