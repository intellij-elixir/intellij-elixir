package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * What an analysis offers a notice naming some modules, and why their pins can't be used.
 *
 * @param use      The analysis's.
 * @param pins     By module, the pins the links act on, all of one tool manager: before a choice, the first registered one
 *                 to pin any of the modules; after it, the chosen one's, where they are installed.
 * @param clauses  By module, why its pins can't be used.
 */
internal data class ToolManagerActions(
    val use: ToolManagerUse,
    val pins: Map<String, ToolManagerVersions>,
    val clauses: Map<String, PinsClause>,
) {
    /** The versions every module of [pins] pins, or null where they differ or none pins any. */
    val agreedVersions: String? get() = pins.values.map { it.versionsText }.distinct().singleOrNull()

    /** What each module pins, when a tool manager is still to be chosen and the modules' pins differ. */
    val difference: String?
        get() {
            if (use != ToolManagerUse.Undecided || pins.isEmpty() || agreedVersions != null) return null
            return "${pins.values.first().displayName} specifies different versions for them: ${pins.entries.joinToString("; ") { (module, pins) -> "$module ${pins.versionsText}" }}."
        }

    companion object {
        val NONE = ToolManagerActions(ToolManagerUse.None, emptyMap(), emptyMap())

        /** What [analysis], the latest one if any, offers [modules], in their order. */
        fun of(analysis: ToolManagerAnalysisResult?, modules: Collection<String>): ToolManagerActions {
            if (analysis == null) return NONE
            val pinned = modules.associateWith { analysis.pins[it].orEmpty().pinned }

            return when (val use = analysis.use) {
                ToolManagerUse.None, ToolManagerUse.Untrusted -> NONE
                ToolManagerUse.Undecided -> ToolManagerActions(use, offersOf(pinned).values.firstOrNull().orEmpty(), emptyMap())
                is ToolManagerUse.Chosen -> ToolManagerActions(
                    use,
                    modules.mapNotNull { module -> analysis.tmAssignments[module]?.let { module to it } }.toMap(),
                    pinned.mapNotNull { (module, pins) ->
                        pins.firstNotNullOfOrNull { notInstalledClause(it, analysis.folders.getValue(module)) }?.let { module to it }
                    }.toMap(),
                )
            }
        }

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

/** Why a module's pins can't be used; [explains] when that is also why the module has no Elixir SDK. */
internal data class PinsClause(val text: String, val explains: Boolean) {
    /** [sentence], which says what is wrong with the module's SDK, then this. */
    fun after(sentence: String): String =
        if (explains && sentence.endsWith(NO_ELIXIR_SDK)) "${sentence.removeSuffix(".")}: $text" else "$sentence $text"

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
