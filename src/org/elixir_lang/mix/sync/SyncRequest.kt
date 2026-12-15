package org.elixir_lang.mix.sync

import com.google.common.annotations.VisibleForTesting
import com.intellij.openapi.module.Module
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.util.PathUtil
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.Project as MixProject

/**
 * A classified request produced from a single VFS event by [classifyVfsEvent].
 *
 * The sealed class covers all event types that [MixDepsBulkFileListener] needs to act on.
 * Listener-produced requests are deliberately path-shaped and unresolved: the listener does cheap
 * path inspection only, while [MixDepsSyncService] resolves modules/content roots later under read
 * access. All requests carry [requestedAtNs] so the service layer can log queue-wait latency
 * without an additional model change later.
 *
 * Coalescing rules (enforced by the service drain):
 * - [All] supersedes any pending [DepsRoot] or [DepRoot] requests.
 * - [DeleteAll] supersedes any pending [DepsRoot] or [DepRoot] requests for the same tree.
 * - Deletes drain before syncs to preserve the ordering of the existing `flushPending()` semantics.
 */
sealed class SyncRequest(
    /** Nanosecond timestamp captured at classification time, used for queue-wait latency logging. */
    val requestedAtNs: Long = System.nanoTime()
) {
    /** Sync all deps across all content roots (e.g. `_build` structural change). */
    object All : SyncRequest()

    /** Sync all deps under one folder holding deps (e.g. that folder was created). */
    data class DepsRoot(val depsRoot: VirtualFile) : SyncRequest()

    /**
     * Sync a single dep directory.
     *
     * [contentRootUrl] is the project whose deps the dep's folder holds, as [DeleteAll]'s is, set once the request is
     * resolved.
     */
    data class DepRoot(val depRoot: VirtualFile, val contentRootUrl: String? = null) : SyncRequest()

    /**
     * Unresolved `_build` path that maps to a dep sync scoped to [contentRootCandidate]'s content
     * root. The service validates the candidate under read access and converts it to [SyncRoot].
     */
    data class BuildPath(val contentRootCandidate: VirtualFile) : SyncRequest()

    /**
     * Resolved content-root-scoped sync request produced from [BuildPath] once the service has
     * confirmed [contentRootUrl] is a real module content root.
     *
     * The service enumerates `deps/` under that single content root rather than scanning all
     * content roots as [All] would. This scopes `_build` structural events to the one root that
     * changed, avoiding unnecessary cross-root work.
     */
    data class SyncRoot(val contentRootUrl: String) : SyncRequest()

    /**
     * Unresolved `_build/<env>/lib/<dep>` or `_build/<env>/lib/<dep>/ebin` path.
     *
     * The service validates [contentRootCandidate] and resolves [depName] to `deps/<dep>` later.
     */
    data class BuildDep(val contentRootCandidate: VirtualFile, val depName: String) : SyncRequest()

    /**
     * Unresolved `_build/<env>/consolidated/` or `_build/<env>/lib/<app>/consolidated/` path change.
     *
     * Produced when a `.beam` file is created inside either. The service
     * validates [contentRootCandidate] under read access and then triggers only the consolidated
     * library sync (not a full dep rescan).
     */
    data class Consolidated(val contentRootCandidate: VirtualFile) : SyncRequest()

    /**
     * [contentRootUrl] is the project whose deps the folder holds, whose dep libraries it deletes. The listener can't
     * read it, so it is set once the request is resolved.
     */
    data class DeleteAll(val depsUrl: String, val contentRootUrl: String? = null) : SyncRequest()

    /** Delete the single project library named [depName]. */
    data class DeleteOne(
        val depName: String,
        val depsUrl: String,
        val contentRootUrl: String? = null,
    ) : SyncRequest()

    /**
     * Unresolved `mix.exs` content-change request.
     *
     * Produced by [MixDepsBulkFileListener]. The service resolves this to [SyncModule] only if the
     * file is directly under a module content root.
     */
    data class MixFile(val mixFile: VirtualFile) : SyncRequest()

    /**
     * Re-resolve and sync the library/module dependencies for a single [Module].
     *
     * Kept for direct service callers and tests. Listener-side classification produces [MixFile]
     * instead, and the service resolves it during drain.
     */
    data class SyncModule(val moduleName: String) : SyncRequest() {
        constructor(module: Module) : this(module.name)
    }
}

private val SOURCE_NAMES get() = MIX_DEP_SOURCE_DIR_NAMES

