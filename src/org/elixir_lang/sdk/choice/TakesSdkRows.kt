package org.elixir_lang.sdk.choice

import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.tool_manager.ToolManagerOptIns

/**
 * What a wizard's rows gave when it went on: the Project SDK row's SDK, null with no such row, each planned module's pick,
 * and the tool manager chosen with an entry. [sdk] is the one the first module's row gives, its own or the inherited one,
 * which a process the wizard starts before its modules are made runs on.
 */
class PlannedSdks internal constructor(
    internal val projectSdk: Sdk?,
    internal val picks: Map<PlannedModule, RowPick>,
    val sdk: Sdk?,
    val optIns: ToolManagerOptIns?,
)
