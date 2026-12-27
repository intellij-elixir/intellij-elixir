package org.elixir_lang.beam.chunk

import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject

/**
 * How many of the arities below [arity] the definition with this `defaults` metadatum covers: none where the count is
 * missing, or is one no definition of [arity] can have.
 */
internal fun OtpErlangObject?.defaults(arity: Int): Int =
    (this as? OtpErlangLong)?.takeIf(OtpErlangLong::isLong)?.longValue()?.takeIf { it in 0..arity }?.toInt() ?: 0
