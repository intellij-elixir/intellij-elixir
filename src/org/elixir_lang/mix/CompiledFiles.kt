package org.elixir_lang.mix

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.psi.ElixirFile

/**
 * Whether Mix compiles a file, as `Mix.Utils.extract_files(elixirc_paths, [:ex])` gives it: every `.ex` under a folder
 * any env's `elixirc_paths:` names, hidden ones aside, and any file it names directly.
 */
object CompiledFiles {
    enum class Compilation { COMPILED, NOT_COMPILED, UNKNOWN }

    /**
     * Whether the project that compiles [file] ([MixExs.compiling]) compiles it: [Compilation.UNKNOWN] where no project
     * does, or its paths can't be read, or the lists `project/0` may return disagree, and for a file other than an `.ex`
     * or `.exs` that they don't name, as a template, an Erlang file or a `.beam`, which other compilers than Elixir's
     * take.
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun of(file: VirtualFile, project: Project): Compilation {
        val mixExs = MixExs.compiling(file, project) {
            Umbrellas.dependencyOf(project, file, MixExs.dependencyFolders(project, file))
        } ?: return Compilation.UNKNOWN

        return of(file, mixExs, project)
    }

    /** Whether the project of [mixExs] compiles [file]. */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun of(file: VirtualFile, mixExs: VirtualFile, project: Project): Compilation {
        val psi = PsiManager.getInstance(project).findFile(mixExs) as? ElixirFile ?: return Compilation.UNKNOWN
        val candidates = sources(psi) ?: return Compilation.UNKNOWN
        val path = file.path

        return when (candidates.map { sources -> sources.paths.any { compiles(ConfigFiles.configFilePath(mixExs, it.path), path) } }.distinct().singleOrNull()) {
            true -> Compilation.COMPILED
            false -> if (file.extension == "ex" || file.extension == "exs") Compilation.NOT_COMPILED else Compilation.UNKNOWN
            null -> Compilation.UNKNOWN
        }
    }

    private val SOURCES: Key<CachedValue<List<Sources>?>> = Key.create("ELIXIR_MIX_SOURCES")

    /**
     * What Mix compiles in a project's own folder: the [paths] `elixirc_paths:` names, none for an [umbrella], which
     * compiles only its apps, each in its own folder.
     */
    data class Sources(val paths: List<ProjectKeywords.ElixircPath>, val umbrella: Boolean)

    /** The [Sources] of each list `project/0` may return, as written. `null` where any can't be read. */
    @RequiresReadLock
    fun sources(mixExs: ElixirFile): List<Sources>? =
        CachedValuesManager.getCachedValue(mixExs, SOURCES) {
            CachedValueProvider.Result.create(readSources(mixExs), mixExs)
        }

    @RequiresReadLock
    private fun readSources(mixExs: ElixirFile): List<Sources>? =
        ProjectKeywords.appsPath(mixExs).candidates.flatMap { umbrella ->
            when (umbrella) {
                is Reading.Written -> listOf(Sources(emptyList(), umbrella = true))
                Reading.Absent -> ProjectKeywords.elixircPaths(mixExs).candidates.map { paths ->
                    Sources((paths as? Reading.Written)?.value ?: return null, umbrella = false)
                }
                Reading.Unknown -> return null
            }
        }

    /** Whether [compiled], a path `elixirc_paths:` names, compiles the file at [path]: it is that file, or an `.ex` it [reaches]. */
    private fun compiles(compiled: String, path: String): Boolean {
        val key = Umbrellas.folderKey(path)

        return reaches(compiled, path) && (key.endsWith(".ex") || key == Umbrellas.folderKey(compiled))
    }

    /**
     * Whether Mix looks for files to compile at [path] for [compiled], a path `elixirc_paths:` names: it is that path, or
     * under it where `Path.wildcard`'s `**` and `*` reach, through no folder or name starting with `.`.
     */
    fun reaches(compiled: String, path: String): Boolean =
        Umbrellas.isAtOrUnder(path, compiled) &&
            Umbrellas.folderKey(path).removePrefix(Umbrellas.folderKey(compiled)).split('/').none { it.startsWith(".") }
}
