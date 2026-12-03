package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.project.ProjectManager
import com.intellij.psi.PsiManager
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.model.psi.words.TemplateSpellings
import org.elixir_lang.model.psi.words.TemplateSpellingsIndex
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener
import org.elixir_lang.settings.invokeLaterOnSettingsChange

/**
 * When HTML injection is turned on or off, rebuilds [TemplateSpellingsIndex], whose keys depend on it, drops what each
 * open project cached from the old injections, and has its editors analysed again.
 */
internal class HtmlInjectionListener : ElixirExperimentalSettingsListener {
    override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
        if (oldState.enableHtmlInjection == newState.enableHtmlInjection) return

        FileBasedIndex.getInstance().requestRebuild(TemplateSpellings.NAME)

        for (project in ProjectManager.getInstance().openProjects) {
            // `dropPsiCaches` needs the EDT or a write action.
            invokeLaterOnSettingsChange(project) {
                PsiManager.getInstance(project).dropPsiCaches()
                DaemonCodeAnalyzer.getInstance(project).restart("the HTML injection setting changed")
            }
        }
    }
}
