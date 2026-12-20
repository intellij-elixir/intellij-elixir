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
import com.intellij.psi.PsiElement
import com.intellij.psi.search.DelegatingGlobalSearchScope
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.facet.FacetModels
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.CompiledFiles.Compilation
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.Umbrellas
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

/** The IDE module of [element], or of [virtualFile], its [effectiveVirtualFile], where [element] itself is in none. */
@RequiresReadLock
internal fun moduleOf(element: PsiElement, virtualFile: VirtualFile? = effectiveVirtualFile(element)): Module? =
    ModuleUtil.findModuleForPsiElement(element)
        ?: virtualFile?.let { ModuleUtil.findModuleForFile(it, element.project) }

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
 * Builds a search scope that covers the module owning [element], its transitive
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
 *   - On a small IDE, the roots of the SDK the module's Elixir facet names ([FacetModels.scope])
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

    val facetSdkScope = FacetModels.getInstance(project).scope(module) ?: GlobalSearchScope.EMPTY_SCOPE

    val scope = moduleScope.uniteWith(sdkSourceScope).uniteWith(librarySourceScope).uniteWith(facetSdkScope)

    return virtualFile?.let { compilingIn(module, it) }?.let { compiledScope(module, scope, it) } ?: scope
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
            Umbrellas.dependencyOf(project, file, MixExs.dependencyFolders(project, file)) == null
    }
}

/**
 * What code [mixExs] compiles reaches: [scope] without the project's files Mix doesn't compile, and every file [mixExs]
 * compiles in [module]'s content and its dependencies', whatever its folder's mark. A `mix.exs` stays: Mix loads it
 * before it compiles, so its modules are there to call.
 */
private fun compiledScope(module: Module, scope: GlobalSearchScope, mixExs: VirtualFile): GlobalSearchScope {
    val project = module.project
    val fileIndex = ProjectRootManager.getInstance(project).fileIndex
    val moduleContent = module.moduleContentWithDependenciesScope

    return object : DelegatingGlobalSearchScope(scope.uniteWith(moduleContent), mixExs) {
        override fun contains(file: VirtualFile): Boolean =
            moduleContent.contains(file) && CompiledFiles.of(file, mixExs, project) == Compilation.COMPILED ||
                scope.contains(file) &&
                !(file.name != MIX_EXS && fileIndex.isInContent(file) && CompiledFiles.of(file, project) == Compilation.NOT_COMPILED)
    }
}
