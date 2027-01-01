package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * The result of querying a single tool manager for one content root.
 *
 * `null` from [ElixirToolManager.resolveVersions] means the manager is not applicable for that
 * root (not installed, no config file, etc.).
 *
 * Non-null results are one of:
 * - [Success] - the manager found installed versions for the root.
 * - [Error]   - the manager is applicable for the root but encountered an actionable error
 *   (e.g. a config file that needs to be trusted).  [Error.description] is a human-readable HTML
 *   explanation already formatted by the concrete manager implementation.
 * - [Failed]  - the manager is there, but gave no answer this time.
 */
sealed interface ToolManagerResult {
    /** The [ElixirToolManager.name] of the manager that gave this. */
    val toolManagerName: String

    /**
     * The tool manager successfully resolved versions for the content root.
     */
    data class Success(val versions: ToolManagerVersions) : ToolManagerResult {
        override val toolManagerName: String get() = versions.toolManagerName
    }

    /**
     * The tool manager encountered an actionable error for the content root.
     *
     * The error is manager-specific (e.g. an untrusted mise config file, a missing asdf plugin,
     * etc.).  Concrete [ElixirToolManager] implementations are responsible for producing a
     * [description] that explains the problem and tells the user how to fix it.
     *
     * @param description      Human-readable explanation and fix hint as HTML, already formatted by the
     *                         concrete manager, which escapes anything it interpolates.
     * @param untrustedConfig  The config the manager won't read until the user trusts it, when that is the error.
     * @param unreadableConfig The config with a mistake the manager can't read past, when that is the error.
     */
    data class Error(
        override val toolManagerName: String,
        val description: String,
        val untrustedConfig: UntrustedConfig? = null,
        val unreadableConfig: UnreadableConfig? = null,
    ) : ToolManagerResult

    /**
     * The manager failed, saying nothing the user can act on, as when it times out.
     */
    data class Failed(override val toolManagerName: String) : ToolManagerResult
}

/** A config that keeps a tool manager from giving its versions. */
sealed interface BlockingConfig {
    /** Its absolute path on the machine the tool manager runs on. */
    val path: String

    /** The file to open to read it, on this machine; null when there is none. */
    val file: Path?
}

/** A config a tool manager won't read until the user trusts it, [path] being what [ElixirToolManager.trust] takes. */
data class UntrustedConfig(override val path: String, override val file: Path?) : BlockingConfig

/**
 * A config with a mistake its tool manager can't read past.
 *
 * @param line    The mistake's line in it, from 1; null when the tool manager names none.
 * @param reason  What the tool manager says is wrong, as plain text to stand in a sentence.
 */
data class UnreadableConfig(
    override val path: String,
    override val file: Path?,
    val line: Int?,
    val reason: String,
) : BlockingConfig
