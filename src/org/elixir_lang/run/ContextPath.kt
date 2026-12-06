package org.elixir_lang.run

import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import java.io.File

/** How a run configuration made from a file or folder names it, and the module it runs in. */
internal object ContextPath {
    /**
     * Makes [configuration], made from [element], run in the module holding [element]. Without a module it takes the one
     * holding its working directory, and the project folder a file outside a Mix project works in may be in none, so
     * the configuration could not start.
     */
    fun nameModule(configuration: Configuration, element: PsiElement) {
        configuration.configurationModule.module = ModuleUtilCore.findModuleForPsiElement(element)
    }

    /**
     * Whether [saved], a working directory a saved configuration holds, is the folder [made], one a producer gives. The
     * user can retype it, or a chooser write it, in another spelling of the same folder.
     */
    fun sameFolder(saved: String?, made: String?): Boolean = FileUtil.pathsEqual(saved.orEmpty(), made.orEmpty())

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

    /**
     * The path that [argument], a path as a user wrote it, names when taken from [workingDirectory], as `Path.expand/2`
     * gives it: with `/` between its names whatever separator it was written with, from [workingDirectory] when it is
     * relative, and with its `.` and `..` folded. The user may be on Windows, so a path is absolute by either system's
     * rule.
     */
    fun resolve(argument: String, workingDirectory: String?): String {
        val path = FileUtil.toSystemIndependentName(argument)
        val absolute =
            if (workingDirectory.isNullOrEmpty() || FileUtil.isAbsolutePlatformIndependent(path)) {
                path
            } else {
                "${FileUtil.toSystemIndependentName(workingDirectory)}/$path"
            }

        return FileUtil.toCanonicalPath(absolute)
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
