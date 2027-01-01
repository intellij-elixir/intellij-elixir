package org.elixir_lang.declaration

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.psi.PsiManager
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener
import org.elixir_lang.settings.invokeLaterOnSettingsChange

/** Drops what this project holds from the old path when the Expander checkbox changes, and has its editors analysed again. */
internal class ExpanderPathListener(private val project: Project) : ElixirExperimentalSettingsListener {
    override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
        if (oldState.enableExpander == newState.enableExpander) return

        // `dropPsiCaches` needs the EDT or a write action.
        invokeLaterOnSettingsChange(project) {
            PsiManager.getInstance(project).dropPsiCaches()
            expanderAnswersChanged(project, "the Expander setting changed")
        }
    }
}

/** Moves each time [expanderAnswersChanged] says so, for the answers the plugin keeps itself. */
@Service(Service.Level.PROJECT)
internal class ExpanderAnswersTracker : SimpleModificationTracker()

/**
 * The expander's answers changed, for [reason]: what references resolved from them is dropped, and [project]'s editors
 * are analysed again, their inlay hints included, which the platform collects again only once PSI changes.
 */
internal fun expanderAnswersChanged(project: Project, reason: String) {
    if (project.isDisposed) return

    // First: what a reference resolves to next is read through the answers this lets go of.
    project.service<ExpanderAnswersTracker>().incModificationCount()
    PsiManager.getInstance(project).dropResolveCaches()
    for (editor in EditorFactory.getInstance().allEditors) {
        if (editor.project == project) DeclarativeInlayHintsPassFactory.scheduleRecompute(editor, project)
    }
    DaemonCodeAnalyzer.getInstance(project).restart(reason)
}
