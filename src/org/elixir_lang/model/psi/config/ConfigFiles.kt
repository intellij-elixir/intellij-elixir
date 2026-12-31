package org.elixir_lang.model.psi.config

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.DelegatingGlobalSearchScope
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.PathUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.psi.ElixirEndOfExpression
import org.elixir_lang.psi.ElixirInterpolation
import org.elixir_lang.psi.ElixirLine
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/** The config files whose settings count, and the apps that are the project's own. */
object ConfigFiles {
    /**
     * The `.exs` files in the directory of each content `mix.exs` file's `config_path:`. A dependency's `mix.exs` is not
     * content, so its config never counts.
     */
    @RequiresReadLock
    fun scope(project: Project): GlobalSearchScope {
        val directories = directories(project)

        return if (directories.isEmpty()) {
            GlobalSearchScope.EMPTY_SCOPE
        } else {
            ExsScope(GlobalSearchScopesCore.directoriesScope(project, false, *directories.toTypedArray()), directories)
        }
    }

    /**
     * [scope] and the files `import_config` reaches from it, which only the expander's evaluation tells ([KeyAtom]), and
     * which is asked only where [unread] says the build may read a file [scope] doesn't hold. Never read from inside an
     * evaluation, which [scope] is.
     */
    @RequiresReadLock
    fun counted(project: Project): GlobalSearchScope {
        val scope = scope(project)
        val reached = KeyAtom.reachedConfigFiles(project, projects(project).mapTo(LinkedHashSet()) { it.first }) {
            unread(project, scope)
        }

        return if (reached.isEmpty()) scope else scope.uniteWith(GlobalSearchScope.filesScope(project, reached))
    }

    /**
     * Whether the config a build reads may hold files that [scope], the config folders' files, doesn't: a content `mix.exs`
     * names its `config_path:` in a way that can't be read, or an `import_config` in [scope] may name a file that
     * doesn't count.
     */
    @RequiresReadLock
    fun unread(project: Project, scope: GlobalSearchScope): Boolean {
        if (projects(project).any { (_, entry) -> ProjectKeywords.Reading.Unknown in entry.configPath.candidates }) return true
        val imports = ConfigIndexing.written(project, ConfigIndexKey.AnyApp, scope, ConfigIndexing.Decided.IMPORT)
        if (imports.isEmpty()) return false
        val directories = directories(project)

        return imports.any { !countsImport(it.element, directories) }
    }

    /**
     * Whether [argument], an `import_config`'s, names a file in [directories], which `Config` expands against the
     * importing file's directory: a string whose directory has no interpolation, whose name ends `.exs` and interpolates
     * only the build's env or target ([isBuildName]), and which, where the name has no interpolation, exists. A wildcard,
     * which only `Mix.Config` expanded, and an escape aren't read.
     */
    private fun countsImport(argument: PsiElement, directories: kotlin.collections.Set<VirtualFile>): Boolean {
        val line = (argument as? ElixirLine)?.takeUnless { it.isCharList } ?: return false
        val body = line.lineBody ?: return false
        val path = StringBuilder(body.text)
        for (interpolation in PsiTreeUtil.getChildrenOfTypeAsList(body, ElixirInterpolation::class.java)) {
            if (!isBuildName(interpolation)) return false
            val range = interpolation.textRange.shiftLeft(body.textRange.startOffset)
            path.replace(range.startOffset, range.endOffset, INTERPOLATED.toString().repeat(range.length))
        }
        if (path.any { it == '\\' || it in WILDCARD }) return false
        val slash = path.lastIndexOf("/")
        val directory = path.substring(0, slash.coerceAtLeast(0))
        val name = path.substring(slash + 1)
        if (INTERPOLATED in directory) return false
        val importer = argument.containingFile?.originalFile?.virtualFile?.parent ?: return false
        val folder = when {
            slash < 0 -> importer
            path.startsWith("/") -> importer.fileSystem.findFileByPath(directory.ifEmpty { "/" })
            else -> importer.findFileByRelativePath(directory)
        } ?: return false

        return counts(folder, name, directories) && (INTERPOLATED in name || folder.findChild(name) != null)
    }

    /**
     * Whether [interpolation] is only the build's env or target, as Mix's generated config names a file:
     * `config_env()`, `config_target()`, `Mix.env()` or `Mix.target()`.
     */
    private fun isBuildName(interpolation: ElixirInterpolation): Boolean {
        val call = interpolation.children.filterNot { it is ElixirEndOfExpression }.singleOrNull()
            ?.stripAccessExpressionAndParentheses() as? Call
            ?: return false

        return CONFIG_BUILD_NAMES.any { Set.isConfigMacro(call, it) } ||
            call.functionName() in BUILD_NAMES && call.resolvedFinalArity() == 0 &&
            CallModule.of(call)?.reaches(call, listOf(MIX), macro = false) == CallModule.Answer.REACHES
    }

    /** Whether a file named [name] in [folder] counts: config directly in one of [directories]. */
    private fun counts(folder: VirtualFile?, name: String, directories: kotlin.collections.Set<VirtualFile>): Boolean =
        folder in directories && isConfig(name)

    /** Whether a file named [name] may be config: an `.exs` file. */
    fun isConfig(name: String): Boolean = name.endsWith(".exs")

    /** A config [file] a content [mixExs] names as its `config_path:`, [written] as it writes it. */
    data class ConfigFile(val file: VirtualFile, val mixExs: VirtualFile, val written: String) {
        /** The `runtime.exs` beside [file], where there is one. */
        val runtime: VirtualFile? get() = file.parent.findChild(RUNTIME_CONFIG)
    }

