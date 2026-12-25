package org.elixir_lang.mix

import com.intellij.configurationStore.saveSettings
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.coroutineToIndicator
import com.intellij.openapi.project.ModuleListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileVisitor
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.Facet
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.SyncRequest
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.util.ElixirCoroutineService
import org.elixir_lang.validRoots
import java.io.EOFException
import java.io.File
import java.util.concurrent.Callable

object Project {
    const val MIX_EXS = "mix.exs"
    // Qualified because an explicit import outranks a declaration in the same file: the bare name
    // resolves to the imported com.intellij.openapi.project.Project.
    private val LOG = Logger.getInstance(org.elixir_lang.mix.Project::class.java)

    /**
     * [findOtpApps] off the EDT. The indicator `coroutineToIndicator` installs is backed by the calling coroutine's Job,
     * so cancelling it, as a cancelled project open does, cancels the scan.
     */
    suspend fun findOtpApps(root: VirtualFile): List<OtpApp> =
        withContext(Dispatchers.IO) { coroutineToIndicator { indicator -> findOtpApps(root, indicator) } }

    fun findOtpApps(root: VirtualFile, indicator: ProgressIndicator): List<OtpApp> {
        val foundOtpApps = mutableSetOf<OtpApp>()
        // synchronous and recursive
        root.refresh(false, true)

        // The folders holding the root's own deps, which hold no app of it.
        val rootDepsKeys = Umbrellas.ownDepsPathsOf(root).mapTo(HashSet(), Umbrellas::folderKey)

        VfsUtilCore.visitChildrenRecursively(root, object : VirtualFileVisitor<Any>() {
            override fun visitFile(file: VirtualFile): Boolean {
                LOG.debug("visiting $file")
                indicator.checkCanceled()

                if (file.isDirectory) {
                    indicator.text2 = file.path

                    // The scanned root is never skipped, whatever its name.
                    if (file != root && (isHidden(file) || isAssetsOrBuildOrConfigOrDepsOrTestsDirectory(root, file) || Umbrellas.folderKey(file.path) in rootDepsKeys)) {
                        return false
                    }
                }

                createImportedOtpApp(file)?.let(foundOtpApps::add)

                return true
            }
        })

        val kept = Umbrellas.keptProjects(foundOtpApps.associate { it.root to Umbrellas.ownDepsPathsOf(it.root) })

        return foundOtpApps
            .filter { it.root in kept }
            .sortedWith(byName<OtpApp> { it.name }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.root.path })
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
     * The modules of [otpApps], in [handedModuleModel] or else the project's: a module rooted at the app under its name
     * or path name is reused, and each other app with no module file of its own is created in the [ModuleShape] of this
     * IDE. A handed model is left to its caller to commit, as Project Structure commits its own on OK;
     * the project's is committed here. Each module gets the Elixir facet where its type takes one, one new in a handed
     * model into that model, and a reused one that takes it gets its Mix folders marked too.
     * The apps' Mix dependency libraries are synced once their model commits.
     */
    @RequiresEdt
    fun createModulesForOtpApps(
        project: Project,
        otpApps: List<OtpApp>,
        handedModuleModel: ModifiableModuleModel?,
        projectRoot: VirtualFile?
    ): List<Module> =
        if (otpApps.isNotEmpty()) {
            val moduleModel = handedModuleModel ?: ModuleManager.getInstance(project).getModifiableModel()
            val moduleNames = moduleNameForOtpApps(otpApps, projectRoot)
            val importedRoots = otpApps.map(OtpApp::root)
            val (modules, rootModels) = otpApps
                .map { createModuleForOtpApp(it, moduleModel, moduleNames.getValue(it), projectRoot, importedRoots) }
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
                    if (rootModels[index] == null) makeElixirModule(module, otpApps[index].root, importedRoots) else addElixirFacet(module)
                }
            }
            syncDepsOnceAdded(project, modules)

            modules
        } else {
            emptyList()
        }

    /**
     * Saves [project] once its modules are made or changed as it opens. Until then a close that cancels a running
     * autosave loses their unsaved changes, and with them the module files.
     */
    suspend fun saveModules(project: Project) {
        saveSettings(project, forceSavingAllSettings = true)
    }

    /**
     * Syncs the Mix dependency libraries once [modules] are in [project]: at once when they all are, and otherwise once
     * any of them is added, as the module model holding them commits. A model disposed instead, on Cancel, leaves the
     * wait to end at the next module added, or with the project.
     */
    fun syncDepsOnceAdded(project: Project, modules: List<Module>) {
        val moduleManager = ModuleManager.getInstance(project)
        if (modules.all { moduleManager.findModuleByName(it.name) === it }) {
            project.service<MixDepsSyncService>().enqueue(SyncRequest.All)
            return
        }

        val connection = project.messageBus.connect(project.service<ElixirCoroutineService>().scope)
        connection.subscribe(ModuleListener.TOPIC, object : ModuleListener {
            override fun modulesAdded(project: Project, added: List<Module>) {
                if (added.any(modules::contains)) {
                    connection.disconnect()
                    project.service<MixDepsSyncService>().enqueue(SyncRequest.All)
                } else if (modules.all(Module::isDisposed)) {
                    connection.disconnect()
                }
            }
        })
    }

    /**
     * Gives [module] the Elixir facet when its module type takes one and it has none, and then marks [root]'s Mix folders
     * in it, beside the [importedRoots] the same import makes modules for; whether it did.
     */
    @RequiresWriteLock
    internal fun makeElixirModule(module: Module, root: VirtualFile, importedRoots: Collection<VirtualFile>): Boolean {
        if (!addElixirFacet(module)) return false
        ModuleRootModificationUtil.updateModel(module) { addFolders(it, root, importedRoots) }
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
     * [otpApp]'s module. It takes the first of [moduleName], its [pathName], then that suffixed `-2`, `-3`, ... that is free or names a
     * module rooted at the app, which is then reused: a module of the name elsewhere, such as the one the platform names
     * after the opened folder, passes it on.
     */
    @RequiresEdt
    private fun createModuleForOtpApp(
        otpApp: OtpApp,
        moduleModel: ModifiableModuleModel,
        moduleName: String,
        projectRoot: VirtualFile?,
        importedRoots: Collection<VirtualFile>,
    ): Pair<Module, ModifiableRootModel?> {
        val pathName = pathName(otpApp, projectRoot)
        val names = sequenceOf(moduleName, pathName) + generateSequence(2) { it + 1 }.map { "$pathName-$it" }

        return names.firstNotNullOf { name ->
            val named = moduleModel.findModuleByName(name)
            when {
                named == null -> newModuleForOtpApp(otpApp, moduleModel, name, name == moduleName, importedRoots)
                otpApp.root in ModuleRootManager.getInstance(named).contentRoots -> named to null
                else -> null
            }
        }.also { (module, _) -> otpApp.module = module }
    }

    /** [otpApp]'s new module [name], imported beside the apps at [importedRoots]. */
    @RequiresEdt
    private fun newModuleForOtpApp(
        otpApp: OtpApp,
        moduleModel: ModifiableModuleModel,
        name: String,
        isOwnName: Boolean,
        importedRoots: Collection<VirtualFile>,
    ): Pair<Module, ModifiableRootModel?> {
        val shape = ModuleShape.getInstance()
        val module = moduleModel.newModule("${otpApp.root.canonicalPath}${File.separator}/$name.iml", shape.moduleTypeId())

        // The app's own module file is under its own name, so a path name's module has none.
        return module to if (otpApp.ideaModuleFile == null || !isOwnName) {
            ReadAction.computeBlocking<ModifiableRootModel, Throwable> {
                ModuleRootManager.getInstance(module).modifiableModel.also {
                    addFolders(it, otpApp.root, importedRoots)
                    // Mix builds no beams for an umbrella itself.
                    val ownsBeams = !Umbrellas.isUmbrella(module.project, otpApp.root)
                    shape.buildOutput(it, Umbrellas.buildPathOf(module.project, otpApp.root), otpApp.name, ownsBeams)
                }
            }
        } else {
            null
        }
    }

    /**
     * Marks [root]'s Mix folders in its new content entry, as [ProjectModuleSetupValidator.foldersToMark] reads them over
     * the project's content roots and the [importedRoots] an import is making modules for, which aren't in it yet.
     */
    @RequiresReadLock
    fun addFolders(modifiableRootModel: ModifiableRootModel, root: VirtualFile, importedRoots: Collection<VirtualFile> = emptyList()) {
        ModuleShape.getInstance().includeOutput(modifiableRootModel)

        val content = modifiableRootModel.addContentEntry(root)
        val actualMarks = ProjectModuleSetupValidator.actualMarks(content)
        val contentRootUrls = ProjectRootManager.getInstance(modifiableRootModel.project).contentRootUrls +
            importedRoots.map(VirtualFile::getUrl)

        // An umbrella's apps get their own modules, which aren't in the project yet to be left out.
        for ((url, _, folderMark) in ProjectModuleSetupValidator.foldersToMark(modifiableRootModel.project, root, contentRootUrls, actualMarks, umbrellaApps = false)) {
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
     * way is found, then refreshes it and its immediate sub-directories, rather than recursing, so the cost stays bounded
     * on umbrellas whose children carry `deps/` and `_build/`. A sub-app that appears after that folder was last
     * refreshed is therefore picked up on the following scan.
     *
     * Blocks until the refresh completes, so it must not be called under a read or write lock - a
     * synchronous refresh is not permitted inside one. [appsPath] is the path of the umbrella at [root]'s apps folder.
     */
    private fun refreshUmbrellaSubApps(root: VirtualFile, appsPath: String) {
        val appsDir = root.fileSystem.refreshAndFindFileByPath(appsPath) ?: return
        val targets = (listOf(appsDir) + appsDir.children.filter(VirtualFile::isDirectory)).toTypedArray()

        VfsUtil.markDirtyAndRefresh(false, false, true, *targets)
    }

    private fun createImportedOtpApp(appRoot: VirtualFile): OtpApp? = findMixExs(appRoot)?.let { OtpApp(appRoot, it) }

    private fun findMixExs(directory: VirtualFile): VirtualFile? =
        try {
            directory.findChild(MIX_EXS)
        } catch (_: EOFException) {
            null
        }

    internal fun isMixProject(directory: VirtualFile?): Boolean = directory?.let(::findMixExs) != null

    /** A hidden directory holds tooling state, such as `.claude/worktrees/` checkouts, never an app of the scanned root. */
    private fun isHidden(directory: VirtualFile): Boolean = directory.name.startsWith(".")

    private fun isAssetsOrBuildOrConfigOrDepsOrTestsDirectory(root: VirtualFile, directory: VirtualFile): Boolean {
        val parent = directory.parent

        return when (directory.name) {
            "assets" -> true
            "config", "tests" -> parent == root
            // The deps of a root that is no Mix project, and the deps and _build of root or of a Mix project below it, hold
            // fetched dependencies and their builds.
            Umbrellas.DEPS -> parent == root || isMixProject(parent)
            "_build" -> parent == root || isMixProject(parent)
            else -> false
        }
    }
}
