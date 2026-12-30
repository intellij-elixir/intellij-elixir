package org.elixir_lang.model.psi.config

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectTerm
import org.elixir_lang.expander.AppEnvValue
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.interpreter.atom
import org.elixir_lang.language_level.ElixirLanguageLevel

/**
 * A row of a config key's Quick Documentation: what [header] names, its [value] where it has one, the [lines] that set
 * the key and the lines that [mayAlsoSet] it, and whether each of [lines] shows the value it writes ([asWritten]).
 */
internal class ConfigKeyDocumentationRow(
    val header: String,
    val value: String?,
    val lines: List<ConfigKeyDocumentationLine>,
    val asWritten: Boolean,
    val mayAlsoSet: List<ConfigKeyDocumentationLine>,
)

/** The rows of one config [file]. */
internal class ConfigKeyDocumentationGroup(val file: VirtualFile, val rows: List<ConfigKeyDocumentationRow>)

/** [key]'s value and lines in each environment, a group for each config file that sets it. */
internal class ConfigKeyDocumentationGroups(private val project: Project, private val key: ConfigKeySymbol) {
    /** None where no config file's `mix.exs` gives the expander inputs ([KeyAtom.inputs]). */
    @RequiresReadLock
    fun all(): List<ConfigKeyDocumentationGroup> = ConfigFiles.configFiles(project).mapNotNull(::group)

    @RequiresReadLock
    private fun group(config: ConfigFiles.ConfigFile): ConfigKeyDocumentationGroup? {
        val inputs = KeyAtom.inputs(project, config.mixExs) ?: return null
        val environments = ProjectModules.getInstance(project).environments(config, inputs)
        val runtime = config.runtime
        val every = GlobalSearchScope.filesScope(project, environments.flatMap { it.files } + config.file + listOfNotNull(runtime))
        val set = byFile(ConfigSettings.settingsOf(project, key.app, key.key, every))
        if (set.isEmpty()) return null

        val lines = Lines(set, byFile(ConfigSettings.unreadLines(project, key.app, every).toList()))
        val rows = environments.map { environment(it, lines, inputs.level) }

        return ConfigKeyDocumentationGroup(config.file, rows + listOfNotNull(runtime?.let { startUp(it, lines) }))
    }

    /** The lines of a group's files that [set] the key, and those that [mayAlsoSet] it, by file, each file's in order. */
    private class Lines(
        val set: Map<VirtualFile, List<ConfigKeyDocumentationLine>>,
        val mayAlsoSet: Map<VirtualFile, List<ConfigKeyDocumentationLine>>,
    )

    @RequiresReadLock
    private fun byFile(written: List<ConfigIndexing.Written>): Map<VirtualFile, List<ConfigKeyDocumentationLine>> =
        written
            .map { ConfigKeyDocumentationLine(project, it) }
            .sortedBy { it.range.startOffset }
            .groupBy { it.file.virtualFile }

    private fun environment(
        environment: ProjectModules.ConfigEnvironment,
        lines: Lines,
        level: ElixirLanguageLevel,
    ): ConfigKeyDocumentationRow {
        val env = environment.name
        val files = environment.files

        return when (val value = environment.of(key.app, atom(key.key))) {
            null, AppEnvValue.Unset -> ConfigKeyDocumentationRow(env, "not set in config", emptyList(), false, emptyList())
            is AppEnvValue.Configured, is AppEnvValue.Unreadable -> row(env, "not known", files, lines, asWritten = true)
            is AppEnvValue.Declared -> {
                val shown = InspectTerm.shown(value.term, level)

                row(env, shown, files, lines, asWritten = shown == null)
            }
        }
    }

    /** `config/runtime.exs`'s lines, which run where the app starts, so no environment's build has their value. */
    private fun startUp(runtime: VirtualFile, lines: Lines): ConfigKeyDocumentationRow? =
        row("when the app starts", null, listOf(runtime), lines, asWritten = true)
            .takeIf { it.lines.isNotEmpty() || it.mayAlsoSet.isNotEmpty() }

    /** The row of [files]: its lines by their file's place in [files], then by line. */
    private fun row(
        header: String,
        value: String?,
        files: List<VirtualFile>,
        lines: Lines,
        asWritten: Boolean,
    ): ConfigKeyDocumentationRow {
        val each = files.distinct()

        return ConfigKeyDocumentationRow(
            header,
            value,
            each.flatMap { lines.set[it].orEmpty() },
            asWritten,
            each.flatMap { lines.mayAlsoSet[it].orEmpty() },
        )
    }
}
