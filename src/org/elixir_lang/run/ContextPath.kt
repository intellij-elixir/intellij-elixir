package org.elixir_lang.run

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.File

/** How a run configuration made from a file or folder names it. */
internal object ContextPath {
    /** [path] from [workingDirectory], with `/` between its names. A path outside it, or without one, is [path] itself. */
    fun relative(path: String, workingDirectory: String?): String {
        if (workingDirectory == null) return path

        val ancestor = FileUtil.toSystemIndependentName(workingDirectory)
        val descendant = FileUtil.toSystemIndependentName(path)

        return if (FileUtil.isAncestor(ancestor, descendant, true)) {
            FileUtil.getRelativePath(ancestor, descendant, '/') ?: path
        } else {
            path
        }
    }

    /** [file]'s part of a configuration's name: its [relative] path, after the application's folder name in an umbrella. */
    fun nameSuffix(file: VirtualFile, workingDirectory: String?, basePath: String?): String {
        if (workingDirectory == null) return file.name

        val relativePath = relative(file.path, workingDirectory)

        return if (basePath != null && workingDirectory != basePath && workingDirectory.startsWith(basePath)) {
            "${File(workingDirectory).name} $relativePath"
        } else {
            relativePath
        }
    }
}
