package org.elixir_lang.tool_manager

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.util.updateEditorBanners
import java.awt.Component

/** What a tool manager's [pins] configure. */
internal sealed interface PinsTarget {
    val pins: ToolManagerVersions

    /** The modules left as they were when [pins] can't decide. */
    val modules: List<Module>

    /** Whether the SDK they get is the Project SDK. */
    val writesTheProjectSdk: Boolean

    /** Whether [other] gives the same modules the SDK of the same pins. */
    fun sameAs(other: PinsTarget): Boolean

    /** [module], and each of its umbrella [apps] whose entry isn't its own. */
    class OfModule(val module: Module, override val pins: ToolManagerVersions, val apps: List<Module> = emptyList()) : PinsTarget {
        override val modules: List<Module> get() = listOf(module)

        override val writesTheProjectSdk: Boolean
            get() = !module.isDisposed && ElixirSdkAssignment.target(module) == ElixirSdkAssignment.Target.PROJECT_SDK

        override fun sameAs(other: PinsTarget): Boolean =
            other is OfModule && module == other.module && apps == other.apps && pins.samePins(other.pins)
    }

    /** The Project SDK, which each of [inheriting] is set to inherit. */
    class ProjectSdk(override val pins: ToolManagerVersions, val inheriting: List<Module>) : PinsTarget {
        override val modules: List<Module> get() = inheriting

        override val writesTheProjectSdk: Boolean get() = true

        override fun sameAs(other: PinsTarget): Boolean =
            other is ProjectSdk && inheriting == other.inheriting && pins.samePins(other.pins)
    }
}

/** A clicked [target], and the SDK each place it writes had at the click. */
internal class ClickedTarget @RequiresReadLock constructor(private val project: Project, val target: PinsTarget) {
    /** By module, the project SDK under null. [reread] after a call's own write, which is no pick of the user's. */
    private val atTheClick: MutableMap<Module?, ElixirSdkLookup.OwnSdk?> = places().associateWithTo(mutableMapOf(), ::read)

    /** Whether [other] is a click for the same, with the same SDKs to replace. */
    fun sameAs(other: ClickedTarget): Boolean =
        target.sameAs(other.target) && atTheClick.all { (place, read) -> same(read, other.atTheClick[place]) }

    /**
     * Whether the user still waits for its SDK: since the click they have picked no other SDK, and none of [clicks] came
     * later for the same modules, which then go by its pins.
     */
    @RequiresEdt
    fun isWanted(clicks: List<ClickedTarget>): Boolean = isNewestOf(clicks) && isUnpicked()

    private fun isNewestOf(clicks: List<ClickedTarget>): Boolean =
        clicks.lastOrNull { it.target.modules == target.modules }.let { it == null || it === this }

    /** Whether [target] is still there, and the user has picked no other SDK for it since the click. */
    private fun isUnpicked(): Boolean = when (target) {
        is PinsTarget.OfModule -> isUnpicked(target.module) && (null !in atTheClick || isUnpicked(null))
        is PinsTarget.ProjectSdk -> isUnpicked(null)
    }

    /** The same of [place], one of those [target] writes. */
    @RequiresReadLock
    fun isUnpicked(place: Module?): Boolean = place?.isDisposed != true && same(read(place), atTheClick[place])

    /** The places [isUnpicked] holds for. */
    @RequiresReadLock
    fun unpicked(): List<Module?> = atTheClick.keys.filter(::isUnpicked)

    @RequiresReadLock
    fun reread(places: List<Module?>) {
        places.associateWithTo(atTheClick, ::read)
    }

    private fun places(): List<Module?> {
        val apps = (target as? PinsTarget.OfModule)?.apps.orEmpty()
        return (target.modules + apps).filterNot { it.isDisposed } + if (target.writesTheProjectSdk) listOf(null) else emptyList()
    }

    private fun read(place: Module?): ElixirSdkLookup.OwnSdk? {
        if (place != null) return ElixirSdkLookup.ownSdk(place)
        val roots = ProjectRootManager.getInstance(project)
        return roots.projectSdkName?.let { ElixirSdkLookup.OwnSdk(it, roots.projectSdk) }
    }

    /** By the table's SDKs when it has both, as one may have been renamed. */
    private fun same(one: ElixirSdkLookup.OwnSdk?, other: ElixirSdkLookup.OwnSdk?): Boolean =
        if (one?.sdk != null && other?.sdk != null) one.sdk === other.sdk else one?.name == other?.name
}

