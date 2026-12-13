package org.elixir_lang.mix.sync

import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.isElixirMixModule
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mixContentRoots
import org.elixir_lang.package_manager.virtualFile

/**
 * Shared root-detection layer for Mix VFS event classification.
 *
 * Determines **which deps projects are touched** by a set of VFS events: the projects Mix fetches dependencies
 * for, each Mix content root's own unless it is an umbrella's app (see [Umbrellas.depsProjectOf]).
 * Intentionally limited to root-detection: given a batch of VFS events, answer "which
 * project roots need to act?" without deciding *what* action to take.
 *
 * The fine-grained structural matching (e.g. `_build/<env>/lib/<dep>/ebin` -> `deps/<dep>`,
 * delete-vs-sync classification) stays with each listener adapter because that logic differs
 * per listener and must not be conflated with this coarse root filter.
 *
 * Kept as a standalone object so that any listener or service that watches Mix VFS paths can
 * reuse the same root-detection logic without duplicating the module-to-content-root mapping.
 */
object MixEventClassifier {

    /**
     * Returns the deps projects of the Elixir Mix content roots that are touched by [events].
     *
     * Non-Elixir modules are excluded before any path comparison via [isElixirMixModule].
     *
     * Returns an empty set if [project] is disposed.
     */
    @RequiresReadLock
    fun findAffectedMixRoots(project: Project, events: List<VFileEvent>): Set<VirtualFile> {
        if (project.isDisposed) return emptySet()
        val eventPaths = events.map { FileUtil.toSystemIndependentName(it.path) }
        return findAffectedMixRoots(project, elixirMixRoots(project), eventPaths)
    }

    /**
     * The deps projects of [roots] touched by at least one path in [eventPaths]: one under the deps project's deps
     * folder or `_build`, its `mix.lock`, or the `mix.exs` of a folder Mix reads for it ([Umbrellas.projectFoldersOf]),
     * whose `apps:` decides which apps it holds.
     */
    @RequiresReadLock
    internal fun findAffectedMixRoots(
        project: Project,
        roots: List<VirtualFile>,
        eventPaths: List<String>,
    ): Set<VirtualFile> {
        val mixExsFolders = eventPaths.filter { it.endsWith("/$MIX_EXS") }.map { it.removeSuffix("/$MIX_EXS") }
        return mixRootsByDepsProject(project, roots).keys.filterTo(LinkedHashSet()) { depsProject ->
            val rootPath = FileUtil.toSystemIndependentName(depsProject.path)
            val depsPath = Umbrellas.depsPathOf(project, depsProject)
            eventPaths.any { isDepsPathForRoot(it, rootPath, depsPath) } ||
                mixExsFolders.isNotEmpty() &&
                Umbrellas.projectFoldersOf(project, depsProject).any { folder ->
                    mixExsFolders.any { FileUtil.pathsEqual(it, folder.path) }
                }
        }
    }

    /**
     * The deps projects of the Mix content roots of modules that pass [isElixirMixModule].
     *
     * Returns an empty list if [project] is disposed.
     */
    @RequiresReadLock
    fun elixirMixContentRoots(project: Project): List<VirtualFile> = sdkRootByDepsProject(project).keys.toList()

    /**
     * Each deps project of the Elixir modules' Mix content roots, to the one whose module its deps check and runs take
     * the Elixir SDK from (see [selectTopLevelMixRoots]).
     */
    @RequiresReadLock
    fun sdkRootByDepsProject(project: Project): Map<VirtualFile, VirtualFile> =
        selectTopLevelMixRoots(project, elixirMixRoots(project))

    /**
     * The Mix content root whose module the deps of [depsProject], one of [elixirMixContentRoots], run under: its own,
     * else its first app's.
     */
    @RequiresReadLock
    fun sdkRootOf(project: Project, depsProject: VirtualFile): VirtualFile? = sdkRootByDepsProject(project)[depsProject]

    /**
     * The one of [elixirMixContentRoots] that [file] is in: the deps project whose own folder, or one of whose Mix
     * content roots, holds [file], taking the innermost such folder; null where none does.
     */
    @RequiresReadLock
    fun depsProjectHolding(project: Project, file: VirtualFile): VirtualFile? =
        mixRootsByDepsProject(project, elixirMixRoots(project))
            .flatMap { (depsProject, mixRoots) -> (mixRoots + depsProject).map { it to depsProject } }
            .filter { (folder, _) -> VfsUtilCore.isAncestor(folder, file, false) }
            .maxByOrNull { (folder, _) -> folder.path.length }
            ?.second

    @RequiresReadLock
    private fun elixirMixRoots(project: Project): List<VirtualFile> {
        ThreadingAssertions.assertReadAccess()
        if (project.isDisposed) return emptyList()
        return ModuleManager.getInstance(project).modules
            .filter { it.isElixirMixModule() }
            .flatMap { module -> module.mixContentRoots().map { it.root } }
    }

    /**
     * Returns true if [eventPath] falls under one of the paths that signal a Mix deps change:
     * - [depsPath], the project's deps folder (any descendant)
     * - `<rootPath>/_build/` (any descendant)
     * - `<rootPath>/mix.lock` (exact)
     *
     * Note: this is a **coarse boolean** for root-scoping only. It is NOT equivalent to the
     * fine-grained `SyncRequest` type classification performed by dep watcher adapters.
     */
    fun isDepsPathForRoot(eventPath: String, rootPath: String, depsPath: String?): Boolean =
        depsPath != null && FileUtil.isAncestor(depsPath, eventPath, false) ||
            FileUtil.isAncestor("$rootPath/_build", eventPath, false) ||
            FileUtil.pathsEqual(eventPath, "$rootPath/mix.lock")

    /**
     * The deps project of each of [roots] that has a `mix.exs`, to the root whose module's SDK checks its deps: the
     * deps project itself where it is one of [roots], else the first of [roots] it holds, as for an umbrella
     * imported one module per app.
     */
    @RequiresReadLock
    fun selectTopLevelMixRoots(project: Project, roots: List<VirtualFile>): Map<VirtualFile, VirtualFile> =
        mixRootsByDepsProject(project, roots).mapValues { (depsProject, mixRoots) ->
            depsProject.takeIf { it in mixRoots } ?: mixRoots.first()
        }

    /** [roots] that have a `mix.exs`, by their deps project, in [roots]' order. */
    private fun mixRootsByDepsProject(project: Project, roots: List<VirtualFile>): Map<VirtualFile, List<VirtualFile>> =
        roots.filter { virtualFile(it) != null }.groupBy { Umbrellas.depsProjectOf(project, it) }
}
