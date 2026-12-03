package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project

/** Whether the user trusts a project enough for the plugin to run what the project's files configure. */
object ProjectTrust {
    /**
     * Whether [project] is trusted. The default project stands in for a new project's before it exists, and the
     * platform trusts the projects it creates.
     */
    fun isTrusted(project: Project): Boolean = project.isDefault || TrustedProjects.isProjectTrusted(project)
}
