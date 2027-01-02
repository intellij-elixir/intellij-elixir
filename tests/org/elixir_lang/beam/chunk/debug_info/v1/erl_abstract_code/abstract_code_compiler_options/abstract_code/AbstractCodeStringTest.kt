package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.documentation.readByElixir
import org.elixir_lang.junit.UnitTestCase

class AbstractCodeStringTest : UnitTestCase() {
    /** Erlang: `"ł \"#{x}\" \\#{y} \\"`, a list of code points, as `ł` is above 255. */
    fun testAStringWithACharacterAboveLatin1IsEscaped() {
        val text = "ł \"#{x}\" \\#{y} \\"
        val term = OtpErlangTuple(arrayOf(OtpErlangAtom("string"), OtpErlangLong(1), OtpErlangList(text)))
        val written = AbstractCodeString.toMacroStringDeclaredScope(term).macroString.string

        assertEquals("\"ł \\\"\\#{x}\\\" \\\\\\#{y} \\\\\"", written)
        assertEquals(listOf(text), readByElixir(listOf(written)))
    }
}
