package org.elixir_lang.status_bar_widget

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.impl.status.widget.StatusBarWidgetsManager
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener
import org.elixir_lang.settings.invokeLaterOnSettingsChange
import org.elixir_lang.util.ElixirProjectDisposable

private val LOG = logger<ElixirSdkStatusWidgetStartupActivity>()

internal class ElixirSdkStatusWidgetStartupActivity : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        LOG.debug { "Executing startup activity for project: ${project.name}" }

        // Initial trigger to show widget if setting is already enabled
        ApplicationManager.getApplication().invokeLater({ updateWidget(project) }, project.disposed)

        // Listen for future setting changes
        val connection = project.messageBus.connect(project.service<ElixirProjectDisposable>())
        connection.subscribe(
            ElixirExperimentalSettings.SETTINGS_CHANGED_TOPIC,
            object : ElixirExperimentalSettingsListener {
                override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
                    if (oldState.enableStatusBarWidget == newState.enableStatusBarWidget) return

                    invokeLaterOnSettingsChange(project) { updateWidget(project) }
                }
            }
        )
    }

    private fun updateWidget(project: Project) {
        LOG.debug { "Requesting StatusBarWidgetsManager update for ${project.name}" }
        val manager = project.getService(StatusBarWidgetsManager::class.java)
        manager?.updateWidget(ElixirSdkStatusWidgetFactory::class.java)
    }
}
