package org.elixir_lang.mix

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.FileType as BeamFileType
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirFile

/**
 * Whether Mix compiles a file, as `Mix.Utils.extract_files(elixirc_paths, [:ex])` gives it: every `.ex` under a folder
 * any env's `elixirc_paths:` names, hidden ones aside, and any file it names directly.
 */
object CompiledFiles {
    enum class Compilation { COMPILED, NOT_COMPILED, UNKNOWN }

    /**
     * Whether the project of [mixExs] compiles [file]: [Compilation.UNKNOWN] where its paths can't be read, or the lists
     * `project/0` may return disagree, and for a file other than an `.ex` or `.exs` that they don't name, as a template
     * or an Erlang file, which other compilers than Elixir's take.
     */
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

    /**
     * Whether a project in one of [folders] may compile [file] under it, though a nested project compiles it too. None
     * compiles a `.beam`, whose module is on the code path of the project that built it.
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun mayCompileUnder(folders: Set<VirtualFile>, file: VirtualFile, project: Project): Boolean =
        file.fileType !is BeamFileType && MixExs.above(file).any { it.parent in folders && of(file, it, project) != Compilation.NOT_COMPILED }

    /**
     * The project folders the code a `mix.exs` compiles reaches, `null` where that isn't known, each `mix.exs` that answer
     * [read], the [paths] where a file or folder coming or going moves it, and the [listings], the folders where any entry
     * doing so does.
     */
    class Reached(val folders: Set<VirtualFile>?, val read: Set<VirtualFile>, val paths: Set<String>, val listings: Set<String>)

    private val REACHED: Key<CachedValue<Reached>> = Key.create("ELIXIR_MIX_REACHED")

    /**
     * The project folders the code [mixExs] compiles reaches, as Mix puts their modules on its code path: its own, each
     * `path:` and `in_umbrella:` dep's ([DepGatherer.unfetched]) from the folder declaring it, transitively, and each
     * umbrella's apps among them. Not known where any of those reads Unknown, a reached folder isn't in the VFS, a
     * reached umbrella's `apps_path:` or `apps:` can't be read or its `apps_path:` is absolute, where [mixExs], or an
     * umbrella it is an app of, writes a `prune_code_paths:` other than `true`, which puts every fetched dep on the code
     * path, or where its fetched deps are isn't known ([Umbrellas.isDepsPathKnown]).
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun reached(mixExs: VirtualFile, project: Project): Reached {
        val psiManager = PsiManager.getInstance(project)
        val psi = psiManager.findFile(mixExs) as? ElixirFile ?: return Reached(null, setOf(mixExs), emptySet(), emptySet())

        return CachedValuesManager.getCachedValue(psi, REACHED) {
            val reached = walk(mixExs.parent, project)
            val read = reached.read.map { psiManager.findFile(it) ?: it }

            CachedValueProvider.Result.create(
                reached,
                *(read + VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS + ProjectRootManager.getInstance(project)).toTypedArray(),
            )
        }
    }

    @RequiresReadLock
    private fun walk(asker: VirtualFile, project: Project): Reached {
        val psiManager = PsiManager.getInstance(project)
        // Whether a folder is an umbrella's app rests on every `mix.exs` the umbrellas' walk reads.
        val read = MixExs.walked(project, listOf(asker)).toMutableSet()
        val paths = mutableSetOf<String>()
        val listings = mutableSetOf<String>()
        fun unknown() = Reached(null, read, paths, listings)
        fun mixExsIn(folder: VirtualFile): VirtualFile? {
            paths += "${folder.path}/${org.elixir_lang.mix.Project.MIX_EXS}"

            return folder.findChild(org.elixir_lang.mix.Project.MIX_EXS)?.also(read::add)
        }
        fun psiIn(folder: VirtualFile): ElixirFile? = mixExsIn(folder)?.let(psiManager::findFile) as? ElixirFile

        for (folder in listOf(asker) + Umbrellas.umbrellasWalked(project, asker)) {
            val psi = psiIn(folder) ?: return unknown()
            if (!prunesCodePaths(psi)) return unknown()
        }
        if (!Umbrellas.isDepsPathKnown(project, Umbrellas.depsProjectOf(project, asker))) return unknown()

        val folders = mutableSetOf(asker)
        val queue = ArrayDeque(folders)
        while (queue.isNotEmpty()) {
            ProgressManager.checkCanceled()
            val folder = queue.removeFirst()
            // A dep Mix builds with another tool, as rebar3, has no `mix.exs`, and no deps Mix reads.
            val mixExs = psiManager.findFile(mixExsIn(folder) ?: continue) as? ElixirFile ?: return unknown()
            val deps = (DepGatherer.unfetched(mixExs) as? Reading.Written)?.value
                ?.map { path ->
                    Dep.writtenPathFrom(folder, path)?.let { paths += FileUtil.toSystemIndependentName(it) }
                    Dep.virtualFile(folder, path, refresh = false)?.takeIf(VirtualFile::isDirectory) ?: return unknown()
                }
                ?: return unknown()
            Umbrellas.appsPathOf(project, folder)?.let(listings::add)
            Umbrellas.appCandidates(project, folder)?.forEach(::mixExsIn)
            val apps = Umbrellas.knownAppFolders(project, folder) ?: return unknown()

            for (next in deps + apps) if (folders.add(next)) queue.add(next)
        }

        return Reached(folders, read, paths, listings)
    }

    /** Whether [mixExs] leaves `prune_code_paths:` `true`, Mix's default since 1.15. */
    @RequiresReadLock
    private fun prunesCodePaths(mixExs: ElixirFile): Boolean =
        ProjectKeywords.keyword(mixExs, "prune_code_paths", Reading.Written(true)) { value ->
            Reading.Written(value is ElixirAtomKeyword && AtomName.of(value) == "true")
        } == Reading.Written(true)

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
