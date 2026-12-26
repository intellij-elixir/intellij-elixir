package org.elixir_lang.tool_manager

import org.elixir_lang.sdk.choice.pinsText

/** Whether this answer pins an Elixir: a tool manager also answers for a config that pins only other tools. */
internal val ToolManagerResult.isPinned: Boolean
    get() = this is ToolManagerResult.Success && versions.elixir != null

/** The tool manager these pins are of, or null once it is no longer registered. */
internal val ToolManagerVersions.toolManager: ElixirToolManager?
    get() = BuiltInToolManagers.getInstance().named(toolManagerName)

/** What the user knows the tool manager [name] as: its stored name once it is no longer registered. */
internal fun toolManagerDisplayName(name: String): String = BuiltInToolManagers.getInstance().named(name)?.displayName ?: name

/** What the user knows that tool manager as. */
internal val ToolManagerVersions.displayName: String get() = toolManagerDisplayName(toolManagerName)

/** What the user runs in a folder to install what these pins name there: "mise install". */
internal val ToolManagerVersions.installCommand: String get() = "${toolManager?.executable ?: toolManagerName} install"

/**
 * What the chooser calls the entry of [pins], read under [use]: "Use mise: Elixir 1.20.4, Erlang 29.0.6", or
 * "mise: ..." once mise is chosen.
 */
internal class PinnedEntryName(pins: ToolManagerVersions, use: ToolManagerUse) {
    /** "Use mise:". */
    val toolManager: String = (if (use is ToolManagerUse.Chosen) "" else "Use ") + "${pins.displayName}:"

    /** "Elixir 1.20.4, Erlang 29.0.6", with "(not installed)" after each version that isn't. */
    val versions: String = listOfNotNull(pins.elixir?.let { "Elixir" to it }, pins.erlang?.let { "Erlang" to it })
        .joinToString { (name, entry) -> "$name ${entry.version}" + if (entry.installed) "" else " (not installed)" }

    override fun toString(): String = "$toolManager $versions"
}

/** Why the install [pins] name gives [names] no SDK: it has several, which no Erlang pin tells apart. */
internal fun severalSdks(names: String, pins: ToolManagerVersions): String =
    "$names: ${pins.displayName}'s Elixir ${pins.elixir?.version} install has several SDKs"

/** That [pins] gave [names] no SDK. */
internal fun madeNoSdk(names: String, pins: ToolManagerVersions): String =
    "$names: no SDK could be made of ${pinsText(pins.displayName, pins)}"
