package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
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
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.CollectionListModel
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.module.onceInProject
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.ProjectSdkAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.actingWindow
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.condition.isElixirOrItsErlang
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResolver
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.PinsModel
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerPins
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.UseToolManager
import org.elixir_lang.tool_manager.configureFromLink
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.util.ElixirAppCoroutineService
import java.awt.Component
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JComponent
import kotlin.time.Duration

/** The entry picked, with the tool manager opt-ins its boxes hand over, or null when they hand over none. */
data class SdkChoicePick(val entry: SdkChoiceEntry, val optIns: ToolManagerOptIns?)

/** One table Elixir SDK the chooser offers, with the Erlang SDK it is paired with, or null when it has none. */
data class SdkChoiceEntry(val sdk: Sdk, val erlang: Erlang?) {
    data class Erlang(val name: String, val otpVersion: String?)
}

/** Writes [sdk] to each of [modules], then the tool manager [optIns] picked with it, if any, as [writeAnswer] does. */
@RequiresEdt
internal fun writePick(project: Project, modules: List<Module>, sdk: Sdk, optIns: ToolManagerOptIns?) =
    writeAnswer(project, SdkRowsAnswer(null, modules.associateWith { RowPick.Own(sdk) }, optIns))

/**
 * Writes [answer] through [ElixirSdkAssignment] in one write action, the project SDK first, then each module's pick,
 * then each umbrella root's entry to each of its apps split from it; then its tool manager opt-ins, if any, through
 * [ToolManagerSettings.adopt], once the modules are in [project]; then hands the entries its rows held to
 * [UseToolManager], over [acting].
 */
