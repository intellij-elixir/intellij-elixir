package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * The result of querying a single tool manager for one content root.
 *
 * `null` from [ElixirToolManager.resolveVersions] means the manager is not applicable for that
 * root (not installed, no config file, transient subprocess error, etc.).
 *
 * Non-null results are one of:
 * - [Success] - the manager found installed versions for the root.
 * - [Error]   - the manager is applicable for the root but encountered an actionable error
 *   (e.g. a config file that needs to be trusted).  [Error.description] is a human-readable HTML
 *   explanation already formatted by the concrete manager implementation.
 */
sealed interface ToolManagerResult {

    /**
     * The tool manager successfully resolved versions for the content root.
     */
    data class Success(val versions: ToolManagerVersions) : ToolManagerResult

    /**
     * The tool manager encountered an actionable error for the content root.
     *
     * The error is manager-specific (e.g. an untrusted mise config file, a missing asdf plugin,
     * etc.).  Concrete [ElixirToolManager] implementations are responsible for producing a
     * [description] that explains the problem and tells the user how to fix it.
     *
     * @param toolManagerName  The [ElixirToolManager.name] of the manager that reported this.
     * @param description      Human-readable explanation and fix hint as HTML, already formatted by the
     *                         concrete manager, which escapes anything it interpolates.
     * @param untrustedConfig  The config the manager won't read until the user trusts it, when that is the error.
     */
    data class Error(
        val toolManagerName: String,
        val description: String,
        val untrustedConfig: UntrustedConfig? = null,
    ) : ToolManagerResult
}

/**
 * A config a tool manager won't read until the user trusts it.
 *
 * @param path  Its absolute path on the machine the tool manager runs on, for [ElixirToolManager.trust].
 * @param file  The file to open to read it, on this machine; null when there is none.
 */
data class UntrustedConfig(val path: String, val file: Path?)
