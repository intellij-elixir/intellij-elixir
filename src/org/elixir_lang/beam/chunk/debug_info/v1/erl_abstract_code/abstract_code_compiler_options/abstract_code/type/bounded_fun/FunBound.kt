package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.type.bounded_fun

import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject

object FunBound {
    internal fun toFun(funBound: OtpErlangList): OtpErlangObject? = funBound.elementAt(0)
}
