package org.elixir_lang.new_project_wizard

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManagerListener
import com.intellij.openapi.progress.Task
import org.elixir_lang.sdk.SdkFixtures
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.streams.asSequence

/**
 * Cancels each progress whose title starts with [name] before [disposable] goes, once a process has started. The result
 * waits for the processes seen to end, fails when none was, and gives those titles.
 */
internal fun cancelsMix(name: String, disposable: Disposable): () -> List<String> {
    val titles = CopyOnWriteArrayList<String>()
    val started = CopyOnWriteArrayList<ProcessHandle>()
    // Internal: nothing public hands out a modal task's indicator.
    ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
        ProgressManagerListener.TOPIC,
        object : ProgressManagerListener {
            override fun beforeTaskStart(task: Task, indicator: ProgressIndicator) {
                if (!task.title.startsWith(name)) return

                titles += task.title
                val before = children().toSet()
                ApplicationManager.getApplication().executeOnPooledThread {
                    val deadline = System.currentTimeMillis() + 30_000
                    while (started.isEmpty() && System.currentTimeMillis() < deadline) {
                        started += children().filter { it !in before }
                        Thread.sleep(5)
                    }
                    indicator.cancel()
                }
            }
        },
    )

    return {
        check(started.isNotEmpty()) { "`$name` never started" }
        SdkFixtures.waitUntil("a process of `$name` is left") { started.none { it.isAlive } }
        titles.toList()
    }
}

private fun children(): Sequence<ProcessHandle> = ProcessHandle.current().children().asSequence()