/**
 * Classifies a single VFS event into a [SyncRequest], or returns `null` if the event does not
 * affect Mix deps or build output.
 *
 * [folders] is the scan's latest [Umbrellas.MixFolders], whose deps paths and leftovers say which folders hold deps; null
 * before the first scan, when only `mix.exs` and `_build` are classified, and the listener holds the event's file for
 * [classifyHeld].
 *
 * This is the dep-watcher-specific layer-2 classifier. It produces fine-grained, path-shaped
 * [SyncRequest] instances from structural path matching. It is intentionally separate from
 * [MixEventClassifier.isDepsPathForRoot], which is a coarser boolean used only for root-scoping.
 *
 * It reads no project model. [MixDepsSyncService] validates module/content-root ownership later under read access.
 *
 * Delete events:
 * - a deps path or leftover -> [SyncRequest.DeleteAll] with the deleted dir's URL
 * - a dep in one -> [SyncRequest.DeleteOne] with the dep name and the deps folder's URL
 * - a folder above a deps path -> [SyncRequest.DeleteAll] with that deps path's URL
 * - anything else that matches the path rules below -> sync request
 *
 * Create/change events (and non-delete events routed through the path rules):
 * - `mix.exs` content change -> [SyncRequest.MixFile]
 * - `_build` -> [SyncRequest.BuildPath]
 * - `_build/<env>` -> [SyncRequest.BuildPath]
 * - `_build/<env>/consolidated` or `_build/<env>/lib` -> [SyncRequest.BuildPath]
 * - `<deps path>/<dep>/lib|src|priv|c_src` -> [SyncRequest.DepRoot] (the `<deps path>/<dep>` dir)
 * - `_build/<env>/lib/<dep>` -> [SyncRequest.BuildDep]
 * - `_build/<env>/lib/<dep>/ebin` -> [SyncRequest.BuildDep]
 * - `_build/<env>/lib/<app>/consolidated`, or a file in it -> [SyncRequest.Consolidated]
 * - a deps path created, or made with a folder above it -> [SyncRequest.DepsRoot]
 * - a dep created in one -> [SyncRequest.DepRoot]
 * - anything else -> `null`
 */
fun classifyVfsEvent(event: VFileEvent, folders: Umbrellas.MixFolders?): SyncRequest? =
    when (event) {
        is VFileDeleteEvent -> folders?.let { classifyDeleted(event.file.url, it) } ?: classifyByPath(event.file, folders)
        is VFileCreateEvent -> event.file?.let { file -> folders?.let { classifyCreated(file, it) } ?: classifyByPath(file, folders) }
        is VFileContentChangeEvent ->
            if (event.file.name == MixProject.MIX_EXS) SyncRequest.MixFile(event.file)
            else classifyByPath(event.file, folders)
        else -> classifyByPath(event.file ?: return null, folders)
    }

/** The URL of the file a create, delete, move or copy [event] made, took or moved, which a deps path may hold. */
internal fun heldUrlOf(event: VFileEvent): String? =
    when (event) {
        is VFileCreateEvent -> "${event.parent.url}/${event.childName}"
        is VFileDeleteEvent, is VFileMoveEvent -> event.file?.url
        is VFileCopyEvent -> "${event.newParent.url}/${event.newChildName}"
        else -> null
    }

/**
 * Classifies the file at [url], held by the listener from before the first scan published [folders], as the listener
 * would have classified the event, but by whether the file is there now.
 */
internal fun classifyHeld(url: String, folders: Umbrellas.MixFolders): SyncRequest? {
    val fileManager = VirtualFileManager.getInstance()
    val file = fileManager.findFileByUrl(url)
    return if (file != null) {
        classifyCreated(file, folders) ?: file.parent?.let { classifySourceFolder(file.name, it, folders) }
    } else {
        classifyDeleted(url, folders) ?: fileManager.findFileByUrl(PathUtil.getParentPath(url))?.let { parent ->
            classifySourceFolder(PathUtil.getFileName(url), parent, folders)
        }
    }
}

private fun classifyDeleted(url: String, folders: Umbrellas.MixFolders): SyncRequest? {
    val path = VfsUtilCore.urlToPath(url)
    return when {
        folders.holdsDeps(path) -> SyncRequest.DeleteAll(url)
        folders.holdsDeps(PathUtil.getParentPath(path)) -> SyncRequest.DeleteOne(PathUtil.getFileName(path), PathUtil.getParentPath(url))
        else -> folders.depsPathsBelow(path).let { depsPaths ->
            when (depsPaths.size) {
                0 -> null
                1 -> SyncRequest.DeleteAll(VirtualFileManager.constructUrl(VirtualFileManager.extractProtocol(url) ?: return null, depsPaths.single()))
                else -> SyncRequest.All
            }
        }
    }
}

