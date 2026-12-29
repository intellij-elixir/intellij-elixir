package org.elixir_lang.psi

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject

/** Whether a pattern matches a value it is given, in order of how sure that is. */
internal enum class Takes { CANT, MAY, SURELY }

/** What is known of a value a pattern is given. */
internal sealed interface Given {
    data class Literal(val value: OtpErlangObject) : Given

    /** A route's params: a map of strings, sure to hold [keys], and any other that a query brings. */
    data class Params(val keys: Set<String>) : Given

    data object Unknown : Given

    companion object {
        fun atom(name: String): Given = Literal(OtpErlangAtom(name))
    }
}
