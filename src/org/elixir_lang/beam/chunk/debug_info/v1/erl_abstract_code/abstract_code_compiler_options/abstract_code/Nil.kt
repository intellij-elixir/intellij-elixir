package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.AbstractCode.ifTag

object Nil {
    fun ifToMacroStringDeclaredScope(term: OtpErlangObject?): MacroStringDeclaredScope? =
            ifTag(term, TAG) { toMacroStringDeclaredScope(it) }

    fun `is`(term: OtpErlangObject?): Boolean = ifTag(term, TAG) { true } ?: false

    fun toMacroStringDeclaredScope(@Suppress("UNUSED_PARAMETER") term: OtpErlangObject) =
            MacroStringDeclaredScope("[]", doBlock = false, Scope.EMPTY)

    private const val TAG = "nil"
}
