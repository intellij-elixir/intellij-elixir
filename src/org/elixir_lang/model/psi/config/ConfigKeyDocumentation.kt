package org.elixir_lang.model.psi.config

import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom

/** The HTML of a config key's Quick Documentation: each line that sets it, by file path, as a link. */
internal object ConfigKeyDocumentation {
    @RequiresReadLock
    fun html(project: Project, key: ConfigKeySymbol): String {
        val lines = ConfigSettings.settingsOf(project, key.app, key.key)
            .map { ConfigKeyDocumentationLine(project, it) }
            .sortedWith(compareBy({ it.path }, { it.range.startOffset }))

        return buildString {
            append(DocumentationMarkup.DEFINITION_START)
            append(StringUtil.escapeXmlEntities("config ${InspectAtom.literal(key.app)}, ${InspectAtom.literal(key.key)}"))
            append(DocumentationMarkup.DEFINITION_END)
            append(DocumentationMarkup.CONTENT_START)
            lines.forEach { line ->
                append("<p><a href=\"")
                append(StringUtil.escapeXmlEntities(ConfigKeyDocumentationLineTarget.url(line)))
                append("\">")
                append(StringUtil.escapeXmlEntities(line.location))
                append("</a>")
                val blocks = enclosingBlocks(line.element)
                if (blocks.isNotEmpty()) {
                    append(" in <code>").append(StringUtil.escapeXmlEntities(blocks.joinToString(" › "))).append("</code>")
                }
            }
            append(DocumentationMarkup.CONTENT_END)
        }
    }
}
