package org.elixir_lang.util

import com.intellij.openapi.application.ApplicationManager
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking

/**
 * Runs [block] directly off the EDT, or in a write action, where modal progress would deadlock. Otherwise wraps it in
 * [runWithModalProgressBlocking] so the EDT is not blocked.
 *
 * The dialog has no Cancel button: a caller has often written part of its change by then, so a Cancel that throws would
 * leave it half done.
 *
 * Use this to guard any blocking subprocess or I/O call that may be triggered from the EDT.
 *
 * Before 2026.3 it does NOT drop read access. Called from inside the platform's own read action,
 * [runWithModalProgressBlocking] grants the modal computation a read permit rather than releasing
 * the caller's, so a callee guarding with `check(!holdsReadLock())` still throws, and there is no
 * supported way to opt out. Launch lock-sensitive I/O on a service coroutine scope instead (#3955).
 */
fun <T> runWithEdtGuard(title: String, block: () -> T): T {
    val app = ApplicationManager.getApplication()
    return if (app.isDispatchThread && !app.isWriteAccessAllowed) {
        runWithModalProgressBlocking(ModalTaskOwner.guess(), title, TaskCancellation.nonCancellable()) { block() }
    } else {
        block()
    }
}
