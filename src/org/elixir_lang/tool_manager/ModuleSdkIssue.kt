package org.elixir_lang.tool_manager

/**
 * A per-module SDK issue detected during the project-wide notification scan.
 *
 * Produced by [ToolManagerSdkChecker.detectMismatchIssues] - tool-manager version mismatches.
 *
 * @param moduleName  IntelliJ module name.
 * @param issue       Human-readable description of the problem (used in log output and
 *                    as a fallback in multi-module notification text).
 * @param isDangling  `true` when the module references an SDK name that no longer exists
 *                    in the JDK table.  Dangling issues are displayed differently
 *                    (error level, navigation hint) compared to version mismatches.
 * @param missingSdkName The SDK a dangling reference names, when it names one.
 */
data class ModuleSdkIssue(
    val moduleName: String,
    val issue: String,
    val isDangling: Boolean,
    val missingSdkName: String? = null,
    val notInstalled: NotInstalled? = null,
)

/** A version a tool manager pins for [tool] but has not installed. */
data class NotInstalled(val toolManagerName: String, val tool: String, val version: String)