/**
 * Makes the Elixir SDK each target's pins name and gives it to the target, in the background. A dialog it needs opens over
 * [acting], whose modality the caller's context holds. A target the user picks an SDK for meanwhile, or that a later one
 * of [clicks] replaces, is left as it is.
 */
internal class ConfigureFromPins(
    private val project: Project,
    private val acting: Component,
    private val clicks: () -> List<ClickedTarget>,
) {
    private class Made(val clicked: ClickedTarget, val model: PinsModel) {
        val target: PinsTarget get() = clicked.target
    }

    suspend fun configure(toolName: String, targets: List<ClickedTarget>) {
        val made = groups(targets).flatMap { group ->
            // Asked once the EDT is free of any dialog, where the user may have picked an SDK.
            if (!onEdt { group.any(::isWanted) }) return@flatMap emptyList()
            val pins = group.first().target.pins
            val model = pins.elixir?.let { ToolManagerPins.model(it.installPath, listOf(pins), acting) } ?: PinsModel.None
            group.map { Made(it, model) }
        }
        val refused = refusals(made.mapNotNull { (it.model as? PinsModel.Found)?.sdk })
        SdkRefusals.report(project, "Configure from $toolName", refused.values.toList())
        val undecided = edtWriteAction { write(made, refused.keys) }
        if (undecided.isNotEmpty()) onEdt { SdkChoice.getInstance().ask(project, undecided, acting) }
        updateEditorBanners(project)
    }

    // It reads under the write-intent lock, which `Dispatchers.UI` lacks.
    @Suppress("ObsoleteDispatchersEdt")
    private suspend fun <T> onEdt(action: () -> T): T = withContext(Dispatchers.EDT) { action() }

    @RequiresEdt
    private fun isWanted(clicked: ClickedTarget): Boolean = clicked.isWanted(clicks())

    /**
     * [targets] with the same pins together. Those pinning an installed Erlang come first, so the ones on the same Elixir
     * pinning none find the SDK they made.
     */
    private fun groups(targets: List<ClickedTarget>): List<List<ClickedTarget>> {
        val groups = mutableListOf<MutableList<ClickedTarget>>()
        for (clicked in targets) {
            groups.find { it.first().target.pins.samePins(clicked.target.pins) }?.add(clicked) ?: groups.add(mutableListOf(clicked))
        }
        return groups.sortedBy { it.first().target.pins.erlang?.installed != true }
    }

    private suspend fun refusals(sdks: List<Sdk>): Map<Sdk, SdkRefusal> = readAction {
        sdks.distinct().mapNotNull { sdk -> (SdkConditions.of(sdk) as? SdkCondition.Refused)?.let { sdk to it.refusal } }.toMap()
    }

    /** Gives each target the SDK its pins made, but for the [refused], and returns the modules whose SDK can't be told. */
    @RequiresWriteLock
    private fun write(made: List<Made>, refused: Set<Sdk>): List<Module> {
        val live = made.filter { isWanted(it.clicked) && (it.model is PinsModel.Found || it.model is PinsModel.Several) }
        // A refused SDK still counts towards the Project SDK's pins disagreeing.
        val sharing = live.filter { it.target.writesTheProjectSdk }
        val disagreeing = if (sharing.distinctBy { it.model }.size > 1) sharing.toSet() else emptySet()
        val (undecided, decided) = live.partition { it in disagreeing || it.model is PinsModel.Several }

        var projectSdk: Sdk? = null
        val rows = linkedMapOf<Module, RowPick>()
        val apps = linkedMapOf<Module, List<Module>>()
        for (each in decided) {
            val sdk = (each.model as PinsModel.Found).sdk.takeIf { it !in refused } ?: continue
            if (!service<SdksService>().inTable(sdk)) continue
            when (val target = each.target) {
                is PinsTarget.OfModule -> {
                    rows[target.module] = RowPick.Own(sdk)
                    apps[target.module] = target.apps.filter(each.clicked::isUnpicked)
                }
                is PinsTarget.ProjectSdk -> {
                    projectSdk = sdk
                    target.inheriting.filter(each.clicked::isUnpicked).associateWithTo(rows) { RowPick.Inherit }
                }
            }
        }
        if (projectSdk != null || rows.isNotEmpty()) {
            val unpicked = clicks().associateWith { it.unpicked() }
            writeAnswer(project, SdkRowsAnswer(projectSdk, rows, null, apps))
            for ((clicked, places) in unpicked) clicked.reread(places)
        }
        return undecided.flatMap { it.target.modules }.filterNot { it.isDisposed }
    }
}
