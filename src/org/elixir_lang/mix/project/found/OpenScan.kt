package org.elixir_lang.mix.project.found

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import org.elixir_lang.util.awaitJpsProjectLoaded

/**
 * Gives a Mix project added while the project was closed its module as the project opens. Waits for the JPS model, as the
 * modules read before it are the cached ones.
 */
internal class OpenScan : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        awaitJpsProjectLoaded(project)
        FoundProjects(project).makeAtOpen()
    }
}
