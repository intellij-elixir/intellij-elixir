package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.isElixirModule
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.makeElixirModule
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.Project.syncDepsOnceAdded
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.validContentRoots
import org.jetbrains.jps.model.serialization.PathMacroUtil
import java.nio.file.Files
import java.nio.file.Path

/** Gives each Mix project found in [project] that has no module its own, but for those the user left out. */
internal class FoundProjects(private val project: Project) {
    private val seen = project.service<SeenMixProjects>()

    /**
     * Finds the Mix projects as [project] opens: under its content roots, or, where its modules have none, as in a clone
     * with `modules.xml` and no module files, in its whole folder. A project with no module yet is left to what opens it.
     */
    suspend fun makeAtOpen() {
        val (modules, urls) = readAction {
            val modules = modules()
            modules to if (modules.all(::isEmpty)) listOfNotNull(project.basePath?.let(VfsUtilCore::pathToUrl)) else modules.flatMap(::contentRootUrls)
        }
        if (modules.isEmpty()) return

        val roots = foldersOnDisk(urls)
        if (roots.isEmpty()) return

        val emptyModules = emptyModules(modules)
        val found = findOtpApps(project, roots, alsoIn = emptyModules.keys)
        val umbrellaApps = readAction { found.map { Umbrellas.projectFoldersOf(project, it.root) - it.root } }

        if (withContext(Dispatchers.EDT) { make(found, emptyModules, umbrellaApps) }) saveModules(project)
    }

    /** The folders at those of [urls] on disk, where a module's file can be, read from there where the VFS lacks one, as on a clone's first open. */
    private suspend fun foldersOnDisk(urls: List<String>): List<VirtualFile> = withContext(Dispatchers.IO) {
        urls.filter { VirtualFileManager.extractProtocol(it) == LocalFileSystem.PROTOCOL }
            .mapNotNull { LocalFileSystem.getInstance().refreshAndFindFileByPath(VfsUtilCore.urlToPath(it)) }
    }

    /**
     * The modules among [modules] that have no content root and whose file isn't on disk, by the folder it would be the
     * file of: the one it goes in, or the one whose `.idea` that is.
     */
    private suspend fun emptyModules(modules: List<Module>): Map<VirtualFile, List<Module>> {
        val files = readAction { modules.filter(::isEmpty).associateWith(::moduleFilePath) }

        return withContext(Dispatchers.IO) {
            files.filterValues { Files.notExists(Path.of(it)) }.keys
                .groupBy { PathMacroUtil.getModuleDir(files.getValue(it)) }
                .mapNotNull { (folder, modules) -> folder?.let(LocalFileSystem.getInstance()::refreshAndFindFileByPath)?.let { it to modules } }
                .toMap()
        }
    }

    /**
     * Makes the modules [found] lacks, and lists all of it as seen; whether it changed a module. What lacks one is read
     * here, in the event that makes them, as an opener, an import or a wizard may have made some meanwhile. A project
     * whose list was never seeded is left alone when it lacks any that isn't in it: the user may have left that one out.
     *
     * [emptyModules] are as the function of that name gives them, and [umbrellaApps] each umbrella's apps' folders.
     */
    @RequiresEdt
    private fun make(found: List<OtpApp>, emptyModules: Map<VirtualFile, List<Module>>, umbrellaApps: List<Set<VirtualFile>>): Boolean {
        val modules = modules()
        val rooted = modules.flatMap { module -> module.validContentRoots().map { it to module } }.groupBy({ it.first }, { it.second })
        val empty = emptyModules.mapValues { (_, there) -> there.filter(::isEmpty) }.filterValues { it.isNotEmpty() }
        val lacking = found.filter { app -> rooted[app.root].orEmpty().none { it.isElixirModule() } }
        val held = seen.heldAmong(lacking.map(OtpApp::root))

        // A clone without module files, which has no list of its own yet to say what was left out.
        val isNewClone = !seen.isSeeded && modules.isNotEmpty() && modules.all(::isEmpty)
        if (!seen.isSeeded && !isNewClone && !lacking.all { it.root in held }) return false

        val leftOut = if (isNewClone) emptySet() else held - empty.keys
        // An umbrella with an app left out and none with a module is kept as one module, and so are its new apps.
        val inUmbrellasModule = umbrellaApps
            .filter { apps -> apps.any(leftOut::contains) && apps.none { it in rooted || it in empty } }
            .flatMapTo(HashSet()) { it }
        val wanted = lacking.filter { it.root !in leftOut && it.root !in inUmbrellasModule }

        val (atModules, fresh) = wanted.partition { it.root in rooted }
        val faceted = addFacets(atModules.associate { it.root to rooted.getValue(it.root).first() }, fresh.map(OtpApp::root))
        val replacing = fresh.mapNotNull { app -> empty[app.root]?.let { app to ownModule(app, it) } }.toMap()
        takeUmbrellasSdk(faceted + createModulesForOtpApps(project, fresh, null, project.folder(), replacing))

        seen.seed(found.map(OtpApp::root))
        return faceted.isNotEmpty() || fresh.isNotEmpty()
    }

    /** Of [modules], whose files would each be [app]'s, the one named for its folder, or for `app:`, or the first by name. */
    private fun ownModule(app: OtpApp, modules: List<Module>): Module =
        modules.find { it.name == app.root.name } ?: modules.find { it.name == app.name } ?: modules.minBy { it.name }

    /** Makes each module of [modules], by the root its Mix project is at, an Elixir one, beside [importedRoots]; those it changed. */
    @RequiresEdt
    private fun addFacets(modules: Map<VirtualFile, Module>, importedRoots: List<VirtualFile>): List<Module> {
        // An empty write action still waits for every reader.
        if (modules.isEmpty()) return emptyList()
        val changed = WriteAction.compute<List<Module>, Throwable> {
            modules.filter { (root, module) -> makeElixirModule(module, root, importedRoots) }.values.toList()
        }
        if (changed.isNotEmpty()) syncDepsOnceAdded(project, changed)
        return changed
    }

    /** Gives each umbrella app of the new Elixir modules [made] its umbrella's Elixir SDK, unless the umbrella is new too. */
    @RequiresEdt
    private fun takeUmbrellasSdk(made: List<Module>) {
        if (made.isEmpty()) return
        val roots = ReadAction.computeBlocking<Map<Module, Module>, Throwable> { ElixirSdkAssignment.appRoots(modules()) }
            .filter { (app, root) -> app in made && root !in made }
        if (roots.isEmpty()) return
        WriteAction.run<Throwable> {
            for ((app, root) in roots) ElixirSdkAssignment.copyRoot(app, ElixirSdkAssignment.entry(root))
        }
    }

    private fun modules(): List<Module> = ModuleManager.getInstance(project).modules.toList()

    private fun contentRootUrls(module: Module): List<String> = ModuleRootManager.getInstance(module).contentRootUrls.toList()

    private fun isEmpty(module: Module): Boolean = !module.isDisposed && ModuleRootManager.getInstance(module).contentEntries.isEmpty()
}

/** The folder [this] project is in. `guessProjectDir` gives its first content root, which may be another. */
internal fun Project.folder(): VirtualFile? = basePath?.let(LocalFileSystem.getInstance()::findFileByPath)
