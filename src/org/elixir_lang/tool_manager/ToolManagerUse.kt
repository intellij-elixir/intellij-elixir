package org.elixir_lang.tool_manager

import com.intellij.openapi.project.Project
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.ProjectProcesses

/** Which tool managers may run for a project, and for what. */
sealed interface ToolManagerUse {
    /** The tool manager whose pins configure the SDKs, whose drift is checked and whose environment may apply. */
    val chosen: ElixirToolManager? get() = null

    /** The tool managers asked for pins: to configure from, or, before a choice, to offer. */
    val pinReaders: List<ElixirToolManager> get() = emptyList()

    /** The project is untrusted, so no tool manager runs. */
    data object Untrusted : ToolManagerUse

    /** The user chose no tool manager, or one that is no longer registered. */
    data object None : ToolManagerUse

    /** The user chose [manager]. */
    data class Chosen(val manager: ElixirToolManager) : ToolManagerUse {
        override val chosen: ElixirToolManager = manager
        override val pinReaders: List<ElixirToolManager> = listOf(manager)
    }

    /** The user hasn't chosen yet: each registered tool manager may list its pins, for an offer only. */
    data object Undecided : ToolManagerUse {
        override val pinReaders: List<ElixirToolManager> get() = BuiltInToolManagers.getInstance().all
    }

    companion object {
        /** What [project]'s trust and its saved choice allow. */
        fun of(project: Project): ToolManagerUse = of(project, ProcessStart.InProject(project))

        /** What [start] allows, with [project]'s saved choice: a wizard's, which may stand in for the project it makes. */
        fun of(project: Project, start: ProcessStart): ToolManagerUse {
            if (!ProjectProcesses.mayStart(start)) return Untrusted
            val settings = ToolManagerSettings.getInstance(project)
            return when {
                !settings.state.decided -> Undecided
                else -> settings.chosen?.let(::Chosen) ?: None
            }
        }
    }
}
