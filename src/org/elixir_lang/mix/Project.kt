package org.elixir_lang.mix

import com.intellij.configurationStore.saveSettings
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.ide.projectView.impl.ProjectRootsUtil
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileTypes.FileTypeRegistry
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.coroutineToIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.NewVirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.elixir_lang.Facet
import org.elixir_lang.isElixirModule
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.elixir_lang.mix.project.canonicalFolderMarks
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.project.found.folder
import org.elixir_lang.mix.project.found.takeFoldersOffModulesAround
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.SyncRequest
import org.elixir_lang.module.onceInProject
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.validContentRoots
import org.elixir_lang.validRoots
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable

/** The plugin's saves of a project, one at a time: the platform lets two write the same file at once, which fails on Windows. */
@Service(Service.Level.PROJECT)
private class Saving {
    val mutex = Mutex()
}

object Project {
    const val MIX_EXS = "mix.exs"
    // Qualified because an explicit import outranks a declaration in the same file: the bare name
    // resolves to the imported com.intellij.openapi.project.Project.
    private val LOG = Logger.getInstance(org.elixir_lang.mix.Project::class.java)

    /**
     * [findOtpApps] off the EDT. The indicator `coroutineToIndicator` installs is backed by the calling coroutine's Job,
     * so cancelling it, as a cancelled project open does, cancels the scan.
     */
    suspend fun findOtpApps(project: Project, root: VirtualFile): List<OtpApp> =
        withContext(Dispatchers.IO) { coroutineToIndicator { indicator -> findOtpApps(project, root, indicator) } }

    /**
     * The Mix projects at and under [root] that [ScanRule] lets through, in the open [project], or null before there is one.
     * [root] and [known] folders need only a `mix.exs` to be one ([projectsAmong]).
     */
    fun findOtpApps(project: Project?, root: VirtualFile, indicator: ProgressIndicator, known: Collection<VirtualFile> = emptyList()): List<OtpApp> {
        refreshMixFolders(listOf(root), goingDown = true)

        val elixirRoots = project?.let(::elixirContentRoots).orEmpty()
        return otpAppsIn(project, walk(ScanRule(project, root, elixirRoots), indicator), elixirRoots, known + root)
    }

    /**
     * The Mix projects at and under each of the open [project]'s [roots], outermost first, leaving out a root an earlier
     * one's scan went into, and those in the folders [alsoIn] that a scan of the project's folder, or else of the folder
     * holding each, would go into. All of these folders, and [known] ones, need only a `mix.exs` to be one ([projectsAmong]).
     */
    suspend fun findOtpApps(
        project: Project,
        roots: Collection<VirtualFile>,
        alsoIn: Collection<VirtualFile>,
        known: Collection<VirtualFile> = emptyList(),
    ): List<OtpApp> =
        withContext(Dispatchers.IO) {
            coroutineToIndicator { indicator ->
                val elixirRoots = elixirContentRoots(project)
                val refresh = { level: List<VirtualFile> -> refreshMixFolders(level, goingDown = false) }
                val entered = walkEach(project, roots, elixirRoots, indicator, refresh)

                val projectFolder = project.folder()
                val alsoInByRoot = alsoIn.filter { it !in entered }.groupBy { folder ->
                    projectFolder?.takeIf { VfsUtilCore.isAncestor(it, folder, false) } ?: folder.parent ?: folder
                }
                for ((root, folders) in alsoInByRoot) {
                    entered += walk(ScanRule(project, root, elixirRoots), indicator, refresh, onTheWay(root, folders)::contains)
                        .filter { it in folders && !isInDepsOfProjectAbove(it, projectFolder) }
                }

                otpAppsIn(project, entered, elixirRoots, known + roots + alsoIn)
            }
        }

