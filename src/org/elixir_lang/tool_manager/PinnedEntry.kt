package org.elixir_lang.tool_manager

import org.elixir_lang.sdk.choice.pinsText

/** The pins of an Elixir among these answers: a tool manager also answers for a config that pins only other tools. */
internal val List<ToolManagerResult>.pinned: List<ToolManagerVersions>
    get() = filterIsInstance<ToolManagerResult.Success>().map { it.versions }.filter { it.elixir != null }

/** The registered tool managers [pins] are of, in the registry's order. */
internal fun pinningManagers(pins: Collection<ToolManagerVersions>): List<ElixirToolManager> {
    val names = pins.mapTo(mutableSetOf()) { it.toolManagerName }
    return BuiltInToolManagers.getInstance().all.filter { it.name in names }
}

/** The tool manager these pins are of, or null once it is no longer registered. */
internal val ToolManagerVersions.toolManager: ElixirToolManager?
    get() = BuiltInToolManagers.getInstance().named(toolManagerName)

/** What the user knows the tool manager [name] as: its stored name once it is no longer registered. */
internal fun toolManagerDisplayName(name: String): String = BuiltInToolManagers.getInstance().named(name)?.displayName ?: name

/** What the user knows that tool manager as. */
internal val ToolManagerVersions.displayName: String get() = toolManagerDisplayName(toolManagerName)

/** What the user runs in a folder to install what these pins name there: "mise install". */
internal val ToolManagerVersions.installCommand: String get() = "${toolManager?.executable ?: toolManagerName} install"

/** What these pins name, Elixir first. */
internal val ToolManagerVersions.entries: List<Pair<PinnedTool, ToolEntry>>
    get() = listOfNotNull(elixir?.let { PinnedTool.ELIXIR to it }, erlang?.let { PinnedTool.ERLANG to it })

/** "Elixir 1.20.4, Erlang 29.0.6", with "(not installed)" after each version that isn't. */
internal val ToolManagerVersions.versionsText: String
    get() = entries.joinToString { (tool, entry) -> "${tool.label} ${entry.version}" + if (entry.installed) "" else " (not installed)" }

/** "Elixir 1.20.4" and "Erlang 29.0.6". */
internal val ToolManagerVersions.versions: List<String>
    get() = entries.map { (tool, entry) -> "${tool.label} ${entry.version}" }

/** One of these pins, where they all name the same versions; null where they differ or there are none. */
internal val Collection<ToolManagerVersions>.agreedOnVersions: ToolManagerVersions?
    get() = distinctBy { it.versions }.singleOrNull()

/**
 * What the chooser calls the entry of [pins], read under [use]: "Use mise: Elixir 1.20.4, Erlang 29.0.6", or
 * "mise: ..." once mise is chosen.
 */
internal class PinnedEntryName(pins: ToolManagerVersions, use: ToolManagerUse) {
    /** "Use mise:". */
    val toolManager: String = (if (use is ToolManagerUse.Chosen) "" else "Use ") + "${pins.displayName}:"

    val versions: String = pins.versionsText

    override fun toString(): String = "$toolManager $versions"
}

/** Why the install [pins] name gives [names] no SDK: it has several, which no Erlang pin tells apart. */
internal fun severalSdks(names: String, pins: ToolManagerVersions): String =
    "$names: ${pins.displayName}'s Elixir ${pins.elixir?.version} install has several SDKs"

/** That [pins] gave [names] no SDK. */
internal fun madeNoSdk(names: String, pins: ToolManagerVersions): String =
    "$names: no SDK could be made of ${pinsText(pins.displayName, pins)}"
