package org.elixir_lang.mix.project._import

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.SdkTypeId
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.packaging.artifacts.ModifiableArtifactModel
import com.intellij.projectImport.ProjectImportBuilder
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.mix.Icons
import org.elixir_lang.mix.Project.stillThere
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.found.HeldModules
import org.elixir_lang.mix.project.found.ModulesThere
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.project.found.makeModules
import org.elixir_lang.module.isInProject
import org.elixir_lang.module.onceInProject
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.TakesSdkRows
import org.elixir_lang.sdk.elixir.Type
import java.nio.file.Path
import javax.swing.Icon

/**
 * Created by zyuyou on 15/7/1.
 * https://github.com/ignatov/intellij-erlang/blob/master/src/org/intellij/erlang/rebar/importWizard/RebarProjectImportBuilder.java
 */
class Builder : ProjectImportBuilder<OtpApp>(), TakesSdkRows {
    private var myProjectRoot: VirtualFile? = null
    private var myFoundOtpApps = emptyList<OtpApp>()
    private var mySelectedOtpApps = emptyList<OtpApp>()
    private var myNeedsScan: Boolean = false
    private var myOpensProjectSettingsAfter = false
    private var myModuleRoots = emptySet<VirtualFile>()
    private var myEmptyModuleFiles = emptySet<String>()
    private var myMissingModuleFiles = emptyMap<VirtualFile, Set<String>>()

    override var plannedSdks: PlannedSdks? = null

    /** The folder whose Mix projects are listed, null until the root page goes on. */
    val importedFolder: String? get() = myProjectRoot?.path

    /** The name of each Mix project selected, by its folder, in the list's order. */
    val selectedByFolder: Map<Path, String> get() = mySelectedOtpApps.associate { it.root.toNioPath() to it.name }

    override fun getIcon(): Icon = Icons.PROJECT
    override fun getName(): String = "Mix"
    override fun isSuitableSdkType(sdkType: SdkTypeId): Boolean = sdkType === Type.instance
    override fun getList(): List<OtpApp> {
        // Perform deferred scanning if needed
        if (myNeedsScan && myProjectRoot != null) {
            scanProjectRoot(myProjectRoot!!)
            myNeedsScan = false
        }
        return myFoundOtpApps
    }

    @Throws(ConfigurationException::class)
    override fun setList(selectedOtpApps: List<OtpApp>?) {
        if (selectedOtpApps != null) {
            mySelectedOtpApps = selectedOtpApps
        }
    }

    override fun isMarked(otpApp: OtpApp?): Boolean = otpApp != null && mySelectedOtpApps.contains(otpApp)

    override val isOpenProjectSettingsAfter: Boolean get() = myOpensProjectSettingsAfter

    override fun setOpenProjectSettingsAfter(openProjectSettingsAfter: Boolean) {
        myOpensProjectSettingsAfter = openProjectSettingsAfter
    }

    /** Starts an import into [project], or of a new one when null. The platform is modal over it, so no module is made meanwhile. */
    @RequiresEdt
    fun startOver(project: Project?) {
        cleanup()
        if (project == null) return
        val held = HeldModules.of(project)
        // A copy, as the keys alone would hold the map's modules, and a cancelled import is never forgotten.
        myModuleRoots = ReadAction.computeBlocking<Set<VirtualFile>, Throwable> { held.byRoot().keys.toSet() }
        myEmptyModuleFiles = ReadAction.computeBlocking<Set<String>, Throwable> { held.emptyModuleFiles() }
    }

    /** The listed Mix projects that this import into [project], or of a new one when null, leaves out. */
    @RequiresEdt
    fun leftOut(project: Project?): Set<OtpApp> {
        if (project == null) return emptySet()
        // First, as the scan it may run finds the missing module files.
        val found = list
        val held = HeldModules.of(project)
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { held.there(myMissingModuleFiles) }
        return found.filterTo(HashSet()) { there.leavesOut(it.root) }
    }

    /** Forgets one import. The platform keeps this one instance, and calls this once an import commits, never when it is cancelled. */
    override fun cleanup() {
        myProjectRoot = null
        myFoundOtpApps = emptyList()
        mySelectedOtpApps = emptyList()
        myNeedsScan = false
        myOpensProjectSettingsAfter = false
        myModuleRoots = emptySet()
        myEmptyModuleFiles = emptySet()
        myMissingModuleFiles = emptyMap()
        plannedSdks = null
    }

    @RequiresEdt
    override fun commit(
        project: Project,
        moduleModel: ModifiableModuleModel?,
        modulesProvider: ModulesProvider,
        artifactModel: ModifiableArtifactModel?
    ): List<Module> {
        val held = HeldModules.of(project, moduleModel)
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { held.there(myMissingModuleFiles) }
        val modulesThere = byFolder(held)
        val apps = mySelectedOtpApps.filterNot { there.leavesOut(it.root) }
        val modules = makeModules(project, apps, there, moduleModel, myProjectRoot)
        // The unticked apps too, so no later open makes them modules. A ticked one that has gone is new if it comes back.
        val gone = mySelectedOtpApps - stillThere(mySelectedOtpApps).toSet()
        project.service<SeenMixProjects>().record((myFoundOtpApps - gone.toSet()).map(OtpApp::root))

        // With none still to come, Project Structure's OK has no module of this import to add, so none to save its settings with.
        val saves = moduleModel == null || !modules.all(::isInProject)
        plannedSdks?.writeByFolder(project, byFolder(HeldModules(modules)), withOptIns = saves, modulesThere)
        if (saves) onceInProject(project, modules) { ModuleShape.getInstance().projectSettings(project) }

        return modules
    }

    private fun byFolder(held: HeldModules): Map<Path, Module> =
        ReadAction.computeBlocking<Map<VirtualFile, Module>, Throwable> { held.byRoot() }.mapKeys { (root, _) -> root.toNioPath() }

    fun setProjectRoot(projectRoot: VirtualFile) {
        if (projectRoot == myProjectRoot) {
            return
        }

        myProjectRoot = projectRoot
        myNeedsScan = true
    }

    private fun scanProjectRoot(projectRoot: VirtualFile) {
        val unitTestMode = ApplicationManager.getApplication().isUnitTestMode

        // Run the scanning in a modal task to avoid EDT slow operations
        val task = object : com.intellij.openapi.progress.Task.Modal(null, "Scanning for Mix Projects", true) {
            override fun run(indicator: com.intellij.openapi.progress.ProgressIndicator) {
                if (!unitTestMode) {
                    Umbrellas.ownDepsPathsOf(projectRoot).forEach { projectRoot.fileSystem.refreshAndFindFileByPath(it) }
                }
                myMissingModuleFiles = HeldModules.missingOnDisk(myEmptyModuleFiles)
                myFoundOtpApps = org.elixir_lang.mix.Project.findOtpApps(null, projectRoot, indicator, known = myModuleRoots + myMissingModuleFiles.keys)
                mySelectedOtpApps = myFoundOtpApps
            }
        }
        com.intellij.openapi.progress.ProgressManager.getInstance().run(task)
    }

}
