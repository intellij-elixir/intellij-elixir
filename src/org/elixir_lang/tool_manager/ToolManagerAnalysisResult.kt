package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * One scan of the project's content roots.
 *
 * @param use         What the project's trust and choice allowed as the scan started.
 * @param answers     Each root's answers, in the tool managers' order.
 * @param mainFolder  The answers for the project's main folder. Where it is no root, it is asked about only before a
 *                    choice, and only while a root's pin isn't installed; empty otherwise.
 * @param keptAnswer  Whether a tool manager failed, and an answer of its own from the scan before stands in for it.
 */
data class ToolManagerScan(
    val use: ToolManagerUse,
    val answers: Map<Path, List<ToolManagerResult>>,
    val mainFolder: List<ToolManagerResult> = emptyList(),
    val keptAnswer: Boolean = false,
) {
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
 *                                   Elixir module. [drift] is filled only from the chosen tool manager's.
 * @param folders                    Module name -> the folder its tool managers were asked about.
 * @param drift                      Module name -> how its SDKs differ from its pins, or which of its pins
 *                                   isn't installed, for every module where either is so.
 * @param mainFolder                 The scan's.
 */
data class ToolManagerAnalysisResult(
    val use: ToolManagerUse,
    val pins: Map<String, List<ToolManagerResult>>,
    val folders: Map<String, Path>,
    val drift: Map<String, PinDrift>,
    val mainFolder: List<ToolManagerResult> = emptyList(),
)

/**
 * Listener notified when a completed [ToolManagerAnalysisResult] is available.
 * Published by [ToolManagerSdkAnalyser] on [ToolManagerSdkAnalyser.ANALYSIS_TOPIC].
 */
fun interface ToolManagerAnalysisListener {
    fun analysisCompleted(result: ToolManagerAnalysisResult)
}
