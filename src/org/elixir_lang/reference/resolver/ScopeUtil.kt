package org.elixir_lang.reference.resolver

import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtil
import com.intellij.openapi.module.impl.scopes.JdkScope
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.JdkOrderEntry
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.impl.LibraryScopeCache
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.search.DelegatingGlobalSearchScope
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.facet.FacetModels
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.CompiledFiles.Compilation
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.Project.MIX_EXS
import org.jetbrains.annotations.VisibleForTesting

/**
 * The [VirtualFile] that should drive module / scope selection for [element]: for a synthetic file, the on-disk file
 * it shows when that can be recovered, and otherwise the synthetic file itself.
 *
 * For normal files this is just `containingFile.originalFile.virtualFile`.  Files shown in the
 * commit / VCS diff view are backed by a synthetic [com.intellij.testFramework.LightVirtualFile]
 * which is not part of any module, so [ModuleUtil.findModuleForFile] returns null for it.  Depending
 * on whether the view provider's event system is enabled, that light file surfaces through either
 * `originalFile.virtualFile` or `viewProvider.virtualFile`; in both cases we map it back to the real
 * file via [recoverLocalFile].
 */
@VisibleForTesting
@RequiresReadLock
internal fun effectiveVirtualFile(element: PsiElement): VirtualFile? {
    // An injected fragment's own light file is never marked; its host's file may be.
    val containingFile = InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element) ?: return null

    val backingFile = containingFile.originalFile.virtualFile
        ?: containingFile.viewProvider.virtualFile

    return recoverLocalFile(backingFile) ?: backingFile
}

/**
 * The IDE module of [element]: for a file or folder in a module's content, that module; else the one the platform gives
 * it, or that of [virtualFile], its [effectiveVirtualFile] or the folder itself, where that is none.
 */
@RequiresReadLock
internal fun moduleOf(
    element: PsiElement,
    virtualFile: VirtualFile? = (element as? PsiDirectory)?.virtualFile ?: effectiveVirtualFile(element),
): Module? {
    fun holding() = virtualFile?.let { ModuleUtil.findModuleForFile(it, element.project) }

    // Under a library's root the platform gives a file or folder a module that uses the library, even in another's content.
    return if (element is PsiFileSystemItem) {
        holding() ?: ModuleUtil.findModuleForPsiElement(element)
    } else {
        ModuleUtil.findModuleForPsiElement(element) ?: holding()
    }
}

/**
 * Maps a synthetic diff / VCS [file] back to its real on-disk [VirtualFile], or null when [file] is
 * already a real local file (or nothing can be recovered).
 *
 * The diff platform marks these [com.intellij.testFramework.LightVirtualFile]s via
 * [SyntheticPsiFileSupport.markFile] with the original file URL.
 */
private fun recoverLocalFile(file: VirtualFile): VirtualFile? {
    if (file.isInLocalFileSystem) return null

    return SyntheticPsiFileSupport.getOriginalFileUrl(file)?.let { VirtualFileManager.getInstance().findFileByUrl(it) }
}

/**
 * Builds a search scope that covers [element]'s own file, the module owning it, its transitive
 * dependencies, and the SDK + non-SDK library sources attached to that specific module.
 *
 * Falls back to [GlobalSearchScope.allScope] when no module can be determined
 * (e.g. scratches).
 *
 * Elixir stubs are indexed from .ex source files (not .beam class files), so
 * defmodule declarations live in SDK and library source roots.
 * [GlobalSearchScope.moduleWithDependenciesAndLibrariesScope] only covers class roots
 * for library dependencies ([LibraryOrderEntry]), so we must explicitly unite with:
 *   - SDK source roots via [LibraryScopeCache.getScopeForSdk] per [JdkOrderEntry]
 *   - Non-SDK library source roots via [JdkScope] over each [LibraryOrderEntry]'s
 *     [OrderRootType.SOURCES] roots (e.g. `deps/ecto/lib`)
 *   - The roots of the Elixir SDK the module reads that none of its entries carries ([FacetModels.scope])
 *
 * Using the module's own root model (not
 * [com.intellij.openapi.roots.ProjectFileIndex.getOrderEntriesForFile]) keeps the
 * scope scoped to this module's dependencies only, preventing spurious "Choose Declaration"
 * results from sibling modules that share a module name but use a different SDK or library version.
 */
