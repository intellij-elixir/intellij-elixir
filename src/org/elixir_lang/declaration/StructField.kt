package org.elixir_lang.declaration

import com.ericsson.otp.erlang.OtpErlangObject

/**
 * A field of a struct, as a [CandidateSource] can say.
 *
 * @property default the value the struct gives the field where it is built without it; `null` where it can't be said
 * @property enforced whether `@enforce_keys` names the field; `null` where it can't be said
 */
data class StructField(val name: String, val default: OtpErlangObject?, val enforced: Boolean?)
