package org.elixir_lang.sdk.condition

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.util.changeAPath
import org.elixir_lang.util.changedPaths

/**
 * Whether one of [events] changes what is at a path ([changedPaths]) at, under or above one of [homes], given as
 * [installationKey]s, which can make an SDK on that home work or stop working.
 */
internal fun touchesAHome(homes: Set<String>, events: List<VFileEvent>): Boolean =
    homes.isNotEmpty() && events.changeAPath { touchesAHome(homes, it) }

/** Whether [path] is at, under or above one of [homes], given as [installationKey]s. */
internal fun touchesAHome(homes: Set<String>, path: String): Boolean {
    if (homes.isEmpty()) return false
    val key = installationKey(path) ?: return false

    return homes.any { home -> FileUtil.startsWith(key, home, true) || FileUtil.startsWith(home, key, true) }
}
