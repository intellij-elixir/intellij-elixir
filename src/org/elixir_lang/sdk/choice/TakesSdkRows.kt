package org.elixir_lang.sdk.choice

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.SdkPageInDialog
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
    internal fun writeTo(project: Project, modules: List<Module>) {
        val rows = picks.values.singleOrNull()?.let { pick -> modules.associateWith { pick } }.orEmpty()
        writeAnswer(project, SdkRowsAnswer(projectSdk, rows, optIns))
    }

    /**
     * Writes to [module], an Elixir one attached to an open project, what its umbrella there has, or the one row's pick with no
     * such umbrella. The tool manager is the open project's to choose.
     */
    @RequiresEdt
    internal fun writeToAttached(module: Module) {
        val project = module.project
        val umbrella = ReadAction.computeBlocking<Module?, Throwable> { SdkConditions.umbrellaRoots(project)[module] }
        val answer =
            if (umbrella == null) SdkRowsAnswer(projectSdk = null, rows = mapOf(module to picks.values.single()), optIns = null)
            else SdkRowsAnswer(projectSdk = null, rows = emptyMap(), optIns = null, apps = mapOf(umbrella to listOf(module)))
        writeAnswer(project, answer)
    }

    /**
     * Writes the project SDK and each row's pick to the one of [modules], by the folder each was made in, planned there; to each
     * of an umbrella's apps what its module, one of [modules] or of those that were [there], then has, unless Project
     * Structure's OK gives it, or its row's pick with no module there; and [optIns], unless told not to.
     */
    @RequiresEdt
    @JvmOverloads
    fun writeByFolder(project: Project, modules: Map<Path, Module>, withOptIns: Boolean, there: Map<Path, Module> = emptyMap()) {
        val picked = picks.mapKeys { (planned) -> planned.folder }
        val rows = picked.mapNotNull { (folder, pick) -> modules[folder]?.let { it to pick } }.toMap().toMutableMap()
        val apps = mutableMapOf<Module, List<Module>>()
        val structure = SdkPageInDialog.getInstance().projectStructureOf(project)
        for ((folder, folders) in appFolders) {
            val made = folders.mapNotNull(modules::get)
            val umbrella = modules[folder] ?: there[folder]
            if (umbrella == null) {
                // Its Mix project was deleted after the rows were shown.
                picked[folder]?.let { pick -> made.associateWithTo(rows) { pick } }
                continue
            }
            // A new module reads as inheriting, so `writeAnswer` finds nothing to copy from an umbrella that inherits.
            made.associateWithTo(rows) { RowPick.Inherit }
            // Its OK gives an app that names no SDK what an Elixir umbrella has by then, and takes a name for the app's own pick.
            if (structure?.isElixirModule(umbrella) == true) continue
            // One module may hold several umbrellas, each at a content root of its own.
            apps[umbrella] = apps[umbrella].orEmpty() + made
        }
        writeAnswer(project, SdkRowsAnswer(projectSdk, rows, optIns.takeIf { withOptIns }, apps)) { umbrella ->
            // As the app's row showed it.
            structure?.rootModel(umbrella)?.let(ElixirSdkAssignment::entryResolved) ?: ElixirSdkAssignment.entry(umbrella)
        }
    }
}

/** A builder that takes what a wizard's rows gave and writes it once it has made the modules. */
interface TakesSdkRows {
    /** What the rows gave, null until the wizard goes on from them. */
    var plannedSdks: PlannedSdks?
}
