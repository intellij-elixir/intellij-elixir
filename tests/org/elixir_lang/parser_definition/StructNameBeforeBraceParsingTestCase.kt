package org.elixir_lang.parser_definition

/** A struct's name typed after `%` before its `{` parses as a struct missing its braces, and nothing after it joins it. */
class StructNameBeforeBraceParsingTestCase : ParsingTestCase() {
    fun testAlone() {
        assertParsedAndQuotedAroundError()
    }

    fun testBeforeAMatchOnTheNextLine() {
        assertParsedAndQuotedAroundError()
    }

    fun testInADefinitionsHead() {
        assertParsedAndQuotedAroundError()
    }

    override fun getTestDataPath(): String = super.getTestDataPath() + "/struct_name_before_brace"
}
