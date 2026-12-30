package org.elixir_lang.run

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.OSAgnosticPathUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.reference.resolver.moduleOf
import java.io.File

/** A test argument's path, and the `:<line>` after it when it has one. */
private val LINE = Regex("(.*?)(:\\d+)?", RegexOption.DOT_MATCHES_ALL)

/** How a run configuration made from a file or folder names it, and the module it runs in. */
internal object ContextPath {
    /**
     * Makes [configuration], made from [element], run in the module holding [element]. Without a module it takes the one
     * holding its working directory, and the project folder a file outside a Mix project works in may be in none, so
     * the configuration could not start.
     */
    @RequiresReadLock
    fun nameModule(configuration: Configuration, element: PsiElement) {
        configuration.configurationModule.module = moduleOf(element)
    }

    /**
     * Whether [saved], a working directory a saved configuration holds, is the folder [made], one a producer gives. The
     * user can retype it, or a chooser write it, in another spelling of the same folder.
     */
    fun sameFolder(saved: String?, made: String?): Boolean = samePath(saved.orEmpty(), made.orEmpty(), null)

    /**
     * Whether [saved], a test argument as a saved configuration holds it, is [made], the one a producer gives. Each is a
     * path and perhaps a `:<line>`: the paths are the same file taken from [workingDirectory] ([resolve]), and the
     * lines the same as written.
     */
    fun sameTestPath(saved: String, made: String, workingDirectory: String?): Boolean {
        val (savedPath, savedLine) = LINE.matchEntire(saved)!!.destructured
        val (madePath, madeLine) = LINE.matchEntire(made)!!.destructured

        return savedLine == madeLine && samePath(savedPath, madePath, workingDirectory)
    }

    /** Whether [saved] and [made], paths as written, name the same file taken from [workingDirectory] ([resolve]). */
    fun samePath(saved: String, made: String, workingDirectory: String?): Boolean =
        FileUtil.pathsEqual(resolve(saved, workingDirectory), resolve(made, workingDirectory))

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
     * The path that [argument], a path as a user wrote it, names when taken from [workingDirectory]: with `/` between
     * its names whatever separator it was written with, from [workingDirectory] when it is relative, and with its `.`
     * and `..` folded. The user may be on Windows, so a path is absolute by either system's rule.
     */
    fun resolve(argument: String, workingDirectory: String?): String {
        val path = FileUtil.toSystemIndependentName(argument)
        val absolute =
            if (workingDirectory.isNullOrEmpty() || OSAgnosticPathUtil.isAbsolute(path)) {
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
