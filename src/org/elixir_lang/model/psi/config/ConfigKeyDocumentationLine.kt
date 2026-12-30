package org.elixir_lang.model.psi.config

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.impl.locationString

/** The config line that sets a key, [written] there. */
internal class ConfigKeyDocumentationLine @RequiresReadLock constructor(project: Project, written: ConfigIndexing.Written) {
    val element: PsiElement = written.element
    val file: PsiFile = element.containingFile
    val range: TextRange = element.textRange

    /** The call the line is, which its link shows. */
    val call: PsiElement = written.call ?: element

    val path: String = file.locationString(project)

    val location: String = location(project, file, range.startOffset)

    companion object {
        /** [file]'s path and the number of the line at [offset]. */
        @RequiresReadLock
        fun location(project: Project, file: PsiFile, offset: Int): String =
            "${file.locationString(project)}:${file.viewProvider.document.getLineNumber(offset) + 1}"
    }
}
