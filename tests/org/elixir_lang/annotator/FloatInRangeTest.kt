package org.elixir_lang.annotator

import org.elixir_lang.PlatformTestCase

/** The annotator names the range a float is an end of in a type, whether or not the float is in parentheses. */
class FloatInRangeTest : PlatformTestCase() {
    fun testAFloatAtAnEndOfARange() {
        for (range in listOf("1.0..2", "(1.0)..2", "1..((2.0))")) {
            myFixture.configureByText("range.ex", "defmodule M do\n  @type t :: $range\nend\n")

            assertTrue(range, myFixture.highlightedErrors().any { it.second == "Floats aren't allowed in Ranges" })
        }
    }
}
