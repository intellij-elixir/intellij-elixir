package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.AbstractCode.ifTag

object Type {
    fun <T> ifSubtypeTo(type: OtpErlangTuple, subtype: String, ifTrue: (OtpErlangTuple) -> T): T? =
        if ((type.elementAt(2) as? OtpErlangAtom)?.atomValue() == subtype) ifTrue(type) else null

    fun <T> ifTo(term: OtpErlangObject, ifTrue: (OtpErlangTuple) -> T): T? = ifTag(term, "type", ifTrue)
}
