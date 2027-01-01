package org.elixir_lang.mix.project.found

import com.intellij.openapi.module.Module
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.OSAgnosticPathUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.PathUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.project.readWithNoProject
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.sdk.foldedCase
import org.elixir_lang.validContentRoots
import org.elixir_lang.validRoots

/**
 * Umbrellas among a project's modules, found as Mix's `apps_paths/1` finds an umbrella's apps: the folders under its
 * `apps_path:`, or those its `apps:` names, that hold a `mix.exs`. An app's module is found by its first content root,
 * an umbrella's by any of its content roots.
 */
object Umbrellas {
    /** The folder a project keeps its deps in where its `mix.exs` writes no `deps_path:`. */
    const val DEPS = "deps"

    /**
     * Each umbrella app among [modules], to its root: the outermost umbrella it is under, as an umbrella app may be an
     * umbrella itself, taking the first module in [modules] whose apps it is among at each step. Umbrellas listing each
     * other have no outermost, so none of them is grouped. [rootModel] is a module's saved roots or the ones a dialog would
     * save.
     */
    @RequiresReadLock
    fun rootsOf(
        modules: Collection<Module>,
        rootModel: (Module) -> ModuleRootModel = ModuleRootManager::getInstance,
    ): Map<Module, Module> = outermostOf(modules) { appsOf(it, modules, rootModel) }

    /**
     * As [rootsOf], by folder: each of [folders] that is an app of an umbrella among them, to its root. [project] is the
     * open project, or null before there is one.
     */
    @RequiresReadLock
    internal fun rootFoldersOf(project: Project?, folders: Set<VirtualFile>): Map<VirtualFile, VirtualFile> =
        outermostOf(folders) { folder -> appFoldersOf(project, folder).filter { it != folder && it in folders } }

    /** Each app that [appsOf] gives one of [roots], to the outermost of [roots] it is under. */
    private fun <T : Any> outermostOf(roots: Collection<T>, appsOf: (T) -> Collection<T>): Map<T, T> {
        val parents = buildMap {
            for (root in roots) {
                ProgressManager.checkCanceled()
                for (app in appsOf(root)) {
                    ProgressManager.checkCanceled()
                    putIfAbsent(app, root)
                }
            }
        }
        return parents.keys.mapNotNull { app -> outermost(app, parents)?.let { app to it } }.toMap()
    }

    /** The umbrella [parents] puts [app] under, outermost, or null when following them comes back round. */
    private fun <T : Any> outermost(app: T, parents: Map<T, T>): T? {
        val seen = mutableSetOf(app)
        var root = parents.getValue(app)
        while (seen.add(root)) {
            ProgressManager.checkCanceled()
            root = parents[root] ?: return root
        }
        return null
    }

    /** The apps of the umbrella [root] among [modules], in their order, each at its [rootModel]'s content roots. */
    @RequiresReadLock
    fun appsOf(
        root: Module,
        modules: Collection<Module>,
        rootModel: (Module) -> ModuleRootModel = ModuleRootManager::getInstance,
    ): List<Module> {
        val appFolders =
            rootModel(root).contentRoots.asIterable().validRoots().flatMapTo(mutableSetOf()) { appFolders(root.project, it) }
        if (appFolders.isEmpty()) return emptyList()
        return modules.filter { it != root && rootModel(it).contentRoots.firstOrNull() in appFolders }
    }

    /**
     * The path of the folder the `apps_path:` of the umbrella whose `mix.exs` is in [folder] names, whether or not it
     * exists yet; null where [folder] holds no umbrella, or Mix's answer isn't known.
     */
    @RequiresReadLock
    internal fun appsPathOf(project: Project, folder: VirtualFile): String? =
        mixExsIn(project, folder)?.let { appsPathOf(it, folder) }

    /** Whether each list the `project/0` in [folder] may return is an umbrella's; `false` where one can't be read. */
    @RequiresReadLock
    internal fun isUmbrella(project: Project, folder: VirtualFile): Boolean =
        mixExsIn(project, folder)?.let(CompiledFiles::sources)?.all { it.umbrella } == true