    /**
     * Those of [folders] that a scan of the content root holding each goes into, in the open [project]. A content root is one
     * itself, whatever its name.
     */
    suspend fun foldersScanned(project: Project, folders: Collection<VirtualFile>): Set<VirtualFile> =
        if (folders.isEmpty()) emptySet() else withContext(Dispatchers.IO) {
            coroutineToIndicator { indicator ->
                val elixirRoots = elixirContentRoots(project)
                byContentRoot(project, folders).flatMapTo(HashSet()) { (root, inRoot) ->
                    walk(ScanRule(project, root, elixirRoots), indicator, among = onTheWay(root, inRoot)::contains).filter(inRoot::contains)
                }
            }
        }

    /**
     * The Mix projects in the content roots that hold [changed] folders with a Mix project at or below them, none where no
     * content root does. The folders at and below [created] ones are read again from disk first, as they may be only half
     * written when the VFS first sees them.
     */
    suspend fun findOtpAppsBeside(project: Project, changed: Set<VirtualFile>, created: Set<VirtualFile>): List<OtpApp> =
        withContext(Dispatchers.IO) {
            coroutineToIndicator { indicator ->
                val elixirRoots = elixirContentRoots(project)
                val rootsWithProjects = byContentRoot(project, changed).filter { (root, inRoot) ->
                    val onTheWay = onTheWay(root, inRoot)
                    val refreshCreated = { level: List<VirtualFile> ->
                        refreshMixFolders(level.filter { VfsUtilCore.isUnder(it, created) }, goingDown = false)
                    }
                    walk(ScanRule(project, root, elixirRoots), indicator, refreshCreated) { it in onTheWay || VfsUtilCore.isUnder(it, inRoot) }
                        .any { VfsUtilCore.isUnder(it, inRoot) && isMixProject(it) }
                }.keys
                otpAppsIn(project, walkEach(project, rootsWithProjects, elixirRoots, indicator), elixirRoots)
            }
        }

    /** The valid ones of [folders] in each content root of [project], the innermost where one is in another. */
    private fun byContentRoot(project: Project, folders: Collection<VirtualFile>): Map<VirtualFile, Set<VirtualFile>> =
        ReadAction.nonBlocking(Callable {
            val index = ProjectFileIndex.getInstance(project)
            folders.filter(VirtualFile::isValid).mapNotNull { folder -> index.getContentRootForFile(folder, false)?.let { it to folder } }
        }).executeSynchronously().groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

    /** [folders] and those above them, up to [root]. */
    private fun onTheWay(root: VirtualFile, folders: Collection<VirtualFile>): Set<VirtualFile> =
        folders.flatMapTo(HashSet()) { generateSequence(it, VirtualFile::getParent).takeWhile { above -> above != root } }

    /**
     * Reads [folders] again from disk, and, [goingDown], every folder below them that the VFS holds: which files each has,
     * and its `mix.exs`. It leaves out module files and `.idea`: one the platform is writing as it saves the project would
     * be taken for a change made outside the IDE and read back over the modules, losing what isn't saved yet. The platform
     * lists any folder it is given, so it is given none that is still there.
     *
     * Blocks, so it must not be called under a read or write lock.
     */
    private fun refreshMixFolders(folders: Collection<VirtualFile>, goingDown: Boolean) {
        val refreshed = mutableListOf<VirtualFile>()
        var level = folders.toList()

        while (level.isNotEmpty()) {
            val new = mutableListOf<Path>()
            level = level.flatMap { folder ->
                ProgressManager.checkCanceled()
                val path = folder.fileSystem.getNioPath(folder) ?: return@flatMap emptyList()
                if (!goingDown) folder.children
                // Read before the names below are looked up, which adds what it finds.
                val held = (folder as? NewVirtualFile)?.cachedChildren.orEmpty().filterNot { isModuleFileOrIdea(it.name) }
                val names = path.toFile().list()?.toSet()
                if (names == null) {
                    if (!Files.isDirectory(path)) refreshed += folder.also(::markDirty)
                    return@flatMap emptyList()
                }

                val (there, gone) = held.partition { it.name in names }
                val heldNames = there.mapTo(HashSet(), VirtualFile::getName)
                names.filter { it !in heldNames && !isModuleFileOrIdea(it) && folder.findChild(it) == null }.mapTo(new, path::resolve)
                gone.forEach(::markDirty)
                val (heldFolders, heldFiles) = there.partition(VirtualFile::isDirectory)
                heldFiles.find { it.name == MIX_EXS }?.let(::markDirty)
                refreshed += gone + heldFiles

                if (goingDown) heldFolders.filterNot(VirtualFile::isRecursiveOrCircularSymlink) else emptyList()
            }
            if (new.isNotEmpty()) LocalFileSystem.getInstance().refreshNioFiles(new, false, true, null)
        }

        // Recursive, as a refresh that isn't marks every file it is given, and so reads each again.
        if (refreshed.isNotEmpty()) LocalFileSystem.getInstance().refreshFiles(refreshed, false, true, null)
    }

