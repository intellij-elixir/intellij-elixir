package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.impl.analysis.DefaultHighlightingSettingProvider
import com.intellij.codeInsight.daemon.impl.analysis.FileHighlightingSetting
import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager

/**
 * Keeps the platform's inspections off a `~r` with an interpolation. A warning holds a smart pointer to its element, and
 * one to an element that starts on a placeholder, after text of the sigil's, can't be restored: the platform logs
 * "Invalid range specified". An inspection suppressor is asked too late, once the pointer is made.
 */
internal class InterpolatedRegexHighlightingSetting : DefaultHighlightingSettingProvider(), DumbAware {
    override fun getDefaultSetting(project: Project, file: VirtualFile): FileHighlightingSetting? {
        if (file !is VirtualFileWindow) return null
        val injected = PsiManager.getInstance(project).findFile(file) ?: return null

        return FileHighlightingSetting.SKIP_INSPECTION.takeIf { isInterpolatedRegex(injected) }
    }
}
