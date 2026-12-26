package org.elixir_lang.sdk.condition

import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.UIUtil
import org.elixir_lang.tool_manager.ModuleSdkIssue
import org.elixir_lang.tool_manager.SdkVersionTable
import org.elixir_lang.tool_manager.ToolManagerActions
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.agreedOnVersions
import org.elixir_lang.tool_manager.installCommand
import org.elixir_lang.tool_manager.notInstalled
import org.elixir_lang.tool_manager.offersOf
import org.elixir_lang.tool_manager.pinned
import org.elixir_lang.tool_manager.toolManagerDisplayName
import org.elixir_lang.tool_manager.versions
import org.elixir_lang.util.inSentence

/**
 * The tool manager's notice for [analysis]: its pin rows, with its errors appended; or, with no pin rows, its errors
 * alone while no module of [answer] names an Elixir SDK; else none. A config to trust isn't among the errors. Its
 * members are the pin rows and the errors, so a changed error tells it again.
 */
internal fun toolManagerNotice(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    val issues = analysis.tmIssues.sortedWith(byName(ModuleSdkIssue::moduleName))
    val errors = analysis.toolManagerErrors.filter { it.untrustedConfig == null }
    val modules = issues.map(ModuleSdkIssue::moduleName).distinct()
    val (title, message) = when {
        issues.isNotEmpty() -> pinTitleAndBody(issues, modules, analysis.sdkVersionTables)
        errors.isNotEmpty() && answer.modules.values.none(SdkCondition::namesAnElixirSdk) ->
            "Elixir SDK Not Configured" to "No Elixir SDK is configured for this project. Code insight will not work."
        else -> return null
    }
    val body = if (errors.isEmpty()) message else "$message<br><br><b>Tool manager errors:</b><br>${toolManagerErrorLines(errors)}"

    return Notice(
        NoticeCause.ToolManager,
        (issues + errors).toSet(),
        emptyList(),
        modules,
        ToolManagerActions.of(analysis, modules),
        title = title,
        body = body,
    )
}

/**
 * The notice offering each tool manager that pins an Elixir in [analysis], before the user has chosen one; none while a
 * module of [answer] is told as having no valid Elixir SDK. An umbrella's app that isn't split from it takes the umbrella's
 * SDK, so its own pins offer nothing.
 */
internal fun toolManagerOffer(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    if (analysis.use != ToolManagerUse.Undecided) return null
    if (answer.modules.values.any(SdkCondition::isElixirSdkNotValid)) return null
    val offers = offersOf(analysis.pins.filterKeys { answer.subjects[it] == it }.mapValues { (_, answers) -> answers.pinned }).ifEmpty { return null }
    val pins = offers.values.flatMap { it.values }
    val specify = "${offers.keys.map { it.displayName }.inSentence()} ${if (offers.size == 1) "specifies" else "specify"}"
    val offer = pins.agreedOnVersions?.let { "$specify ${it.versions.inSentence()} for this project." }
        ?: "$specify different ${if (pins.any { it.erlang != null }) "Elixir and Erlang" else "Elixir"} versions for this project's Mix projects."
    val missing = pins.mapNotNull { pin ->
        pin.notInstalled?.let { "${it.tool.label} ${it.version} isn't installed: run `${pin.installCommand}` in the project directory." }
    }

    return Notice(
        NoticeCause.ToolManagerOffer,
        setOf(NoticeCause.ToolManagerOffer),
        listOf((listOf(offer) + missing.distinct()).joinToString(" ")),
        offers = offers,
        type = NotificationType.INFORMATION,
    )
}

/**
 * The notice of the first config a tool manager refuses to read in [analysis] for the modules of [answer], but for one the
 * "Elixir SDK not valid" notice tells; once that one is trusted, a next one is told.
 */
internal fun refusedConfigNotice(project: Project, answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    val told = ToolManagerActions.of(analysis, answer.modules.values.mapNotNull(SdkCondition::elixirSdkNotValidOf).toSet())
        .refused.map { it.config.path }
    val refused = ToolManagerActions.of(analysis, answer.modules.keys).refused.firstOrNull { it.config.path !in told } ?: return null

    return Notice(
        NoticeCause.ToolManagerConfigRefused,
        setOf(refused.config.path),
        listOf(
            "This file can run code or change your environment, so ${refused.displayName} won't use it until you trust its folder. " +
                "Until then, the plugin can't tell which Elixir and Erlang versions the project needs.",
        ),
        toolManager = ToolManagerActions(analysis.use, emptyMap(), emptyMap(), listOf(refused)),
        title = "${refused.displayName} needs your permission to read ${refused.nameIn(project)}",
    )
}

