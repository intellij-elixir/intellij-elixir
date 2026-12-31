package org.elixir_lang.model.psi.config

import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.psi.impl.locationString

/**
 * The HTML of a config key's Quick Documentation: its rows in each environment ([ConfigKeyDocumentationGroups]), then
 * each line that sets it and no row holds. With no rows, the lines alone, by file path.
 */
internal object ConfigKeyDocumentation {
    @RequiresReadLock
    fun html(project: Project, key: ConfigKeySymbol): String {
        val groups = ConfigKeyDocumentationGroups(project, key).all()
        val listed = groups.flatMap { group -> group.rows.flatMap { it.lines } }.mapTo(HashSet()) { it.element }
        val others = ConfigSettings.settingsOf(project, key.app, key.key)
            .filterNot { it.element in listed }
            .map { ConfigKeyDocumentationLine(project, it) }
            .sortedWith(compareBy({ it.path }, { it.range.startOffset }))

        return buildString {
            append(DocumentationMarkup.DEFINITION_START)
            append(StringUtil.escapeXmlEntities("config ${InspectAtom.literal(key.app)}, ${InspectAtom.literal(key.key)}"))
            append(DocumentationMarkup.DEFINITION_END)
            if (groups.isEmpty()) {
                append(DocumentationMarkup.CONTENT_START)
                others.forEach { line(it, asWritten = false) }
                append(DocumentationMarkup.CONTENT_END)
            } else {
                val rest = ConfigKeyDocumentationRow("other lines", null, others, false, emptyList())
                    .takeIf { others.isNotEmpty() }
                groups.forEach { group ->
                    if (groups.size > 1) {
                        append(DocumentationMarkup.CONTENT_START)
                        val file = checkNotNull(PsiManager.getInstance(project).findFile(group.file))
                        append(StringUtil.escapeXmlEntities(file.locationString(project)))
                        append(DocumentationMarkup.CONTENT_END)
                    }
                    table(group.rows + listOfNotNull(rest.takeIf { groups.size == 1 }))
                }
                if (groups.size > 1 && rest != null) table(listOf(rest))
            }
        }
    }

    @RequiresReadLock
    private fun StringBuilder.table(rows: List<ConfigKeyDocumentationRow>) {
        append(DocumentationMarkup.SECTIONS_START)
        rows.forEach { row ->
            append(DocumentationMarkup.SECTION_HEADER_START)
            append(StringUtil.escapeXmlEntities(row.header))
            append(DocumentationMarkup.SECTION_SEPARATOR)
            row.value?.let { append("<p>").append(StringUtil.escapeXmlEntities(it)) }
            row.lines.forEach { line(it, row.asWritten) }
            if (row.mayAlsoSet.isNotEmpty()) {
                append("<p>May also set it:")
                row.mayAlsoSet.forEach { line(it, asWritten = false) }
            }
            append(DocumentationMarkup.SECTION_END)
        }
        append(DocumentationMarkup.SECTIONS_END)
    }

    /** A link to [line], then the value it writes where [asWritten], and the blocks around it. */
    @RequiresReadLock
    private fun StringBuilder.line(line: ConfigKeyDocumentationLine, asWritten: Boolean) {
        append("<p><a href=\"")
        append(StringUtil.escapeXmlEntities(ConfigKeyDocumentationLineTarget.url(line)))
        append("\">")
        append(StringUtil.escapeXmlEntities(line.location))
        append("</a>")
        if (asWritten) {
            line.written()?.let { append(" <code>").append(StringUtil.escapeXmlEntities(it)).append("</code>") }
        }
        val blocks = enclosingBlocks(line.element)
        if (blocks.isNotEmpty()) {
            append(" in <code>").append(StringUtil.escapeXmlEntities(blocks.joinToString(" › "))).append("</code>")
        }
    }
}
