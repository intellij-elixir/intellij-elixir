package org.elixir_lang.new_project_wizard

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManagerListener
import com.intellij.openapi.progress.Task
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.sdk.SdkFixtures
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.streams.asSequence

/**
 * Cancels each progress whose title starts with [name] before [disposable] goes, once a process has started. The result
 * waits for the processes seen to end, fails when none was, and gives those titles.
 */
internal fun cancelsMix(name: String, disposable: Disposable): () -> List<String> {
    val titles = CopyOnWriteArrayList<String>()
    val started = CopyOnWriteArrayList<ProcessHandle>()
    beforeProgress(name, disposable) { title, indicator ->
        titles += title
        val before = children().toSet()
        ApplicationManager.getApplication().executeOnPooledThread {
            val deadline = System.currentTimeMillis() + HANG_LIMIT.inWholeMilliseconds
            while (started.isEmpty() && System.currentTimeMillis() < deadline) {
                started += children().filter { it !in before }
                Thread.sleep(5)
            }
            indicator.cancel()
        }
    }

    return {
        check(started.isNotEmpty()) { "`$name` never started" }
        SdkFixtures.waitUntil("a process of `$name` is left") { started.none { it.isAlive } }
        titles.toList()
    }
}

/** Cancels `mix new` before [disposable] goes, once its files in [location], a folder not there yet, are read. The result says whether it did. */
internal fun cancelsMixNewAsItsFilesAreRead(location: Path, disposable: Disposable): () -> Boolean {
    var cancelled = false
    beforeProgress("mix new", disposable) { _, indicator ->
        whenFilesAreRead(location, disposable) {
            indicator.cancel()
            cancelled = true
        }
    }
    return { cancelled }
}

/** Runs [act] each time new files in [location], a folder not there yet, are read, before [disposable] goes. */
internal fun whenFilesAreRead(location: Path, disposable: Disposable, act: () -> Unit) {
    // A new file is an event only in a folder whose children are loaded.
    VfsUtil.findFile(location.parent, true)!!.children
    ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
        VirtualFileManager.VFS_CHANGES,
        object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { FileUtil.isAncestor(location.toString(), it.path, false) }) act()
            }
        },
    )
}

/** Runs [act] with the title and indicator of each progress whose title starts with [name], as it starts, before [disposable] goes. */
private fun beforeProgress(name: String, disposable: Disposable, act: (String, ProgressIndicator) -> Unit) {
    // Internal: nothing public hands out a modal task's indicator.
    ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
        ProgressManagerListener.TOPIC,
        object : ProgressManagerListener {
            override fun beforeTaskStart(task: Task, indicator: ProgressIndicator) {
                if (task.title.startsWith(name)) act(task.title, indicator)
            }
        },
    )
}

private fun children(): Sequence<ProcessHandle> = ProcessHandle.current().children().asSequence()