@RequiresEdt
internal fun writeAnswer(project: Project, answer: SdkRowsAnswer, acting: Component? = null) {
    WriteAction.run<Throwable> {
        answer.projectSdk?.let { ElixirSdkAssignment.assignProjectSdk(project, it) }
        for ((module, pick) in answer.rows) {
            when (pick) {
                is RowPick.Own -> ElixirSdkAssignment.assign(module, pick.sdk)
                RowPick.Inherit -> ElixirSdkAssignment.inherit(module)
            }
        }
        for ((root, apps) in answer.apps) {
            val entry = ElixirSdkAssignment.entry(root)
            for (app in apps) if (ElixirSdkAssignment.splitFrom(app, root) != null) ElixirSdkAssignment.copyRoot(app, entry)
        }
    }
    answer.optIns?.let {
        onceInProject(project, answer.rows.keys + answer.apps.values.flatten()) { ToolManagerSettings.adopt(project, it) }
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

/** Makes [pins] into an Elixir SDK as the tool manager named [manager] does, under modal progress over [parent]. */
// For `SdkRows.makeEntries`: a wizard needs the SDK before its step may be left.
@RequiresEdt
internal fun modelUnderProgress(project: Project, parent: JComponent, manager: String, pins: ToolManagerVersions): PinsModel =
    runWithModalProgressBlocking(ModalTaskOwner.component(parent), "Configuring Elixir SDK from $manager") {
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

/** Runs [body] by [invokeLaterAtModalityOf] after each change of [project]'s roots, which its SDK is one of. */
internal fun followRootsAt(parent: Disposable, project: Project, component: Component, body: () -> Unit) {
    val alive = Disposer.newCheckedDisposable(parent)
    project.messageBus.connect(alive).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
        override fun rootsChanged(event: ModuleRootEvent) = invokeLaterAtModalityOf(component, alive::isDisposed, body)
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
 * What the chooser shows and has picked: every Elixir SDK in the table that runs in [target]'s environment, by name,
 * paired as in [model]. Nothing is picked until the user picks. [folders] are where the modules are, or go, which
 * the [ToolManagerUse.pinReaders] of each folder's [startOf] are asked about.
 */
@Suppress("UnstableApiUsage") // EelDescriptor is the platform's only name for an environment.
class SdkChoiceState @RequiresEdt constructor(
    private val project: Project,
    private var target: EelDescriptor?,
    private var folders: List<Path>,
    private val startOf: (Path) -> ProcessStart,
) : Disposable {
    private val model = ProjectSdksModel()
    private val scope = service<ElixirAppCoroutineService>().supervisedChildScope(javaClass.simpleName)
    private var checking: Job? = null

    val listModel = CollectionListModel<SdkChoiceEntry>()
    val entries: List<SdkChoiceEntry> get() = listModel.items

    var selected: SdkChoiceEntry? = null
        private set

    /** The tool manager's pins the last check offered, or null when it offered none. */
    private var offer: ToolManagerCheck.Offer? = null

    private sealed interface Radio

    /** The first radio: the Elixir SDKs taking the offer found, the pins they were found for, and the SDK selected before. */
    private class Taken(private val pins: ToolManagerVersions, sdks: List<Sdk>, val before: Sdk?) : Radio {
        private val found = sdks.map { it to homes(it) }

        /** Whether [offer] still pins what these were found for. */
        fun pinnedBy(offer: ToolManagerCheck.Offer?): Boolean = offer != null && pins.samePins(offer.versions)

        /** Whether [sdk] is one of those found, on the homes it had then: on others the pins no longer describe it. */
        fun restsOn(sdk: Sdk?): Boolean = found.any { (it, homes) -> it === sdk && homes == homes(it) }

        private fun homes(sdk: Sdk) = sdk.homePath to sdk.elixirAdditionalData?.getErlangSdkHomePath()
    }

    /** The second radio: the pick is the list's selection. */
    private object Another : Radio

    /** The radio chosen, or null when neither is. */
    private var radio: Radio? = null

    val offerChosen: Boolean get() = radio is Taken
    val anotherChosen: Boolean get() = radio === Another

    private var toolManagerTicked = false
    private var environmentTicked = false

    private val settings get() = ToolManagerSettings.getInstance(project)

    /** Whether the boxes hand over opt-ins: there is an offer, and its manager isn't the choice. */
    private val handsOverOptIns: Boolean
        get() = offer?.let { !settings.isChosen(it.manager) } == true

    /** Whether the boxes can be ticked: they hand over opt-ins, and the first radio is chosen. */
    val optInsOpen: Boolean get() = handsOverOptIns && offerChosen

    /** Whether the environment's box can be ticked: the boxes can be, and the tool manager's is. */
    val environmentOpen: Boolean get() = optInsOpen && toolManagerBox

    /** Whether the tool manager's box shows ticked. */
    val toolManagerBox: Boolean get() = shown(optInsOpen, toolManagerTicked) { isChosen(it) }

    /** Whether the environment's box shows ticked. */
    val environmentBox: Boolean get() = shown(environmentOpen, environmentTicked) { isEnvironmentEnabled(it) }

    /**
     * While the boxes hand over opt-ins, a box shows [ticked] only while it is [open]; otherwise it shows the offer's
     * manager's [setting].
     */
    private fun shown(open: Boolean, ticked: Boolean, setting: ToolManagerSettings.(ElixirToolManager) -> Boolean): Boolean =
        if (handsOverOptIns) open && ticked else offer?.let { settings.setting(it.manager) } == true

    /** The pick, with the opt-ins of the boxes when they can be ticked and the tool manager's is. */
    val pick: SdkChoicePick?
        get() = selected?.let { entry ->
            val optIns = offer?.takeIf { handsOverOptIns && toolManagerBox }?.let { ToolManagerOptIns(it.manager.name, environmentBox) }
            SdkChoicePick(entry, optIns)
        }

    init {
        reload(null)
    }

    /** Picks the row of [sdk], or none when it has no row. */
    private fun selectRowOf(sdk: Sdk?) {
        selected = entries.find { it.sdk === sdk }
    }

    /** The user picks [entry] in the list: the second radio, unless the first radio can rest on it. */
    fun choose(entry: SdkChoiceEntry?) {
        selected = entry?.takeIf(listModel::contains)
        if ((radio as? Taken)?.restsOn(selected?.sdk) != true) radio = Another
    }

    /** The user chooses the second radio: coming from the first, the SDK selected before the offer was taken is back. */
    fun chooseAnother() {
        (radio as? Taken)?.let { selectRowOf(it.before) }
        radio = Another
    }

    /** Puts the choice back: the row of [before] under the second radio, or with no such row neither radio. */
    private fun rollBack(before: Sdk?) {
        selectRowOf(before)
        radio = if (selected != null) Another else null
    }

    /** Ticks or unticks the boxes: [toolManager]'s, and [environment]'s. */
    fun tick(toolManager: Boolean, environment: Boolean) {
        toolManagerTicked = toolManager
        environmentTicked = environment
    }

    /**
     * Runs the SDK pages' create flow, opens the new SDK's page over [parent], and picks the SDK once that page's OK saves
     * it, so the chooser's Cancel keeps it. Answers the pick, or null when the flow or the page was cancelled, which keeps
     * the pick there was.
     */
    @RequiresEdt
    fun add(parent: JComponent): SdkChoiceEntry? {
        var created: Sdk? = null
        model.doAdd(parent, Type.instance) { created = it }
        val sdk = created?.let { model.findSdk(it) } ?: return null
        val saved = SdkPageInDialog.getInstance().editInSdkDialog(project, sdk, parent, made = true)
        // On Cancel too: `doAdd` left its copy in the model, where the next add's unique name would count it.
        reload(if (saved) sdk else selected?.sdk)
        return selected.takeIf { saved }
    }

    /**
     * Chooses the first radio, once: makes [offer]'s pins into an Elixir SDK as the tool manager does, a new one's page
     * over [parent], and picks it. When the install has several Elixir SDKs and no Erlang pin to tell them apart, nothing is
     * picked yet; when the page was cancelled, the choice is put back.
     */
    @RequiresEdt
    fun take(parent: JComponent) {
        if (radio is Taken) return
        val offer = offer ?: return
        val before = selected?.sdk
        val sdks = when (val model = modelUnderProgress(project, parent, offer.manager.displayName, offer.versions)) {
            is PinsModel.Found -> listOf(model.sdk)
            is PinsModel.Several -> model.sdks
            PinsModel.Cancelled, PinsModel.Failed, PinsModel.NotInstalled -> emptyList()
        }
        reload(sdks.singleOrNull())
        if (sdks.isEmpty()) rollBack(before) else radio = Taken(offer.versions, sdks, before)
    }

    /**
     * Lists the table's Elixir SDKs again, keeping the pick while the table still has that SDK, renamed or not. The first
     * radio stands while it can rest on the SDK picked, or with none picked on any listed.
     */
    @RequiresEdt
    fun reload() {
        val rested = selected?.sdk
        reload(rested)
        val taken = radio as? Taken ?: return
        val standing = if (rested != null) taken.restsOn(selected?.sdk) else entries.any { taken.restsOn(it.sdk) }
        if (!standing) rollBack(taken.before)
    }

    /**
     * Lists the Elixir SDKs of [target]'s environment, keeping the pick while it is one of them, with [folders] as where
     * the modules go. When the folders change, the old folders' offer goes, and this answers true: the tool managers are
     * to be asked again.
     */
    @RequiresEdt
    fun retarget(target: EelDescriptor?, folders: List<Path>): Boolean {
        if (target != this.target) {
            this.target = target
            reload()
        }
        if (folders == this.folders) return false
        this.folders = folders
        offer = null
        return true
    }

    /**
     * Asks the [ToolManagerUse.pinReaders] of [folders]' starts about them off the EDT once [after] has passed, and hands
     * [onAnswer] its answer on the EDT at [component]'s modality. A check still running is dropped, and so is one running
     * when this state goes.
     */
    @RequiresEdt
    fun check(component: Component, after: Duration = Duration.ZERO, onAnswer: (ToolManagerCheck?) -> Unit) {
        checking?.cancel()
        val folders = folders
        // An offer holds for every folder, so folders that start apart have nothing to offer.
        val start = folders.map(startOf).distinct().singleOrNull()
        checking = scope.launch {
            delay(after)
            val answer = withContext(Dispatchers.IO) {
                // Read again at each ask, since trust can change during the check.
                ToolManagerCheck.of({ start?.let { ToolManagerUse.of(project, it).pinReaders }.orEmpty() }, folders)
            }
            val modality = modalityOf(component)
            withContext(Dispatchers.UI + modality.asContextElement()) {
                offer = answer as? ToolManagerCheck.Offer
                val taken = radio as? Taken
                if (taken != null && !taken.pinnedBy(offer)) rollBack(taken.before)
                onAnswer(answer)
            }
        }
    }

    /** Lists the table's Elixir SDKs again and picks the table's [sdk], when it is listed. */
    private fun reload(sdk: Sdk?) {
        // `reset` drops the copies it holds without disposing them, and each stays registered until the IDE exits.
        model.disposeUIResources()
        // A wizard's project is the default project, whose `reset` keeps only local SDKs.
        model.reset(project)
        SdkEnvironment.machineOf(target)?.let(model::addTableSdksOn)
        val rows = load()
        // Before the rows go, so the list's emptying agrees with the pick and isn't taken for the user's.
        selected = null
        listModel.replaceAll(rows)
        selectRowOf(sdk)
    }

    private fun load(): List<SdkChoiceEntry> {
        val visible = SdkEnvironment.visibleFor(target)
        val sdks = model.projectSdks.entries
            .filter { it.value.sdkType === Type.instance && visible(it.key) }
            .sortedWith(byName { it.key.name })
        return ReadAction.computeBlocking<List<SdkChoiceEntry>, Throwable> { sdks.map { (sdk, copy) -> entry(sdk, copy) } }
    }

    /** The table's [sdk], paired as its [copy] in [model] is. */
    private fun entry(sdk: Sdk, copy: Sdk): SdkChoiceEntry {
        val erlang = ErlangSdkResolver.getInstance().resolveErlangSdk(copy, model)
        return SdkChoiceEntry(sdk, erlang?.let { SdkChoiceEntry.Erlang(it.name, SdkVersionsStore.getInstance().otpVersion(it.homePath)) })
    }

    override fun dispose() {
        scope.cancel()
        model.disposeUIResources()
    }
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
