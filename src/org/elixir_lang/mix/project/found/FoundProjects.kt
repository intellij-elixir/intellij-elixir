package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.Facet
import org.elixir_lang.isElixirModuleType
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.findOtpAppsBeside
import org.elixir_lang.mix.Project.isStillMixProject
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.Project.stillThere
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.sdk.ProcessOutput.isSmallIde
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/** Gives each Mix project found in [project] that has no module its own, but for those the user left out. */
internal class FoundProjects(private val project: Project) {
    private val seen = project.service<SeenMixProjects>()
    private val created = project.service<CreatedMixProjects>()

    /** Makes the modules of the Mix projects that [atOpen] finds; the folders of those it made. */
    suspend fun makeAtOpen(): List<VirtualFile> = makeAndSave({ atOpen() }) { found, missingFiles, umbrellaApps ->
        make(found, missingFiles, umbrellaApps, changes = null)
    }

    /** Makes the modules of the Mix projects that [changes] make new; the folders of those it made. */
    suspend fun makeNew(changes: FolderChanges): List<VirtualFile> =
        makeAndSave({ findOtpAppsBeside(project, changes.folders, changes.created).ifEmpty { null } }) { found, missingFiles, umbrellaApps ->
            make(found, missingFiles, umbrellaApps, changes)
        }

    /**
     * Does as the user's [answer] says with the Mix projects [offeredWithNoModule] gives, unless they were answered for
     * already; the folders of those it made modules for.
     */
    suspend fun answer(answer: OfferAnswer): List<VirtualFile> {
        val offered = project.getUserData(OFFERED) ?: return emptyList()
        return when (answer) {
            OfferAnswer.ADD_MODULES -> makeAndSave({ atOpen(offered) }) { found, missingFiles, _ -> makeOffered(found, missingFiles, offered) }
            OfferAnswer.LEAVE_AS_THEY_ARE -> emptyList<VirtualFile>().also { endOffer(offered) }
        }
    }

    /**
     * The Mix projects as [project] opens: under its content roots, or, where its modules have none, as in a clone with
     * `modules.xml` and no module files, in its whole folder. Null in a project with no module yet, which is left to what
     * opens it, or with none of those folders on disk. [offered] ones need only a `mix.exs`, as the user was shown them.
     */
    private suspend fun atOpen(offered: List<VirtualFile> = emptyList()): List<OtpApp>? {
        val (modules, urls) = readAction {
            modules() to if (held().haveNoRoots()) listOfNotNull(project.basePath?.let(VfsUtilCore::pathToUrl)) else ProjectRootManager.getInstance(project).contentRootUrls
        }
        if (modules.isEmpty()) return null

        val roots = foldersOnDisk(urls)
        return if (roots.isEmpty()) null else findOtpApps(project, roots, alsoIn = missingModuleFiles().keys, known = offered)
    }

