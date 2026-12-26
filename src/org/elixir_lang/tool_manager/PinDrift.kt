package org.elixir_lang.tool_manager

import java.nio.file.Path

/**
 * A module whose SDKs aren't the installs its tool manager pins, or whose pins aren't installed.
 *
 * @param module  The module, or the umbrella root it takes its SDK from.
 * @param folder  The folder [pins] are for.
 * @param elixir  The Elixir SDK the module has, or null with none.
 * @param erlang  The Erlang SDK paired with [elixir], or null with none.
 * @param otpMatches  Whether [elixir] is known to be built for the OTP release of [erlang].
 */
data class PinDrift(
    val module: String,
    val pins: ToolManagerVersions,
    val folder: Path,
    val elixir: ModuleSdk?,
    val erlang: ModuleSdk?,
    val otpMatches: Boolean,
)

/** An SDK at [home], its [version] null until it has been read; [isPinned] while the tool manager pins no other install. */
data class ModuleSdk(val home: String, val version: String?, val isPinned: Boolean)
