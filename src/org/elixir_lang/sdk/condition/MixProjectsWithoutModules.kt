package org.elixir_lang.sdk.condition

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.project.found.offeredWithNoModule

/**
 * The [folders] of the Mix projects with no module that the user is yet to answer for, and their [paths] from the
 * project's folder, by name.
 */
data class MixProjectsWithoutModules(val folders: Set<VirtualFile> = emptySet(), val paths: List<String> = emptyList()) {
    companion object {
        @RequiresReadLock
        internal fun of(project: Project): MixProjectsWithoutModules {
            val folders = offeredWithNoModule(project).toSet()
            return MixProjectsWithoutModules(folders, folders.map { pathIn(project, it) }.sortedWith(byName { it }))
        }

        /** [folder]'s path from [project]'s own, whose name stands for itself. */
        private fun pathIn(project: Project, folder: VirtualFile): String =
            project.fromMainFolder(folder.path).let { if (it == ".") folder.name else it }
    }
}
