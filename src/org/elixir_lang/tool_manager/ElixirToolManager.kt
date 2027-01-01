package org.elixir_lang.tool_manager

import com.intellij.openapi.project.Project
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.toEelApi
import org.elixir_lang.sdk.SdkEnvironment
import java.nio.file.Path

/**
 * A tool manager that can resolve installed Elixir/Erlang versions for a project directory.
 *
 * Implementations (mise, asdf, ...) must:
 * - Return `null` from [resolveVersions] when the manager is not applicable for the given
 *   directory (not installed, no config file, etc.).
 * - Return [ToolManagerResult.Failed] when the manager is there but gave no answer this time, such as when it timed out,
 *   so that its last answer stands.
 * - Return [ToolManagerResult.Error] when the manager is applicable but encountered an
 *   actionable error.  The implementation is responsible for providing a human-readable
 *   [ToolManagerResult.Error.description] that explains the problem and how to fix it, as HTML with anything it
 *   inserts, such as a config path, escaped.
 * - Return [ToolManagerResult.Success] when versions were successfully resolved.
 * - Be stateless with respect to the project; all context is provided through [resolveVersions].
 *
 * [name] is the **stable persistence key** written to the workspace file via [ToolManagerSettings].
 * Do not change it after the first release that ships this tool manager.
 */
interface ElixirToolManager {
    /** Stable persistence key. Used by [ToolManagerSettings] and as a fallback display label. */
    val name: String

    /** Human-readable label. */
    val displayName: String

    /**
     * Resolves tool versions for [contentRoot] by querying the tool manager.
     *
     * **Threading**: must NOT be called on the EDT or under a read lock - implementations
     * may spawn subprocesses or perform file I/O. Call only from [kotlinx.coroutines.Dispatchers.IO].
     *
     * Returns `null` if this tool manager is not applicable for [contentRoot].
     * Returns [ToolManagerResult.Error] when applicable but an actionable error occurred.
     * Returns [ToolManagerResult.Failed] when it gave no answer this time.
     * Returns [ToolManagerResult.Success] when versions are successfully resolved.
     */
    fun resolveVersions(contentRoot: Path): ToolManagerResult?

    /**
     * Trusts [configFile], an [UntrustedConfig.path] that [resolveVersions] gave for [contentRoot]. Runs only on the
     * user's click, off the EDT and outside a read lock. Gives why that failed, or null once the config is trusted.
     */
    fun trust(contentRoot: Path, configFile: String): String?

    /** The program this tool manager runs, as it is looked for on the `PATH`. */
    val executable: String

    /**
     * Returns a [ToolManagerRefreshTrigger] that can detect when this tool manager's
     * configuration has changed and a re-scan should occur, or `null` if this manager
     * does not support automatic change detection.
     *
     * The default implementation returns `null`.
     *
     * The returned trigger's [ToolManagerRefreshTrigger.install] method is called on a
     * background IO thread immediately after the scan completes.
     */
    fun createRefreshTrigger(): ToolManagerRefreshTrigger? = null
}

/** Whether [ElixirToolManager.executable] is on the `PATH` of the environment [project]'s folder is in, found without starting it. */
suspend fun ElixirToolManager.isInstalled(project: Project): Boolean = isOnPath(executable, project.basePath)

/** Whether [executable] is on the `PATH` of the environment [folder] is in, this machine's without one, found without starting it. */
@Suppress("UnstableApiUsage")
internal suspend fun isOnPath(executable: String, folder: String?): Boolean =
    (folder?.let(SdkEnvironment::eelDescriptor) ?: LocalEelDescriptor)
        .toEelApi()
        .exec
        .findExeFilesInPath(executable)
        .isNotEmpty()
