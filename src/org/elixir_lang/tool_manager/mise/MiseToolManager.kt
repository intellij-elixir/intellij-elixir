package org.elixir_lang.tool_manager.mise

import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import org.elixir_lang.jps.shared.tool_manager.mise.MiseEnvironment
import org.elixir_lang.mise.Mise
import org.elixir_lang.mise.MiseResult
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.ToolManagerRefreshTrigger
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.UnreadConfig
import org.jetbrains.annotations.VisibleForTesting
import java.nio.file.Path

/**
 * [ElixirToolManager] implementation backed by [mise](https://mise.jdx.dev/).
 *
 * Delegates to [Mise.resolveVersions] and maps the result to [ToolManagerResult]:
 * - `null`                         -> `null`        (mise not installed for this root)
 * - [MiseResult.UntrustedConfig]   -> [ToolManagerResult.Error]
 * - [MiseResult.UnreadableConfig]  -> [ToolManagerResult.Error]
 * - [MiseResult.Failed]            -> [ToolManagerResult.Failed]
 * - [MiseResult.Success]           -> [ToolManagerResult.Success]
 *
 * All threading constraints of [Mise.resolveVersions] apply here - must not be called on
 * the EDT or under a read lock.
 */
class MiseToolManager : ElixirToolManager {
    override val name: String = NAME
    override val displayName: String = "mise"

    override fun resolveVersions(contentRoot: Path): ToolManagerResult? =
        when (val result = Mise.resolveVersions(contentRoot)) {
            null -> null
            is MiseResult.UntrustedConfig ->
                ToolManagerResult.Error(
                    toolManagerName = NAME,
                    description = untrustedConfigDescription(result.configFilePath),
                    untrustedConfig = Mise.untrustedConfig(result.configFilePath, contentRoot),
                )
            is MiseResult.UnreadableConfig -> unreadableConfigError(result, contentRoot)
            MiseResult.Failed -> ToolManagerResult.Failed(NAME)
            is MiseResult.Success ->
                ToolManagerResult.Success(MiseToolManagerVersions(result.versions))
        }

    override fun trust(contentRoot: Path, configFile: String): String? = Mise.trust(contentRoot, configFile)

    override val executable: String = "mise"

    /**
     * Returns [MiseRefreshTrigger], which watches mise config files for changes and triggers
     * a re-scan whenever a config file is modified, deleted, or a new one is created.
     */
    override fun createRefreshTrigger(): ToolManagerRefreshTrigger = MiseRefreshTrigger

    companion object {
        /** Stable persistence key - do not rename after first release. */
        const val NAME = MiseEnvironment.NAME

        private const val ERROR_PREFIX = "error: "

        /** A full stop, but not one inside a quoted version: an even number of quotes follows it. */
        private val SENTENCE_END = Regex("""\.(?=\s|$)(?=(?:[^"]*"[^"]*")*[^"]*$)""")

        /** [result] as an error of [contentRoot], its reason cut to the first sentence, without mise's mark or a full stop. */
        @VisibleForTesting
        @RequiresBackgroundThread
        internal fun unreadableConfigError(result: MiseResult.UnreadableConfig, contentRoot: Path): ToolManagerResult.Error {
            val reason = result.reason.removePrefix(ERROR_PREFIX).split(SENTENCE_END, limit = 2).first()
            val config = Mise.unreadableConfig(result.copy(reason = reason), contentRoot)
            return ToolManagerResult.Error(
                NAME,
                StringUtil.escapeXmlEntities(UnreadConfig(NAME, config, contentRoot).clause.text),
                unreadableConfig = config,
            )
        }

        internal fun untrustedConfigDescription(configFilePath: String): String =
            "Config file '${StringUtil.escapeXmlEntities(configFilePath)}' is not trusted. " +
                "Run <code>mise trust</code> in the project directory, then reload."
    }
}