    private fun isModuleFileOrIdea(name: String): Boolean = name.endsWith(".iml") || name == Project.DIRECTORY_STORE_FOLDER

    private fun markDirty(file: VirtualFile) = VfsUtil.markDirty(false, false, file)

    /**
     * The root of [rule] and the folders under it that [rule] lets a scan into, only those that are [among], a level at a
     * time, each given to [before] first.
     */
    private fun walk(
        rule: ScanRule,
        indicator: ProgressIndicator,
        before: (List<VirtualFile>) -> Unit = {},
        among: (VirtualFile) -> Boolean = { true },
    ): List<VirtualFile> {
        val entered = mutableListOf<VirtualFile>()
        var level = listOf(rule.root)

        while (level.isNotEmpty()) {
            before(level)
            entered += level
            level = level.flatMap { folder ->
                LOG.debug("visiting $folder")
                indicator.checkCanceled()
                indicator.text2 = folder.path

                rule.enter(folder)
                folder.children.filter { among(it) && it.isDirectory && !rule.skips(it) && !it.isRecursiveOrCircularSymlink }
            }
        }

        return entered
    }

    /** The folders a [walk] of each of [roots] goes into, outermost root first, leaving out a root an earlier one's went into. */
    private fun walkEach(
        project: Project,
        roots: Collection<VirtualFile>,
        elixirRoots: Set<VirtualFile>,
        indicator: ProgressIndicator,
        before: (List<VirtualFile>) -> Unit = {},
    ): MutableSet<VirtualFile> {
        val entered = LinkedHashSet<VirtualFile>()
        for (root in roots.sortedBy { it.path.length }) {
            if (root !in entered) entered += walk(ScanRule(project, root, elixirRoots), indicator, before)
        }
        return entered
    }

