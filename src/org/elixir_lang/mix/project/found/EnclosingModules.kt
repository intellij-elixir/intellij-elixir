package org.elixir_lang.mix.project.found

import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ContentFolder
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.SourceFolder
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.jetbrains.jps.model.JpsElement
import org.jetbrains.jps.model.module.JpsModuleSourceRootType

/**
 * Takes the folders in each of [made], the new modules by content root, off the other modules of [project] that mark them,
 * as a folder marked by both belongs to both. One that its new module doesn't mark moves there. A folder in another
 * content root below a new one is left as it is.
 */
@RequiresWriteLock
internal fun takeFoldersOffModulesAround(project: Project, made: Map<VirtualFile, Module>) {
    if (made.isEmpty()) return
    val madeByUrl = made.mapKeys { (root, _) -> root.url }
    val entriesByModule = ModuleManager.getInstance(project).modules.associateWith { ModuleRootManager.getInstance(it).contentEntries }
    val rootUrls = entriesByModule.values.flatMap { entries -> entries.map(ContentEntry::getUrl) }

    /** The new module that the folder at [url], marked in the content root at [entryUrl], is in. */
    fun taker(url: String, entryUrl: String): Module? =
        ProjectModuleSetupValidator.contentRootBelow(entryUrl, url, rootUrls)?.let(madeByUrl::get)

    for ((module, entries) in entriesByModule) {
        if (module in made.values) continue
        for (entry in entries) {
            if (made.keys.none { Umbrellas.isAtOrUnder(it.path, VfsUtilCore.urlToPath(entry.url), strict = true) }) continue
            val taken = (entry.sourceFolders.asIterable<ContentFolder>() + entry.excludeFolders)
                .groupBy { taker(it.url, entry.url) }
            for ((taker, folders) in taken) {
                if (taker == null) continue
                ModuleRootModificationUtil.updateModel(taker) { model -> addUnmarked(model.contentEntries.single(), folders) }
            }
            val urls = (taken - null).values.flatten().mapTo(HashSet(), ContentFolder::getUrl)
            if (urls.isNotEmpty()) ModuleRootModificationUtil.updateModel(module) { model -> unmark(model.contentEntries.single { it.url == entry.url }, urls) }
        }
    }
}

/** Marks each of [folders] that [entry] doesn't mark as another module did, but never excludes the whole of [entry]. */
private fun addUnmarked(entry: ContentEntry, folders: List<ContentFolder>) {
    val marks = ProjectModuleSetupValidator.actualMarks(entry)
    for (folder in folders) {
        when {
            marks[folder.url] != null -> {}
            folder is SourceFolder -> addSourceFolder(entry, folder, folder.rootType)
            Umbrellas.folderUrlKey(folder.url) != Umbrellas.folderUrlKey(entry.url) -> entry.addExcludeFolder(folder.url)
        }
    }
}

private fun <P : JpsElement> addSourceFolder(entry: ContentEntry, folder: SourceFolder, type: JpsModuleSourceRootType<P>) {
    val properties = folder.jpsElement.getProperties(type) ?: type.createDefaultProperties()
    entry.addSourceFolder(folder.url, type, properties)
}

private fun unmark(entry: ContentEntry, urls: Set<String>) {
    entry.sourceFolders.filter { it.url in urls }.forEach(entry::removeSourceFolder)
    entry.excludeFolderUrls.filter(urls::contains).forEach(entry::removeExcludeFolder)
}
