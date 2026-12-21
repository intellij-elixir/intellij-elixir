package org.elixir_lang.mix.watcher

import com.intellij.openapi.application.readAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager.getCachedValue
import com.intellij.util.IncorrectOperationException
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.PackageManager
import org.elixir_lang.mix.Dep
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.package_manager.virtualFile
import org.elixir_lang.takeIfValidRoot
import org.elixir_lang.validRoots
import java.util.*

class Resolution(
    val rootVirtualFileToDepSet: Map<VirtualFile, Set<Dep>>,
    val depToRootVirtualFile: Map<Dep, VirtualFile?>
) {
    /**
     * The app each `path:` dep a reached `mix.exs` declares is declared as, by the [Umbrellas.folderKey] of the folder it
     * names, the first reached winning: the name Mix builds it under.
     */
    val declaredPathApps: Map<String, String> by lazy {
        buildMap {
            for ((root, deps) in rootVirtualFileToDepSet) {
                for ((folderKey, app) in Dep.declaredPathApps(root, deps)) putIfAbsent(folderKey, app)
            }
        }
    }

    companion object {
        /**
         * Resolves the transitive dep-set for all given [rootVirtualFiles].
         *
         * Uses [readAction] (WARA) for PSI access so the EDT is never blocked waiting for a read
         * lock. If a write action preempts a read, the lambda is transparently retried. On retry,
         * the [CachedValue] keyed on each `mix.exs` `PsiFile` avoids reparsing files that haven't
         * changed since the previous attempt, keeping restarts cheap.
         */
        suspend fun resolution(
            psiManager: PsiManager,
            progressIndicator: ProgressIndicator,
            vararg rootVirtualFiles: VirtualFile
        ): Resolution =
            walk(
                rootVirtualFiles,
                progressIndicator,
                refresh = true,
                depSetOf = { root, isDependency -> readAction { depSetOf(psiManager, root, isDependency) } },
                depsDirectoryOf = { root, projectRoots, depsProjects ->
                    readAction { depsDirectoryOf(psiManager.project, root, projectRoots, depsProjects) }
                },
            )

        /**
         * The same resolution for a caller that holds the read lock, which a refresh can't run under: a `path:` dep whose
         * folder the VFS doesn't hold yet resolves to none.
         */
        @RequiresReadLock
        fun resolutionUnderReadLock(psiManager: PsiManager, vararg rootVirtualFiles: VirtualFile): Resolution =
            walk(
                rootVirtualFiles,
                EmptyProgressIndicator(),
                refresh = false,
                depSetOf = { root, isDependency -> depSetOf(psiManager, root, isDependency) },
                depsDirectoryOf = { root, projectRoots, depsProjects ->
                    depsDirectoryOf(psiManager.project, root, projectRoots, depsProjects)
                },
            )

        /** The one walk both [resolution] and [resolutionUnderReadLock] make, differing in how each reads under a lock. */
        private inline fun walk(
            rootVirtualFiles: Array<out VirtualFile>,
            progressIndicator: ProgressIndicator,
            refresh: Boolean,
            depSetOf: (root: VirtualFile, isDependency: Boolean) -> Set<Dep>,
            depsDirectoryOf: (
                root: VirtualFile,
                projectRoots: Set<VirtualFile>,
                depsProjects: MutableMap<VirtualFile, VirtualFile>,
            ) -> VirtualFile?,
        ): Resolution {
            val rootVirtualFileQueue: Queue<VirtualFile> = ArrayDeque()
            rootVirtualFileQueue.addAll(rootVirtualFiles)
            // Anything reached by following a Dep.Type.LIBRARY dep is a dependency, and Mix resolves
            // its deps as one. A MODULE dep names an app of the same umbrella, which is a project
            // Mix is building rather than one it fetched, so reaching a root that way joins this set
            // instead. Membership rather than dequeue order decides it, so a root reads the same
            // however the queue is drained.
            val projectRootVirtualFiles = rootVirtualFiles.toHashSet()
            val rootVirtualFileToDepSet = mutableMapOf<VirtualFile, Set<Dep>>()
            val depToRootVirtualFile = mutableMapOf<Dep, VirtualFile?>()
            // The deps directory each reached file resolves through. Deliberately not folded into
            // projectRootVirtualFiles: that set also decides isDependency, so adding a library dep's
            // root to it would stop Mix's only:/optional: filter applying to that dep's own deps.
            val rootVirtualFileToDepsDirectory = mutableMapOf<VirtualFile, VirtualFile>()
            // Every dep under one project root has that root's deps project, which walks the project's modules.
            val depsProjectByProjectRoot = mutableMapOf<VirtualFile, VirtualFile>()

            while (rootVirtualFileQueue.isNotEmpty() && !progressIndicator.isCanceled) {
                ProgressManager.checkCanceled()
                val rootVirtualFile = rootVirtualFileQueue.remove()

                if (!rootVirtualFileToDepSet.containsKey(rootVirtualFile)) {
                    progressIndicator.text2 = "Finding deps under ${rootVirtualFile.path}"
                    val depSet = depSetOf(rootVirtualFile, rootVirtualFile !in projectRootVirtualFiles)

                    // `Mix.Project.in_project` applies the inherited `deps_path` as post-config, so
                    // it overrides whatever the file itself declares: a dependency, or an umbrella's
                    // app, uses the deps directory of the project that reached it, never one of its own.
                    val inheritedDepsDirectory = rootVirtualFileToDepsDirectory[rootVirtualFile]
                    val depsDirectory = inheritedDepsDirectory
                        ?: depsDirectoryOf(rootVirtualFile, projectRootVirtualFiles, depsProjectByProjectRoot)

                    for (dep in depSet) {
                        if (progressIndicator.isCanceled) {
                            break
                        }
                        ProgressManager.checkCanceled()

                        if (!depToRootVirtualFile.contains(dep)) {
                            val depRootVirtualFile =
                                depRootVirtualFile(dep, rootVirtualFile, depsDirectory, refresh)

                            depToRootVirtualFile[dep] = depRootVirtualFile

                            if (depRootVirtualFile != null) {
                                if (dep.type == Dep.Type.MODULE) {
                                    // Registering it before it is dequeued is what settles its
                                    // isDependency, which is read off this set.
                                    projectRootVirtualFiles.add(depRootVirtualFile)
                                }

                                // Mix checks a dependency's own deps out beside it, so the
                                // directory that held this one holds everything it declares.
                                depsDirectory?.let {
                                    rootVirtualFileToDepsDirectory.putIfAbsent(depRootVirtualFile, it)
                                }

                                if (!rootVirtualFileToDepSet.contains(depRootVirtualFile) &&
                                    !rootVirtualFileQueue.contains(depRootVirtualFile)
                                ) {
                                    rootVirtualFileQueue.add(depRootVirtualFile)
                                }
                            }
                        }
                    }

                    rootVirtualFileToDepSet[rootVirtualFile] = depSet
                }
            }

            return Resolution(rootVirtualFileToDepSet, depToRootVirtualFile)
        }

        /**
         * The directory Mix would resolve [dep] to.
         *
         * `Mix.Project.deps_config/1` hands every dependency the *top-level* project's `deps_path`,
         * already expanded, so a hex or git dep declared by a dependency is checked out beside it
         * under the project - `deps/<parent>/deps/<child>` is a directory no Mix configuration
         * produces. Looking there ended the walk one level below every project root.
         *
         * A `path:` dep, an `in_umbrella:` one's `../<name>` included, keeps the old base: `Mix.SCM.Path` expands it
         * against the directory of whatever declared it, so `"../sibling"` inside a dependency
         * really is relative to that dependency.
         *
         * The search is confined to the one project that owns the declaring file, so two content
         * roots that both have `deps/<name>` cannot be confused for one another. The lookup stays on
         * [VirtualFile.findFileByRelativePath] because a fetched dep needs no upward traversal, leaving
         * [Dep.virtualFile]'s refresh-based resolution for the paths that do.
         */
        private fun depRootVirtualFile(
            dep: Dep,
            declaringRootVirtualFile: VirtualFile,
            depsDirectory: VirtualFile?,
            refresh: Boolean,
        ): VirtualFile? {
            // Mix checks a dep out into the deps directory and nowhere else, so a `deps` beside the declaring
            // `mix.exs` that isn't it holds nothing Mix reads. A written `path:` is read as written, under `deps/` or not.
            if (dep.fetched) {
                return depsDirectory?.findFileByRelativePath(dep.path.removePrefix(MIX_DEPS_DIRECTORY_PREFIX))
            }

            return dep.virtualFile(declaringRootVirtualFile, refresh)
        }

        /**
         * The content root of the Mix project whose `deps` directory Mix would install into.
         *
         * That is the innermost root containing [declaringRootVirtualFile], except for an umbrella
         * app: an app shares the umbrella's `deps`, `_build` and lock file and never has its own, so
         * a `deps` directory beside its `mix.exs` is debris from before it joined the umbrella.
         * Every other content root is a project in its own right and keeps its own `deps`, including
         * one that merely happens to sit inside another.
         */
        @RequiresReadLock
        private fun owningProjectRoot(
            project: Project,
            declaringRootVirtualFile: VirtualFile,
            projectRootVirtualFiles: Set<VirtualFile>,
            depsProjectByProjectRoot: MutableMap<VirtualFile, VirtualFile>,
        ): VirtualFile? {
            val root = projectRootVirtualFiles
                .validRoots()
                .filter { VfsUtilCore.isAncestor(it, declaringRootVirtualFile, false) }
                .maxByOrNull { it.path.length }
                ?: return null

            // An umbrella imported one module per app hands in only its apps, so requiring the
            // umbrella root to be among them would strand every such app.
            return depsProjectByProjectRoot.getOrPut(root) { Umbrellas.depsProjectOf(project, root) }
        }

        @RequiresReadLock
        private fun depsDirectoryOf(
            project: Project,
            declaringRootVirtualFile: VirtualFile,
            projectRootVirtualFiles: Set<VirtualFile>,
            depsProjectByProjectRoot: MutableMap<VirtualFile, VirtualFile>,
        ): VirtualFile? =
            owningProjectRoot(project, declaringRootVirtualFile, projectRootVirtualFiles, depsProjectByProjectRoot)
                ?.takeIfValidRoot()
                ?.let { Umbrellas.depsFolderOf(project, it) }

        /**
         * The deps the package file in [rootVirtualFile] declares, none where there is none. The file is found and read in
         * one read action because a write action between the two can drop its provider and leave the PsiFile invalid.
         * IncorrectOperationException can occur when the VirtualFile is no longer valid (e.g., deleted while we waited
         * for the lock).
         */
        @RequiresReadLock
        private fun depSetOf(psiManager: PsiManager, rootVirtualFile: VirtualFile, isDependency: Boolean): Set<Dep> {
            val root = rootVirtualFile.takeIfValidRoot() ?: return emptySet()
            val (packageManager, packageVirtualFile) = virtualFile(root) ?: return emptySet()
            val packagePsiFile = try {
                psiManager.findFile(packageVirtualFile)
            } catch (@Suppress("unused") error: IncorrectOperationException) {
                null
            }

            return packagePsiFile?.let { packagePsiFileToDepSet(packageManager, it, isDependency) }.orEmpty()
        }

        /**
         * Reads the dep-set from [packagePsiFile], whose caller holds the read lock.
         *
         * The result is cached via [CachedValueProvider] keyed on [packagePsiFile]'s modification
         * tracker. If a write action cancels the WARA and modifies a *different* file, the cached
         * value for this file remains valid - on restart the cache hit returns the previous result
         * without reparsing. This is correct: only a modification to [packagePsiFile] itself would
         * invalidate the cache and trigger a fresh parse.
         *
         * The [org.elixir_lang.package_manager.DepGatherer] is constructed freshly per WARA attempt (via [PackageManager.depGatherer])
         * so partial results from a cancelled attempt are never reused.
         */
        @RequiresReadLock
        private fun packagePsiFileToDepSet(
            packageManager: PackageManager,
            packagePsiFile: PsiFile,
            isDependency: Boolean
        ): Set<Dep> =
            // Two keys, because the dep set a file yields now depends on how the file was
            // reached, while a CachedValue outlives the resolution that populated it: one
            // module's run can hand in a root that another's reaches as a dependency.
            getCachedValue(packagePsiFile, if (isDependency) DEPENDENCY_DEP_SET else PROJECT_DEP_SET) {
                packageManager
                    .depGatherer(isDependency)
                    .apply { packagePsiFile.accept(this) }
                    .let { CachedValueProvider.Result.create(it.depSet.toSet(), packagePsiFile) }
            }
    }
}

private const val MIX_DEPS_DIRECTORY_PREFIX = "deps/"

private val PROJECT_DEP_SET: Key<CachedValue<Set<Dep>>> = Key.create("PROJECT_DEP_SET")
private val DEPENDENCY_DEP_SET: Key<CachedValue<Set<Dep>>> = Key.create("DEPENDENCY_DEP_SET")
