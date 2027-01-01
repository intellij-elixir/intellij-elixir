package org.elixir_lang.tool_manager.mise

import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.mise.MiseResult
import java.nio.file.Path

class MiseToolManagerTest : LightTestCase() {
    /** [MiseToolManager] runs off the EDT. */
    override fun runInDispatchThread(): Boolean = false

    /** The description is HTML the widget shows as is, so the config path it names is escaped here. */
    fun testTheUntrustedConfigHintEscapesItsPathAndKeepsItsMarkup() {
        val description = MiseToolManager.untrustedConfigDescription("/home/u/a<b>/mise.toml")

        assertTrue(description, description.contains("/home/u/a&lt;b&gt;/mise.toml"))
        assertTrue(description, description.contains("<code>mise trust</code>"))
    }

    /** A notice's words stand around the reason, which mise words as an error of its own. */
    fun testAnUnreadableConfigsReasonIsItsFirstSentenceWithoutMisesMarkOrFullStop() {
        val reasons = mapOf(
            "invalid basic string, expected `\"`" to "invalid basic string, expected `\"`",
            "error: Variable `nosuch` is not defined. Available variables: cwd, env" to "Variable `nosuch` is not defined",
            "duplicate key." to "duplicate key",
            "invalid tool version \"1.20.4 \": contains forbidden character ' '" to "invalid tool version \"1.20.4 \": contains forbidden character ' '",
            "invalid tool version \"1. 20\": contains forbidden character ' '" to "invalid tool version \"1. 20\": contains forbidden character ' '",
            "failed read_to_string: ~/hub/mise.toml: denied" to "failed read_to_string: ~/hub/mise.toml: denied",
        )

        assertEquals(reasons.values.toList(), reasons.keys.map { error(it).unreadableConfig?.reason })
    }

    /** The chooser shows it as is. */
    fun testAnUnreadableConfigIsDescribedAsHtml() {
        val description = error("expected `<b>`").description

        assertTrue(description, description.contains("`&lt;b&gt;`"))
        assertEquals(
            "mise can't read hub/mise.toml (line 2: expected `<b>`), so the plugin can't tell which versions it needs.",
            StringUtil.unescapeXmlEntities(description),
        )
    }

    private fun error(reason: String) =
        MiseToolManager.unreadableConfigError(MiseResult.UnreadableConfig("/project/hub/mise.toml", 2, reason), Path.of("/project/hub"))
}
