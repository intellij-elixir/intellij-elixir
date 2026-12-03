package org.elixir_lang.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic

interface ElixirExperimentalSettingsListener {
    fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State)
}

/**
 * Runs [change] later on the EDT, unless [project] is disposed first. Called while a settings change is published: on the
 * EDT, as the Settings page publishes it, [change] runs in the publisher's modality, so while the page's dialog is open;
 * on another thread, as a `loadState` may publish it, [change] waits until no dialog is open.
 */
internal fun invokeLaterOnSettingsChange(project: Project, change: () -> Unit) {
    val application = ApplicationManager.getApplication()
    val modality = if (application.isDispatchThread) ModalityState.defaultModalityState() else ModalityState.nonModal()
    application.invokeLater(change, modality, project.disposed)
}

private val LOG = logger<ElixirExperimentalSettings>()

/** Set only by the test harness, to run a suite with Run the expander on by default. */
internal const val RUN_EXPANDER_PROPERTY = "org.elixir_lang.expander.run"

@State(
    name = "org.elixir_lang.settings.ElixirExperimentalSettings",
    storages = [Storage("elixir.experimental.xml")]
)
@Service
class ElixirExperimentalSettings : PersistentStateComponent<ElixirExperimentalSettings.State> {
    data class State(
        var enableHtmlInjection: Boolean = false,
        var enableStatusBarWidget : Boolean = false,
        var enableMixDepsCheck: Boolean = true,
        var enableExpander: Boolean = java.lang.Boolean.getBoolean(RUN_EXPANDER_PROPERTY)
    )

    private var elixirSettingsState = State()

    override fun getState(): State = elixirSettingsState

    private var initialized = false

    override fun loadState(state: State) {
        LOG.debug("Loading ElixirExperimentalSettings state: $state")
        val old = elixirSettingsState
        elixirSettingsState = state

        // The platform loads the stored state before `initializeComponent`, when nothing listens yet. A later load is a
        // settings import or a file reload, which the Settings page's `apply` does not publish.
        if (initialized && old != state) {
            ApplicationManager.getApplication().messageBus.syncPublisher(SETTINGS_CHANGED_TOPIC).settingsChanged(old, state.copy())
        }
    }

    override fun initializeComponent() {
        initialized = true
    }

    companion object {
        @JvmField
        val SETTINGS_CHANGED_TOPIC: Topic<ElixirExperimentalSettingsListener> = Topic.create(
            "ElixirExperimentalSettings.settingsChanged",
            ElixirExperimentalSettingsListener::class.java
        )
        
        val instance: ElixirExperimentalSettings
            get() = ApplicationManager
                .getApplication()
                .getService(ElixirExperimentalSettings::class.java)
    }
}


