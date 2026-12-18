package org.elixir_lang.sdk.elixir

/**
 * An Elixir home's `lib/elixir/ebin/elixir.app`, the application resource file whose `vsn` is the installed Elixir's
 * version: `{application, elixir, [{vsn, "X.Y.Z"}, ...]}.`
 */
object ElixirApp {
    /** Where an Elixir home keeps `elixir.app` and `Elixir.System.beam`. */
    const val EBIN = "lib/elixir/ebin"
    const val RELATIVE_PATH = "$EBIN/elixir.app"

    private val VSN = Regex("""\{\s*vsn\s*,\s*"([^"]+)"\s*}""")

    /** The `vsn` in [content], or null when it has none. */
    fun vsn(content: String): String? = VSN.find(content)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
}
