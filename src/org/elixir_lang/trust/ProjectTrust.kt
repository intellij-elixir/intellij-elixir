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

    /** Whether the project in [folder], which no open project holds, is trusted. */
    fun isTrusted(folder: Path): Boolean = TrustedProjects.isProjectTrusted(folder)

    /** Records the trust a wizard's choice of [folder] gives it. */
    @JvmStatic
    @Suppress("unused", "UNUSED_PARAMETER")
    fun trustWizardFolder(project: Project?, folder: Path) = Unit
}