    /** Whether a file named [name], beside a config file, is one that runs where the app starts. */
    fun runsAtStart(name: String): Boolean = name == RUNTIME_CONFIG || name == RELEASES_CONFIG

    /**
     * Each config file there is that a content `mix.exs` file's `config_path:` names, by path, each with the nearest
     * `mix.exs` above it that names it, else the first by path.
     */
    @RequiresReadLock
    fun configFiles(project: Project): List<ConfigFile> =
        configPaths(project)
            .mapNotNull { (mixExs, written) ->
                mixExs.fileSystem.findFileByPath(configFilePath(mixExs, written))
                    ?.takeUnless { it.isDirectory }
                    ?.let { ConfigFile(it, mixExs, written) }
            }
            .groupBy(ConfigFile::file)
            .map { (file, named) ->
                MixExs.above(file).firstNotNullOfOrNull { above -> named.firstOrNull { it.mixExs == above } }
                    ?: named.minBy { it.mixExs.path }
            }
            .sortedBy { it.file.path }

    /** The directory of each `config_path:` a content `mix.exs` file may give. */
    private fun directories(project: Project): kotlin.collections.Set<VirtualFile> =
        configPaths(project).mapNotNullTo(mutableSetOf()) { (mixExs, written) ->
            mixExs.fileSystem.findFileByPath(PathUtil.getParentPath(configFilePath(mixExs, written)))?.takeIf { it.isDirectory }
        }

    /** Each `config_path:` a content `mix.exs` file may give, as written, with that `mix.exs`. */
    fun configPaths(project: Project): List<Pair<VirtualFile, String>> =
        projects(project).flatMap { (mixExs, entry) ->
            entry.configPath.candidates.filterIsInstance<ProjectKeywords.Reading.Written<String>>().map { mixExs to it.value }
        }

    /** Where [written], [mixExs]'s `config_path:`, points: `Path.expand/2` of it against [mixExs]'s directory. */
    fun configFilePath(mixExs: VirtualFile, written: String): String {
        val path = FileUtil.toSystemIndependentName(written)

        return FileUtil.toCanonicalPath(if (FileUtil.isAbsolutePlatformIndependent(path)) path else "${mixExs.parent.path}/$path")
    }

    /** The apps the content `mix.exs` files name. */
    @RequiresReadLock
    fun ownApps(project: Project): kotlin.collections.Set<String> =
        projects(project).mapNotNullTo(mutableSetOf()) { (_, entry) -> app(entry) }

    /** Each app a content `mix.exs` file names, and the folders of the `mix.exs` files that name it. */
    @RequiresReadLock
    fun ownAppFolders(project: Project): Map<String, List<VirtualFile>> =
        projects(project)
            .mapNotNull { (mixExs, entry) -> app(entry)?.let { app -> mixExs.parent?.let { app to it } } }
            .groupBy({ it.first }, { it.second })

    /** [entry]'s app where it names one, as only a [ProjectKeywords.Reading.Written] one does. */
    private fun app(entry: ConfigEntry.ProjectEntry): String? =
        when (val app = entry.app) {
            is ProjectKeywords.Reading.Written -> app.value
            ProjectKeywords.Reading.Absent, ProjectKeywords.Reading.Unknown, is ProjectKeywords.Reading.Ambiguous -> null
        }

    /**
     * Whether a content `mix.exs` file may name [app] as its own app or a dependency: one does, or one has an `app:` that
     * can't be read as one app, or `deps:` that can't be read.
     */
    @RequiresReadLock
    fun mayHave(project: Project, app: String): Boolean =
        projects(project).any { (_, entry) ->
            entry.app.mayHold { it == app } || entry.deps.candidates.any { deps -> deps.mayHold { app in it } }
        }

    /** Whether this reading may hold a value that [holds]: it is written and does, or it is unknown or ambiguous. */
    private fun <T> ProjectKeywords.Reading<T>.mayHold(holds: (T) -> Boolean): Boolean =
        when (this) {
            is ProjectKeywords.Reading.Written -> holds(value)
            ProjectKeywords.Reading.Absent -> false
            ProjectKeywords.Reading.Unknown, is ProjectKeywords.Reading.Ambiguous -> true
        }

    /** Each content `mix.exs` file and its project entry. */
    private fun projects(project: Project): List<Pair<VirtualFile, ConfigEntry.ProjectEntry>> {
        val projects = mutableListOf<Pair<VirtualFile, ConfigEntry.ProjectEntry>>()

        FileBasedIndex.getInstance().processValues(
            ConfigIndexing.NAME,
            ConfigIndexKey.Project,
            null,
            { mixExs, entries ->
                ProgressManager.checkCanceled()
                entries.filterIsInstance<ConfigEntry.ProjectEntry>().mapTo(projects) { mixExs to it }

                true
            },
            GlobalSearchScope.projectScope(project)
        )

        return projects
    }

    /** The config file, beside the config file, that runs where the app starts. */
    private const val RUNTIME_CONFIG = "runtime.exs"

    /** The deprecated config file, beside the config file, that a release runs where the app starts. */
    private const val RELEASES_CONFIG = "releases.exs"

    /** Stands for an interpolation's text in a path. */
    private const val INTERPOLATED = '\u0000'
    const val WILDCARD = "*?[{"
    private const val MIX = "Elixir.Mix"
    private val BUILD_NAMES = listOf("env", "target")
    private val CONFIG_BUILD_NAMES = setOf("config_env", "config_target")

    private class ExsScope(scope: GlobalSearchScope, private val directories: kotlin.collections.Set<VirtualFile>) :
        DelegatingGlobalSearchScope(scope) {
        override fun contains(file: VirtualFile): Boolean = counts(file.parent, file.name, directories)
    }
}
