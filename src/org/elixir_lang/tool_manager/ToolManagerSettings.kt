package org.elixir_lang.tool_manager

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic
import org.elixir_lang.jps.shared.tool_manager.ToolManagerSettingsState

/**
 * What a chooser's boxes ask of the tool manager named [manager]: to make it the project's tool manager, with its
 * environment when [environment], or, when not [enabled], to choose none.
 */
data class ToolManagerOptIns(val manager: String, val environment: Boolean, val enabled: Boolean = true) {
    /** Makes [manager] the choice in [state], or, when not [enabled], chooses none unless another manager is the choice. */
    fun adoptInto(state: ToolManagerSettingsState) {
        if (enabled) {
            state.choose(manager, environment)
        } else if (state.chosen == null || state.chosen == manager) {
            state.choose(null)
        }
    }
}

/** Listener notified whenever the project's tool manager choice changes. */
fun interface ToolManagerSettingsListener {
    fun toolManagerSettingsChanged()
}

/**
 * The project's tool manager, chosen by the user: one, or none, or not yet chosen, which is the default. Kept per user
 * in the project's workspace file rather than shared with the project: applying a manager's environment fails every
 * launch where that manager is missing. Settings saved by earlier versions in the shared `.idea/elixir.xml` are read
 * from there and moved on save.
 *
 * Registered in the base `plugin.xml`, so available in every IDE including small IDEs
 * (RubyMine, etc.); SDK configuration is small-IDE-safe (see
 * [ToolManagerSdkChecker.configureSdks], which assigns the Facet SDK on small IDEs).
 * No `@Service` annotation is present so the platform does not auto-register this class
 * with default settings; it is registered explicitly with the desired storage.
 */
@Suppress("LightServiceMigrationCode")
@State(
    name = ToolManagerSettingsState.COMPONENT_NAME,
    storages = [
        Storage(StoragePathMacros.WORKSPACE_FILE),
        Storage(value = ToolManagerSettingsState.SHARED_FILE_NAME, deprecated = true),
    ]
)
internal class ToolManagerSettings : PersistentStateComponent<ToolManagerSettingsState> {

    private var myState = ToolManagerSettingsState()

    override fun getState(): ToolManagerSettingsState = myState

    override fun loadState(state: ToolManagerSettingsState) {
        state.migrate()
        myState = state
    }

    fun isChosen(manager: ElixirToolManager): Boolean = manager.name == myState.chosen

    /** The registered tool manager the user chose, or null when none is. */
    val chosen: ElixirToolManager? get() = BuiltInToolManagers.getInstance().named(myState.chosen)

    /** Whether [manager]'s environment applies: it is the choice, with its environment. */
    fun isEnvironmentEnabled(manager: ElixirToolManager): Boolean = myState.appliesEnvironment(manager.name)

    companion object {
        @JvmField
        val SETTINGS_CHANGED_TOPIC: Topic<ToolManagerSettingsListener> = Topic.create(
            "ToolManagerSettings.changed",
            ToolManagerSettingsListener::class.java
        )

        fun getInstance(project: Project): ToolManagerSettings = project.service()

        /** Writes [optIns] to [project]'s choice, as [ToolManagerOptIns.adoptInto] says, and tells the settings' listeners. */
        fun adopt(project: Project, optIns: ToolManagerOptIns) {
            optIns.adoptInto(getInstance(project).state)
            project.messageBus.syncPublisher(SETTINGS_CHANGED_TOPIC).toolManagerSettingsChanged()
        }
    }
}
