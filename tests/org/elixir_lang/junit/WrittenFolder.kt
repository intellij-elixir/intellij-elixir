package org.elixir_lang.junit

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** [directory] in the VFS with its files. */
fun writtenFolder(directory: File): VirtualFile {
    val folder = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(directory) ?: error("no $directory")
    // The lookup returns a folder the VFS already holds without refreshing its children.
    VfsUtil.markDirtyAndRefresh(false, true, true, folder)

    return folder
}

/** What the file watcher does with the changed [path]: it refreshes the nearest one, itself or above, still there that the VFS has. */
fun reportedByTheFileWatcher(path: Path) {
    val known = generateSequence(path) { it.parent }.filter(Files::exists)
        .firstNotNullOf { LocalFileSystem.getInstance().findFileByPathIfCached(FileUtil.toSystemIndependentName("$it")) }
    VfsUtil.markDirtyAndRefresh(false, false, false, known)
}
