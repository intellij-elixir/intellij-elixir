package org.elixir_lang.sdk.choice

import com.intellij.facet.Facet
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.module.onceInProject
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.condition.ProjectSdkAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.actingWindow
import org.elixir_lang.sdk.condition.isElixirOrItsErlang
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.PinsModel
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerPins
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.UseToolManager
import org.elixir_lang.tool_manager.configureFromLink
import org.elixir_lang.tool_manager.displayName
import org.elixir_lang.util.ElixirCoroutineService
import java.awt.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JComponent

/**
 * Writes [answer] through [ElixirSdkAssignment] in one write action, the project SDK first, then each module's pick,
 * then each umbrella root's entry, as [rootEntry] reads it, to each of its apps split from it; then its tool manager
 * opt-ins, if any, through [ToolManagerSettings.adopt], and a save of an open project, both once the modules are in
 * [project]; then hands the entries its rows held to [UseToolManager], over [acting].
 */
@RequiresEdt
internal fun writeAnswer(
    project: Project,
    answer: SdkRowsAnswer,
    acting: Component? = null,
    rootEntry: (Module) -> ElixirSdkAssignment.Entry = ElixirSdkAssignment::entry,
) {
    WriteAction.run<Throwable> {
        answer.projectSdk?.let { ElixirSdkAssignment.assignProjectSdk(project, it) }
        for ((module, pick) in answer.rows) {
            when (pick) {
                is RowPick.Own -> ElixirSdkAssignment.assign(module, pick.sdk)
                RowPick.Inherit -> ElixirSdkAssignment.inherit(module)
            }
        }
        for ((root, apps) in answer.apps) {
            val entry = rootEntry(root)
            for (app in apps) {
                if (ElixirSdkAssignment.splitFrom(ElixirSdkAssignment.entry(app), entry) != null) ElixirSdkAssignment.copyRoot(app, entry)
            }
        }
    }
    onceInProject(project, answer.rows.keys + answer.apps.values.flatten()) {
        answer.optIns?.let { ToolManagerSettings.adopt(project, it) }
        // Off the EDT, as a save writes files.
        if (project.isOpen) project.service<ElixirCoroutineService>().scope.launch { saveModules(project) }
    }
    answer.use?.let {
        UseToolManager.use(project, it.manager, it.environment, it.targets, checkNotNull(acting), configureFromLink(it.manager.displayName))
    }
}

/**
 * Puts [sdk], a model's SDK an Add made, into the table, saved. Only the new SDK: applying the model would write its
 * copies back over SDKs committed since its last reset.
 */
@RequiresEdt
internal fun commitAdded(sdk: Sdk) {
    SdkConfigurationUtil.addSdk(sdk)
    saveSdkTable()
}

/**
 * Runs [edit], an SDK dialog's open on [sdk], with [sdk] put in the table first when [made], and taken out again, saved,
 * when [edit] doesn't save it; whether it saved.
 */
@RequiresEdt
internal fun takenInFor(sdk: Sdk, made: Boolean, edit: () -> Boolean): Boolean {
    if (made) commitAdded(sdk)
    val saved = edit()
    if (made && !saved) {
        // Never added as far as the user knows, so not told as deleted.
        ProjectSdkConditions.takingBackOut(sdk) { SdkConfigurationUtil.removeSdk(sdk) }
        saveSdkTable()
    }
    return saved
}

/**
 * Adds to this model the table's SDKs on [machine] that `reset` left out, as the internal
 * `ProjectSdksModel.syncSdks(EelMachine)` would: `addSdk` copies each in and fires `sdkAdded`, and `apply` takes an SDK
 * already in the table as an update, not an addition.
 */
@Suppress("UnstableApiUsage") // EelMachine is the platform's only name for a machine.
internal fun ProjectSdksModel.addTableSdksOn(machine: EelMachine) {
    val projectSdks = projectSdks
    for (sdk in ProjectJdkTable.getInstance().allJdks) {
        if (projectSdks.containsKey(sdk) || projectSdks.containsValue(sdk)) continue
        if (SdkEnvironment.machineOf(sdk) == machine) addSdk(sdk)
    }
}

/** Makes [pins] into an Elixir SDK as their tool manager does, under modal progress over [parent]. */
// For `SdkRows.makeEntries`: a wizard needs the SDK before its step may be left.
@RequiresEdt
internal fun modelUnderProgress(project: Project, parent: JComponent, pins: ToolManagerVersions): PinsModel =
    runWithModalProgressBlocking(ModalTaskOwner.component(parent), "Configuring Elixir SDK from ${pins.displayName}") {
        ToolManagerPins.model(project, pins, parent)
    }

/** [component]'s modality, read on the EDT whatever modality is up. */
internal suspend fun modalityOf(component: Component): ModalityState =
    withContext(Dispatchers.UI + ModalityState.any().asContextElement()) { ModalityState.stateForComponent(component) }

/**
 * Hands [body] the SDKs the table touched that [isElixirOrItsErlang] keeps, later on the EDT at [component]'s modality,
 * until [parent] goes: so not while a dialog is open over [component], as the table publishes inside its write action.
 * One pass for a burst, as an Apply on the SDK pages commits every SDK in the table.
 */
internal fun followTableAt(parent: Disposable, component: Component, body: (Collection<Sdk>) -> Unit) {
    val alive = Disposer.newCheckedDisposable(parent)
    val touched: MutableSet<Sdk> = ConcurrentHashMap.newKeySet()
    val queued = AtomicBoolean()
    SdkTableChanges.follow(alive, Sdk::isElixirOrItsErlang) { sdk, _ ->
        touched += sdk
        if (queued.compareAndSet(false, true)) {
            invokeLaterAtModalityOf(component, alive::isDisposed) {
                queued.set(false)
                body(touched.toList().also { touched.removeAll(it.toSet()) })
            }
        }
    }
}

