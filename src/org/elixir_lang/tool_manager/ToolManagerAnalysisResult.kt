package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * One scan of the project's content roots.
 *
 * @param use      What the project's trust and choice allowed as the scan started.
 * @param answers  Each root's answers, in the tool managers' order.
 */
data class ToolManagerScan(val use: ToolManagerUse, val answers: Map<Path, List<ToolManagerResult>>) {
    /** Each root's answer by the chosen tool manager; empty without one. */
    val chosenAnswers: Map<Path, ToolManagerResult?> =
        if (use.chosen == null) emptyMap() else answers.mapValues { (_, results) -> results.firstOrNull() }
}

/**
 * Listener notified when a new raw tool-manager scan completes.
 * Published by [ToolManagerSdkCheckerService] on [ToolManagerSdkCheckerService.SCAN_TOPIC].
 */
fun interface ToolManagerScanListener {
    fun scanCompleted(scan: ToolManagerScan)
}

/**
 * The fully-analysed output of a tool-manager scan cycle, ready for UI consumers.
 *
 * Produced by [ToolManagerSdkAnalyser] by comparing raw scan results against the currently
 * configured module SDKs.  Published on [ToolManagerSdkAnalyser.ANALYSIS_TOPIC].
 *
 * All fields are immutable snapshots at the time of analysis - safe to consume from any thread.
 *
 * @param use                        The scan's.
 * @param pins                       Module name -> the tool managers' answers for its folder, for every
 *                                   Elixir module. The fields after [folders] are filled only from the chosen
 *                                   tool manager's.
 * @param folders                    Module name -> the folder its tool managers were asked about.
 * @param tmIssues                   Per-module version-mismatch issues for inclusion in
 *                                   notification messages.
 * @param tmAssignments              Module name -> [ToolManagerVersions] for every module that
 *                                   has an *installed* Elixir entry; used to populate the
 *                                   "Configure from <tool manager>" action.
 * @param sdkVersionTables           Per-module version comparison tables for rich notification
 *                                   HTML rendering.
 * @param toolManagerErrors          Actionable tool-manager errors (e.g. untrusted mise config)
 *                                   that prevented version resolution.
 */
data class ToolManagerAnalysisResult(
    val use: ToolManagerUse,
    val pins: Map<String, List<ToolManagerResult>>,
    val folders: Map<String, Path>,
    val tmIssues: List<ModuleSdkIssue>,
    val tmAssignments: Map<String, ToolManagerVersions>,
    val sdkVersionTables: Map<String, SdkVersionTable>,
    val toolManagerErrors: List<ToolManagerResult.Error>,
)

/**
 * Listener notified when a completed [ToolManagerAnalysisResult] is available.
 * Published by [ToolManagerSdkAnalyser] on [ToolManagerSdkAnalyser.ANALYSIS_TOPIC].
 */
fun interface ToolManagerAnalysisListener {
    fun analysisCompleted(result: ToolManagerAnalysisResult)
}
