package org.elixir_lang.mix.project.found

import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import org.elixir_lang.util.awaitJpsProjectLoaded

/**
 * Gives a Mix project added while the project was closed its module as the project opens, then has [CreatedMixProjects]
 * do so for one added from then on. Waits for the JPS model, as the modules read before it are the cached ones.
 */
internal class OpenScan : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        awaitJpsProjectLoaded(project)
        project.service<CreatedMixProjects>().startAfter { FoundProjects(project).makeAtOpen() }
    }
}
