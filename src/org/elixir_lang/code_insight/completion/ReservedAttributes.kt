package org.elixir_lang.code_insight.completion

import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevel

/** `Module.reserved_attributes/0`'s names, by the Elixir release that reserves each. */
internal object ReservedAttributes {
    /** The names each window of releases reserves. */
    private val NAMES_BY_WINDOW = mapOf(
        ElixirLanguageFeature.RESERVED_ATTRIBUTES to listOf(
            "after_compile", "before_compile", "behaviour", "callback", "compile", "deprecated", "derive", "dialyzer",
            "doc", "external_resource", "file", "impl", "macrocallback", "moduledoc", "on_definition", "on_load",
            "opaque", "optional_callbacks", "spec", "type", "typedoc", "typep", "vsn",
        ),
        ElixirLanguageFeature.ENFORCE_KEYS_RESERVED to listOf("enforce_keys"),
        ElixirLanguageFeature.AFTER_VERIFY_RESERVED to listOf("after_verify"),
        ElixirLanguageFeature.PROTOCOL_ATTRIBUTES_RESERVED to listOf("enforce_keys", "fallback_to_any", "for", "protocol"),
        ElixirLanguageFeature.UNDEFINED_IMPL_DESCRIPTION_RESERVED to listOf("undefined_impl_description"),
    )

    /** The names `Module.reserved_attributes/0` gives on [level]; none before it exists. */
    fun at(level: ElixirLanguageLevel): List<String> =
        NAMES_BY_WINDOW.filterKeys { it.isSufficient(level) }.values.flatten()
}
