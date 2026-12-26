package org.elixir_lang.sdk.condition

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.UIUtil
import org.elixir_lang.tool_manager.ModuleSdkIssue
import org.elixir_lang.tool_manager.SdkVersionTable
import org.elixir_lang.tool_manager.ToolManagerActions
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.toolManagerDisplayName

/**
 * The tool manager's notice for [analysis]: its pin rows, with its errors appended; or, with no pin rows, its errors
 * alone while no module of [answer] names an Elixir SDK; else none. Its members are the pin rows and the errors, so a
 * changed error tells it again.
 */
internal fun toolManagerNotice(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    val issues = analysis.tmIssues.sortedWith(byName(ModuleSdkIssue::moduleName))
    val errors = analysis.toolManagerErrors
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
