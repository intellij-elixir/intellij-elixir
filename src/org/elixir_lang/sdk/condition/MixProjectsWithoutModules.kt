package org.elixir_lang.sdk.condition

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.project.found.offeredWithNoModule

/** Umbrella [apps], by name, that are plain folders of [umbrella], their umbrella's module. */
data class AppsWithoutModules(val umbrella: String, val apps: List<String>)

/**
 * The [folders] of the Mix projects with no module that the user is yet to answer for: the apps [inUmbrellas], and the
 * [paths] of the others from the project's folder, each by name.
 */
data class MixProjectsWithoutModules(
    val folders: Set<VirtualFile> = emptySet(),
    val inUmbrellas: List<AppsWithoutModules> = emptyList(),
    val paths: List<String> = emptyList(),
) {
    companion object {
        @RequiresReadLock
        internal fun of(project: Project): MixProjectsWithoutModules {
            val folders = offeredWithNoModule(project).toSet()
            val fileIndex = ProjectFileIndex.getInstance(project)
            val appsByRoot = folders.groupBy(fileIndex::getContentRootForFile)
                .mapNotNull { (root, held) -> root?.let { it to held.intersect(Umbrellas.appFoldersInEntry(project, it).toSet()) } }
                .filter { (_, apps) -> apps.isNotEmpty() }
            val inUmbrellas = appsByRoot.mapNotNull { (root, apps) ->
                fileIndex.getModuleForFile(root)?.let { AppsWithoutModules(it.name, apps.map(VirtualFile::getName).sortedWith(byName { name -> name })) }
            }
            val others = folders - appsByRoot.flatMapTo(HashSet()) { (_, apps) -> apps }
            return MixProjectsWithoutModules(
                folders,
                inUmbrellas.sortedWith(byName(AppsWithoutModules::umbrella)),
                others.map { pathIn(project, it) }.sortedWith(byName { it }),
            )
        }

        /** [folder]'s path from [project]'s own, whose name stands for itself. */
        private fun pathIn(project: Project, folder: VirtualFile): String =
            project.fromMainFolder(folder.path).let { if (it == ".") folder.name else it }
    }
}
