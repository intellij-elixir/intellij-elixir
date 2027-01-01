package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple

private const val TAG = "attribute"

open class Attribute(form: OtpErlangTuple) {
    val name by lazy { (form.elementAt(2) as? OtpErlangAtom)?.atomValue() }
    val value: OtpErlangObject? by lazy { form.elementAt(3) }

    companion object {
        fun from(form: OtpErlangTuple): Attribute? =
                (form.elementAt(0) as? OtpErlangAtom)?.let { tag ->
                    if (tag.atomValue() == TAG)  {
                        Attribute(form)
                    } else {
                        null
                    }
                }
    }
}
