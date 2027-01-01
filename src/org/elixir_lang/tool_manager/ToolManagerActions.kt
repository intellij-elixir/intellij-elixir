package org.elixir_lang.tool_manager

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.toNioPathOrNull
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.util.MOST_NAMED
import org.elixir_lang.util.firstInSentence
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * What an analysis offers a notice naming some modules, and why their pins can't be used.
 *
 * @param use      The analysis's, or `None` where there are no pins.
 * @param pins     By module, the pins, all of one tool manager: before a choice, the first registered one
 *                 to pin any of the modules; after it, the chosen one's, where they are installed.
 * @param rootPins By umbrella app split from its root, the root's of [pins], which the links give it in place of its own.
 * @param clauses  By module, why its pins can't be used.
 * @param refused  The configs that have to be trusted before their modules' pins can be read, in the modules' order.
 * @param unreadable  By module, in their order, the config with a mistake that keeps its pins from being read.
 */
internal data class ToolManagerActions(
    val use: ToolManagerUse,
    val pins: Map<String, ToolManagerVersions>,
    val clauses: Map<String, PinsClause>,
    val refused: List<RefusedConfig> = emptyList(),
    val rootPins: Map<String, ToolManagerVersions> = emptyMap(),
    val unreadable: Map<String, UnreadConfig> = emptyMap(),
) {
    /** The one of [refused] the links trust. */
    val toTrust: RefusedConfig? get() = refused.firstOrNull()

    /** The pins of every module the links act on. */
    val linked: Map<String, ToolManagerVersions> get() = pins + rootPins

    /** The versions every module of [pins] pins, or null where they differ or none pins any. */
    val agreedVersions: String? get() = pins.values.agreedOnVersions?.versionsText

    /**
     * What each module pins, when a tool manager is still to be chosen and the modules' pins differ; of more than
     * [MOST_NAMED] modules, what most of them pin, and which pin other versions.
     */
    val difference: String?
        get() {
            if (use != ToolManagerUse.Undecided || pins.isEmpty() || agreedVersions != null) return null
            val specifies = "${pins.values.first().displayName} specifies"
            if (pins.size <= MOST_NAMED) {
                return "$specifies different versions for them: ${pins.entries.joinToString("; ") { (module, pins) -> "$module ${pins.versionsText}" }}."
            }
            val byVersions = pins.entries.groupBy { it.value.versions }.values
                .sortedWith(compareByDescending<List<Map.Entry<String, ToolManagerVersions>>> { it.size }.then(byName { it.first().key }))
            val (most, others) = byVersions.first() to byVersions.drop(1)
            return "$specifies ${most.first().value.versionsText} for them, but " +
                others.joinToString("; ", postfix = ".") { "${it.first().value.versionsText} for ${it.map { (module, _) -> module }.firstInSentence()}" }
        }

    companion object {
        val NONE = ToolManagerActions(ToolManagerUse.None, emptyMap(), emptyMap())

        /** What [analysis], the latest one if any, offers [modules], in their order, [roots] those of the apps split from them. */
        fun of(
            analysis: ToolManagerAnalysisResult?,
            modules: Collection<String>,
            roots: Map<String, String> = emptyMap(),
        ): ToolManagerActions {
            if (analysis == null) return NONE
            val pinned = modules.associateWith { analysis.pins[it].orEmpty().pinned }
            val refused = configs(analysis, modules) { error, folder ->
                error.untrustedConfig?.let { RefusedConfig(error.toolManagerName, it, folder) }
            }
            val unreadable = configs(analysis, modules) { error, folder ->
                error.unreadableConfig?.let { UnreadConfig(error.toolManagerName, it, folder) }
            }
            val blocked = (unreadable + refused).mapValues { (_, config) -> config.clause }
            val refusedConfigs = refused.values.distinctBy { it.config.path }

            val actions = when (val use = analysis.use) {
                ToolManagerUse.None, ToolManagerUse.Untrusted -> NONE
                ToolManagerUse.Undecided ->
                    ToolManagerActions(
                        use,
                        offersOf(pinned).values.firstOrNull().orEmpty(),
                        blocked,
                        refusedConfigs,
                        unreadable = unreadable,
                    )
                is ToolManagerUse.Chosen -> ToolManagerActions(
                    use,
                    pinned.mapNotNull { (module, pins) -> pins.firstOrNull { it.isConfigurable }?.let { module to it } }.toMap(),
                    pinned.mapNotNull { (module, pins) ->
                        pins.firstNotNullOfOrNull { notInstalledClause(it, analysis.folders.getValue(module)) }?.let { module to it }
                    }.toMap() + blocked,
                    refusedConfigs,
                    unreadable = unreadable,
                )
            }
            val manager = actions.pins.values.firstOrNull()?.toolManagerName ?: return actions.copy(use = ToolManagerUse.None)
            val rootPins = pinned.filterValues { pins -> pins.any { it.toolManagerName == manager } }.keys.mapNotNull { module ->
                SdkConditions.rootGiven(module, roots, actions.pins.keys)?.let { module to actions.pins.getValue(it) }
            }.toMap()
            val untold = rootPins.keys - blocked.keys
            return actions.copy(pins = actions.pins - rootPins.keys, clauses = actions.clauses - untold, rootPins = rootPins)
        }

        /** The first config [configOf] finds in each of [modules]' errors, given its folder; none for a module without one. */
        private fun <C : NamedConfig> configs(
            analysis: ToolManagerAnalysisResult,
            modules: Collection<String>,
            configOf: (ToolManagerResult.Error, Path) -> C?,
        ): Map<String, C> =
            modules.mapNotNull { module ->
                val folder = analysis.folders[module] ?: return@mapNotNull null
                analysis.pins[module].orEmpty().filterIsInstance<ToolManagerResult.Error>()
                    .firstNotNullOfOrNull { configOf(it, folder) }?.let { module to it }
            }.toMap()

        private fun notInstalledClause(pins: ToolManagerVersions, folder: Path): PinsClause? {
            val (tool, version) = pins.notInstalled ?: return null
            return PinsClause(
                "${pins.displayName} specifies ${tool.label} $version, which isn't installed. " +
                    "Run `${pins.installCommand}` in ${folder.fileName ?: folder}.",
                explains = true,
            )
        }
    }
}