    // An absolute `apps_path:` names no folder under the umbrella's.
    private fun appsPathOf(mixExs: ElixirFile, folder: VirtualFile): String? =
        (appsPath(mixExs) as? Reading.Written)?.value?.takeUnless(OSAgnosticPathUtil::isAbsolute)
            ?.let { FileUtil.toCanonicalPath("${folder.path}/$it", '/') }

    /**
     * The app folders of the umbrella whose `mix.exs` is in [folder]; none where Mix's answer isn't known. Kept until
     * that `mix.exs` or any folder changes, as every lookup of an app's umbrella reads each content root's.
     */
    @RequiresReadLock
    internal fun appFolders(project: Project, folder: VirtualFile): Set<VirtualFile> = knownAppFolders(project, folder).orEmpty()

    /** As [appFolders], in the open [project], or null before there is one. */
    @RequiresReadLock
    private fun appFoldersOf(project: Project?, folder: VirtualFile): Set<VirtualFile> =
        if (project != null) appFolders(project, folder)
        else folder.findChild(MIX_EXS)?.let { file -> readWithNoProject(file) { appFolders(it, folder) } }.orEmpty()

    /** The [appFolders] of [folder], none where it holds no umbrella; `null` where Mix's answer isn't known. */
    @RequiresReadLock
    internal fun knownAppFolders(project: Project, folder: VirtualFile): Set<VirtualFile>? {
        val mixExs = mixExsIn(project, folder) ?: return emptySet()
        return CachedValuesManager.getCachedValue(mixExs) {
            CachedValueProvider.Result.create(appFolders(mixExs, folder), mixExs, VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS)
        }
    }

    /**
     * The apps of the umbrella at [root], through umbrellas that are apps ([projectFoldersOf]), that its own content
     * entry holds: none excluded from it or ignored, and none that is a content root of its own.
     */
    @RequiresReadLock
    internal fun appFoldersInEntry(project: Project, root: VirtualFile): List<VirtualFile> {
        val fileIndex = ProjectRootManager.getInstance(project).fileIndex
        return (projectFoldersOf(project, root) - root).filter { fileIndex.getContentRootForFile(it) == root }
    }

    private fun appFolders(mixExs: ElixirFile, folder: VirtualFile): Set<VirtualFile>? =
        appCandidates(mixExs, folder)?.filterTo(mutableSetOf()) { candidate -> candidate.findChild(MIX_EXS)?.isDirectory == false }

    /**
     * The folders that are apps of the umbrella whose `mix.exs` is in [folder] once they hold a `mix.exs`, none where
     * [folder] holds no umbrella; `null` where Mix's answer isn't known.
     */
    @RequiresReadLock
    internal fun appCandidates(project: Project, folder: VirtualFile): List<VirtualFile>? =
        appCandidates(mixExsIn(project, folder) ?: return emptyList(), folder)

    private fun appCandidates(mixExs: ElixirFile, folder: VirtualFile): List<VirtualFile>? {
        if (appsPath(mixExs) == Reading.Absent) return emptyList()
        val appsFolder = folderAt(folder, appsPathOf(mixExs, folder) ?: return null)
        val candidates = when (val apps = apps(mixExs)) {
            Reading.Absent -> appsFolder?.children?.toList()
            is Reading.Written -> appsFolder?.let { apps.value.mapNotNull(it::findChild) }
            else -> return null
        }
        return candidates.orEmpty().filter(VirtualFile::isDirectory)
    }

    private fun mixExsIn(project: Project, folder: VirtualFile): ElixirFile? =
        folder.findChild(MIX_EXS)?.let { PsiManager.getInstance(project).findFile(it) } as? ElixirFile

    private fun appsPath(mixExs: ElixirFile): Reading<String> =
        CachedValuesManager.getCachedValue(mixExs) { CachedValueProvider.Result.create(ProjectKeywords.appsPath(mixExs), mixExs) }

