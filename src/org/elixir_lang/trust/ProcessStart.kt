package org.elixir_lang.trust

import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Where a process the plugin starts runs, which says whose trust decides whether it may start. */
sealed interface ProcessStart {
    /** In [project]. */
    data class InProject(val project: Project) : ProcessStart

    /** In [folder], an existing project's folder, with no project open for it. */
    data class InFolder(val folder: Path) : ProcessStart

    /** At [folder], where a wizard creates a project the platform trusts as it creates it. */
    data class NewLocation(val folder: Path) : ProcessStart

    companion object {
        /** A wizard's start at [folder]: in its open [project], which decides then, or else as [withNoProject] says. */
        @JvmStatic
        fun of(project: Project?, folder: Path, withNoProject: (Path) -> ProcessStart): ProcessStart =
            project?.let(::InProject) ?: withNoProject(folder)

        /** A wizard's start at [folder]. */
        fun of(project: Project?, folder: Path): ProcessStart = of(project, folder, ::InFolder)
    }
}
