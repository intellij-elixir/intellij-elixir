package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Whether the user trusts a project enough for the plugin to run what the project's files configure. */
object ProjectTrust {
    /**
     * Whether [project] is trusted. The default project stands in for a new project's before it exists, and the
     * platform trusts the projects it creates.
     */
    fun isTrusted(project: Project): Boolean = project.isDefault || TrustedProjects.isProjectTrusted(project)

    /**
     * Records [folder], chosen in a wizard adding it to [project], as trusted when the project is: its trust covers only its
     * own root. A wizard creating a project, [project] null, records nothing, as the platform trusts the folder once it does.
     */
    @JvmStatic
    fun trustWizardFolder(project: Project?, folder: Path) {
        if (project != null && ProjectProcesses.mayStart(project)) TrustedProjects.setProjectTrusted(folder, true)
    }

    /** Records [folder], which the user has the plugin make a project in, as trusted before it opens. */
    fun trustNewProject(folder: Path) = TrustedProjects.setProjectTrusted(folder, true)
}