    // Kept while any folder changes, which only the listing of the apps folder depends on.
    private fun apps(mixExs: ElixirFile): Reading<List<String>> =
        CachedValuesManager.getCachedValue(mixExs) { CachedValueProvider.Result.create(ProjectKeywords.apps(mixExs), mixExs) }

    private fun depsPath(mixExs: ElixirFile): Reading<String> =
        CachedValuesManager.getCachedValue(mixExs) { CachedValueProvider.Result.create(ProjectKeywords.depsPath(mixExs), mixExs) }

    /**
     * The umbrella whose apps [folder] is among: the first content root whose [appFolders] holds it, else the nearest
     * folder above it that does; null where none. An umbrella that is no content root, such as one imported one module
     * per app, is found only above its apps.
     */
    @RequiresReadLock
    private fun umbrellaOf(project: Project, folder: VirtualFile): VirtualFile? {
        val contentRoots = project.validContentRoots().asSequence()
        return (contentRoots + generateSequence(folder.parent, VirtualFile::getParent)).firstOrNull { candidate ->
            ProgressManager.checkCanceled()
            candidate != folder && folder in appFolders(project, candidate)
        }
    }

    /**
     * The Mix project whose `deps` the project at [folder] installs into: the umbrella whose apps it is among, through
     * umbrellas that are themselves apps, or else [folder] itself. Umbrellas listing each other have no outermost, so
     * [folder] is its own, as [rootsOf] groups none of them.
     */
    @RequiresReadLock
    internal fun depsProjectOf(project: Project, folder: VirtualFile): VirtualFile = walk(project, folder).depsProject

    /**
     * The umbrellas [depsProjectOf] reads from [folder] up, innermost first: each whose apps the one before it is among,
     * the last its deps project unless umbrellas listing each other leave it [folder].
     */
    @RequiresReadLock
    internal fun umbrellasWalked(project: Project, folder: VirtualFile): List<VirtualFile> = walk(project, folder).umbrellas

    private class Walk(val umbrellas: List<VirtualFile>, val depsProject: VirtualFile)

    @RequiresReadLock
    private fun walk(project: Project, folder: VirtualFile): Walk {
        val umbrellas = mutableListOf<VirtualFile>()
        var depsProject = folder
        while (true) {
            ProgressManager.checkCanceled()
            val umbrella = umbrellaOf(project, depsProject) ?: return Walk(umbrellas, depsProject)
            if (umbrella == folder || umbrella in umbrellas) return Walk(umbrellas, folder)
            umbrellas += umbrella
            depsProject = umbrella
        }
    }

    /**
     * The folders whose `mix.exs` Mix reads for the deps project at [depsProject]: its own, and its apps', through
     * umbrellas that are themselves apps.
     */
    @RequiresReadLock
    internal fun projectFoldersOf(project: Project, depsProject: VirtualFile): Set<VirtualFile> =
        projectFoldersOf(project, listOf(depsProject))

    /** As [projectFoldersOf], for all of [depsProjects] together, in the open [project], or null before there is one. */
    @RequiresReadLock
    internal fun projectFoldersOf(project: Project?, depsProjects: Collection<VirtualFile>): Set<VirtualFile> {
        val folders = depsProjects.toMutableSet()
        val queue = ArrayDeque(folders)
        while (queue.isNotEmpty()) {
            ProgressManager.checkCanceled()
            for (app in appFoldersOf(project, queue.removeFirst())) {
                if (folders.add(app)) queue.add(app)
            }
        }
        return folders
    }

    /**
     * Each umbrella among the folders Mix reads for the project at [root] ([projectFoldersOf]), to the path of its apps
     * folder ([appsPathOf]).
     */
    @RequiresReadLock
    internal fun umbrellasOf(project: Project, root: VirtualFile): Map<VirtualFile, String> =
        projectFoldersOf(project, root).mapNotNull { folder -> appsPathOf(project, folder)?.let { folder to it } }.toMap()

