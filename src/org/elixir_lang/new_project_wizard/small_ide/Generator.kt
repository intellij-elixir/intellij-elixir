package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.facet.ui.ValidationResult
import com.intellij.ide.util.projectWizard.AbstractNewProjectStep
import com.intellij.ide.util.projectWizard.CustomStepProjectGenerator
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.impl.welcomeScreen.AbstractActionWithPanel
import com.intellij.platform.DirectoryProjectGenerator
import org.elixir_lang.mix.Icons
import javax.swing.Icon

/** "Elixir" in the New Project of an IDE without IntelliJ IDEA's wizards: `mix new` first, and an open once it succeeds. */
internal class Generator : DirectoryProjectGenerator<NewProjectAnswer>, CustomStepProjectGenerator<NewProjectAnswer> {
    override fun getName(): String = "Elixir"
    override fun getLogo(): Icon = Icons.PROJECT

    override fun createStep(
        projectGenerator: DirectoryProjectGenerator<NewProjectAnswer>,
        callback: AbstractNewProjectStep.AbstractCallback<NewProjectAnswer>,
    ): AbstractActionWithPanel = NewProjectStep(projectGenerator)

    /** The step makes the project before it opens, so nothing generates into an open one. */
    override fun generateProject(project: Project, baseDir: VirtualFile, settings: NewProjectAnswer, module: Module) =
        error("Elixir's New Project was generated into an open project, $project")

    override fun validate(baseDirPath: String): ValidationResult = ValidationResult.OK
}
