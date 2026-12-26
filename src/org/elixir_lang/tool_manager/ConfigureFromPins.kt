package org.elixir_lang.tool_manager

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleJdkOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.pinsText
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.util.inSentence
import org.elixir_lang.util.updateEditorBanners
import java.awt.Component

/** What a tool manager's [pins] configure. */
internal sealed interface PinsTarget {
    val pins: ToolManagerVersions

    /** By each module [pins] give an SDK, the umbrella apps given its entry, if any. */
    val appsByRoot: Map<Module, List<Module>>

    /** The modules [pins] give an SDK. */
    val modules: List<Module> get() = appsByRoot.keys.toList()

    /** Whether the SDK they get is the Project SDK. */
    val writesTheProjectSdk: Boolean

    /** What a report calls this target. */
    val names: List<String> get() = modules.map { it.name }

    /** Whether [other] gives the same modules the SDK of the same pins. */
    fun sameAs(other: PinsTarget): Boolean

    /** [module], and the umbrella [apps] given its entry. */
    class OfModule(val module: Module, override val pins: ToolManagerVersions, val apps: List<Module> = emptyList()) : PinsTarget {
        override val appsByRoot: Map<Module, List<Module>> get() = mapOf(module to apps)

        override val writesTheProjectSdk: Boolean
            get() = !module.isDisposed && ElixirSdkAssignment.target(module) == ElixirSdkAssignment.Target.PROJECT_SDK

        override fun sameAs(other: PinsTarget): Boolean =
            other is OfModule && module == other.module && apps == other.apps && pins.samePins(other.pins)
    }

    /** The Project SDK, which each of [modules] is set to inherit. */
    class ProjectSdk(override val pins: ToolManagerVersions, override val appsByRoot: Map<Module, List<Module>>) : PinsTarget {
        override val writesTheProjectSdk: Boolean get() = true

        override val names: List<String> get() = super.names.ifEmpty { listOf("the project SDK") }

        override fun sameAs(other: PinsTarget): Boolean =
            other is ProjectSdk && appsByRoot == other.appsByRoot && pins.samePins(other.pins)
    }
}

/** The name of the link that configures from the pins of the tool manager the user knows as [toolName]. */
internal fun configureFromLink(toolName: String): String = "Configure from $toolName"

/** A clicked [target], and the SDK each place it writes had at the click. */
internal class ClickedTarget @RequiresReadLock constructor(private val project: Project, val target: PinsTarget) {
    private val apps: Set<Module> = target.appsByRoot.values.flatten().toSet()

    /** By module, the project SDK under null. [reread] after a call's own write, which is no pick of the user's. */
    private val atTheClick: MutableMap<Module?, Held> = places().associateWithTo(mutableMapOf(), ::read)

    /** Whether [other] is a click for the same, with the same SDKs to replace. */
    fun sameAs(other: ClickedTarget): Boolean =
        target.sameAs(other.target) && atTheClick.all { (place, read) -> same(read, other.atTheClick[place]) }

    var cancelled: Boolean = false

    /**
     * Whether the user still waits for its SDK: since the click they have cancelled no page for it and picked no other SDK,
     * and none of [clicks] came later for all it writes but its [apps], which then goes by the later one's pins.
     */
    @RequiresEdt
    fun isWanted(clicks: List<ClickedTarget>): Boolean = !cancelled && isNewestOf(clicks) && isUnpicked()

    private fun isNewestOf(clicks: List<ClickedTarget>): Boolean =
        clicks.lastOrNull { it.atTheClick.keys.containsAll(atTheClick.keys - apps) }.let { it == null || it === this }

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

    private fun places(): List<Module?> =
        (target.modules + apps).filterNot { it.isDisposed } + if (target.writesTheProjectSdk) listOf(null) else emptyList()

    /** The SDK a place names, if any, and whether an `ELIXIR_MODULE` inherits the project SDK instead. */
    private class Held(val name: String?, val sdk: Sdk?, val inherits: Boolean = false)

