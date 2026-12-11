package org.elixir_lang.tool_manager

/**
 * A per-module SDK issue.
 *
 * Produced by [ToolManagerSdkChecker.detectMismatchIssues] - tool-manager version mismatches.
 *
 * @param moduleName  IntelliJ module name.
 * @param issue       Human-readable description of the problem.
 */
data class ModuleSdkIssue(
    val moduleName: String,
    val issue: String,
)
