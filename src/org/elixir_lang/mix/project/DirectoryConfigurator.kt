package org.elixir_lang.mix.project

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Ref
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.DirectoryProjectConfigurator
import com.intellij.platform.PlatformProjectOpenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.Project.elixirRootsOf
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.makeElixirModule
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.Project.syncDepsOnceAdded
import org.elixir_lang.mix.project.found.SeenMixProjects

/**
 * Extends [DirectoryProjectConfigurator.AsyncDirectoryProjectConfigurator] because the scan for OTP
 * apps is too slow for the EDT and its result decides everything below it: only [configure] is
 * awaited by `PlatformProjectOpenProcessor.runDirectoryProjectConfigurators`.
 */
class DirectoryConfigurator : DirectoryProjectConfigurator.AsyncDirectoryProjectConfigurator() {
    companion object {
        private val LOG = Logger.getInstance(DirectoryConfigurator::class.java)
    }

    override suspend fun configure(
        project: Project,
        baseDir: VirtualFile,
        moduleRef: Ref<Module>,
        isProjectCreatedWithWizard: Boolean
    ) {
        LOG.debug("configuring $baseDir for project $project, created with wizard: $isProjectCreatedWithWizard")

        val foundOtpApps = findOtpApps(project, baseDir)

        val (rootApps, appsBelow) = foundOtpApps.partition { it.root == baseDir }
        val importedRoots = (if (isProjectCreatedWithWizard) rootApps else foundOtpApps).map(OtpApp::root)
        var changed = rootApps.map { configureRootOtpApp(project, it, importedRoots) }.any { it }

        // isProjectCreatedWithWizard is also true for an attach's throwaway project, whose app modules nothing loads.
        if (!isProjectCreatedWithWizard) {
            configureOtpAppsBelow(project, appsBelow, baseDir)
            changed = changed || appsBelow.isNotEmpty()
        }

        val elixirRoots = readAction { elixirRootsOf(project) }
        project.service<SeenMixProjects>().seed(importedRoots.filter { it in elixirRoots })

        if (changed) {
            saveModules(project)
        }
    }

    /**
     * Gives the project's first module [otpApp]'s Elixir facet and Mix folders, beside the apps at [importedRoots]; whether
     * it changed the module.
     */
    private suspend fun configureRootOtpApp(project: Project, otpApp: OtpApp, importedRoots: List<VirtualFile>): Boolean {
        val module = readAction { ModuleManager.getInstance(project).modules.firstOrNull() }

        if (module == null) {
            LOG.debug("no module to attach the Elixir facet to in project $project")
            return false
        }

        // The facet check shares the write action with the mutations it guards, so a second
        // configurator pass cannot add the facet twice.
        val added = edtWriteAction { makeElixirModule(module, listOf(otpApp.root), importedRoots) }

        if (added) {
            syncDepsOnceAdded(project, listOf(module))
        }

        return added
    }

    /** Gives each of [otpApps] its own module, as IntelliJ IDEA's import makes them. */
    private suspend fun configureOtpAppsBelow(project: Project, otpApps: List<OtpApp>, baseDir: VirtualFile) {
        if (otpApps.isEmpty()) return

        withContext(Dispatchers.EDT) {
            createModulesForOtpApps(project, otpApps, null, baseDir)
            if (PlatformProjectOpenProcessor.isNewProject(project)) {
                ModuleShape.getInstance().projectSettings(project)
            }
        }
    }
}