/** The pin rows' title, and their body as HTML: one module's version table, else their sentences. */
private fun pinTitleAndBody(
    issues: List<ModuleSdkIssue>,
    modules: List<String>,
    tables: Map<String, SdkVersionTable>,
): Pair<String, String> {
    val module = modules.singleOrNull()
        ?: return "Elixir SDK: Module Version Mismatches" to StringUtil.escapeXmlEntities(
            "Tool manager reports version mismatches. ${issues.joinToString("; ") { "'${it.moduleName}': ${it.issue}" }}.",
        )

    return tables[module]?.let { versionTableTitle(it) to sdkVersionTableHtml(it) }
        ?: (mismatchTitle(module) to
            StringUtil.escapeXmlEntities("Mismatch detected: ${issues.joinToString("; ", transform = ModuleSdkIssue::issue)}."))
}

internal fun versionTableTitle(table: SdkVersionTable): String =
    if (table.rows.any { !it.isInstalled }) {
        "Elixir SDK: '${table.moduleName}' - ${table.toolManagerName} version not installed"
    } else {
        mismatchTitle(table.moduleName)
    }

private fun mismatchTitle(module: String) = "Elixir SDK: '$module' Version Mismatch"

/** A description is its tool manager's own HTML; see [ToolManagerResult.Error]. */
internal fun toolManagerErrorLines(errors: List<ToolManagerResult.Error>): String =
    errors.joinToString("<br>") { "&#8226; [${StringUtil.escapeXmlEntities(toolManagerDisplayName(it.toolManagerName))}] ${it.description}" }

internal fun sdkVersionTableHtml(table: SdkVersionTable): String {
    val okColor = ColorUtil.toHtmlColor(JBColor(0x388A34, 0x499C54))
    val warnColor = ColorUtil.toHtmlColor(JBColor(0xBB8522, 0xC89B3C))
    val errorColor = ColorUtil.toHtmlColor(JBColor(0xC7222D, 0xE55765))
    val quietColor = ColorUtil.toHtmlColor(UIUtil.getContextHelpForeground())
    // Swing gives an empty cell no width, so the gap between columns is spaces - few, as the balloon's width is
    // fixed and a wider table scrolls.
    val gap = "<td nowrap>&nbsp;&nbsp;</td>"
    val toolManagerName = StringUtil.escapeXmlEntities(table.toolManagerName)
    val moduleName = StringUtil.escapeXmlEntities(table.moduleName)
    return buildString {
        append("<table cellspacing=\"0\" cellpadding=\"1\">")
        append("<tr><td nowrap></td>$gap")
        append("<td nowrap><font color=\"$quietColor\">Configured SDK</font></td>$gap")
        append("<td nowrap><font color=\"$quietColor\">$toolManagerName</font></td></tr>")
        for ((label, configuredVersion, toolManagerVersion, isMismatch, isInstalled) in table.rows) {
            val configured = StringUtil.escapeXmlEntities(configuredVersion ?: "-")
            val toolManager = StringUtil.escapeXmlEntities(toolManagerVersion ?: "-")
            val mark = if (isMismatch) "<font color=\"$warnColor\">&#x26A0;</font>" else "<font color=\"$okColor\">&#x2713;</font>"
            // A single-module notification omits the issue text, so this cell must say it is not installed.
            val toolManagerCell = when {
                // Swing drops a trailing <br>, so the blank line that separates the next row needs content.
                !isInstalled ->
                    "<font color=\"$errorColor\"><b>$toolManager</b><br><font size=\"-1\">not installed</font></font><br>&nbsp;"
                isMismatch -> "<b>$toolManager</b>"
                else -> toolManager
            }
            append("<tr valign=\"top\"><td nowrap>$mark&nbsp;${StringUtil.escapeXmlEntities(label)}</td>$gap")
            // The one cell left to wrap: an SDK name can outgrow the balloon, which has a fixed width.
            append("<td>$configured</td>$gap<td nowrap>$toolManagerCell</td></tr>")
        }
        append("</table>")
        if (table.rows.any { !it.isInstalled }) {
            append(
                "<p style=\"margin-top: 6px\"><font color=\"$errorColor\">You need to run " +
                    "<code><b>$toolManagerName install</b></code><br>" +
                    "in the <code>$moduleName</code> module directory.</font></p>"
            )
        }
    }
}