    /** What [place] holds; the SDK entry of an `ELIXIR_MODULE` may be of any type. */
    private fun read(place: Module?): Held {
        if (place == null) return ProjectRootManager.getInstance(project).let { Held(it.projectSdkName, it.projectSdk) }
        if (ElixirSdkAssignment.target(place) != ElixirSdkAssignment.Target.MODULE_SDK) {
            return ElixirSdkLookup.ownSdk(place).let { Held(it?.name, it?.sdk) }
        }
        val roots = ModuleRootManager.getInstance(place)
        val entry = roots.orderEntries.firstNotNullOfOrNull { it as? ModuleJdkOrderEntry }
        return Held(entry?.jdkName, entry?.jdk, roots.isSdkInherited)
    }

    /** By the table's SDKs when it has both, as one may have been renamed. */
    private fun same(one: Held, other: Held?): Boolean =
        other != null && one.inherits == other.inherits &&
            if (one.sdk != null && other.sdk != null) one.sdk === other.sdk else one.name == other.name
}

/**
 * Makes the Elixir SDK each target's pins name and gives it to the target, in the background. A dialog it needs opens over
 * [acting], whose modality the caller's context holds. What can't be decided is told in one notification, and those
 * targets are left as they were. So is a target the user picks an SDK for meanwhile, or that a later one of [clicks]
 * replaces, and neither is asked for or told.
 */