    /**
     * The Mix projects in [folders], without the fetched dependencies among them and with only those [projectsAmong] them
     * gives, where the content roots of [project]'s modules are [known] too, by name. One that links lead to as well
     * is given once: at the one of [elixirRoots] that is its module's, or else at another module's content root, or else at
     * its real path, or else at the first path found.
     */
    private fun otpAppsIn(
        project: Project?,
        folders: Collection<VirtualFile>,
        elixirRoots: Set<VirtualFile>,
        known: Collection<VirtualFile> = emptyList(),
    ): List<OtpApp> {
        val moduleRoots = project?.let { ReadAction.nonBlocking(Callable { it.validContentRoots().toSet() }).executeSynchronously() }.orEmpty()
        val foundOtpApps = folders.mapNotNull(::createImportedOtpApp)
        val kept = Umbrellas.keptProjects(foundOtpApps.associate { it.root to Umbrellas.ownDepsPathsOf(it.root) })
        val projects = projectsAmong(project, kept, moduleRoots + known)

        // The path is chosen before the fetched dependencies go: one dropped at its own path would come back at another.
        return foundOtpApps
            .sortedWith(compareBy({ it.root !in elixirRoots }, { it.root !in moduleRoots }, { it.root.path != it.root.canonicalPath }))
            .distinctBy { it.root.canonicalPath }
            .filter { it.root in kept && it.root.canonicalPath in projects }
            .sortedWith(byName<OtpApp> { it.name }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.root.path })
    }

    /**
     * The real paths of those of [folders], each holding a `mix.exs`, that are more than a fixture or a template of a Mix
     * project: the [known] ones, those that hold what a project does ([holdsProjectsFiles]), and the apps of any umbrella
     * among these, through umbrellas that are apps.
     */
    private fun projectsAmong(project: Project?, folders: Collection<VirtualFile>, known: Collection<VirtualFile>): Set<String> {
        val knownPaths = known.mapTo(HashSet()) { it.canonicalPath }
        val (projects, others) = folders.partition { it.canonicalPath in knownPaths || holdsProjectsFiles(it) }
        val paths = projects.mapNotNullTo(HashSet()) { it.canonicalPath }
        if (others.isNotEmpty()) {
            paths += ReadAction.nonBlocking(Callable {
                Umbrellas.projectFoldersOf(project, projects).mapNotNull { it.canonicalPath }
            }).executeSynchronously()
        }
        return paths
    }

    /** Whether [folder] holds both a file and a folder that [isPartOfAProject]. */
    private fun holdsProjectsFiles(folder: VirtualFile): Boolean {
        val (folders, files) = folder.children.filter(::isPartOfAProject).partition(VirtualFile::isDirectory)
        return folders.isNotEmpty() && files.isNotEmpty()
    }

    /**
     * Whether [file], beside a `mix.exs`, is a folder where a project's code or an umbrella's apps go, or a file that
     * `mix new` or Mix writes there, and a fixture's seldom has.
     */
    internal fun isPartOfAProject(file: VirtualFile): Boolean {
        val name = file.name
        return if (file.isDirectory) name == "lib" || name == "apps"
        else name == ".formatter.exs" || name == ".gitignore" || name == "mix.lock" || name.startsWith("README", ignoreCase = true)
    }

    /**
     * Computes unique IntelliJ module names for a list of OTP apps, disambiguating when
     * multiple apps share the same name (e.g., umbrella root and child app both named "emqx").
     *
     * Apps with unique names keep their original name. For collisions, the app at [projectRoot]
     * keeps its name and others get a suffix derived from their relative path.
     */
    fun moduleNameForOtpApps(otpApps: List<OtpApp>, projectRoot: VirtualFile? = null): Map<OtpApp, String> {
        val result = mutableMapOf<OtpApp, String>()
        val sameName = otpApps.groupBy { it.name.lowercase() }

        for ((_, apps) in sameName) {
            if (apps.size == 1) {
                result[apps.first()] = apps.first().name
            } else {
                for (app in apps) {
                    val isRoot = projectRoot != null && app.root.path == projectRoot.path
                    result[app] = if (isRoot) app.name else pathName(app, projectRoot)
                }
            }
        }

        return result
    }

    /** [app]'s name suffixed with its path from [projectRoot], or with its folder's name when that path is empty or unknown. */
    private fun pathName(app: OtpApp, projectRoot: VirtualFile?): String {
        val relativePath = projectRoot?.let { app.root.path.removePrefix(it.path).trimStart('/').replace('/', '-') }
        return "${app.name}-${if (relativePath.isNullOrEmpty()) app.root.name else relativePath}"
    }

    /**
     * The modules of [otpApps], each created in the [ModuleShape] of this IDE, in [handedModuleModel] or else the
     * project's, where a module rooted at the app under its name or path name is reused. A handed model is left to its
     * caller to commit, as Project Structure commits its own on OK, and gains modules alone, so dropping it undoes
     * them all; the project's is committed here, and each new module takes its folders off the modules around it. Each
     * module gets the Elixir facet where its type takes one, one new in a handed model into that model, and a reused one
     * that takes it gets its Mix folders marked too.
     * The apps' Mix dependency libraries are synced once their model commits. An app of [replacing] is made in place of
     * the module there, under its name and in its file. An app that isn't [stillThere] gets none.
     */
    @RequiresEdt
    fun createModulesForOtpApps(
        project: Project,
        otpApps: List<OtpApp>,
        handedModuleModel: ModifiableModuleModel?,
        projectRoot: VirtualFile?,
        replacing: Map<OtpApp, Module> = emptyMap(),
    ): List<Module> {
        val apps = stillThere(otpApps)
        if (apps.isEmpty()) return emptyList()

        val moduleModel = handedModuleModel ?: ModuleManager.getInstance(project).getModifiableModel()
        val moduleNames = moduleNameForOtpApps(otpApps, projectRoot)
        val importedRoots = apps.map(OtpApp::root)
        val (modules, rootModels) = apps
            .map { app ->
                replacing[app]?.let { replaceModule(app, it, moduleModel, importedRoots) }
                    ?: createModuleForOtpApp(app, moduleModel, reuses = handedModuleModel == null, moduleNames.getValue(app), projectRoot, importedRoots)
            }
            .unzip()

        WriteAction.run<Throwable> {
            for (rootModel in rootModels.filterNotNull()) {
                rootModel.commit()
            }

            if (handedModuleModel == null) {
                moduleModel.commit()
            }

            // A new module's root model already marked its folders; a reused one is marked as it converts.
            for ((index, module) in modules.withIndex()) {
                if (rootModels[index] == null) makeElixirModule(module, listOf(apps[index].root), importedRoots) else addElixirFacet(module)
            }

            if (handedModuleModel == null) {
                takeFoldersOffModulesAround(project, modules.indices.filter { rootModels[it] != null }.associate { apps[it].root to modules[it] })
            }
        }
        syncDepsOnceAdded(project, modules)

        return modules
    }

    /**
     * Saves [project] once its modules are made or changed. Until then a close that cancels a running autosave, or the
     * platform reading a module file again, loses their unsaved changes. It isn't left to the platform's queue
     * (`SaveAndSyncHandler`), which takes no project's save while a save of every project waits in it. Never awaited under
     * a modal progress in a project already open: the save it waits its turn behind may need the EDT.
     */
    suspend fun saveModules(project: Project) {
        project.service<Saving>().mutex.withLock { saveSettings(project, forceSavingAllSettings = true) }
    }

    /** Syncs the Mix dependency libraries once [modules] are in [project], as [onceInProject] waits for them. */
    fun syncDepsOnceAdded(project: Project, modules: List<Module>) =
        onceInProject(project, modules) { project.service<MixDepsSyncService>().enqueue(SyncRequest.All) }

    /**
     * Gives [module] the Elixir facet when its module type takes one and it has none, and then marks the Mix folders of
     * its [roots] in it, beside the [importedRoots] the same import makes modules for; whether it did.
     */
    @RequiresWriteLock
    internal fun makeElixirModule(module: Module, roots: Collection<VirtualFile>, importedRoots: Collection<VirtualFile>): Boolean {
        if (!addElixirFacet(module)) return false
        ModuleRootModificationUtil.updateModel(module) { model -> roots.forEach { addFolders(model, it, importedRoots) } }
        return true
    }

    /** Adds the Elixir facet to [module] when its module type takes one and it has none; whether it added it. */
    @RequiresWriteLock
    private fun addElixirFacet(module: Module): Boolean {
        val type = FacetType.findInstance(org.elixir_lang.facet.Type::class.java)

        val adds = type.isSuitableModuleType(ModuleType.get(module)) && FacetManager.getInstance(module).getFacetByType(Facet.ID) == null
        if (adds) FacetUtil.addFacet(module, type)
        return adds
    }

    /**
     * [otpApp]'s module. It takes the first of [moduleName], its [pathName], then that suffixed `-2`, `-3`, ... that is free or, where it
     * [reuses], names a module rooted at the app, which is then reused: any other module of the name, such as the one the
     * platform names after the opened folder, passes it on.
     */
    @RequiresEdt
    private fun createModuleForOtpApp(
        otpApp: OtpApp,
        moduleModel: ModifiableModuleModel,
        reuses: Boolean,
        moduleName: String,
        projectRoot: VirtualFile?,
        importedRoots: Collection<VirtualFile>,
    ): Pair<Module, ModifiableRootModel?> {
        val pathName = pathName(otpApp, projectRoot)
        val names = sequenceOf(moduleName, pathName) + generateSequence(2) { it + 1 }.map { "$pathName-$it" }

        return names.firstNotNullOf { name ->
            val named = moduleModel.findModuleByName(name)
            when {
                named == null ->
                    newModuleForOtpApp(otpApp, moduleModel, "${otpApp.root.canonicalPath}${File.separator}/$name.iml", importedRoots)
                reuses && otpApp.root in ModuleRootManager.getInstance(named).contentRoots -> named to null
                else -> null
            }
        }
    }

    /** [otpApp]'s new module, under [replaced]'s name and in its file. */
    @RequiresEdt
    private fun replaceModule(
        otpApp: OtpApp,
        replaced: Module,
        moduleModel: ModifiableModuleModel,
        importedRoots: Collection<VirtualFile>,
    ): Pair<Module, ModifiableRootModel> {
        val file = moduleFilePath(replaced)
        moduleModel.disposeModule(replaced)
        return newModuleForOtpApp(otpApp, moduleModel, file, importedRoots)
    }

    /** The path of [module]'s file, whether or not it is on disk. */
    internal fun moduleFilePath(module: Module): String = "${ModuleUtilCore.getModuleDirPath(module)}/${module.name}.iml"

    /** [otpApp]'s new module in [file], imported beside the apps at [importedRoots]. */
    @RequiresEdt
    private fun newModuleForOtpApp(
        otpApp: OtpApp,
        moduleModel: ModifiableModuleModel,
        file: String,
        importedRoots: Collection<VirtualFile>,
    ): Pair<Module, ModifiableRootModel> {
        val shape = ModuleShape.getInstance()
        val module = moduleModel.newModule(file, shape.moduleTypeId())

        return module to ReadAction.computeBlocking<ModifiableRootModel, Throwable> {
            ModuleRootManager.getInstance(module).modifiableModel.also {
                addFolders(it, otpApp.root, importedRoots)
                // Mix builds no beams for an umbrella itself.
                val ownsBeams = !Umbrellas.isUmbrella(module.project, otpApp.root)
                shape.buildOutput(it, Umbrellas.buildPathOf(module.project, otpApp.root), otpApp.name, ownsBeams)
            }
        }
    }

    /**
     * Marks [root]'s Mix folders in its content entry, but for those it marks already, as
     * [ProjectModuleSetupValidator.foldersToMark] reads them over the project's content roots and the [importedRoots] an
     * import is making modules for, which aren't in it yet.
     */
    @RequiresReadLock
    fun addFolders(modifiableRootModel: ModifiableRootModel, root: VirtualFile, importedRoots: Collection<VirtualFile> = emptyList()) {
        ModuleShape.getInstance().includeOutput(modifiableRootModel)

        val content = modifiableRootModel.addContentEntry(root)
        val actualMarks = ProjectModuleSetupValidator.actualMarks(content)
        val contentRootUrls = ProjectRootManager.getInstance(modifiableRootModel.project).contentRootUrls +
            importedRoots.map(VirtualFile::getUrl)

        // An umbrella's apps get their own modules, which aren't in the project yet to be left out.
        val folders = ProjectModuleSetupValidator.foldersToMark(
            modifiableRootModel.project, root, contentRootUrls, actualMarks, umbrellaApps = false, marksStay = true,
        )
        for ((url, _, folderMark) in folders) {
            ProgressManager.checkCanceled()
            when (folderMark) {
                FolderMark.SOURCES -> content.addSourceFolder(url, false)
                FolderMark.TEST_SOURCES -> content.addSourceFolder(url, true)
                FolderMark.EXCLUDED -> content.addExcludeFolder(url)
            }
        }
    }

    /**
     * Refreshes the apps of each umbrella among the folders Mix reads for the projects at [roots]
     * ([Umbrellas.umbrellasOf]) as [refreshUmbrellaSubApps] does, until no more are found: an umbrella that is an app is
     * only found once the apps folder holding it is refreshed. Blocks, so it must not be called under a read or write lock.
     */
    fun refreshUmbrellaApps(project: Project, roots: Collection<VirtualFile>) {
        val refreshed = mutableSetOf<VirtualFile>()
        while (true) {
            val umbrellas = ReadAction.nonBlocking(Callable {
                roots.validRoots().flatMap { Umbrellas.umbrellasOf(project, it).entries }.associate { it.toPair() }
            }).executeSynchronously()
                .filterKeys { it !in refreshed }
            if (umbrellas.isEmpty()) return
            refreshed += umbrellas.keys
            umbrellas.forEach { (umbrella, appsPath) -> refreshUmbrellaSubApps(umbrella, appsPath) }
        }
    }

    /**
     * Refreshes the umbrella sub-app directories so their `mix.exs` is visible to
     * [VirtualFile.findChild].
     *
     * `mix new` writes a sub-app from an external process, so VFS can hold a child list for it
     * containing only the entries the IDE itself touched - no `mix.exs` - and `findChild` answers
     * from that list without going to disk. [findOtpApps] avoids this by refreshing its own root
     * before scanning; the folder-mark scans need the same.
     *
     * Looks the folder the umbrella's `apps_path:` names up on disk when the VFS doesn't hold it, so one written the same
     * way is found, then refreshes it and its immediate sub-directories, rather than going down, so the cost stays bounded
     * on umbrellas whose children carry `deps/` and `_build/`. A sub-app that appears after that folder was last
     * refreshed is therefore picked up on the following scan.
     *
     * Blocks until the refresh completes, so it must not be called under a read or write lock - a
     * synchronous refresh is not permitted inside one. [appsPath] is the path of the umbrella at [root]'s apps folder.
     */
    private fun refreshUmbrellaSubApps(root: VirtualFile, appsPath: String) {
        val appsDir = root.fileSystem.refreshAndFindFileByPath(appsPath) ?: return

        refreshMixFolders(listOf(appsDir) + appsDir.children.filter(VirtualFile::isDirectory), goingDown = false)
    }

    private fun createImportedOtpApp(appRoot: VirtualFile): OtpApp? = findMixExs(appRoot)?.let { OtpApp(appRoot, it) }

    private fun findMixExs(directory: VirtualFile): VirtualFile? =
        try {
            directory.findChild(MIX_EXS)
        } catch (_: EOFException) {
            null
        }

    internal fun isMixProject(directory: VirtualFile?): Boolean = directory?.let(::findMixExs) != null

    /** Those of [otpApps], found by an earlier scan, that are still Mix projects: a folder or its `mix.exs` may have gone since. */
    internal fun stillThere(otpApps: List<OtpApp>): List<OtpApp> = otpApps.filter { isStillMixProject(it.root) }

    /** Whether [folder], found by an earlier scan, still holds a Mix project. */
    internal fun isStillMixProject(folder: VirtualFile): Boolean = folder.isValid && isMixProject(folder)

    /** Whether [folder] is in the deps folder of a Mix project above it, and below [top] where that holds it. */
    private fun isInDepsOfProjectAbove(folder: VirtualFile, top: VirtualFile? = null): Boolean =
        generateSequence(folder, VirtualFile::getParent).takeWhile { it != top }.drop(1).filter(::isMixProject)
            .any { above -> Umbrellas.ownDepsPathsOf(above).any { Umbrellas.isAtOrUnder(folder.path, it) } }

    /** The content roots of [project]'s Elixir modules. */
    private fun elixirContentRoots(project: Project): Set<VirtualFile> =
        ReadAction.nonBlocking(
            Callable { ModuleManager.getInstance(project).modules.filter { it.isElixirModule() }.flatMapTo(HashSet()) { it.validContentRoots() } },
        ).executeSynchronously()

    /**
     * Which folders under [root] hold no Mix project of their own, so a scan stops at them. [root] itself is never asked
     * about, whatever its name. Tell it each folder the scan goes into with [enter], from [root] down, before asking of
     * the folders in it.
     */
    private class ScanRule(private val project: Project?, val root: VirtualFile, private val elixirRoots: Set<VirtualFile>) {
        private val rootDepsKeys = HashSet<String>()
        private val isRootExcluded: Boolean = project != null && inIndex(project) { it.isExcluded(root) }
        private val toBeMarkedKeys = HashSet<String>()
        private val coveredPaths = (elixirRoots + root).mapNotNullTo(HashSet(), VirtualFile::getCanonicalPath)

        /**
         * Notes the folders the Mix project in [folder], if any, will mark once it has an Elixir module, and those holding
         * [root]'s own deps, which hold no app of it.
         */
        fun enter(folder: VirtualFile) {
            if (folder == root) Umbrellas.ownDepsPathsOf(root).mapTo(rootDepsKeys, Umbrellas::folderKey)
            if (folder.`is`(VFileProperty.SYMLINK)) folder.canonicalPath?.let(coveredPaths::add)
            if (folder in elixirRoots) return
            val mixExs = findMixExs(folder) ?: return
            canonicalFolderMarks(mixExs).mapTo(toBeMarkedKeys) { Umbrellas.folderKey("${folder.path}/${it.relativePath}") }
        }

        fun skips(folder: VirtualFile): Boolean {
            val key = Umbrellas.folderKey(folder.path)
            return isHidden(folder) || isNamedAsHoldingNone(folder) ||
                key in rootDepsKeys || key in toBeMarkedKeys || FileTypeRegistry.getInstance().isFileIgnored(folder) ||
                (project != null && inIndex(project) { isMarked(project, it, folder) }) ||
                // Last, as it may read a link's target from disk.
                isLinkToNone(folder)
        }

        /** A hidden directory holds tooling state, such as `.claude/worktrees/` checkouts, never an app of the scanned root. */
        private fun isHidden(directory: VirtualFile): Boolean = directory.name.startsWith(".")

        /** Whether [directory] links into one of [coveredPaths], where the folder is judged by its own path, or to a fetched dependency. */
        private fun isLinkToNone(directory: VirtualFile): Boolean = directory.`is`(VFileProperty.SYMLINK) &&
            directory.canonicalPath?.let { target ->
                coveredPaths.any { Umbrellas.isAtOrUnder(target, it) } ||
                    directory.fileSystem.refreshAndFindFileByPath(target)?.let(::isInDepsOfProjectAbove) == true
            } == true

        private fun isNamedAsHoldingNone(directory: VirtualFile): Boolean {
            val parent = directory.parent

            return when (directory.name) {
                "assets", "config", "tests", Umbrellas.DEPS, "_build" -> parent == root || isMixProject(parent)
                // Its `mix.exs` files are the templates of the project's generators.
                "priv" -> isMixProject(parent)
                else -> false
            }
        }

        private fun isMarked(project: Project, index: ProjectFileIndex, folder: VirtualFile): Boolean =
            ProjectRootsUtil.isModuleSourceRoot(folder, project) || !isRootExcluded && index.isExcluded(folder)

        private fun inIndex(project: Project, answer: (ProjectFileIndex) -> Boolean): Boolean =
            ReadAction.nonBlocking(Callable { answer(ProjectFileIndex.getInstance(project)) }).executeSynchronously()
    }
}