/**
 * A [config] that keeps the tool manager stored as [toolManagerName] from the pins of the module in [folder], as notices
 * name it.
 */
internal sealed class NamedConfig {
    abstract val toolManagerName: String
    abstract val config: BlockingConfig
    abstract val folder: Path

    private val path: Path? get() = file ?: config.path.toNioPathOrNull()?.let(::asOpened)

    /** [BlockingConfig.file], under the project's folder as it was opened: the tool manager prints the config's real path. */
    val file: Path? get() = config.file?.let(::asOpened)

    /** [file] under the nearest folder above [folder], itself included, that a symlink leads from to a folder above [file]. */
    private fun asOpened(file: Path): Path =
        generateSequence(folder, Path::getParent).firstNotNullOfOrNull { above ->
            realPath(above).takeIf { it != above && file.startsWith(it) }?.let { above.resolve(it.relativize(file)) }
        } ?: file

    /** "hub/mise.toml", under the module's folder; else the config's name and its folder's. */
    protected val shortPath: String
        get() {
            val path = path ?: return config.path
            val short = when {
                path.startsWith(folder) -> folder.parent?.relativize(path) ?: path
                else -> path.subpath(maxOf(0, path.nameCount - 2), path.nameCount)
            }
            return FileUtil.toSystemIndependentName(short.toString())
        }

    /** What a notice's title and link in [project] call the config: its name alone in the project's main folder, else with its folder. */
    fun nameIn(project: Project): String {
        val inMainFolder = path?.takeIf { it.parent?.let(project::isMainFolder) == true }
        return inMainFolder?.fileName?.toString() ?: shortPath
    }

    /** What the user knows its tool manager as. */
    val displayName: String get() = toolManagerDisplayName(toolManagerName)

    /** What the tool manager does with the config: "mise can't read hub/mise.toml". */
    protected abstract val blocked: String

    val clause: PinsClause
        get() {
            val unread = "$blocked, so the plugin can't tell which versions"
            return PinsClause("$unread it needs.", explains = false, ofSeveral = "$unread they need.")
        }
}

/** A [config] the tool manager won't use until the user trusts it. */
internal data class RefusedConfig(
    override val toolManagerName: String,
    override val config: UntrustedConfig,
    override val folder: Path,
) : NamedConfig() {
    override val blocked: String get() = "$displayName won't use $shortPath until you trust its folder"
}

/** A [config] the tool manager can't read past a mistake in it. */
internal data class UnreadConfig(
    override val toolManagerName: String,
    override val config: UnreadableConfig,
    override val folder: Path,
) : NamedConfig() {
    /** "line 2: duplicate key", or the reason alone. */
    val mistake: String get() = config.line?.let { "line $it: " }.orEmpty() + config.reason

    override val blocked: String get() = "$displayName can't read $shortPath ($mistake)"
}

/** The folder this project was opened at. */
internal val Project.mainFolder: Path? get() = basePath?.toNioPathOrNull()

/** Whether [folder] is this project's [mainFolder], whichever symlinks lead to them. */
internal fun Project.isMainFolder(folder: Path): Boolean = mainFolder?.let(::realPath) == realPath(folder)

/** [folder] with its symlinks followed, or as it is where the VFS doesn't hold it: this runs under locks. */
private fun realPath(folder: Path): Path =
    LocalFileSystem.getInstance().findFileByPathIfCached(folder.invariantSeparatorsPathString)
        ?.canonicalPath?.toNioPathOrNull() ?: folder

/**
 * Why a module's pins can't be used, and those [ofSeveral] modules; [explains] when that is also why the module has no
 * Elixir SDK.
 */
internal data class PinsClause(val text: String, val explains: Boolean, val ofSeveral: String = text) {
    /** [sentence], which says what is wrong with the SDK of [modules] modules, then this. */
    fun after(sentence: String, modules: Int = 1): String {
        val why = if (modules == 1) text else ofSeveral
        return if (explains && sentence.endsWith(NO_ELIXIR_SDK)) "${sentence.removeSuffix(".")}: $why" else "$sentence $why"
    }

    private companion object {
        const val NO_ELIXIR_SDK = " no Elixir SDK."
    }
}

/** Each tool manager that may be chosen, in the registry's order, to its pins by module. */
internal typealias ToolManagerOffers = Map<ElixirToolManager, Map<String, ToolManagerVersions>>

/** What each registered tool manager pins of [pinned], the pins by module; none that pins nothing. */
internal fun offersOf(pinned: Map<String, List<ToolManagerVersions>>): ToolManagerOffers =
    pinningManagers(pinned.values.flatten()).associateWith { manager ->
        pinned.mapNotNull { (module, pins) -> pins.find { it.toolManagerName == manager.name }?.let { module to it } }.toMap()
    }