@RequiresReadLock
fun narrowedScope(element: PsiElement, project: Project): GlobalSearchScope {
    val virtualFile = effectiveVirtualFile(element)

    val module = moduleOf(element, virtualFile) ?: return GlobalSearchScope.allScope(project)

    val projectFileIndex = ProjectRootManager.getInstance(project).fileIndex
    val includeTests = virtualFile?.let { projectFileIndex.isInTestSourceContent(it) } ?: false

    val orderEntries = ModuleRootManager.getInstance(module).orderEntries

    val moduleScope = GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, includeTests)

    // An entry that names no SDK, as an inherited one does while the project has none, has no roots to add, and the
    // platform's scope for it is every file.
    val libraryScopeCache = LibraryScopeCache.getInstance(project)
    val sdkSourceScope = orderEntries
        .filterIsInstance<JdkOrderEntry>()
        .filter { it.jdkName != null }
        .fold(GlobalSearchScope.EMPTY_SCOPE as GlobalSearchScope) { acc, entry ->
            acc.uniteWith(libraryScopeCache.getScopeForSdk(entry))
        }

    // moduleWithDependenciesAndLibrariesScope covers library CLASS roots (ebin/) but not SOURCE
    // roots (deps/<lib>/lib/).  Without this, multiResolveProject finds only the beam ModuleImpl
    // and never the source defmodule, causing navigation to land on the decompiled .beam file
    // instead of the .ex source even when source roots are attached to the library.
    val librarySourceScope = orderEntries
        .filterIsInstance<LibraryOrderEntry>()
        .fold(GlobalSearchScope.EMPTY_SCOPE as GlobalSearchScope) { acc, entry ->
            val sourceRoots = entry.getRootFiles(OrderRootType.SOURCES)
            if (sourceRoots.isEmpty()) acc
            else acc.uniteWith(JdkScope(project, emptyArray(), sourceRoots, entry.libraryName))
        }

    val elixirSdkScope = FacetModels.getInstance(project).scope(module) ?: GlobalSearchScope.EMPTY_SCOPE

    val scope = moduleScope.uniteWith(sdkSourceScope).uniteWith(librarySourceScope).uniteWith(elixirSdkScope)

    if (virtualFile == null) return scope

    return compilingIn(module, virtualFile)?.let { compiledScope(module, scope, it) }
        ?: scope.uniteWith(GlobalSearchScope.fileScope(project, virtualFile))
}

/**
 * The `mix.exs` that compiles [file] in the project of [module], `null` where Mix doesn't compile it there: it is no
 * dependency's, that `mix.exs` is in [module]'s content, and it is one of the files that `mix.exs` compiles
 * ([CompiledFiles]).
 */
@RequiresReadLock
private fun compilingIn(module: Module, file: VirtualFile): VirtualFile? {
    val project = module.project
    val mixExs = MixExs.compiling(file, project) { null } ?: return null

    return mixExs.takeIf {
        ModuleRootManager.getInstance(module).fileIndex.isInContent(it) &&
            CompiledFiles.of(file, it, project) == Compilation.COMPILED &&
            MixExs.dependencyOf(project, file) == null
    }
}

/**
 * What code [mixExs] compiles reaches: [scope] without the project's files it is cut from ([ReachedFiles.cuts]), and
 * every file [mixExs] compiles in [module]'s content and its dependencies', whatever its folder's mark.
 */
private fun compiledScope(module: Module, scope: GlobalSearchScope, mixExs: VirtualFile): GlobalSearchScope {
    val reach = ReachedFiles(module, mixExs)

    return object : DelegatingGlobalSearchScope(scope.uniteWith(reach.moduleContent), mixExs) {
        override fun contains(file: VirtualFile): Boolean = reach.compiles(file) || scope.contains(file) && !reach.cuts(file)
    }
}

/** Whether code in [element]'s file is cut from a file of the project, as [narrowedScope] cuts it. */
@RequiresReadLock
internal fun cutFrom(element: PsiElement): (VirtualFile) -> Boolean {
    val virtualFile = effectiveVirtualFile(element)
    val module = moduleOf(element, virtualFile)
    val reach = module?.let { virtualFile?.let { compilingIn(module, it) }?.let { mixExs -> ReachedFiles(module, mixExs) } }

    return { file -> reach != null && !reach.compiles(file) && reach.cuts(file) }
}

/** What the code [mixExs] compiles in [module] reaches of the project's files. */
private class ReachedFiles(module: Module, private val mixExs: VirtualFile) {
    private val project = module.project
    private val fileIndex = ProjectRootManager.getInstance(project).fileIndex
    private val reached = CompiledFiles.reached(mixExs, project).folders
    private val dependencies = MixExs.Dependencies(project, mixExs.parent)

    val moduleContent: GlobalSearchScope = module.moduleContentWithDependenciesScope

    /** Whether [mixExs] compiles [file] in the module's content or its dependencies'. */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun compiles(file: VirtualFile): Boolean =
        moduleContent.contains(file) && CompiledFiles.of(file, mixExs, project) == Compilation.COMPILED

    /**
     * Whether [file], one [mixExs] doesn't compile ([compiles]), is one of the project's that Mix doesn't compile, or
     * compiles only in projects [mixExs]'s doesn't reach ([CompiledFiles.reached]). A `mix.exs` isn't: Mix loads it
     * before it compiles, so its modules are there to call.
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun cuts(file: VirtualFile): Boolean =
        file.name != MIX_EXS && fileIndex.isInContent(file) && unreached(file)

    private fun unreached(file: VirtualFile): Boolean {
        val dependency by lazy(LazyThreadSafetyMode.NONE) { dependencies.holding(file) }
        val compiling = MixExs.compiling(file, project) { dependency } ?: return false

        // A fetched dep's project is on the code path where a reached project declares it, which the reach doesn't follow.
        return CompiledFiles.of(file, compiling, project) == Compilation.NOT_COMPILED ||
            reached != null && compiling.parent !in reached && dependency == null && !CompiledFiles.mayCompileUnder(reached, file, project)
    }
}
