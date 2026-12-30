package org.elixir_lang.trust

import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Where a process the plugin starts runs, which says whose trust decides whether it may start. */
sealed interface ProcessStart {
    /** In [project]. */
    data class InProject(val project: Project) : ProcessStart

    /** At [folder], where a wizard creates a project, or imports one into a new one, which the platform trusts as it creates it. */
    data class NewLocation(val folder: Path) : ProcessStart

    companion object {
        /** A wizard's start at [folder]: in its open [project], which decides then, or else in the one it creates. */
        fun of(project: Project?, folder: Path): ProcessStart = project?.let(::InProject) ?: NewLocation(folder)
    }
}
