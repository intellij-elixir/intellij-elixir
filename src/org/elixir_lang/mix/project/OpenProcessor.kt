package org.elixir_lang.mix.project

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectImport.ProjectOpenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Icons
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.Project.elixirRootsOf
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.isMixProject
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.found.SeenMixProjects
import javax.swing.Icon

/**
 * Opens a Mix project, its folder or its `mix.exs`, the same way in every IDE. A folder with no `.idea` opens as a new
 * project, taking Settings for New Projects, and gets a module for each OTP app in it; one with its `.idea` opens as it
 * was.
 */
class OpenProcessor : ProjectOpenProcessor() {
    override val name: String = "Mix"
    override val icon: Icon = Icons.PROJECT

    override fun canOpenProject(file: VirtualFile): Boolean =
        if (file.isDirectory) isMixProject(file) else file.name == MIX_EXS

    override suspend fun openProjectAsync(
        virtualFile: VirtualFile,
        projectToClose: Project?,
        forceOpenInNewFrame: Boolean,
    ): Project? {
        val dir = if (virtualFile.isDirectory) virtualFile else virtualFile.parent
        val path = dir.toNioPath()
        @Suppress("DEPRECATION") // Its replacement, isValidProjectPath, is @Internal.
        val isNewProject = withContext(Dispatchers.IO) { !ProjectUtil.isValidProjectPathBlocking(path) }
        val options = OpenProjectTask.build()
            .withForceOpenInNewFrame(forceOpenInNewFrame)
            .withProjectToClose(projectToClose)
            .let { if (isNewProject) it.asNewProject() else it }

        val project = ProjectManagerEx.getInstanceEx().openProjectAsync(path, options) ?: return null

        if (isNewProject) {
            val otpApps = findOtpApps(project, dir)
            withContext(Dispatchers.EDT) {
                createModulesForOtpApps(project, otpApps, null, dir)
                ModuleShape.getInstance().projectSettings(project)
            }
            val elixirRoots = readAction { elixirRootsOf(project) }
            project.service<SeenMixProjects>().seed(otpApps.map(OtpApp::root).filter { it in elixirRoots })
            saveModules(project)
        }

        return project
    }
}
