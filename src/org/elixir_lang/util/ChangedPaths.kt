package org.elixir_lang.util

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent

/**
 * The paths at which [event] puts a file or takes one away: a create's, a copy's target, a delete's, both paths of a
 * move or rename, and a symlink's when it is given another target, since that is another file or directory at its path.
 */
fun changedPaths(event: VFileEvent): List<String> =
    when (event) {
        is VFileCreateEvent, is VFileCopyEvent, is VFileDeleteEvent -> listOf(event.path)
        is VFileMoveEvent -> listOf(event.oldPath, event.newPath)
        is VFilePropertyChangeEvent -> when {
            event.isRename -> listOf(event.oldPath, event.newPath)
            event.propertyName == VirtualFile.PROP_SYMLINK_TARGET -> listOf(event.path)
            else -> emptyList()
        }
        else -> emptyList()
    }

/** Whether one of these events changes a path ([changedPaths]) that [test] accepts. */
fun List<VFileEvent>.changeAPath(test: (String) -> Boolean): Boolean = any { event -> changedPaths(event).any(test) }
