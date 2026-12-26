package org.elixir_lang.tool_manager.mise

import org.elixir_lang.mise.MiseToolEntry
import org.elixir_lang.mise.MiseVersions
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerVersions

/**
 * Adapts a [MiseVersions] result (the internal mise wire type) to the generic
 * [ToolManagerVersions] interface consumed by [ToolManagerSdkChecker][org.elixir_lang.tool_manager.ToolManagerSdkChecker].
 */
data class MiseToolManagerVersions(
    override val elixir: ToolEntry?,
    override val erlang: ToolEntry?,
) : ToolManagerVersions {
    constructor(miseVersions: MiseVersions) : this(miseVersions.elixir?.toToolEntry(), miseVersions.erlang?.toToolEntry())

    override val toolManagerName: String get() = MiseToolManager.NAME
}

private fun MiseToolEntry.toToolEntry() = ToolEntry(
    version = version,
    installPath = installPath,
    installed = installed,
)
