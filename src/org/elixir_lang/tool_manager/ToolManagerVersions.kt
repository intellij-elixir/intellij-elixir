package org.elixir_lang.tool_manager

/**
 * Resolved tool versions for one module content root, as reported by a specific tool manager.
 *
 * [toolManagerName] is the stable identifier of the tool manager that produced this result
 * (e.g. `"mise"`).
 */
interface ToolManagerVersions {
    val toolManagerName: String
    val elixir: ToolEntry?
    val erlang: ToolEntry?

    /** Whether an Elixir SDK can be made from these pins: the Elixir pin is installed, and so is the Erlang one if any. */
    val isConfigurable: Boolean get() = elixir != null && notInstalled == null

    /** Whether [other] is the same tool manager's pins of the same Elixir and Erlang. */
    fun samePins(other: ToolManagerVersions): Boolean =
        toolManagerName == other.toolManagerName && elixir == other.elixir && erlang == other.erlang
}

/** The first of these pins that isn't installed, Elixir's before Erlang's, or null when there is none. */
internal val ToolManagerVersions.notInstalled: PinsPlan.NotInstalled? get() = allNotInstalled.firstOrNull()

/** These pins that aren't installed, Elixir's before Erlang's. */
internal val ToolManagerVersions.allNotInstalled: List<PinsPlan.NotInstalled>
    get() = entries.filterNot { (_, entry) -> entry.installed }.map { (tool, entry) -> PinsPlan.NotInstalled(tool, entry.version) }

/** The pins every one of [pins] has, or null when there are none, one has none, or they differ. */
fun agreedPins(pins: Collection<ToolManagerVersions?>): ToolManagerVersions? {
    val first = pins.firstOrNull() ?: return null
    return first.takeIf { pins.all { it?.samePins(first) == true } }
}
