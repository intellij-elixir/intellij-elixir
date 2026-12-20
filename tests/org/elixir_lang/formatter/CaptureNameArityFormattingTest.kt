package org.elixir_lang.formatter

import org.elixir_lang.PlatformTestCase

/**
 * A reformat keeps a capture's `name/arity` together, with no space around its `/`, and spaces a `/` that divides, as
 * `mix format` does. Where `mix format` also rewrites the text, as `0x1` to `1`, `Mod.captured()` to `Mod.captured` or `&(captured/1)` to `&captured/1`,
 * the expected layout keeps the text as written.
 */
class CaptureNameArityFormattingTest : PlatformTestCase() {
    fun testAnArityInAnotherBaseIsKeptWithItsName() = assertFormatted("&name/0x1\n")

    fun testARemoteNameWithEmptyParenthesesIsKeptWithItsArity() = assertFormatted("&Mod.captured()/1\n")

    fun testALocalNameInParenthesesIsKeptWithItsArity() = assertFormatted("&(captured/1)\n")

    fun testARemoteNameInParenthesesIsKeptWithItsArity() = assertFormatted("&(Mod.captured/1)\n")

    fun testALocalCallWithParenthesesIsDivided() = assertFormatted("&captured()/1\n", "&captured() / 1\n")

    fun testACapturedArgumentIsDivided() = assertFormatted("&(&1/2)\n", "&(&1 / 2)\n")

    private fun assertFormatted(source: String, expected: String = source) =
        assertEquals(expected, reformattedWithoutMixFormat("capture.ex", source))
}
