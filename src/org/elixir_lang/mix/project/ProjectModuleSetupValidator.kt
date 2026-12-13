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
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mixContentRoots

/**
 * Validates each Elixir Mix module's folder marks against the canonical specification defined in
 * [CANONICAL_FOLDER_MARKS] (which mirrors [org.elixir_lang.mix.Project.addFolders]).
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
     * @param folderMark        The mark that `addFolders()` would apply.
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
     * list of folder-mark discrepancies relative to [CANONICAL_FOLDER_MARKS].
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

                for ((url, relativePath, folderMark) in foldersToMark(root, contentRootUrls)) {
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
     * Whether [detectFolderMarkIssues] reads the file at [relativePath] under a content root, or a folder above one it
     * reads: a marked path, a `mix.exs`, an umbrella's `apps` and its apps, and inside an app what it reads in a root.
     * [caseSensitive] is the content root's.
     */
    fun readsAt(relativePath: String, caseSensitive: Boolean): Boolean {
        val inRoot =
            if (FileUtil.startsWith(relativePath, "apps", caseSensitive)) {
                relativePath.split('/', limit = 3).getOrNull(2) ?: return true
            } else {
                relativePath
            }

        return inRoot.equals(MIX_EXS, ignoreCase = !caseSensitive) ||
            CANONICAL_FOLDER_MARKS.any { FileUtil.startsWith(it.relativePath, inRoot, caseSensitive) }
    }

    /** A folder a Mix root's content entry should mark: its [url], its [relativePath] under that root, and [folderMark]. */
    data class MixFolder(val url: String, val relativePath: String, val folderMark: FolderMark)

    /**
     * The folders the content entry of the Mix project at [root] should mark: [CANONICAL_FOLDER_MARKS] in [root], and, with
     * [umbrellaApps], in each umbrella app under its `apps` that has a `mix.exs`. A folder at or inside another of
     * [contentRootUrls] under [root] is left out: that root's own entry marks it.
     */
    @RequiresReadLock
    fun foldersToMark(root: VirtualFile, contentRootUrls: List<String>, umbrellaApps: Boolean = true): List<MixFolder> {
        val rootUrl = root.url
        val nested = contentRootUrls.filter { it != rootUrl && VfsUtilCore.isEqualOrAncestor(rootUrl, it) }
        val apps = if (!umbrellaApps) emptyList() else root.findChild("apps")?.children.orEmpty()
            .filter { it.isDirectory && it.findChild(MIX_EXS) != null }
            .map { "apps/${it.name}/" }

        return (listOf("") + apps)
            .flatMap { prefix ->
                CANONICAL_FOLDER_MARKS.map { canonical ->
                    val relativePath = prefix + canonical.relativePath
                    MixFolder("$rootUrl/$relativePath", relativePath, canonical.folderMark)
                }
            }
            .filterNot { folder -> nested.any { VfsUtilCore.isEqualOrAncestor(it, folder.url) } }
    }

    // Build a unified map: folder URL -> its actual mark (using the same
    // FolderMark enum so comparison is a simple equality check).
    private fun actualMarks(contentEntry: ContentEntry): Map<String, FolderMark> = buildMap {
        for (sourceFolder in contentEntry.sourceFolders) {
            put(sourceFolder.url, if (sourceFolder.isTestSource) FolderMark.TEST_SOURCES else FolderMark.SOURCES)
        }
        for (excludeUrl in contentEntry.excludeFolderUrls) {
            put(excludeUrl, FolderMark.EXCLUDED)
        }
    }
}
