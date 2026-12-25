package org.elixir_lang

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlin.collections.List
import kotlin.collections.emptyList
import kotlin.collections.isNotEmpty
import kotlin.collections.mapNotNull
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.mix.Project.MIX_EXS

data class MixContentRoot(
    val contentEntry: ContentEntry,
    val root: VirtualFile,
)

/** Whether this is an Elixir module by its type: the modules the build process compiles. */
fun Module.isElixirModuleType(): Boolean = ModuleType.get(this).id == ELIXIR_MODULE_TYPE_ID

// Work queued before a module is removed or its project closes can still hold it, and a disposed module's FacetManager
// logs an error.
fun Module.isElixirModule(): Boolean = !isDisposed && isElixirModule(FacetManager.getInstance(this))

/** [isElixirModule] by [facets], this module's saved facets or the ones a dialog would save. */
fun Module.isElixirModule(facets: FacetModel): Boolean = isElixirModuleType() || facets.getFacetByType(Facet.ID) != null

/**
 * This content root, while its file is valid: the model can hand back an invalid file, even within one read action, and
 * a root kept from an earlier read action can have been invalidated since.
 */
@RequiresReadLock
fun VirtualFile.takeIfValidRoot(): VirtualFile? = takeIf(VirtualFile::isValid)

@RequiresReadLock
fun Iterable<VirtualFile>.validRoots(): List<VirtualFile> = mapNotNull { it.takeIfValidRoot() }

@RequiresReadLock
fun Module.validContentRoots(): List<VirtualFile> =
    ModuleRootManager.getInstance(this).contentRoots.asIterable().validRoots()

@RequiresReadLock
fun Project.validContentRoots(): List<VirtualFile> =
    ProjectRootManager.getInstance(this).contentRoots.asIterable().validRoots()

@RequiresReadLock
fun Module.mixContentRoots(): List<MixContentRoot> {
    if (!isElixirModule()) return emptyList()

    return ModuleRootManager.getInstance(this).contentEntries.mapNotNull { entry ->
        val root = entry.file?.takeIfValidRoot() ?: return@mapNotNull null
        if (root.findChild(MIX_EXS) == null) return@mapNotNull null
        MixContentRoot(entry, root)
    }
}

@RequiresReadLock
fun Module.isElixirMixModule(): Boolean = mixContentRoots().isNotEmpty()
