package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute.spec

import com.ericsson.otp.erlang.*
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.AbstractCode
import java.math.BigInteger

object Value {
    internal fun arityToBigInteger(arity: OtpErlangObject): BigInteger =
            when (arity) {
                is OtpErlangLong -> arity.bigIntegerValue()
                else -> BigInteger("-1")
            }

    internal fun nameToString(name: OtpErlangObject): String =
            when (name) {
                is OtpErlangAtom -> nameToString(name)
                else -> AbstractCode.unknown("name", "Attribute value name", name)
            }

    /** A spec's `{Name, Arity}` key, also when it is written `-spec Mod:Name(...)` and so keyed `{Mod, Name, Arity}`. */
    internal fun toNameArity(value: OtpErlangTuple): OtpErlangObject? =
        value.elementAt(0).let { key ->
            if (key is OtpErlangTuple && key.arity() == 3) {
                OtpErlangTuple(arrayOf(key.elementAt(1), key.elementAt(2)))
            } else {
                key
            }
        }

    private fun nameToString(name: OtpErlangAtom) = name.atomValue()

    internal fun toDefinitions(value: OtpErlangTuple): OtpErlangObject? = value.elementAt(1)
}
