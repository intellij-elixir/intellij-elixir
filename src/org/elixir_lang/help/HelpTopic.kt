package org.elixir_lang.help

import org.elixir_lang.Plugin

private const val UNICODE_SYNTAX = "https://hexdocs.pm/elixir/unicode-syntax.html"

/** A version with `+` build metadata has no tag. */
internal fun readmeRef(version: String?): String = version?.takeUnless { '+' in it }?.let { "v$it" } ?: "main"

/** The README at this build's ref; [section] is a heading's anchor, or `null` for the top. */
private fun readme(section: String? = null): String =
    "https://github.com/intellij-elixir/intellij-elixir/blob/${readmeRef(Plugin.version)}/README.md" +
        section?.let { "#$it" }.orEmpty()

/** The plugin's only table from help topic to URL: a feature names a topic, never a URL. */
enum class HelpTopic(val url: String) {
    README(readme()),
    SMALL_IDES(readme("small-ides")),
    ELIXIR_SDKS(readme("elixir-sdks")),
    INTERNAL_ERLANG_SDK(readme("internal-erlang-sdk")),
    EXPERIMENTAL_FEATURES(readme("experimental-features")),
    TOOL_MANAGERS(readme("configure-from-a-tool-manager-mise")),
    CREDO(readme("credo")),
    DIALYZER(readme("dialyzer")),
    ELIXIR_COMPILER(readme("buildingcompiling")),
    FORMATTING(readme("formatting")),
    HEEX_INJECTION(readme("h-sigil-heex-language-injection-support")),
    SIGIL_H("https://hexdocs.pm/phoenix_live_view/1.0.3/Phoenix.Component.html#sigil_H/2"),
    UNICODE_DEFAULT_IDENTIFIERS("$UNICODE_SYNTAX#r1-default-identifiers"),
    UNICODE_EQUIVALENT_NORMALIZED_IDENTIFIERS("$UNICODE_SYNTAX#r4-equivalent-normalized-identifiers"),
    UNICODE_SECURITY_PROFILE("$UNICODE_SYNTAX#c1-general-security-profile-for-identifiers"),
    UNICODE_MIXED_SCRIPT_DETECTION("$UNICODE_SYNTAX#c3-mixed-script-detection");

    /** The platform hands a plugin's `WebHelpProvider` only the ids that start with the plugin's id. */
    val id: String = "${Plugin.ID.idString}.${name.lowercase()}"

    companion object {
        fun byId(id: String): HelpTopic? = entries.find { it.id == id }
    }
}