    /**
     * Has [make] make the modules missing at what [scan] finds, and saves them; nothing where it gives null. [make] is given
     * those found, the files [missingModuleFiles] gives, and the folders of each umbrella's apps, and gives the folders it
     * made modules for.
     */
    private suspend fun makeAndSave(
        scan: suspend () -> List<OtpApp>?,
        make: (found: List<OtpApp>, missingFiles: Map<VirtualFile, Set<String>>, umbrellaApps: Map<VirtualFile, Set<VirtualFile>>) -> List<VirtualFile>,
    ): List<VirtualFile> {
        while (true) {
            val found = scan() ?: return emptyList()
            val scanned = whereFound(found)
            val missingFiles = missingModuleFiles()
            val umbrellaApps = readAction { stillThere(found).associate { it.root to Umbrellas.projectFoldersOf(project, it.root) - it.root } }
            // The EDT can wait for a dialog to close, and by then a folder can be where no scan goes, or be marked Excluded.
            val made = withContext(Dispatchers.EDT) {
                if (whereFound(found) == scanned) make(stillThere(found), missingFiles, umbrellaApps) else null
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
     * Makes the modules [scanned] lack; the folders of the Mix projects it changed a module for. What lacks one is read
     * here, in the event that makes them, as an opener, an import or a wizard may have made some meanwhile.
     *
     * As the project opens, [changes] are null: where a project whose list was never seeded has one that isn't in it and has
     * no module at all, which the user may have left out, only those there is a module for are made, and the user is asked
     * ([answer]). Later, only what [changes] make new is made, and where the list was never seeded, the others that lack a
     * module count as left out.
     *
     * [missingFiles] are as [missingModuleFiles] gives them, and [umbrellaApps] the folders of each umbrella's apps.
     */
    @RequiresEdt
    private fun make(scanned: List<OtpApp>, missingFiles: Map<VirtualFile, Set<String>>, umbrellaApps: Map<VirtualFile, Set<VirtualFile>>, changes: FolderChanges?): List<VirtualFile> {
        // A scan can have begun before a New Project did, and the platform can't attach a project that has a module here.
        val found = scanned.filterNot { created.isBeingMade(it.root) }
        val folders = found.map(OtpApp::root)
        val held = held()
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { held.there(missingFiles) }
        val lacking = found.filter { there.at(it.root) != ModuleThere.Elixir }
        val known = seen.heldAmong(lacking.map(OtpApp::root))
        val isSeeded = seen.isSeeded

        // A clone without module files, which has no list of its own yet to say what was left out.
        val isNewClone = changes == null && !isSeeded && held.haveNoRoots()
        if (changes == null && !isSeeded && !isNewClone) {
            val (without, haveOne) = lackingUnlessLeftOut(seen, folders, there).partition { there.at(it) == null }
            if (without.isNotEmpty()) {
                makeWanted(lacking.filter { it.root in haveOne }, there)
                // One whose module the user removes before answering is left out.
                seen.record(folders - without.toSet())
                project.putUserData(OFFERED, folders)
                project.service<ProjectSdkConditions>().request()
                return haveOne
            }
        }

        val offered = project.getUserData(OFFERED).orEmpty()
        val (new, old) = lacking.map(OtpApp::root).partition { folder ->
            changes == null || changes.makeNew(folder, umbrellaApps.filterValues { folder in it }.keys, offered, isSeeded)
        }
        val leftOut = if (isNewClone) emptySet() else there.leftOutAmong(if (isSeeded) known else known + old)
        // An umbrella with an app left out and none with a module is kept as one module, and so are its new apps.
        val inUmbrellasModule = umbrellaApps.values
            .filter { apps -> apps.any(leftOut::contains) && apps.none { there.at(it) != null } }
            .flatMapTo(HashSet()) { it }
        val wanted = lacking.filter { it.root in new && it.root !in leftOut && it.root !in inUmbrellasModule }

        makeWanted(wanted, there)

        if (changes == null) {
            seen.seed(folders)
        } else {
            val haveModule = ReadAction.computeBlocking<Set<VirtualFile>, Throwable> { withElixirModule(project, folders) }
            seen.record(folders.filter { it in haveModule || isSeeded && it in new })
        }
        return wanted.map(OtpApp::root)
    }

    /** Makes the modules that those of [offered] in [found] lack, and ends the offer. */
    @RequiresEdt
    private fun makeOffered(found: List<OtpApp>, missingFiles: Map<VirtualFile, Set<String>>, offered: List<VirtualFile>): List<VirtualFile> {
        val there = ReadAction.computeBlocking<ModulesThere, Throwable> { held().there(missingFiles) }
        val lacking = lackingUnlessLeftOut(seen, offered, there).toSet()
        val wanted = found.filter { it.root in lacking }
        val around = modulesHolding(wanted.map(OtpApp::root))

        makeWanted(wanted, there)
        val mixProjects = offered.filter(::isStillMixProject) + found.map(OtpApp::root)
        if (!isSmallIde) takeFacetOff(around - modulesHolding(mixProjects))
        endOffer(offered)
        return wanted.map(OtpApp::root)
    }

    /** The modules [folders] are in, Excluded or not. */
    private fun modulesHolding(folders: List<VirtualFile>): Set<Module> = ReadAction.computeBlocking<Set<Module>, Throwable> {
        val index = ProjectFileIndex.getInstance(project)
        folders.mapNotNullTo(HashSet()) { index.getModuleForFile(it, false) }
    }

    /** Takes the Elixir facet off those of [modules] that aren't Elixir modules by their type. */
    @RequiresEdt
    private fun takeFacetOff(modules: Set<Module>) {
        val facets = modules.filterNot(Module::isElixirModuleType).mapNotNull { FacetManager.getInstance(it).getFacetByType(Facet.ID) }
        // An empty write action still waits for every reader.
        if (facets.isNotEmpty()) WriteAction.run<Throwable> { facets.forEach(FacetUtil::deleteFacet) }
    }

    /** Lists [offered] as seen, so that those with no module are left out from now on. */
    private fun endOffer(offered: List<VirtualFile>) {
        // One created where a deleted one was is new.
        seen.seed(offered.filter(VirtualFile::isValid))
        project.putUserData(OFFERED, null)
        project.service<ProjectSdkConditions>().request()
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

/** What the user answers about the Mix projects [offeredWithNoModule] gives. */
internal enum class OfferAnswer { ADD_MODULES, LEAVE_AS_THEY_ARE }

/**
 * What the scan at open found in a project whose list of seen Mix projects was never seeded and that lacks a module, until
 * the user answers about those. In a session none is added.
 */
private val OFFERED = Key.create<List<VirtualFile>>("org.elixir_lang.mix.project.found.offered")

/** The Mix projects in [project] that have no module and that the user is yet to answer for ([FoundProjects.answer]). */
@RequiresReadLock
internal fun offeredWithNoModule(project: Project): List<VirtualFile> {
    val offered = project.getUserData(OFFERED) ?: return emptyList()
    val there = HeldModules(ModuleManager.getInstance(project).modules.toList()).there(missingFiles = emptyMap())
    return lackingUnlessLeftOut(project.service(), offered, there)
}

/** Those of [folders] that hold a Mix project and have no Elixir module [there], but for those left out, as [seen] lists them. */
private fun lackingUnlessLeftOut(seen: SeenMixProjects, folders: List<VirtualFile>, there: ModulesThere): List<VirtualFile> {
    val lacking = folders.filter { isStillMixProject(it) && there.at(it) != ModuleThere.Elixir }
    return lacking - there.leftOutAmong(seen.heldAmong(lacking))
}

/** Those of [folders], whose Mix projects have no Elixir module, that the user left out: not one whose module only lacks its file. */
private fun ModulesThere.leftOutAmong(folders: Set<VirtualFile>): Set<VirtualFile> = folders.filterTo(HashSet()) { at(it) !is ModuleThere.Empty }

/** Whether [url] is that of a file on disk, where a module's file can be. */
internal fun isOnDisk(url: String): Boolean = VirtualFileManager.extractProtocol(url) == LocalFileSystem.PROTOCOL

/** The folder [this] project is in. `guessProjectDir` gives its first content root, which may be another. */
internal fun Project.folder(): VirtualFile? = basePath?.let(LocalFileSystem.getInstance()::findFileByPath)

/** When [FoundProjects] last made or changed a module. */
private val MADE_AT = Key.create<ComparableTimeMark>("org.elixir_lang.mix.project.found.madeAt")

/** The one of [modules] that [FoundProjects] made or changed last since the project opened, the first of those changed together; null where it changed none. */
internal fun newestMade(modules: List<Module>): Module? =
    modules.mapNotNull { module -> module.getUserData(MADE_AT)?.let { module to it } }.maxByOrNull { it.second }?.first
