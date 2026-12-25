package org.elixir_lang.tool_manager

import org.elixir_lang.sdk.choice.pinsText

/** The tool manager these pins are of, or null once it is no longer registered. */
internal val ToolManagerVersions.toolManager: ElixirToolManager?
    get() = BuiltInToolManagers.getInstance().named(toolManagerName)

/** What the user knows that tool manager as. */
internal val ToolManagerVersions.displayName: String get() = toolManager?.displayName ?: toolManagerName

/** Why the install [pins] name gives [names] no SDK: it has several, which no Erlang pin tells apart. */
internal fun severalSdks(names: String, pins: ToolManagerVersions): String =
    "$names: ${pins.displayName}'s Elixir ${pins.elixir?.version} install has several SDKs"

/** That [pins] gave [names] no SDK. */
internal fun madeNoSdk(names: String, pins: ToolManagerVersions): String =
    "$names: no SDK could be made of ${pinsText(pins.displayName, pins)}"
