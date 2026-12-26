package org.elixir_lang.declaration

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code.InspectTerm
import org.elixir_lang.language_level.ElixirLanguageLevel

/**
 * A field of a struct, as a [CandidateSource] can say.
 *
 * @property default the value the struct gives the field where it is built without it; `null` where it can't be said
 * @property enforced whether `@enforce_keys` names the field; `null` where it can't be said
 */
data class StructField(val name: String, val default: OtpErlangObject?, val enforced: Boolean?) {
    /** The field as a keyword of [level], with its default where that can be shown, else its key alone. */
    fun shown(level: ElixirLanguageLevel): String {
        val key = InspectAtom.spelling(name, InspectAtom.Form.KEY, level)
        val shownDefault = default?.let { InspectTerm.shown(it, level) }

        return if (shownDefault != null) "$key: $shownDefault" else key
    }
}