/**
 * Runs [body] by [invokeLaterAtModalityOf] after each change of [project]'s roots, which its SDK and its modules' are among,
 * or of a facet, which holds a module's on a small IDE.
 */
internal fun followStoredAt(parent: Disposable, project: Project, component: Component, body: () -> Unit) {
    val alive = Disposer.newCheckedDisposable(parent)
    val later = { invokeLaterAtModalityOf(component, alive::isDisposed, body) }
    val connection = project.messageBus.connect(alive)
    connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
        override fun rootsChanged(event: ModuleRootEvent) = later()
    })
    connection.subscribe(FacetManager.FACETS_TOPIC, object : FacetManagerListener {
        override fun facetAdded(facet: Facet<*>) = later()

        override fun facetRemoved(facet: Facet<*>) = later()

        override fun facetConfigurationChanged(facet: Facet<*>) = later()
    })
}

/** Runs [body] later on the EDT at [component]'s modality, read on the EDT whatever modality is up, unless [expired]. */
internal fun invokeLaterAtModalityOf(component: Component, expired: () -> Boolean, body: () -> Unit) {
    val application = ApplicationManager.getApplication()
    val isExpired = Condition<Any?> { expired() }
    application.invokeLater(
        { application.invokeLater({ body() }, ModalityState.stateForComponent(component), isExpired) },
        ModalityState.any(),
        isExpired,
    )
}

/**
 * What the chooser's OK answers: the Project SDK row's SDK and each module row's pick, only where changed, a planned
 * module's tool manager, each changed umbrella root's apps, which take the root's entry, and the entries the other rows
 * hold, which are in none of these.
 */
internal data class SdkRowsAnswer(
    val projectSdk: Sdk?,
    val rows: Map<Module, RowPick>,
    val optIns: ToolManagerOptIns?,
    val apps: Map<Module, List<Module>> = emptyMap(),
    val use: ToolManagerUseAnswer? = null,
)

/** The tool manager whose entries the rows hold, whether its environment applies, and what its pins give an SDK. */
internal class ToolManagerUseAnswer(val manager: ElixirToolManager, val environment: Boolean, val targets: List<PinsTarget>)

/** A module row's pick: an Elixir SDK of its own, or the project SDK. */
sealed interface RowPick {
    data class Own(val sdk: Sdk) : RowPick

    data object Inherit : RowPick
}

/**
 * The chooser: picks existing Elixir SDKs for the project's Elixir modules and writes them through
 * [ElixirSdkAssignment]. It never pairs an SDK with an Erlang SDK; that is the SDK pages'. Its dialog is the internal
 * constructor's parameter, so a test builds the chooser with its own. A light service's class must be final.
 */
@Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
@Service
class SdkChoice internal constructor(
    private val dialog: Dialog = Dialog { project, modules, parent, focus, pinsFirst, umbrellaRoots ->
        SdkRowsDialog(project, project.getEelDescriptor(), umbrellaRoots, parent, modules, focus, pinsFirst).showAndAnswer()
    },
) {
    internal fun interface Dialog {
        /**
         * Shows the rows asked for [modules], focused by [focus], with [umbrellaRoots] as [ProjectSdkAnswer.umbrellaRoots]
         * holds them, and answers what OK picked, or null on Cancel.
         */
        fun show(
            project: Project,
            modules: List<Module>,
            parent: Component?,
            focus: Module?,
            pinsFirst: Boolean,
            umbrellaRoots: Map<String, String>,
        ): SdkRowsAnswer?
    }

    /**
     * Asks for the Elixir SDK of every Elixir module, [modules] being those that asked, with [focus]'s row first and
     * focused, and writes the rows changed: the Project SDK row first, then each module's. With [pinsFirst], the rows
     * [modules]' picks are made in open on their tool manager's entry, also over an SDK of their own. Before the first
     * scan has read which modules are an umbrella's apps, the chooser opens later, once it has, for the modules still
     * there; a later ask takes the place of one that waits.
     */
    @RequiresEdt
    fun ask(project: Project, modules: List<Module>, parent: Component? = null, focus: Module? = null, pinsFirst: Boolean = false) {
        val wait = project.service<SdkChoiceWait>()
        wait.cancel()
        val latest = project.service<ProjectSdkConditions>().latest.value
        // An app and its root are two modules, so one module is in no umbrella.
        if (latest != null || rowModules(project, modules, focus).size < 2) {
            open(project, modules, parent, focus, pinsFirst, latest?.umbrellaRoots.orEmpty())
            return
        }
        wait.start(parent) { answer ->
            val left = modules.filterNot(Module::isDisposed).ifEmpty { return@start }
            // A dialog can't open over a component that no longer shows.
            open(project, left, parent?.takeIf(Component::isShowing), focus?.takeUnless(Module::isDisposed), pinsFirst, answer.umbrellaRoots)
        }
    }

    private fun open(
        project: Project,
        modules: List<Module>,
        parent: Component?,
        focus: Module?,
        pinsFirst: Boolean,
        umbrellaRoots: Map<String, String>,
    ) {
        // Read first, as the parent can have left its window by OK.
        val acting = actingWindow(project, parent)
        writeAnswer(project, dialog.show(project, modules, parent, focus, pinsFirst, umbrellaRoots) ?: return, acting)
    }

    companion object {
        fun getInstance(): SdkChoice = ApplicationManager.getApplication().service()
    }
}
