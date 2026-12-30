package org.elixir_lang.sdk.choice

import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.tool_manager.ToolManagerOptIns
import java.nio.file.Path

/**
 * What a wizard's rows gave when it went on: the Project SDK row's SDK, null with no such row, each planned module's pick,
 * the folders of each umbrella's apps, by its own folder, and the tool manager chosen with an entry. [sdk] is the one the
 * first module's row gives, its own or the inherited one, which a process the wizard starts before its modules are made
 * runs on.
 */
class PlannedSdks internal constructor(
    internal val projectSdk: Sdk?,
    internal val picks: Map<PlannedModule, RowPick>,
    val sdk: Sdk?,
    val optIns: ToolManagerOptIns?,
    private val appFolders: Map<Path, List<Path>> = emptyMap(),
) {
    /**
     * Writes the project SDK and, for a wizard with one module's row, that row's pick to each of [modules]; and [optIns].
     */
    @RequiresEdt
    internal fun writeTo(project: Project, modules: List<Module>) =
        write(project, picks.values.singleOrNull()?.let { pick -> modules.associateWith { pick } }.orEmpty(), emptyMap(), withOptIns = true)

    /**
     * Writes the project SDK and each row's pick to the one of [modules], by the folder each was made in, planned there; what
     * an umbrella's module then has to each of its apps; and [optIns], unless told not to.
     */
    @RequiresEdt
    fun writeByFolder(project: Project, modules: Map<Path, Module>, withOptIns: Boolean) {
        val rows = picks.mapNotNull { (planned, pick) -> modules[planned.folder]?.let { it to pick } }.toMap().toMutableMap()
        val apps = mutableMapOf<Module, List<Module>>()
        for ((folder, folders) in appFolders) {
            val umbrella = modules[folder] ?: continue
            val made = folders.mapNotNull(modules::get)
            // A new module reads as inheriting, so `writeAnswer` would find nothing to copy from an umbrella that inherits.
            if (rows[umbrella] is RowPick.Own) apps[umbrella] = made else made.associateWithTo(rows) { RowPick.Inherit }
        }
        write(project, rows, apps, withOptIns)
    }

    private fun write(project: Project, rows: Map<Module, RowPick>, apps: Map<Module, List<Module>>, withOptIns: Boolean) =
        writeAnswer(project, SdkRowsAnswer(projectSdk, rows, optIns.takeIf { withOptIns }, apps))
}

/** A builder that takes what a wizard's rows gave and writes it once it has made the modules. */
interface TakesSdkRows {
    /** What the rows gave, null until the wizard goes on from them. */
    var plannedSdks: PlannedSdks?
}