    /**
     * The path of the folder the deps project at [folder] keeps its dependencies in, whether or not it exists yet: its
     * `deps_path:`, else its `deps`. Null where that `deps_path:` is absolute.
     */
    @RequiresReadLock
    internal fun depsPathOf(project: Project, folder: VirtualFile): String? =
        depsPathAt(folder, (mixExsIn(project, folder)?.let(::depsPath) as? Reading.Written)?.value ?: DEPS)

    /**
     * Whether [depsPathOf] is where Mix keeps the dependencies of the deps project at [folder]: its `deps_path:` is read,
     * and isn't absolute.
     */
    @RequiresReadLock
    internal fun isDepsPathKnown(project: Project, folder: VirtualFile): Boolean {
        val depsPath = mixExsIn(project, folder)?.let(::depsPath) ?: Reading.Absent
        return (depsPath is Reading.Written || depsPath == Reading.Absent) && depsPathOf(project, folder) != null
    }

    /**
     * The paths of the folders that hold the deps of the Mix project at [folder], read with no project and no umbrella
     * above it, as the import reads a project before there is one: its deps path, unless absolute, then its leftover.
     */
    fun ownDepsPathsOf(folder: VirtualFile): List<String> {
        val written = folder.findChild(MIX_EXS)?.let { readWithNoProject(it, ProjectKeywords::depsPath) as? Reading.Written }?.value
        val depsPath = depsPathAt(folder, written ?: DEPS)
        return listOfNotNull(depsPath, leftoverOf(folder, depsPath))
    }

    /**
     * The Mix projects among [depsPathsByProject], each with the paths of the folders holding its deps
     * ([ownDepsPathsOf]), that are apps of what holds them, not fetched dependencies of it.
     *
     * A project under another's deps path, the other's not its own, is that project's dependency unless every project whose
     * deps path holds it is a dependency too, as a checkout's own `deps_path:` is never read by Mix. Projects under no
     * project's deps path are kept, then each held project is decided by the projects holding it, until nothing changes.
     * Every project still undecided, whose holders hold each other or are held only from there, is kept.
     */
    fun keptProjects(depsPathsByProject: Map<VirtualFile, List<String>>): Set<VirtualFile> {
        val projects = depsPathsByProject.keys.toList()
        val holders = projects.associateWith { project ->
            projects.filter { holder ->
                holder != project && depsPathsByProject.getValue(holder).any { isAtOrUnder(project.path, it, strict = true) }
            }
        }
        val kept = mutableSetOf<VirtualFile>()
        val dropped = mutableSetOf<VirtualFile>()
        do {
            ProgressManager.checkCanceled()
            var changed = false
            for (project in projects) {
                if (project in kept || project in dropped) continue
                val held = holders.getValue(project)
                val decided = when {
                    held.any { it in kept } -> dropped
                    held.all { it in dropped } -> kept
                    else -> continue
                }
                decided += project
                changed = true
            }
        } while (changed)
        return projects.filterTo(LinkedHashSet()) { it !in dropped }
    }

    // A path on the machine Mix runs on, which for a project on WSL isn't the IDE's.
    private fun depsPathAt(folder: VirtualFile, depsPath: String): String? =
        depsPath.takeUnless(OSAgnosticPathUtil::isAbsolute)?.let { asOnDisk(folder, FileUtil.toCanonicalPath("${folder.path}/$it", '/')) }

    /**
     * [path] as the disk spells the deepest folder on it that is there, so it equals the paths the VFS gives that
     * folder's files: `vendor/deps` for a written `Vendor/deps` where the file system folds case and `vendor` is there,
     * whether or not `deps` is yet. The rest of [path] is kept as written, as Mix makes it so.
     */
    private fun asOnDisk(near: VirtualFile, path: String): String =
        generateSequence(path) { PathUtil.getParentPath(it).takeIf(String::isNotEmpty) }
            .firstNotNullOfOrNull { folder -> folderAt(near, folder)?.let { it.path.removeSuffix("/") + path.substring(folder.length) } }
            ?: path

    /** The folder [depsPathOf] names, where it exists. */
    @RequiresReadLock
    internal fun depsFolderOf(project: Project, folder: VirtualFile): VirtualFile? =
        depsPathOf(project, folder)?.let { folderAt(folder, it) }

