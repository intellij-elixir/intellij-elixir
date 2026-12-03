package org.elixir_lang.mix

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener
import org.elixir_lang.settings.invokeLaterOnSettingsChange

/** Checks this project's Mix deps when the check is turned on, and expires its notification when it is turned off. */
internal class DepsCheckSettingListener(private val project: Project) : ElixirExperimentalSettingsListener {
    override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
        if (oldState.enableMixDepsCheck == newState.enableMixDepsCheck) return

        invokeLaterOnSettingsChange(project) {
            if (newState.enableMixDepsCheck) {
                // Creates the service in a project opened with the check off, which subscribes its listeners.
                project.service<DepsCheckerService>().checkAllRoots("the Mix deps check was turned on")
            } else {
                Notifier.clearMixDepsOutdated(project)
            }
        }
    }
}
