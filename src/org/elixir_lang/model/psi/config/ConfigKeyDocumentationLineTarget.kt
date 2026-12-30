package org.elixir_lang.model.psi.config

import com.intellij.codeInsight.documentation.DocumentationManagerProtocol.PSI_ELEMENT_PROTOCOL
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.model.Pointer
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.placePointer

/** What a line's link in a config key's documentation opens: the line at [range], whose call is at [call]. */
@Suppress("UnstableApiUsage")
internal class ConfigKeyDocumentationLineTarget(
    private val file: PsiFile,
    private val range: TextRange,
    private val call: TextRange,
) : DocumentationTarget {
    override fun createPointer(): Pointer<out DocumentationTarget> {
        val line = placePointer(file, range) { file, range -> file to range }
        val written = placePointer(file, call) { _, range -> range }

        return Pointer {
            val (file, range) = line.dereference() ?: return@Pointer null

            written.dereference()?.let { ConfigKeyDocumentationLineTarget(file, range, it) }
        }
    }

    @RequiresReadLock
    override fun computePresentation(): TargetPresentation = TargetPresentation.builder(location()).presentation()

    override val navigatable: Navigatable
        get() = OpenFileDescriptor(file.project, file.virtualFile, range.startOffset)

    @RequiresReadLock
    override fun computeDocumentation(): DocumentationResult =
        DocumentationResult.documentation(
            DocumentationMarkup.DEFINITION_START + StringUtil.escapeXmlEntities(call.substring(file.text)) +
                DocumentationMarkup.DEFINITION_END + DocumentationMarkup.CONTENT_START +
                StringUtil.escapeXmlEntities(location()) + DocumentationMarkup.CONTENT_END,
        )

    @RequiresReadLock
    private fun location(): String = ConfigKeyDocumentationLine.location(file.project, file, range.startOffset)

    companion object {
        private const val PREFIX = PSI_ELEMENT_PROTOCOL + "elixir-config-line/"

        /** The link to [line]: a `psi_element:` one, as the popup doesn't open those in a browser. */
        @RequiresReadLock
        fun url(line: ConfigKeyDocumentationLine): String {
            val range = line.range
            val call = line.call.textRange

            return "$PREFIX${range.startOffset}/${range.endOffset}/${call.startOffset}/${call.endOffset}/" +
                line.file.virtualFile.url
        }

        /** The target of [url], where it is a [url] to a place that is still there. */
        @RequiresReadLock
        fun of(project: Project, url: String): ConfigKeyDocumentationLineTarget? {
            if (!url.startsWith(PREFIX)) return null
            val parts = url.removePrefix(PREFIX).split('/', limit = 5).takeIf { it.size == 5 } ?: return null
            val (start, end, callStart, callEnd) = parts.take(4).map { it.toIntOrNull() ?: return null }
            val range = TextRange(start, end)
            val call = TextRange(callStart, callEnd)
            val file = VirtualFileManager.getInstance().findFileByUrl(parts[4])
                ?.let { PsiManager.getInstance(project).findFile(it) }
                ?: return null

            return ConfigKeyDocumentationLineTarget(file, range, call)
                .takeIf { ConfigIndexing.element(file, call) != null }
        }
    }
}
