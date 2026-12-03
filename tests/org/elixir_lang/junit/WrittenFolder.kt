package org.elixir_lang.junit

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.File

/** [directory] in the VFS with its files. */
fun writtenFolder(directory: File): VirtualFile {
    val folder = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(directory) ?: error("no $directory")
    // The lookup returns a folder the VFS already holds without refreshing its children.
    VfsUtil.markDirtyAndRefresh(false, true, true, folder)

    return folder
}