/**
 * The deps paths a folder made or removed at [path] makes or removes for one of the deps projects keeping their deps
 * there ([Umbrellas.makesDepsPath]), as `vendor` does for `vendor/deps`.
 */
private fun Umbrellas.MixFolders.depsPathsBelow(path: String): List<String> =
    depsPaths.filter { (depsPath, depsProjects) -> depsProjects.any { Umbrellas.makesDepsPath(path, depsPath, it) } }.keys.toList()

/** A leftover too, as its libraries go when it does. */
private fun Umbrellas.MixFolders.holdsDeps(path: String): Boolean = path in depsPaths || path in leftovers

private fun classifyCreated(file: VirtualFile, folders: Umbrellas.MixFolders): SyncRequest? =
    when {
        file.path in folders.depsPaths -> SyncRequest.DepsRoot(file)
        file.parent?.path in folders.depsPaths -> SyncRequest.DepRoot(file)
        else -> folders.depsPathsBelow(file.path).let { depsPaths ->
            when (depsPaths.size) {
                0 -> null
                // Made with the folder or not at all, so a folder made only later is heard as itself.
                1 -> file.fileSystem.findFileByPath(depsPaths.single())?.let(SyncRequest::DepsRoot)
                else -> SyncRequest.All
            }
        }
    }

/** A source folder [name] of the dep [parent] in a deps path. */
private fun classifySourceFolder(name: String, parent: VirtualFile, folders: Umbrellas.MixFolders): SyncRequest? =
    SyncRequest.DepRoot(parent).takeIf { name in SOURCE_NAMES && parent.parent?.path in folders.depsPaths }

/**
 * Path-based classification shared by create, change, and fall-through delete events.
 *
 * Performs only cheap path-shape checks, and reads [folders] as [classifyVfsEvent] does. It does not call project-model
 * APIs; the service validates whether candidate content roots are real module content roots during drain.
 */
@VisibleForTesting
internal fun classifyByPath(file: VirtualFile, folders: Umbrellas.MixFolders?): SyncRequest? {
    val fileName = file.name
    val parent = file.parent ?: return null

    // _build
    if (fileName == "_build") {
        return SyncRequest.BuildPath(parent)
    }

    val grandParent = parent.parent ?: return null

    // _build/<env>
    if (parent.name == "_build") {
        return SyncRequest.BuildPath(grandParent)
    }

    val greatGrandParent = grandParent.parent ?: return null

    // _build/<env>/consolidated  or  _build/<env>/lib
    if (fileName in arrayOf("consolidated", "lib") && grandParent.name == "_build") {
        return SyncRequest.BuildPath(greatGrandParent)
    }

    // <deps path>/<dep>/lib|src|priv|c_src - early return; greatGreatGrandParent not needed
    folders?.let { classifySourceFolder(fileName, parent, it) }?.let { return it }

    // Only compute the fourth-level ancestor when the remaining checks actually need it.
    val greatGreatGrandParent = greatGrandParent.parent ?: return null

    // _build/<env>/lib/<dep>
    if (parent.name == "lib" && greatGrandParent.name == "_build") {
        return SyncRequest.BuildDep(greatGreatGrandParent, fileName)
    }

    // _build/<env>/lib/<app>/consolidated: where a project that is not an umbrella consolidates.
    if (fileName == "consolidated" &&
        grandParent.name == "lib" &&
        greatGreatGrandParent.name == "_build"
    ) {
        return SyncRequest.Consolidated(greatGreatGrandParent.parent ?: return null)
    }

    // _build/<env>/lib/<dep>/ebin
    if (fileName == "ebin" &&
        grandParent.name == "lib" &&
        greatGreatGrandParent.name == "_build"
    ) {
        return SyncRequest.BuildDep(greatGreatGrandParent.parent ?: return null, parent.name)
    }

    // _build/<env>/consolidated/<file> - a .beam file created inside consolidated triggers only
    // a consolidated library sync, not a full dep rescan.
    if (parent.name == "consolidated" && greatGrandParent.name == "_build") {
        return SyncRequest.Consolidated(greatGreatGrandParent)
    }

    // _build/<env>/lib/<app>/consolidated/<file>
    if (parent.name == "consolidated" && greatGrandParent.name == "lib") {
        val build = greatGreatGrandParent.parent ?: return null
        if (build.name == "_build") return SyncRequest.Consolidated(build.parent ?: return null)
    }

    return null
}
