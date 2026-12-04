package org.elixir_lang.mix.project.found

import com.intellij.openapi.module.Module
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.io.OSAgnosticPathUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.psi.ElixirFile

/**
 * Umbrellas among a project's modules, found as Mix's `apps_paths/1` finds an umbrella's apps: the folders under its
 * `apps_path:`, or those its `apps:` names, that hold a `mix.exs`. A module is found by its first content root.
 */
object Umbrellas {
    /**
     * Each umbrella app among [modules], to its root: the outermost umbrella it is under, as an umbrella app may be an
     * umbrella itself, taking the first module in [modules] whose apps it is among at each step. Umbrellas listing each
     * other have no outermost, so none of them is grouped.
     */
    @RequiresReadLock
    fun rootsOf(modules: Collection<Module>): Map<Module, Module> {
        val parents = buildMap {
            for (root in modules) {
                ProgressManager.checkCanceled()
                for (app in appsOf(root, modules)) {
                    ProgressManager.checkCanceled()
                    putIfAbsent(app, root)
                }
            }
        }
        return parents.keys.mapNotNull { app -> outermost(app, parents)?.let { app to it } }.toMap()
    }

    /** The umbrella [parents] puts [app] under, outermost, or null when following them comes back round. */
    private fun outermost(app: Module, parents: Map<Module, Module>): Module? {
        val seen = mutableSetOf(app)
        var root = parents.getValue(app)
        while (seen.add(root)) {
            ProgressManager.checkCanceled()
            root = parents[root] ?: return root
        }
        return null
    }

    /** The apps of the umbrella [root] among [modules], in their order. */
    @RequiresReadLock
    fun appsOf(root: Module, modules: Collection<Module>): List<Module> {
        val appFolders = folderOf(root)?.let { appFolders(root.project, it) }.orEmpty()
        if (appFolders.isEmpty()) return emptyList()
        return modules.filter { it != root && folderOf(it) in appFolders }
    }

    private fun folderOf(module: Module): VirtualFile? = ModuleRootManager.getInstance(module).contentRoots.firstOrNull()

    /** The app folders of the umbrella whose `mix.exs` is in [folder]; none where Mix's answer isn't known. */
    @RequiresReadLock
    private fun appFolders(project: Project, folder: VirtualFile): Set<VirtualFile> {
        val mixExs = folder.findChild(MIX_EXS)?.let { PsiManager.getInstance(project).findFile(it) } as? ElixirFile ?: return emptySet()
        // An absolute `apps_path:` names no folder under the umbrella's.
        val appsPath = (ProjectKeywords.appsPath(mixExs) as? Reading.Written)?.value?.takeUnless(OSAgnosticPathUtil::isAbsolute)
            ?: return emptySet()
        val appsFolder = folder.findFileByRelativePath(appsPath)?.takeIf { it.isDirectory } ?: return emptySet()
        val candidates = when (val apps = ProjectKeywords.apps(mixExs)) {
            Reading.Absent -> appsFolder.children.toList()
            is Reading.Written -> apps.value.mapNotNull(appsFolder::findChild)
            else -> return emptySet()
        }
        return candidates.filterTo(mutableSetOf()) { candidate -> candidate.findChild(MIX_EXS)?.isDirectory == false }
    }
}
