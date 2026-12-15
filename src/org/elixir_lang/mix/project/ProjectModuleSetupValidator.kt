package org.elixir_lang.mix.project

import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mixContentRoots

/**
 * Validates each Elixir Mix module's folder marks.
 *
 * Threading: accesses [ModuleRootManager] which requires read access.  Callers must either hold a read lock
 * or call this inside a `readAction { }` block.
 */
object ProjectModuleSetupValidator {

    /**
     * A single folder-mark discrepancy found in a Mix module.
     *
     * @param moduleName          The IntelliJ module name (e.g. `"my_app"`).
     * @param folderRelativePath  The path relative to the content root (e.g. `"test"`).
     * @param currentState        Human-readable description of the actual state
     *                            (`"unmarked"`, `"sources"`, `"test sources"`, or `"excluded"`).
     */
    data class FolderMarkIssue(
        val moduleName: String,
        val folderRelativePath: String,
        val folderMark: FolderMark,
        val currentState: String,
    )

    /**
     * Inspects every module in [project] whose content root contains a `mix.exs` and returns a
     * list of folder-mark discrepancies.
     *
     * **Threading**: must be called off the EDT (background thread).  The method accesses
     * [ModuleRootManager] which requires read access; the caller must either hold a read lock or
     * call this inside a `readAction { }` block.
     */
    @RequiresReadLock
    fun detectFolderMarkIssues(project: Project): List<FolderMarkIssue> {
        ThreadingAssertions.assertBackgroundThread()

        val issues = mutableListOf<FolderMarkIssue>()
        val contentRootUrls = ProjectRootManager.getInstance(project).contentRootUrls

        for (module in ModuleManager.getInstance(project).modules) {
            for ((contentEntry, root) in module.mixContentRoots()) {
                ProgressManager.checkCanceled()
                val actualMarks = actualMarks(contentEntry)

                for ((url, relativePath, folderMark) in foldersToMark(project, root, contentRootUrls)) {
                    ProgressManager.checkCanceled()
                    val actualMark = actualMarks[url]
                    // A folder not on disk isn't told: Reconfigure marks by URL, so the mark is there when it appears.
                    if (actualMark == folderMark || root.findFileByRelativePath(relativePath) == null) continue
                    issues.add(
                        FolderMarkIssue(
                            moduleName = module.name,
                            folderRelativePath = relativePath,
                            folderMark = folderMark,
                            currentState = actualMark?.displayName?.lowercase() ?: "unmarked",
                        )
                    )
                }
            }
        }

        return issues
    }

    /**
     * Whether [detectFolderMarkIssues] may read the file at [relativeKey] under a content root or an umbrella's app
     * folder, or a folder above one it reads: any `mix.exs`, which says where an umbrella's apps are, or a marked path.
     * [relativeKey] is the file's [Umbrellas.folderKey] relative to that folder's.
     */
    fun readsAt(relativeKey: String): Boolean =
        relativeKey.substringAfterLast('/') == MIX_EXS ||
            CANONICAL_FOLDER_MARKS.any { FileUtil.startsWith(it.relativePath, relativeKey, true) } ||
            FileUtil.startsWith(Umbrellas.DEPS, relativeKey, true)

    /** A folder a Mix root's content entry should mark: its [url], its [relativePath] under that root, and [folderMark]. */
    data class MixFolder(val url: String, val relativePath: String, val folderMark: FolderMark)

    /**
     * The folders the content entry of the Mix project at [root] should mark: [CANONICAL_FOLDER_MARKS] in [root] and, with
     * [umbrellaApps], in each of its umbrella apps under it, and each folder under [root] holding deps
     * ([Umbrellas.depsFoldersOf]) of [root], of those apps or of any of [contentRootUrls], as the deps sync reads them. A
     * folder at or inside another of [contentRootUrls] under [root] is left out: that root's own entry marks it.
     */
    @RequiresReadLock
    fun foldersToMark(
        project: Project,
        root: VirtualFile,
        contentRootUrls: List<String>,
        umbrellaApps: Boolean = true,
    ): List<MixFolder> {
        val rootUrl = root.url
        val nested = contentRootUrls.filter { it != rootUrl && VfsUtilCore.isEqualOrAncestor(rootUrl, it) }
        fun covered(url: String) = nested.any { VfsUtilCore.isEqualOrAncestor(it, url) }
        val folders = listOf(root) + if (!umbrellaApps) emptyList() else Umbrellas.appFoldersInEntry(project, root)
        val canonical = folders.flatMap { folder ->
            val prefix = VfsUtilCore.getRelativePath(folder, root)?.let { if (it.isEmpty()) it else "$it/" } ?: return@flatMap emptyList()
            CANONICAL_FOLDER_MARKS.map { (relativePath, folderMark) -> prefix + relativePath to folderMark }
        }
        val contentRoots = contentRootUrls.mapNotNull(VirtualFileManager.getInstance()::findFileByUrl)
        val depsFolders = Umbrellas.depsFoldersOf(project, (folders + contentRoots).distinct()).all.keys
            .filter { depsPath -> Umbrellas.isAtOrUnder(depsPath, root.path, strict = true) }
            .mapNotNull { depsPath -> FileUtil.getRelativePath(root.path, depsPath, '/') }
            .map { it to FolderMark.EXCLUDED }

        return (canonical + depsFolders)
            .groupBy { (relativePath, _) -> Umbrellas.folderKey("${root.path}/$relativePath") }.values
            // Deps kept in a folder named as a canonical source folder are excluded all the same.
            .map { marks -> marks.firstOrNull { (_, folderMark) -> folderMark == FolderMark.EXCLUDED } ?: marks.first() }
            .map { (relativePath, folderMark) -> MixFolder("$rootUrl/$relativePath", relativePath, folderMark) }
            .filterNot { covered(it.url) }
    }

    /** Each folder [contentEntry] marks to its mark: excluded where it is both a source and excluded. */
    fun actualMarks(contentEntry: ContentEntry): FolderMarks = FolderMarks(
        buildMap {
            for (sourceFolder in contentEntry.sourceFolders) {
                put(Umbrellas.folderUrlKey(sourceFolder.url), if (sourceFolder.isTestSource) FolderMark.TEST_SOURCES else FolderMark.SOURCES)
            }
            for (excludeUrl in contentEntry.excludeFolderUrls) {
                put(Umbrellas.folderUrlKey(excludeUrl), FolderMark.EXCLUDED)
            }
        },
    )

    /** A content entry's marks, by folder: a folder's URL in any spelling of it ([Umbrellas.folderUrlKey]) gives its mark. */
    class FolderMarks(private val byKey: Map<String, FolderMark>) {
        operator fun get(url: String): FolderMark? = byKey[Umbrellas.folderUrlKey(url)]
    }
}
