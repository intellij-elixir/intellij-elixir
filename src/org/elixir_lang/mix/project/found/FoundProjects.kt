package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.findOtpAppsBeside
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.Project.stillThere
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/** Gives each Mix project found in [project] that has no module its own, but for those the user left out. */
internal class FoundProjects(private val project: Project) {
    private val seen = project.service<SeenMixProjects>()

    /** Makes the modules of the Mix projects that [atOpen] finds; the folders of those it made. */
    suspend fun makeAtOpen(): List<VirtualFile> = makeAndSave(changes = null, ::atOpen)

    /** Makes the modules of the Mix projects that [changes] make new; the folders of those it made. */
    suspend fun makeNew(changes: FolderChanges): List<VirtualFile> =
        makeAndSave(changes) { findOtpAppsBeside(project, changes.folders, changes.created).ifEmpty { null } }

    /**
     * The Mix projects as [project] opens: under its content roots, or, where its modules have none, as in a clone with
     * `modules.xml` and no module files, in its whole folder. Null in a project with no module yet, which is left to what
     * opens it, or with none of those folders on disk.
     */
    private suspend fun atOpen(): List<OtpApp>? {
        val (modules, urls) = readAction {
            modules() to if (held().haveNoRoots()) listOfNotNull(project.basePath?.let(VfsUtilCore::pathToUrl)) else ProjectRootManager.getInstance(project).contentRootUrls
        }
        if (modules.isEmpty()) return null

        val roots = foldersOnDisk(urls)
        return if (roots.isEmpty()) null else findOtpApps(project, roots, alsoIn = missingModuleFiles().keys)
    }

    /** Makes the modules missing at what [scan] finds, as [make] does, and saves them; nothing where it gives null. */
    private suspend fun makeAndSave(changes: FolderChanges?, scan: suspend () -> List<OtpApp>?): List<VirtualFile> {
        while (true) {
            val found = scan() ?: return emptyList()
            val scanned = whereFound(found)
            val missingFiles = missingModuleFiles()
            val umbrellaApps = readAction { stillThere(found).map { Umbrellas.projectFoldersOf(project, it.root) - it.root } }
            // The EDT can wait for a dialog to close, and by then a folder can be where no scan goes, or be marked Excluded.
            val made = withContext(Dispatchers.EDT) {
                if (whereFound(found) == scanned) make(stillThere(found), missingFiles, umbrellaApps, changes) else null
            } ?: continue

            if (made.isNotEmpty()) saveModules(project)
            return made
        }
    }

    /** What moving one of [found], or changing how the project's folders are marked, changes. */
    private fun whereFound(found: List<OtpApp>): Pair<Long, List<String>> =
        ProjectRootModificationTracker.getInstance(project).modificationCount to found.map { it.root.path }

    /** The folders at those of [urls] on disk, read from there where the VFS lacks one, as on a clone's first open. */
    private suspend fun foldersOnDisk(urls: List<String>): List<VirtualFile> = withContext(Dispatchers.IO) {
        urls.filter(::isOnDisk)
            .mapNotNull { LocalFileSystem.getInstance().refreshAndFindFileByPath(VfsUtilCore.urlToPath(it)) }
    }

    /** The files of the modules with no content root that aren't on disk, as [HeldModules.missingOnDisk] gives them. */
    private suspend fun missingModuleFiles(): Map<VirtualFile, Set<String>> {
        val files = readAction { held().emptyModuleFiles() }
        return withContext(Dispatchers.IO) { HeldModules.missingOnDisk(files) }
    }

    /**
     * Makes the modules [found] lacks; the folders of the Mix projects it changed a module for. What lacks one is read
     * here, in the event that makes them, as an opener, an import or a wizard may have made some meanwhile.
     *
     * As the project opens, [changes] are null: all of [found] is made and listed as seen. But where a project whose list
     * was never seeded has one that isn't in it and has no module, which the user may have left out, only those at the root
     * of a module that isn't an Elixir one are. Later, only what [changes] make new is made, and where the list was never
     * seeded, the others that lack a module count as left out.
     *
     * [missingFiles] are as [missingModuleFiles] gives them, and [umbrellaApps] each umbrella's apps' folders.
     */
    @RequiresEdt
    private fun make(found: List<OtpApp>, missingFiles: Map<VirtualFile, Set<String>>, umbrellaApps: List<Set<VirtualFile>>, changes: FolderChanges?): List<VirtualFile> {
        val held = held()
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { held.there(missingFiles) }
        val lacking = found.filter { there.at(it.root) != ModuleThere.Elixir }
        val known = seen.heldAmong(lacking.map(OtpApp::root))
        val isSeeded = seen.isSeeded

        // A clone without module files, which has no list of its own yet to say what was left out.
        val isNewClone = changes == null && !isSeeded && held.haveNoRoots()
        if (changes == null && !isSeeded && !isNewClone) {
            val (atModules, without) = lacking.filter { it.root !in known }.partition { there.at(it.root) is ModuleThere.WithoutElixir }
            if (without.isNotEmpty()) {
                makeWanted(atModules, there)
                return atModules.map(OtpApp::root).also(seen::record)
            }
        }

        val (new, old) = lacking.map(OtpApp::root).partition { changes == null || changes.makeNew(it, isSeeded) }
        val leftOut = if (isNewClone) emptySet() else (if (isSeeded) known else known + old).filterTo(HashSet()) { there.at(it) !is ModuleThere.Empty }
        // An umbrella with an app left out and none with a module is kept as one module, and so are its new apps.
        val inUmbrellasModule = umbrellaApps
            .filter { apps -> apps.any(leftOut::contains) && apps.none { there.at(it) != null } }
            .flatMapTo(HashSet()) { it }
        val wanted = lacking.filter { it.root in new && it.root !in leftOut && it.root !in inUmbrellasModule }

        makeWanted(wanted, there)

        val folders = found.map(OtpApp::root)
        if (changes == null) {
            seen.seed(folders)
        } else {
            val haveModule = ReadAction.computeBlocking<Set<VirtualFile>, Throwable> { withElixirModule(project, folders) }
            seen.record(folders.filter { it in haveModule || isSeeded && it in new })
        }
        return wanted.map(OtpApp::root)
    }

    /** Makes the modules of [wanted], as [makeModules] does, each umbrella app's with its umbrella's Elixir SDK. */
    @RequiresEdt
    private fun makeWanted(wanted: List<OtpApp>, there: ModulesThere) {
        val made = makeModules(project, wanted, there, handedModel = null, project.folder())
        takeUmbrellasSdk(made)
        val now = TimeSource.Monotonic.markNow()
        for (module in made) module.putUserData(MADE_AT, now)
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

    private fun held() = HeldModules(modules())
}

/** Whether [url] is that of a file on disk, where a module's file can be. */
internal fun isOnDisk(url: String): Boolean = VirtualFileManager.extractProtocol(url) == LocalFileSystem.PROTOCOL

/** The folder [this] project is in. `guessProjectDir` gives its first content root, which may be another. */
internal fun Project.folder(): VirtualFile? = basePath?.let(LocalFileSystem.getInstance()::findFileByPath)

/** When [FoundProjects] last made or changed a module. */
private val MADE_AT = Key.create<ComparableTimeMark>("org.elixir_lang.mix.project.found.madeAt")

/** The one of [modules] that [FoundProjects] made or changed last since the project opened, the first of those changed together; null where it changed none. */
internal fun newestMade(modules: List<Module>): Module? =
    modules.mapNotNull { module -> module.getUserData(MADE_AT)?.let { module to it } }.maxByOrNull { it.second }?.first