internal class ConfigureFromPins(
    private val project: Project,
    private val acting: Component,
    private val clicks: () -> List<ClickedTarget>,
) {
    /** What the pins [targets] share made, and whether the table no longer has it. */
    private class Group(val targets: List<ClickedTarget>, val model: PinsModel, val removed: Boolean = false)

    /**
     * Gives each of [targets] its SDK, unless it shares the Project SDK with one of [among] whose pins differ. What can't be
     * decided is told as [clicked]'s.
     */
    suspend fun configure(clicked: String, toolName: String, targets: List<ClickedTarget>, among: List<ClickedTarget>) {
        val disagreeing = onEdt { disagreeing(targets, among) }
        val groups = grouped(targets - disagreeing).mapNotNull { group ->
            // Asked once the EDT is free of any dialog, where the user may have picked an SDK.
            if (!onEdt { group.any(::isWanted) }) return@mapNotNull null
            val model = ToolManagerPins.model(project, group.first().target.pins, acting) { group.any(::isWanted) }
            if (model == PinsModel.Cancelled) onEdt { group.forEach { it.cancelled = true } }
            Group(group, model)
        }
        val refused = refusals(groups.mapNotNull { (it.model as? PinsModel.Found)?.sdk })
        val (written, stillDisagreeing) = edtWriteAction { write(groups, refused.keys) to disagreeing(targets, disagreeing) }
        report(clicked, toolName, written, stillDisagreeing, refused)
        updateEditorBanners(project)
    }

    // It reads under the write-intent lock, which `Dispatchers.UI` lacks.
    @Suppress("ObsoleteDispatchersEdt")
    private suspend fun <T> onEdt(action: () -> T): T = withContext(Dispatchers.EDT) { action() }

    @RequiresEdt
    private fun isWanted(clicked: ClickedTarget): Boolean = clicked.isWanted(clicks())

    /**
     * Those of [among] sharing the Project SDK, when one of [targets] does and their pins differ: one's SDK would replace
     * another's.
     */
    @RequiresEdt
    private fun disagreeing(targets: List<ClickedTarget>, among: Collection<ClickedTarget>): Set<ClickedTarget> {
        val sharing = among.filter { it.target.writesTheProjectSdk && isWanted(it) }
        return if (sharing.any(targets::contains) && agreedPins(sharing.map { it.target.pins }) == null) sharing.toSet() else emptySet()
    }

    /**
     * [targets] with the same pins together. Those pinning an installed Erlang come first, so the ones on the same Elixir
     * pinning none find the SDK they made.
     */
    private fun grouped(targets: List<ClickedTarget>): List<List<ClickedTarget>> {
        val groups = mutableListOf<MutableList<ClickedTarget>>()
        for (clicked in targets) {
            groups.find { it.first().target.pins.samePins(clicked.target.pins) }?.add(clicked) ?: groups.add(mutableListOf(clicked))
        }
        return groups.sortedBy { it.first().target.pins.erlang?.installed != true }
    }

    private suspend fun refusals(sdks: List<Sdk>): Map<Sdk, SdkRefusal> = readAction {
        sdks.distinct().mapNotNull { sdk -> (SdkConditions.of(sdk) as? SdkCondition.Refused)?.let { sdk to it.refusal } }.toMap()
    }

    /**
     * Gives the targets of each of [groups] the SDK their pins made, but for the [refused] and one the table no longer has.
     * Answers the groups with only the targets still wanted.
     */
    @RequiresWriteLock
    private fun write(groups: List<Group>, refused: Set<Sdk>): List<Group> {
        val wanted = groups.mapNotNull { group ->
            val removed = (group.model as? PinsModel.Found)?.let { !service<SdksService>().inTable(it.sdk) } == true
            group.targets.filter(::isWanted).takeIf { it.isNotEmpty() }?.let { Group(it, group.model, removed) }
        }
        var projectSdk: Sdk? = null
        val rows = linkedMapOf<Module, RowPick>()
        val apps = linkedMapOf<Module, List<Module>>()
        for (group in wanted) {
            val sdk = (group.model as? PinsModel.Found)?.sdk?.takeIf { it !in refused && !group.removed } ?: continue
            for (clicked in group.targets) {
                val target = clicked.target
                val pick = when (target) {
                    is PinsTarget.OfModule -> RowPick.Own(sdk)
                    is PinsTarget.ProjectSdk -> RowPick.Inherit.also { projectSdk = sdk }
                }
                for (module in target.modules.filter(clicked::isUnpicked)) {
                    rows[module] = pick
                    apps[module] = target.appsByRoot.getValue(module).filter(clicked::isUnpicked)
                }
            }
        }
        if (projectSdk != null || rows.isNotEmpty()) {
            val unpicked = clicks().associateWith { it.unpicked() }
            writeAnswer(project, SdkRowsAnswer(projectSdk, rows, null, apps))
            for ((clicked, places) in unpicked) clicked.reread(places)
        }
        return wanted
    }

    private fun report(
        clicked: String,
        toolName: String,
        groups: List<Group>,
        disagreeing: Set<ClickedTarget>,
        refused: Map<Sdk, SdkRefusal>,
    ) {
        val refusals = mutableListOf<SdkRefusal>()
        val sentences = mutableListOf<String>()
        val toChoose = mutableListOf<Module>()
        fun tell(targets: Collection<ClickedTarget>, why: (names: String) -> String) {
            if (targets.isNotEmpty()) sentences += why(targets.flatMap { it.target.names }.distinct().inSentence())
        }
        fun tellToChoose(targets: Collection<ClickedTarget>, why: (names: String) -> String) {
            tell(targets, why)
            targets.flatMapTo(toChoose) { it.target.modules }
        }
        tellToChoose(disagreeing) { "$it share the project SDK, but $toolName specifies different versions for them." }
        for (group in groups) {
            val targets = group.targets
            val pins = targets.first().target.pins
            when (val model = group.model) {
                is PinsModel.Several -> tellToChoose(targets) { "${severalSdks(it, pins)}." }
                PinsModel.Failed -> tellToChoose(targets) { "${madeNoSdk(it, pins)}." }
                is PinsModel.Found -> {
                    val refusal = refused[model.sdk]
                    if (group.removed) {
                        tellToChoose(targets) { "$it: the SDK for ${pinsText(toolName, pins)} was removed." }
                    } else if (refusal != null) {
                        refusals += refusal
                        tell(targets) { "$it: ${refusal.sentence}" }
                    }
                }
                PinsModel.Cancelled, PinsModel.NotInstalled -> {}
            }
        }
        SdkRefusals.report(project, clicked, refusals, sentences, toChoose)
    }
}
