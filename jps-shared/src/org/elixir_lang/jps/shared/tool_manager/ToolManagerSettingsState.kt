package org.elixir_lang.jps.shared.tool_manager

/**
 * The persisted tool manager settings, read by the IDE and by the JPS build process from the
 * `ElixirToolManagerSettings` component in the user's `.idea/workspace.xml`.
 *
 * Fields must be `var` for the reflection-based XML serialiser.
 */
class ToolManagerSettingsState {
    /** The name of the tool manager the user chose; null when they chose none, or haven't chosen. */
    var toolManager: String? = null

    /** Whether the user has chosen: a tool manager, or none. */
    var decided: Boolean = false

    /** Whether [toolManager]'s environment is applied to the processes the plugin starts. */
    var environment: Boolean = false

    /** The tool manager the user chose: [toolManager] once they have [decided]. */
    val chosen: String? get() = toolManager.takeIf { decided }

    @Deprecated("Saved by versions that let several tool managers be on at once; read only by migrate()")
    var enabledManagers: MutableSet<String> = mutableSetOf()

    @Deprecated("Saved by versions that let several tool managers be on at once; read only by migrate()")
    var environmentManagers: MutableSet<String> = mutableSetOf()

    /** Makes [name] the choice, with its environment when [environment], or with no [name] chooses none. */
    fun choose(name: String?, environment: Boolean = false) {
        toolManager = name
        this.environment = name != null && environment
        decided = true
    }

    /**
     * Replaces the sets an earlier version saved with the choice: the one tool manager on becomes it, with its
     * environment as saved, and none or several leave it undecided. Once the sets are empty a loaded choice stands.
     */
    @Suppress("DEPRECATION")
    fun migrate() {
        if (enabledManagers.isEmpty() && environmentManagers.isEmpty()) return

        val only = enabledManagers.singleOrNull()
        if (only != null) {
            choose(only, only in environmentManagers)
        } else {
            toolManager = null
            decided = false
            environment = false
        }
        enabledManagers.clear()
        environmentManagers.clear()
    }

    fun appliesEnvironment(name: String): Boolean = name == chosen && environment

    fun copy(): ToolManagerSettingsState = ToolManagerSettingsState().also {
        it.toolManager = toolManager
        it.decided = decided
        it.environment = environment
    }

    companion object {
        const val FILE_NAME = "workspace.xml"

        /** Where versions before the settings moved to the workspace saved them, shared with the project. */
        const val SHARED_FILE_NAME = "elixir.xml"
        const val COMPONENT_NAME = "ElixirToolManagerSettings"
    }
}