    /**
     * The `_build` of [folder]'s deps project ([depsProjectOf]), whether or not it exists yet, where Mix builds the project,
     * its deps and its consolidated protocols, as an umbrella gives its apps its own as their `deps_build_path`.
     */
    @RequiresReadLock
    internal fun buildPathOf(project: Project, folder: VirtualFile): String =
        FileUtil.toCanonicalPath("${depsProjectOf(project, folder).path}/$BUILD", '/')

    /**
     * The folders of the projects Mix builds in the `_build` of [folder]: those whose [buildPathOf] it is, [folder] and
     * its apps where it is their deps project, and none where it is an umbrella app, whose `_build` Mix never builds in.
     */
    @RequiresReadLock
    internal fun projectsBuildingIn(project: Project, folder: VirtualFile): List<VirtualFile> {
        val build = FileUtil.toCanonicalPath("${folder.path}/$BUILD", '/')
        return projectFoldersOf(project, folder).filter { buildPathOf(project, it) == build }
    }

    /** The folder [buildPathOf] names, where it exists. */
    @RequiresReadLock
    internal fun buildFolderOf(project: Project, folder: VirtualFile): VirtualFile? = folderAt(folder, buildPathOf(project, folder))

    /**
     * The deps path ([depsPathOf]) of each deps project of [folders], whether or not it exists yet, to the deps projects
     * that keep their deps there, in [folders]' order: several where their `deps_path:` names one folder.
     */
    @RequiresReadLock
    internal fun depsProjectsByDepsPath(project: Project, folders: Collection<VirtualFile>): Map<String, List<VirtualFile>> =
        byDepsPath(project, folders.map { depsProjectOf(project, it) })

    @RequiresReadLock
    private fun byDepsPath(project: Project, depsProjects: Collection<VirtualFile>): Map<String, List<VirtualFile>> =
        depsProjects
            .distinct()
            .mapNotNull { depsProject -> depsPathOf(project, depsProject)?.let { it to depsProject } }
            .groupBy { (depsPath, _) -> folderKey(depsPath) }
            .values.associate { depsPaths -> depsPaths.first().first to depsPaths.map { it.second } }

    /** The deps folder ([depsFolderOf]) of each deps project of [folders], where it exists, to those deps projects. */
    @RequiresReadLock
    internal fun depsProjectsByDepsFolder(project: Project, folders: Collection<VirtualFile>): Map<VirtualFile, List<VirtualFile>> =
        depsProjectsByDepsPath(project, folders).entries
            .mapNotNull { (depsPath, depsProjects) -> folderAt(depsProjects.first(), depsPath)?.let { it to depsProjects } }
            .toMap()

    /**
     * The folders that hold the deps of the Mix projects at some folders: [depsPaths], each deps project's deps path
     * ([depsPathOf]), there or not, to the deps projects that keep their deps there; and [leftovers], the `deps` beside
     * each of those folders and deps projects whose deps are kept elsewhere, there or not, to that folder. A leftover
     * holds what Mix fetched there before the project became an umbrella's app or its `deps_path:` changed.
     */
    data class DepsFolders(val depsPaths: Map<String, List<VirtualFile>>, val leftovers: Map<String, VirtualFile>) {
        /** Each of [depsPaths] and [leftovers] to the projects whose deps it holds: a leftover's, the one beside it. */
        val all: Map<String, List<VirtualFile>> get() = depsPaths + leftovers.mapValues { (_, folder) -> listOf(folder) }
    }

    /** The [DepsFolders] of the Mix projects at [folders]. */
    @RequiresReadLock
    internal fun depsFoldersOf(project: Project, folders: Collection<VirtualFile>): DepsFolders =
        depsFoldersOf(project, folders.associateWith { depsProjectOf(project, it) })

