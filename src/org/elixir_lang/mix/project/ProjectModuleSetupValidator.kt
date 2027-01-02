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
import com.intellij.util.PathUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mixContentRoots
import org.jetbrains.jps.model.java.JavaResourceRootType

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
     * @param folderRelativePath  The path relative to the content root (e.g. `"test"`), or the content root's own name.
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
     * list of folder-mark discrepancies. [decided] is given each path it decides a mark for, whatever is there.
     *
     * **Threading**: must be called off the EDT (background thread).  The method accesses
     * [ModuleRootManager] which requires read access; the caller must either hold a read lock or
     * call this inside a `readAction { }` block.
     */
    @RequiresReadLock
    fun detectFolderMarkIssues(project: Project, decided: (String) -> Unit = {}): List<FolderMarkIssue> {
        ThreadingAssertions.assertBackgroundThread()

        val issues = mutableListOf<FolderMarkIssue>()
        val contentRootUrls = ProjectRootManager.getInstance(project).contentRootUrls

        for (module in ModuleManager.getInstance(project).modules) {
            for ((contentEntry, root) in module.mixContentRoots()) {
                ProgressManager.checkCanceled()
                val actualMarks = actualMarks(contentEntry)

                for ((url, relativePath, folderMark) in foldersToMark(project, root, contentRootUrls, actualMarks, decided = decided)) {
                    ProgressManager.checkCanceled()
                    val actualMark = actualMarks[url]
                    // A folder not on disk isn't told: Reconfigure marks by URL, so the mark is there when it appears.
                    if (actualMark == folderMark || root.findFileByRelativePath(relativePath) == null) continue
                    issues.add(
                        FolderMarkIssue(
                            moduleName = module.name,
                            folderRelativePath = relativePath.ifEmpty { root.name },
                            folderMark = folderMark,
                            currentState = actualMark?.displayName?.lowercase() ?: "unmarked",
                        )
                    )
                }
            }
        }

        return issues
    }

    /** A folder a Mix root's content entry should mark: its [url], its [relativePath] under that root, and [folderMark]. */
    data class MixFolder(val url: String, val relativePath: String, val folderMark: FolderMark)

    /**
     * The folders the content entry of the Mix project at [root] should mark: [canonicalFolderMarks] of [root] and, with
     * [umbrellaApps], in each of its umbrella apps under it, and each folder under [root] holding deps
     * ([Umbrellas.depsFoldersOf]) of [root], of those apps or of any of [contentRootUrls], as the deps sync reads them. A
     * folder at or inside another of [contentRootUrls] under [root] is left out: that root's own entry marks it. So is a
     * source path that is a file, as `elixirc_paths:` may name one. [decided] is given each path before that. A source
     * folder whose nearest marked folder above, by this or else by [actualMarks], has the same mark and isn't Resources is
     * left out too, as `test/support` is under `test`, unless [actualMarks] give it a mark of its own, which may be wrong.
     * With [marksStay], as the caller changes no mark that is there, a folder [actualMarks] give one is left out, and they
     * come first for the folder above.
     */
    @RequiresReadLock
    fun foldersToMark(
        project: Project,
        root: VirtualFile,
        contentRootUrls: List<String>,
        actualMarks: FolderMarks,
        umbrellaApps: Boolean = true,
        marksStay: Boolean = false,
        decided: (String) -> Unit = {},
    ): List<MixFolder> {
        val rootUrl = root.url
        val folders = listOf(root) + if (!umbrellaApps) emptyList() else Umbrellas.appFoldersInEntry(project, root)
        val canonical = folders.flatMap { folder ->
            val under = VfsUtilCore.getRelativePath(folder, root) ?: return@flatMap emptyList()
            canonicalFolderMarks(project, folder).map { (relativePath, folderMark) -> joined(under, relativePath) to folderMark }
        }
        val contentRoots = contentRootUrls.mapNotNull(VirtualFileManager.getInstance()::findFileByUrl)
        val depsFolders = Umbrellas.depsFoldersOf(project, (folders + contentRoots).distinct()).all.keys
            .filter { depsPath -> Umbrellas.isAtOrUnder(depsPath, root.path, strict = true) }
            .mapNotNull { depsPath -> FileUtil.getRelativePath(root.path, depsPath, '/') }
            .map { it to FolderMark.EXCLUDED }

        val marked = (canonical + depsFolders)
            .groupBy { (relativePath, _) -> Umbrellas.folderKey(joined(root.path, relativePath)) }
            // Deps kept in a folder named as a canonical source folder are excluded all the same.
            .mapValues { (_, marks) -> marks.firstOrNull { (_, folderMark) -> folderMark == FolderMark.EXCLUDED } ?: marks.first() }
            .mapValues { (_, mark) -> MixFolder(joined(rootUrl, mark.first), mark.first, mark.second) }
            .filterValues { contentRootBelow(rootUrl, it.url, contentRootUrls) == null }
            .onEach { (_, folder) -> decided(joined(root.path, folder.relativePath)) }
            .filterValues { it.folderMark == FolderMark.EXCLUDED || root.findFileByRelativePath(it.relativePath)?.isDirectory != false }

        fun markAbove(relativePath: String): FolderMark? {
            for (above in generateSequence(relativePath) { it.takeIf(String::isNotEmpty)?.let(PathUtil::getParentPath) }.drop(1)) {
                val url = joined(rootUrl, above)
                // Nothing below a folder marked Resources is compiled for its mark.
                if (actualMarks.isResources(url)) return null
                val listed = marked[Umbrellas.folderKey(joined(root.path, above))]?.folderMark
                val actual = actualMarks[url]
                return (if (marksStay) actual ?: listed else listed ?: actual) ?: continue
            }
            return null
        }

        return marked.filterValues { (url, relativePath, folderMark) ->
            if (actualMarks[url] != null) !marksStay else folderMark == FolderMark.EXCLUDED || markAbove(relativePath) != folderMark
        }.values.toList()
    }

    /**
     * The one of [contentRootUrls] below the content root at [rootUrl] whose entry marks the folder at [url], the innermost;
     * null where [rootUrl]'s does.
     */
    internal fun contentRootBelow(rootUrl: String, url: String, contentRootUrls: Collection<String>): String? {
        val (root, path) = listOf(rootUrl, url).map(VfsUtilCore::urlToPath)
        return contentRootUrls
            .filter {
                val contentRoot = VfsUtilCore.urlToPath(it)
                Umbrellas.isAtOrUnder(path, contentRoot) && Umbrellas.isAtOrUnder(contentRoot, root, strict = true)
            }
            .maxByOrNull(String::length)
    }

    private fun joined(folder: String, relativePath: String): String =
        if (folder.isEmpty() || relativePath.isEmpty()) folder + relativePath else "$folder/$relativePath"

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
        contentEntry.sourceFolders.filter { it.rootType is JavaResourceRootType }.mapTo(HashSet()) { Umbrellas.folderUrlKey(it.url) },
    )

    /**
     * A content entry's marks, by folder: a folder's URL in any spelling of it ([Umbrellas.folderUrlKey]) gives its mark,
     * Resources as Sources and Test Resources as Test Sources, and [isResources] tells those apart.
     */
    class FolderMarks(private val byKey: Map<String, FolderMark>, private val resourceKeys: Set<String> = emptySet()) {
        operator fun get(url: String): FolderMark? = byKey[Umbrellas.folderUrlKey(url)]

        fun isResources(url: String): Boolean = Umbrellas.folderUrlKey(url) in resourceKeys
    }
}
