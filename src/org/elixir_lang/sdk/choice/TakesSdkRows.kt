package org.elixir_lang.sdk.choice

import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresEdt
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
) {
    /**
     * Writes the project SDK and, for a wizard with one module's row, that row's pick to each of [modules]; and [optIns],
     * unless told not to.
     */
    @RequiresEdt
    internal fun writeTo(project: Project, modules: List<Module>, withOptIns: Boolean = true) {
        val pick = picks.values.singleOrNull()
        writeAnswer(project, SdkRowsAnswer(projectSdk, pick?.let { modules.associateWith { pick } }.orEmpty(), optIns.takeIf { withOptIns }))
    }
}

/** A builder that takes what a wizard's rows gave and writes it once it has made the modules. */
interface TakesSdkRows {
    /** What the rows gave, null until the wizard goes on from them. */
    var plannedSdks: PlannedSdks?
}