    /**
     * Whether a folder made or removed at [path] makes or removes [depsPath] for the deps project at [depsProject], which
     * keeps its deps there: [path] is above [depsPath], and not at or above [depsProject], whose own coming and going is
     * heard as the project's ([isAtOrUnder]).
     */
    fun makesDepsPath(path: String, depsPath: String, depsProject: String): Boolean =
        isAtOrUnder(depsPath, path, strict = true) && !isAtOrUnder(depsProject, path)

    /** Whether [path] is the `mix.exs` of one of [folders] ([folderKey]). */
    fun isMixExsOf(folders: Collection<String>, path: String): Boolean =
        // The name first: every save and every file a checkout rewrites comes here, under the write lock.
        path.endsWith("/$MIX_EXS", ignoreCase = true) && folderKey(path).let { key -> folders.any { folder -> folderKey("$folder/$MIX_EXS") == key } }

    /**
     * What a scan publishes of the folders Mix reads for the Mix projects at some folders, as paths, for listeners that
     * read no model and no `mix.exs`: [depsPaths] and [leftovers] as [DepsFolders] has them, each folder to the paths of
     * the folders it is for; [mixExsFolders], each folder whose `mix.exs` Mix reads for those projects' deps projects
     * ([projectFoldersOf]), as an edit of one may move a deps path; and [appsPaths], the apps paths of the umbrellas among
     * them, there or not, as a folder made or removed in one changes their apps.
     */
    data class MixFolders(
        val depsPaths: Map<String, List<String>>,
        val leftovers: Map<String, String>,
        val mixExsFolders: Set<String>,
        val appsPaths: Set<String>,
    ) {
        private val depsPathKeys: Set<String> by lazy { depsPaths.keys.mapTo(HashSet(), ::folderKey) }
        private val leftoverKeys: Set<String> by lazy { leftovers.keys.mapTo(HashSet(), ::folderKey) }

        /** Whether [path] is one of [depsPaths] ([folderKey]). */
        fun isDepsPath(path: String?): Boolean = path != null && folderKey(path) in depsPathKeys

        /** Whether [path] is one of [depsPaths] or [leftovers], whose libraries go when it does. */
        fun holdsDeps(path: String): Boolean = isDepsPath(path) || folderKey(path) in leftoverKeys

        /**
         * Whether a folder both this and [previous] read keeps its deps, or has its leftover, somewhere else now, which a
         * whole sync takes the libraries from. A folder only one of them reads, as a content root added or removed is,
         * moves no deps.
         */
        fun depsMovedSince(previous: MixFolders): Boolean {
            val both = folders intersect previous.folders
            return depsFoldersOf(both) != previous.depsFoldersOf(both)
        }

        private val folders: Set<String> get() = depsPaths.values.flatten().toSet() + leftovers.values

        // As sets, so the order the content roots come in moves nothing, and by key, so the case a scan spells one in does not.
        private fun depsFoldersOf(folders: Set<String>): Pair<Map<String, Set<String>>, Map<String, String>> =
            depsPaths.entries.associate { (depsPath, depsProjects) -> folderKey(depsPath) to depsProjects.filterTo(HashSet(), folders::contains) }
                .filterValues { it.isNotEmpty() } to
                leftovers.entries.associate { (leftover, folder) -> folderKey(leftover) to folder }.filterValues(folders::contains)
    }

    /** The [MixFolders] of the Mix projects at [folders]. */
    @RequiresReadLock
    internal fun mixFoldersOf(project: Project, folders: Collection<VirtualFile>): MixFolders {
        val depsProjects = folders.associateWith { depsProjectOf(project, it) }
        val depsFolders = depsFoldersOf(project, depsProjects)
        val projectFolders = depsProjects.values.distinct().flatMapTo(LinkedHashSet()) { projectFoldersOf(project, it) }
        return MixFolders(
            depsFolders.depsPaths.mapValues { (_, depsProjects) -> depsProjects.map(VirtualFile::getPath) },
            depsFolders.leftovers.mapValues { (_, folder) -> folder.path },
            projectFolders.mapTo(HashSet(), VirtualFile::getPath),
            projectFolders.mapNotNullTo(HashSet()) { appsPathOf(project, it) },
        )
    }

