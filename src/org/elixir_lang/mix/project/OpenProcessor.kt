package org.elixir_lang.mix.project

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectImport.ProjectOpenProcessor
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Icons
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.isMixProject
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.found.HeldModules
import org.elixir_lang.mix.project.found.ModuleThere
import org.elixir_lang.mix.project.found.ModulesThere
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.found.makeModules
import org.elixir_lang.mix.project.found.withElixirModule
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
    ): Project? = openMixProject(virtualFile, projectToClose, forceOpenInNewFrame, null)

    /**
     * [openProjectAsync]. With [onModulesMade], a folder with its `.idea` also gets the modules its Mix projects lack, and
     * the step that makes modules gives it each one made or made Elixir's, and the one at the folder.
     */
    internal suspend fun openMixProject(
        virtualFile: VirtualFile,
        projectToClose: Project?,
        forceOpenInNewFrame: Boolean,
        onModulesMade: ((Project, Set<Module>) -> Unit)?,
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

        if (isNewProject || onModulesMade != null) {
            val otpApps = findOtpApps(project, dir)
            val emptyModuleFiles = readAction { HeldModules(ModuleManager.getInstance(project).modules.toList()).emptyModuleFiles() }
            val missingFiles = withContext(Dispatchers.IO) { HeldModules.missingOnDisk(emptyModuleFiles) }
            withContext(Dispatchers.EDT) {
                val modules = makeMissingModules(project, otpApps, missingFiles, dir)
                if (isNewProject) ModuleShape.getInstance().projectSettings(project)
                onModulesMade?.invoke(project, modules)
            }
            project.service<SeenMixProjects>().seed(readAction { withElixirModule(project, otpApps.map(OtpApp::root)) })
            saveModules(project)
        }

        return project
    }

    /** Makes the module of each of [otpApps] that has no Elixir one; those it made or changed, and the one at [dir]. */
    @RequiresEdt
    private fun makeMissingModules(project: Project, otpApps: List<OtpApp>, missingFiles: Map<VirtualFile, Set<String>>, dir: VirtualFile): Set<Module> {
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { HeldModules.of(project).there(missingFiles) }
        val made = makeModules(project, otpApps.filter { there.at(it.root) != ModuleThere.Elixir }, there, handedModel = null, dir)
        val atDir = ReadAction.computeBlocking<Module?, Throwable> { HeldModules.of(project).byRoot()[dir] }
        return (made + listOfNotNull(atDir)).toSet()
    }
}
