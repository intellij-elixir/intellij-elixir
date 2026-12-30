package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.isElixirModule
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.Project.makeElixirModule
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.mix.Project.stillThere
import org.elixir_lang.mix.Project.syncDepsOnceAdded
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.validRoots
import org.jetbrains.jps.model.serialization.PathMacroUtil
import java.nio.file.Files
import java.nio.file.Path

/** What is at a Mix project's folder already. */
internal sealed interface ModuleThere {
    /** An Elixir module with the folder as a content root. */
    data object Elixir : ModuleThere

    /** [module], which isn't an Elixir one, with the folder as a content root. */
    data class WithoutElixir(val module: Module) : ModuleThere

    /** Only [modules], each with no content root and a file that isn't on disk and would be the folder's. */
    data class Empty(val modules: List<Module>) : ModuleThere
}

/**
 * A project's modules, their roots and whether each is an Elixir one: as its open Project Structure holds them, applied or
 * not, or else as they are saved. [inProjectStructure] says which.
 */
internal class HeldModules(
    private val modules: List<Module>,
    private val inProjectStructure: Boolean = false,
    private val isElixir: (Module) -> Boolean = { it.isElixirModule() },
    val rootModel: (Module) -> ModuleRootModel = ModuleRootManager::getInstance,
) {
    /** The paths of the files of the modules with no content root. */
    @RequiresReadLock
    fun emptyModuleFiles(): Set<String> = modules.filter(::isEmpty).mapTo(HashSet(), ::moduleFilePath)

    /** The module at each content root: an Elixir one before any other, then the first. */
    @RequiresReadLock
    fun byRoot(): Map<VirtualFile, Module> =
        modules.asReversed()
            .sortedBy(isElixir)
            .flatMap { module -> rootModel(module).contentRoots.asIterable().validRoots().map { it to module } }
            .toMap()

    /** What each Mix project's folder has already. [missingFiles] are those of the [emptyModuleFiles] that [missingOnDisk] gives. */
    @RequiresReadLock
    fun there(missingFiles: Map<VirtualFile, Set<String>>): ModulesThere {
        val empty = modules.filter(::isEmpty).groupBy(::moduleFilePath)
        return ModulesThere(
            byRoot().mapValues { (_, module) -> if (isElixir(module)) ModuleThere.Elixir else ModuleThere.WithoutElixir(module) },
            missingFiles.mapValues { (_, files) -> files.flatMap { empty[it].orEmpty() } }.filterValues { it.isNotEmpty() },
            inProjectStructure,
        )
    }

    /** Whether there are modules and none has a content root, as in a clone with `modules.xml` and no module files. */
    fun haveNoRoots(): Boolean = modules.isNotEmpty() && modules.all(::isEmpty)

    private fun isEmpty(module: Module): Boolean = rootModel(module).contentEntries.isEmpty()

    companion object {
        /** [project]'s, with [handedModel]'s modules where an import is given one. */
        @RequiresEdt
        fun of(project: Project, handedModel: ModifiableModuleModel? = null): HeldModules {
            val structure = SdkPageInDialog.getInstance().projectStructureOf(project)
            return HeldModules(
                handedModel?.modules?.toList() ?: structure?.modules ?: ModuleManager.getInstance(project).modules.toList(),
                inProjectStructure = handedModel != null || structure != null,
                isElixir = { structure?.isElixirModule(it) ?: it.isElixirModule() },
            ) { structure?.rootModel(it) ?: ModuleRootManager.getInstance(it) }
        }

        /** Those of [files], each a module's, that aren't on disk, by the folder each would be the file of: the one it goes in, or the one whose `.idea` that is. */
        @RequiresBackgroundThread
        fun missingOnDisk(files: Set<String>): Map<VirtualFile, Set<String>> =
            files.filter { Files.notExists(Path.of(it)) }
                .groupBy(PathMacroUtil::getModuleDir)
                .mapNotNull { (folder, there) -> folder?.let(LocalFileSystem.getInstance()::refreshAndFindFileByPath)?.let { it to there.toSet() } }
                .toMap()
    }
}

/** Whether a Mix project already has a module: the one answer to it, for a scan, an import and their pages. */
internal class ModulesThere(
    private val atRoots: Map<VirtualFile, ModuleThere>,
    private val emptyByFolder: Map<VirtualFile, List<Module>>,
    private val inProjectStructure: Boolean,
) {
    /** What the Mix project in [folder] has already; null for none. */
    fun at(folder: VirtualFile): ModuleThere? = atRoots[folder] ?: emptyByFolder[folder]?.let(ModuleThere::Empty)

    /**
     * Whether an import leaves out the Mix project in [folder]: one with an Elixir module, and in Project Structure one with
     * any, as that dialog's Cancel wouldn't undo what the import does to a module that is there.
     */
    fun leavesOut(folder: VirtualFile): Boolean {
        val there = at(folder)
        return if (inProjectStructure) there != null else there is ModuleThere.Elixir
    }
}

/** Those of [folders] with an Elixir module, as [project] is saved. */
@RequiresReadLock
internal fun withElixirModule(project: Project, folders: Collection<VirtualFile>): Set<VirtualFile> {
    val there = HeldModules(ModuleManager.getInstance(project).modules.toList()).there(missingFiles = emptyMap())
    return folders.filterTo(LinkedHashSet()) { there.at(it) == ModuleThere.Elixir }
}

/**
 * The modules of [apps], none of which has an Elixir one: a module that [there] has at an app's root gets the facet and the
 * Mix folders' marks, an empty one is made again as the app's, and each other app's is made in [handedModel] or else the
 * project's. An app that isn't [stillThere] gets none and changes none.
 */
@RequiresEdt
internal fun makeModules(
    project: Project,
    apps: List<OtpApp>,
    there: ModulesThere,
    handedModel: ModifiableModuleModel?,
    projectRoot: VirtualFile?,
): List<Module> {
    val present = stillThere(apps).toSet()
    val rootsByModule = linkedMapOf<Module, MutableList<VirtualFile>>()
    val fresh = mutableListOf<OtpApp>()
    val replacing = mutableMapOf<OtpApp, Module>()
    for (app in apps) {
        when (val here = there.at(app.root)) {
            is ModuleThere.WithoutElixir -> if (app in present) rootsByModule.getOrPut(here.module, ::mutableListOf) += app.root
            is ModuleThere.Empty -> {
                fresh += app
                replacing[app] = ownModule(app, here.modules)
            }
            ModuleThere.Elixir, null -> fresh += app
        }
    }
    return addFacets(project, rootsByModule, fresh.filter(present::contains).map(OtpApp::root)) +
        createModulesForOtpApps(project, fresh, handedModel, projectRoot, replacing)
}

/** Of [modules], whose files would each be [app]'s, the one named for its folder, or for `app:`, or the first by name. */
private fun ownModule(app: OtpApp, modules: List<Module>): Module =
    modules.find { it.name == app.root.name } ?: modules.find { it.name == app.name } ?: modules.minBy { it.name }

/** Makes each module of [modules], each with the roots its Mix projects are at, an Elixir one, beside [importedRoots]; those it changed. */
@RequiresEdt
private fun addFacets(project: Project, modules: Map<Module, List<VirtualFile>>, importedRoots: List<VirtualFile>): List<Module> {
    // An empty write action still waits for every reader.
    if (modules.isEmpty()) return emptyList()
    val changed = WriteAction.compute<List<Module>, Throwable> {
        modules.filter { (module, roots) -> makeElixirModule(module, roots, importedRoots) }.keys.toList()
    }
    if (changed.isNotEmpty()) syncDepsOnceAdded(project, changed)
    return changed
}