    /** The [DepsFolders] of each folder to its deps project in [depsProjects]. */
    @RequiresReadLock
    private fun depsFoldersOf(project: Project, depsProjects: Map<VirtualFile, VirtualFile>): DepsFolders {
        val depsPaths = byDepsPath(project, depsProjects.values)
        val depsPathKeys = depsPaths.keys.mapTo(HashSet(), ::folderKey)
        // A deps project too, as an umbrella imported one module per app is no folder asked about.
        val pairs = (depsProjects.entries.map { it.toPair() } + depsProjects.values.map { it to it }).distinct()
        val leftovers = pairs.mapNotNull { (folder, depsProject) ->
            ProgressManager.checkCanceled()
            leftoverOf(folder, depsPathOf(project, depsProject))?.takeUnless { folderKey(it) in depsPathKeys }?.let { it to folder }
        }
        return DepsFolders(depsPaths, leftovers.toMap())
    }

    /**
     * A dependency's [folder], a child of a folder holding deps, with the [depsProjects] that keep their deps there: for a
     * leftover `deps`, the project beside it.
     */
    data class Dependency(val folder: VirtualFile, val depsProjects: List<VirtualFile>)

    /**
     * Each folder holding the deps ([depsFoldersOf]) of the Mix projects at [folders] that is there, on [near]'s file
     * system, to the projects whose deps it holds, as [dependencyHolding] reads them.
     */
    @RequiresReadLock
    internal fun holdersOf(project: Project, near: VirtualFile, folders: Collection<VirtualFile>): Map<VirtualFile, List<VirtualFile>> =
        depsFoldersOf(project, folders).all.entries
            .mapNotNull { (depsPath, depsProjects) -> folderAt(near, depsPath)?.let { it to depsProjects } }
            .toMap()

    /**
     * The [Dependency] holding [file]: [file] or the nearest folder above it whose parent is a folder holding deps, which
     * [holders] gives the projects of; null where none is.
     */
    internal fun dependencyHolding(file: VirtualFile, holders: (VirtualFile) -> List<VirtualFile>?): Dependency? =
        generateSequence(file, VirtualFile::getParent).firstNotNullOfOrNull { folder ->
            folder.parent?.let(holders)?.let { Dependency(folder, it) }
        }

    /** The `deps` beside the project at [folder], unless it is [depsPath], where the project's deps are kept. */
    private fun leftoverOf(folder: VirtualFile, depsPath: String?): String? =
        asOnDisk(folder, FileUtil.toCanonicalPath("${folder.path}/$DEPS", '/')).takeUnless { depsPath != null && isFolderAt(depsPath, it) }

    /** Whether [path] is the folder at [published] ([folderKey]). */
    private fun isFolderAt(published: String, path: String): Boolean = folderKey(published) == folderKey(path)

    /** The key of the folder at [path], equal for every spelling of it ([foldedCase]). */
    fun folderKey(path: String): String = foldedCase(path)

    /** Whether [path] is the folder at [folder] or in it, only in it if [strict], by their [folderKey]s. */
    fun isAtOrUnder(path: String, folder: String, strict: Boolean = false): Boolean =
        FileUtil.startsWith(folderKey(path), folderKey(folder), true, strict)

    /** The key of the folder at [url], its path's [folderKey], equal for every spelling of it. */
    fun folderUrlKey(url: String): String =
        VirtualFileManager.extractProtocol(url)?.let { VirtualFileManager.constructUrl(it, folderKey(VirtualFileManager.extractPath(url))) } ?: url

    /**
     * The folder at [path], where one is: only under its [folderKey], as the VFS, where case folds, finds `İ` for `i`,
     * which NTFS keeps apart.
     */
    private fun folderAt(near: VirtualFile, path: String): VirtualFile? =
        near.fileSystem.findFileByPath(path)?.takeIf { it.isDirectory && isFolderAt(it.path.removeSuffix("/"), path.removeSuffix("/")) }
}

private const val BUILD = "_build"
