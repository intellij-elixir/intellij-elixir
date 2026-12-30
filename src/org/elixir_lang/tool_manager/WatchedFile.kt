package org.elixir_lang.tool_manager

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import org.elixir_lang.util.WslFlatWatchRefresh
import org.elixir_lang.util.changeAPath
import org.elixir_lang.util.loadForEvents
import java.nio.file.Path

/** Calls [onChange] when one of [files] changes, comes or goes, in the IDE or out of it, until [parent] is disposed. */
@RequiresBackgroundThread
internal fun watchFiles(files: Collection<Path>, parent: Disposable, onChange: () -> Unit) {
    val paths = files.mapTo(mutableSetOf()) { FileUtil.toSystemIndependentName(it.toString()) }
    val lfs = LocalFileSystem.getInstance()
    val watchRequests = mutableSetOf<LocalFileSystem.WatchRequest>()
    for (path in paths) lfs.watchAndLoad(path, watchRequests)
    val watch = Disposer.newDisposable("watchFiles")
    Disposer.register(watch) { lfs.removeWatchedRoots(watchRequests) }
    service<WslFlatWatchRefresh>().follow(paths, watch)

    ApplicationManager.getApplication().messageBus.connect(watch).subscribe(
        VirtualFileManager.VFS_CHANGES,
        object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { it.path in paths } ||
                    events.changeAPath { changed -> paths.any { FileUtil.startsWith(it, changed) } }
                ) {
                    onChange()
                }
            }
        },
    )
    // Last, as [parent] can be disposed at any time meanwhile.
    if (!Disposer.tryRegister(parent, watch)) Disposer.dispose(watch)
}

/** Watches [path], a file or a folder, adding the watch to [watchRequests], and gives it, loaded so that it raises events. */
internal fun LocalFileSystem.watchAndLoad(path: String, watchRequests: MutableSet<LocalFileSystem.WatchRequest>): VirtualFile? {
    addRootToWatch(path, /* watchRecursively = */ false)?.let(watchRequests::add)
    return loadForEvents(path)
}
