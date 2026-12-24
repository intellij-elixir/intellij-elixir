package org.elixir_lang.util

import com.intellij.openapi.application.ApplicationManager

/**
 * Throws when [what], a process start or a read of a file or of a WSL distribution, runs under a read lock, which
 * holds every write up until it ends. Not seen: a write action, or a read action on the EDT, as `holdsReadLock` is false
 * in both.
 *
 * Call it outside any `try` whose `catch` would take the [IllegalStateException].
 */
fun checkNoReadLock(what: String) =
    check(!ApplicationManager.getApplication().holdsReadLock()) { "$what must not run under a read lock" }
