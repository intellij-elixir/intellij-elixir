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
        val candidates = compiledPaths(psi) ?: return Compilation.UNKNOWN
        val path = file.path

        return when (candidates.map { paths -> paths.any { compiles(ConfigFiles.configFilePath(mixExs, it), path) } }.distinct().singleOrNull()) {
            true -> Compilation.COMPILED
            false -> if (file.extension == "ex" || file.extension == "exs") Compilation.NOT_COMPILED else Compilation.UNKNOWN
            null -> Compilation.UNKNOWN
        }
    }

    private val COMPILED_PATHS: Key<CachedValue<List<List<String>>?>> = Key.create("ELIXIR_MIX_COMPILED_PATHS")

    /**
     * The paths each list `project/0` may return compiles, as written: none for an umbrella, which compiles only its apps,
     * each in its own folder. `null` where any can't be read.
     */
    @RequiresReadLock
    private fun compiledPaths(mixExs: ElixirFile): List<List<String>>? =
        CachedValuesManager.getCachedValue(mixExs, COMPILED_PATHS) {
            CachedValueProvider.Result.create(readCompiledPaths(mixExs), mixExs)
        }

    @RequiresReadLock
    private fun readCompiledPaths(mixExs: ElixirFile): List<List<String>>? =
        ProjectKeywords.appsPath(mixExs).candidates.flatMap { umbrella ->
            when (umbrella) {
                is Reading.Written -> listOf(emptyList())
                Reading.Absent -> ProjectKeywords.elixircPaths(mixExs).candidates.map { paths ->
                    (paths as? Reading.Written)?.value?.map { it.path } ?: return null
                }
                Reading.Unknown -> return null
            }
        }

    /**
     * Whether [compiled], a path `elixirc_paths:` names, compiles the file at [path]: it is that file, or an `.ex` under
     * it that `Path.wildcard`'s `**` and `*` reach, through no folder or name starting with `.`.
     */
    private fun compiles(compiled: String, path: String): Boolean {
        if (!Umbrellas.isAtOrUnder(path, compiled)) return false

        val folder = Umbrellas.folderKey(compiled)
        val key = Umbrellas.folderKey(path)
        if (key.length == folder.length) return true

        val relative = key.substring(folder.length + 1)

        return relative.endsWith(".ex") && relative.split('/').none { it.startsWith(".") }
    }
}
