package org.elixir_lang.help

import org.elixir_lang.Plugin

private const val README_FILE = "https://github.com/intellij-elixir/intellij-elixir/blob/%s/README.md"

private sealed interface Page {
    /** [section] is a heading's anchor, or `null` for the top. */
    data class Readme(val section: String? = null) : Page
}

/** The plugin's only table from help topic to URL: a feature names a topic, never a URL. */
enum class HelpTopic(private val page: Page) {
    README(Page.Readme()),
    SMALL_IDES(Page.Readme("small-ides")),
    ELIXIR_SDKS(Page.Readme("elixir-sdks")),
    INTERNAL_ERLANG_SDK(Page.Readme("internal-erlang-sdk")),
    EXPERIMENTAL_FEATURES(Page.Readme("experimental-features")),
    TOOL_MANAGERS(Page.Readme("configure-from-a-tool-manager-mise")),
    CREDO(Page.Readme("credo")),
    DIALYZER(Page.Readme("dialyzer")),
    ELIXIR_COMPILER(Page.Readme("buildingcompiling")),
    FORMATTING(Page.Readme("formatting"));

    /** The platform hands a plugin's `WebHelpProvider` only the ids that start with the plugin's id. */
    val id: String = "${Plugin.ID.idString}.${name.lowercase()}"

    val url: String
        get() = when (page) {
            is Page.Readme -> README_FILE.format(readmeRef(Plugin.version)) + page.section?.let { "#$it" }.orEmpty()
        }

    companion object {
        fun byId(id: String): HelpTopic? = entries.find { it.id == id }

        /** A version with `+` build metadata has no tag. */
        internal fun readmeRef(version: String?): String = version?.takeUnless { '+' in it }?.let { "v$it" } ?: "main"
    }
}
