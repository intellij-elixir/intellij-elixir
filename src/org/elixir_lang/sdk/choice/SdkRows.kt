package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.SdkTypeId
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkComboBoxModel
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.eel.EelDescriptor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.AnActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Row as PanelRow
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.containers.FactoryMap
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.xml.util.XmlStringUtil
import org.elixir_lang.facet.SdksService
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.mix.project.found.HeldModules
import org.elixir_lang.mix.project.found.ModuleThere
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsListener
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.isElixirOrItsErlang
import org.elixir_lang.sdk.condition.otpMismatch
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Target
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.SdkSettingsOpener
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.erlang.ElixirPageEdits
import org.elixir_lang.tool_manager.BuiltInToolManagers
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.PinnedEntryName
import org.elixir_lang.tool_manager.PinnedTool
import org.elixir_lang.tool_manager.PinsModel
import org.elixir_lang.tool_manager.PinsPlan
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.SAVED_FOR_YOU
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerPins
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.agreedPins
import org.elixir_lang.tool_manager.displayName
import org.elixir_lang.tool_manager.installCommand
import org.elixir_lang.tool_manager.madeNoSdk
import org.elixir_lang.tool_manager.notInstalled
import org.elixir_lang.tool_manager.pinned
import org.elixir_lang.tool_manager.pinningManagers
import org.elixir_lang.tool_manager.providesEnvironment
import org.elixir_lang.tool_manager.resolveFirst
import org.elixir_lang.tool_manager.severalSdks
import org.elixir_lang.tool_manager.toolManagerFolder
import org.elixir_lang.tool_manager.versions
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.util.ElixirAppCoroutineService
import org.elixir_lang.util.inSentence
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ItemEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.Predicate
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JLabel
import javax.swing.JPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a module row picks the Elixir SDK of. */
internal sealed interface RowTarget {
    val name: String
}

/** A module, with its umbrella [apps], a root's, by name, whose pick is made in the row. */
internal class RowModule(val module: Module, val apps: List<Module>) : RowTarget {
    override val name: String get() = module.name
}

/**
 * A module its host hasn't made yet, which goes in [folder], with its umbrella [apps], a root's, not made yet either, whose
 * pick is made in the row. [SdkRows.retarget] moves it, and [SdkRows.Row.rename] renames it.
 */
internal class PlannedModule(
    override var name: String,
    var folder: Path?,
    val apps: List<PlannedModule> = emptyList(),
) : RowTarget

/** A module without Elixir that the host gives it, at the folders of [planned]. */
internal class JoinedModule(val module: Module, val planned: List<PlannedModule>, val rootModel: () -> ModuleRootModel) : RowTarget {
    override val name: String get() = module.name
}

/** [app], a module its host hasn't made yet, of the umbrella [umbrella], the module at [umbrellaFolder], whose SDK entry it takes. */
internal class UmbrellasApp(
    val app: PlannedModule,
    val umbrella: Module,
    val umbrellaFolder: Path,
    val umbrellaRoots: () -> ModuleRootModel,
) : RowTarget {
    override val name: String get() = app.name
}

/**
 * What the rows of a wizard making [planned] in [project], or in a new one when null, ask for: a row for each of [planned],
 * with those that are its umbrella apps, or as an app of the umbrella that has a module already, and one for each module
 * without Elixir at the folder of any, in [planned]'s order.
 */
@RequiresEdt
internal fun topLevelTargets(project: Project?, planned: List<PlannedModule>): List<RowTarget> {
    val folders = planned.mapNotNull { module ->
        module.folder?.let(LocalFileSystem.getInstance()::findFileByNioFile)?.let { module to it }
    }.toMap()
    val held = project?.let { HeldModules.of(it) } ?: HeldModules(emptyList())
    return ReadAction.computeBlocking<List<RowTarget>, Throwable> {
        val there = held.there(missingFiles = emptyMap())
        val joined = folders
            .mapNotNull { (module, folder) -> (there.at(folder) as? ModuleThere.WithoutElixir)?.let { module to it.module } }
            .toMap()
        val modules = held.byRoot()
        val plannedFolders = folders.values.toSet()
        val roots = Umbrellas.rootFoldersOf(project, plannedFolders + modules.keys)
        val umbrellas = folders.filterKeys { it !in joined }.mapNotNull { (module, folder) -> roots[folder]?.let { module to it } }.toMap()
        val (apps, topLevel) = planned.partition { umbrellas[it] in plannedFolders }
        val appsByRoot = apps.groupBy(umbrellas::get)
        topLevel.groupBy { joined[it] ?: it }.map { (at, group) ->
            val wholes = group.map { PlannedModule(it.name, it.folder, folders[it]?.let(appsByRoot::get).orEmpty()) }
            val umbrella = umbrellas[group.first()]
            when {
                at is Module -> JoinedModule(at, wholes) { held.rootModel(at) }
                umbrella != null -> modules.getValue(umbrella).let { UmbrellasApp(wholes.single(), it, umbrella.toNioPath()) { held.rootModel(it) } }
                else -> wholes.single()
            }
        }
    }
}

/** Where a module row's "Project SDK" comes from. */
internal sealed interface ProjectSdkSource

/** The Project SDK row, with what reads the SDK [stored] for the project now, null with none. */
internal class ProjectSdkRow(val stored: () -> ElixirSdkLookup.OwnSdk? = { null }) : ProjectSdkSource

/**
 * The open project's own Elixir SDK, if it has one, which the modules inherit and no row changes; with [dialogSdks], those
 * of its open Project Structure, the one picked there, applied or not.
 */
internal class InheritedSdk(val dialogSdks: ProjectSdksModel? = null) : ProjectSdkSource

/** What a lone planned row opens on, and answers as [SdkRows.startingPick] for the host's next rows to open on. */
internal class StartingPick(
    /** The table's SDK the user picked, or null to open on the folder's pins, else on the newest working SDK. */
    val sdk: Sdk? = null,
    /** How the environment box was left, for the tool manager it named. */
    val environment: ToolManagerOptIns? = null,
)

/**
 * The chooser as one SDK field per row: the Project SDK row when [projectSdk] is one, then a row for each of
 * [rowTargets], in their order, listing the SDKs of [target]'s environment, or every SDK [project] has when null. The
 * fields read one [ProjectSdksModel], whose project SDK is [InheritedSdk]'s, or the Project SDK row's
 * Elixir pick, so a module row on "Project SDK" shows that row's unsaved value. A row offers its folder's pins: a
 * module's those of the latest analysis, which OK hands over, and a planned module's those the tool managers answer
 * where its [startOf] may start, made into an SDK by [makeEntries]. The rows go with [parent].
 * A lone planned row opens on [opensOn], if given.
 */
@Suppress("UnstableApiUsage") // EelDescriptor is the platform's only name for an environment.
internal class SdkRows @RequiresEdt constructor(
    private val project: Project,
    private var target: EelDescriptor?,
    private val projectSdk: ProjectSdkSource?,
    rowTargets: List<RowTarget>,
    private val startOf: (Path) -> ProcessStart,
    parent: Disposable,
    private val opensOn: StartingPick? = null,
) : Disposable {
    val model: ProjectSdksModel = RowsModel().apply { reset(project) }

    /** Whether an SDK is in [target]'s environment. */
    private var visible: (Sdk) -> Boolean = SdkEnvironment.visibleFor(target)

    /** The SDKs of the Project Structure the rows are over, whose Erlang SDKs count unapplied too. */
    private val dialogSdks: ProjectSdksModel? = (projectSdk as? InheritedSdk)?.dialogSdks

    /** Why a pick of each table SDK is refused, or null when it isn't, worked out once per SDK, as [dialogsCopy] has it. */
    private val refusals: MutableMap<Sdk, String?> = FactoryMap.create { sdk ->
        ReadAction.computeBlocking<String?, Throwable> { pairingRefusal(dialogsCopy(sdk), dialogSdks)?.message }
    }

    /**
     * What a pick of each table SDK no refusal stops may fail on, or null with nothing, worked out as [refusals] is, and
     * again once an SDK's versions are read.
     */
    private val warnings: MutableMap<Sdk, String?> = FactoryMap.create { sdk ->
        ReadAction.computeBlocking<SdkCondition, Throwable> { SdkConditions.of(dialogsCopy(sdk), dialogSdks) }.otpMismatch?.sentence
    }

    /**
     * The newest [offeredRow] last offered with no Elixir SDK of its own, as the table's SDK: a table change gives the
     * model a fresh copy of it. Null once pins have picked an SDK in the row instead.
     */
    private var offered: Offer? = null

    /** While OK runs, the offer shown is the one the user confirmed. */
    private var confirming = false

    /**
     * The SDK the module rows inherit with no Project SDK row, as the table's, or [dialogSdks]' copy of one only there; null
     * while the project has none, or none on [target]'s machine.
     */
    private var inheritedSdk: Sdk? = null

    init {
        addTargetsSdks()
        readInherited()
        model.addListener(object : SdkModel.Listener {
            override fun sdkAdded(sdk: Sdk) = added(sdk)
        })
    }

    /** Adds the SDKs on [target]'s machine that a reset, which reads [project]'s, left out. */
    private fun addTargetsSdks() {
        SdkEnvironment.machineOf(target)?.let(model::addTableSdksOn)
    }

    /**
     * With no Project SDK row, reads [inheritedSdk], whose copy, a fresh one after a table change, is the model's project
     * SDK. Answers whether it is another than before.
     */
    private fun readInherited(): Boolean {
        if (projectSdk !is InheritedSdk) return false
        val before = inheritedSdk
        inheritedSdk = projectsSdk()?.takeIf { visible(it) }
        model.projectSdk = inheritedSdk?.let { ElixirPageEdits.copyIn(model, it) ?: it }
        return inheritedSdk !== before
    }

    private fun projectsSdk(): Sdk? {
        val sdk = ReadAction.computeBlocking<Sdk?, Throwable> { ElixirSdkLookup.resolve(project, dialogSdks).sdk }?.let(::tableSdk)
        return sdk?.takeIf(::isHeld)
    }

    /** The table's SDK that [sdk] is the open Project Structure's copy of, or [sdk] itself. */
    private fun tableSdk(sdk: Sdk): Sdk = dialogSdks?.findSdk(sdk)?.takeIf { it in model.projectSdks } ?: sdk

    /** The open Project Structure's copy of the table's [sdk], which its OK saves over it, or [sdk] itself. */
    private fun dialogsCopy(sdk: Sdk): Sdk = dialogSdks?.let { ElixirPageEdits.copyIn(it, sdk) } ?: sdk

    /** Reads [inheritedSdk] again, and has the module rows follow another. */
    private fun followInherited() {
        if (readInherited()) followProjectSdk()
    }

    /**
     * Run on the EDT once the rows have taken in a pick, or followed the SDK table, what is stored for the project and its
     * modules, or the versions read of an SDK.
     */
    var followed: () -> Unit = {}

    /**
     * A row: [rowTarget]'s, or the Project SDK row's when null, and its field, which [open] selects in what the row opens
     * on, given what [readStored] reads for its module or the project. [facetOnly] when only the Project SDK row's pick
     * reaches [module], whose own entry the row doesn't list. Its pins are [folder]'s: a planned module's own, which the
     * tool managers are asked about, again by Check again, or [moduleFolder].
     */
    inner class Row(
        val rowTarget: RowTarget?,
        val combo: SdkComboBox,
        private val readStored: () -> ElixirSdkLookup.OwnSdk?,
        private val itemOf: (ElixirSdkLookup.OwnSdk?) -> SdkListItem,
        val facetOnly: Boolean = false,
        private val moduleFolder: Path? = null,
        private val open: (ElixirSdkLookup.OwnSdk?) -> Unit,
    ) {
        private val rowModule: RowModule? get() = rowTarget as? RowModule

        /** What is stored for the row's module, or the project, as last read. */
        private var stored: ElixirSdkLookup.OwnSdk? = readStored()

        /** [stored], where the row lists it. */
        private val own: ElixirSdkLookup.OwnSdk? get() = stored.takeUnless { facetOnly }

        /** The item that leaves [stored] as it is, which follows its SDK's fresh copy as the rows follow the table. */
        var initial: SdkListItem = itemOf(own)

        val folder: Path? get() = if (rowTarget is PlannedModule) rowTarget.folder else moduleFolder

        val module: Module? get() = rowModule?.module

        /** The umbrella apps whose pick is made in the row, a root's. */
        val apps: List<Module> get() = rowModule?.apps.orEmpty().filterNot(Module::isDisposed)

        /** Each of [apps] whose entry differs from the root's, in their order, as last read, which OK makes whole. */
        private var splits: Map<Module, ElixirSdkAssignment.Entry> = readSplits()

        /** The pins the row offers, one tool manager's each, and those of them its list has an entry of. */
        private var offers: List<OfferedPins> = emptyList()
        private val entries = linkedMapOf<OfferedPins, SdkListItem.SdkReferenceItem>()

        /** The offer whose entry the row holds. */
        private val held: OfferedPins? get() = entries.entries.find { it.value == combo.selectedItem }?.key

        /** Whether the user has changed the row. */
        var touched = false

        /** The table's SDK the user last picked in the row, or null when they picked anything else. */
        var usersSdk: Sdk? = null

        /** Whether no offer picks in the row any more, as it followed a change of what is stored. */
        private var showsStoredSince = false

        /** What the row held before its pick, which a pick moved into the SDK dialog gives back. */
        var previous: SdkListItem? = null

        /** [touched] before the pick, given back with [previous]. */
        var touchedBefore = false

        /** [usersSdk] before the pick, given back with [previous]. */
        var usersSdkBefore: Sdk? = null

        /** Whether an offer picks in the row though it opened on an SDK of its own. */
        var pinsFirst = false

        /** Whether an offer picks in the row: it is neither [touched] nor [showsStoredSince], and it has no SDK of its own, or [pinsFirst]. */
        val offerPicks: Boolean
            get() = !touched && !showsStoredSince && (pinsFirst || initial !is SdkListItem.SdkItem && initial !is SdkListItem.InvalidSdkItem)

        /** The SDK OK made from the entry the row holds. */
        var made: Sdk? = null
            get() = field.takeIf { holdsEntry }

        val holdsEntry: Boolean get() = held != null

        /** The pins of the entry the row holds. */
        val heldPins: ToolManagerVersions? get() = held?.pins

        val heldName: String? get() = held?.name

        /** The table SDK the row holds, or null for "Project SDK", "Keep <JDK>", an entry OK didn't make, or none. */
        val sdk: Sdk? get() = made ?: tableSdkOf(combo.selectedItem)

        /** Whether OK sets the module's own entry to inherit: only while the Project SDK row gives an SDK to inherit. */
        private val clearsOwnEntry: Boolean get() = facetOnly && stored != null && projectRow?.let { it.sdk != null || it.holdsEntry } == true

        /** Whether OK writes the row: it differs from what is stored, or its module, not made yet, has nothing written. */
        val changed: Boolean
            get() = rowTarget is PlannedModule || clearsOwnEntry || splits.isNotEmpty() || !showsStored

        /** Whether the row shows what is stored. */
        private val showsStored: Boolean get() = combo.selectedItem == initial || followsProjectSdk

        /**
         * The lines under the field: an umbrella root's apps, then each split, or why a [JoinedModule], or the umbrella of an
         * [UmbrellasApp], has no working SDK.
         */
        val appsLines: List<String>
            get() = when (rowTarget) {
                is RowModule -> umbrellaLines(rowTarget.module, apps, splits, "OK")
                is PlannedModule -> listOfNotNull(appsLine(name, rowTarget.apps.map(PlannedModule::name)))
                is JoinedModule -> listOfNotNull(appsLine(name, rowTarget.planned.flatMap { it.apps }.map(PlannedModule::name)), standingRefusal)
                is UmbrellasApp -> listOfNotNull(appsLine(rowTarget.umbrella.name, listOf(name)), standingRefusal)
                null -> emptyList()
            }

        /** The condition of a [JoinedModule], or of the umbrella of an [UmbrellasApp], as it stands; null for any other row. */
        private val standing: SdkCondition?
            get() {
                val rootModel = when (rowTarget) {
                    is JoinedModule -> rowTarget.rootModel
                    is UmbrellasApp -> rowTarget.umbrellaRoots
                    is RowModule, is PlannedModule, null -> return null
                }
                return ReadAction.computeBlocking<SdkCondition, Throwable> { SdkConditions.of(rootModel(), dialogSdks) }
            }

        private val standingRefusal: String? get() = (standing as? SdkCondition.Refused)?.refusal?.sentence

        /** The OTP mismatch to warn of, or null: [standing]'s while the row is unchanged, else that of the SDK [given]. */
        private val warning: String?
            get() {
                val left = if (changed) null else standing
                return if (left != null) left.otpMismatch?.sentence else given?.let(warnings::get)
            }

        /** Whether the row shows "Project SDK", which is what is stored, or none without one, so it reads the project SDK. */
        val followsProjectSdk: Boolean
            get() = initial is SdkListItem.ProjectSdkItem &&
                (combo.selectedItem is SdkListItem.ProjectSdkItem || showsNone)

        /** Whether the row shows its "<None>" placeholder. */
        val showsNone: Boolean get() = combo.selectedItem == combo.model.listModel.findNoneSdkItem()

        /**
         * Whether OK sets the row's module to inherit: its own entry is cleared, or the user changed it to "Project SDK"
         * or to the same pins as the changed Project SDK row's, so the module inherits the SDK they make.
         */
        val inherits: Boolean
            get() = clearsOwnEntry || changed && (combo.selectedItem is SdkListItem.ProjectSdkItem ||
                heldPins?.let { projectRow?.heldPins?.samePins(it) } == true)

        /**
         * The table SDK OK gives the row's module: the row's own, or, for a module row OK sets to inherit, the Project
         * SDK row's, or with none [inheritedSdk].
         */
        val given: Sdk?
            get() = when {
                rowTarget == null || !inherits -> sdk
                projectRow != null -> projectRow.sdk
                else -> inheritedSdk
            }

        /** What OK writes to the row's module, or nothing; an entry the row holds gives its SDK once OK made it. */
        val pick: RowPick? get() = if (inherits) RowPick.Inherit else sdk?.let(RowPick::Own)

        /**
         * Whether the row gives its module nothing: neither an SDK nor an entry, and it doesn't inherit. A [JoinedModule] isn't
         * given any, and an [UmbrellasApp] has its umbrella's.
         */
        val holdsNothing: Boolean get() = rowTarget !is JoinedModule && rowTarget !is UmbrellasApp && givesNothing

        /** Whether the row gives neither an SDK nor an entry, and doesn't inherit. */
        private val givesNothing: Boolean get() = pick == null && !holdsEntry

        /** Why the row's pick can't stand: an [UmbrellasApp]'s isn't its umbrella's. */
        private val appRefusal: String?
            get() = (rowTarget as? UmbrellasApp)?.takeIf { changed }
                ?.let { "$name is an app of ${it.umbrella.name}, so it uses ${it.umbrella.name}'s Elixir SDK." }

        val name: String get() = rowTarget?.name ?: "Project SDK"

        /** The field's label. */
        val label = JLabel()

        /** A label for each of [appsLines] there can be. */
        val appsLabels: List<JBLabel> = List(
            when (rowTarget) {
                is RowModule -> if (apps.isEmpty()) 0 else apps.size + 1
                is PlannedModule -> if (rowTarget.apps.isEmpty()) 0 else 1
                is JoinedModule, is UmbrellasApp -> 2
                null -> 0
            },
        ) { umbrellaLabel("") }

        /** The panel's rows for the field, then for each of [appsLabels]. */
        var panelRows: List<PanelRow> = emptyList()
            set(value) {
                field = value
                showAppsLines()
            }

        /** The row's latest check of its folder, which Check again cancels for a new one. */
        var check: Job? = null

        private val lineText = JBLabel()
        private val checkAgain = ActionLink("Check again") { ask(this@Row) }

        private val edit = ActionLink("Edit SDK...") { editGiven(this@Row) }.apply {
            isVisible = false
        }

        /** [edit] in a place kept while it is hidden: the dialog is sized once, so a link shown later would fall outside it. */
        val editPlace: JComponent = object : JPanel(BorderLayout()) {
            override fun getPreferredSize(): Dimension = edit.preferredSize
        }.apply {
            isOpaque = false
            add(edit)
        }

        /** The row's part of [SdkRows.check]. */
        fun problem(refusing: Boolean): ValidationInfo? {
            val given = given
            val refused = given?.let(refusals::get)
            val reason = when {
                rowTarget is UmbrellasApp -> appRefusal
                given != null -> refused
                // "Project SDK" stays listed once shown, as the platform can't take it away, and draws red with none.
                rowTarget != null && inherits && model.projectSdk == null -> "No Elixir project SDK to inherit."
                // An entry the row holds makes its SDK after OK, which says itself when it makes none.
                else -> noSdkToGive(splits.keys, given = !holdsNothing)
            }
            val info = (reason?.takeIf { changed } ?: entryRefusal)?.let { ValidationInfo(it, combo) }
                ?: reason?.let { ValidationInfo(it, combo).withOKEnabled() }
                ?: (notInstalled(this) ?: warning)?.let { ValidationInfo(it, combo).asWarning().withOKEnabled() }
            val heldBack = !refusing && info?.okEnabled == false
            edit.isVisible = !heldBack && refused != null && service<SdksService>().inTable(given)
            return info.takeUnless { heldBack }
        }

        /** What [say] says of the row by its name, or null with nothing. */
        private var saying: ((String) -> String)? = null

        /** What [refuseEntry] was given. */
        private var refusedFor: ((String) -> String)? = null

        /** Why the entry the row held made no SDK it takes, until the row next gives another or [forgetRefusedEntry]. */
        private val entryRefusal: String? get() = refusedFor?.invoke(name)

        /** What [say] says of the row, under the rows. */
        val line = JPanel(HorizontalLayout(JBUI.scale(8))).apply {
            isVisible = false
            add(lineText)
            add(checkAgain)
        }

        init {
            open(own)
            showName()
        }

        fun reopen() {
            open(own)
            // The field's model takes "<No Project SDK>" without an event, so the module rows are told.
            if (rowTarget == null) projectRowChanged()
        }

        /**
         * Reads again what is stored. The row shows another SDK given meanwhile, unless it holds a pick of the user's, or
         * the entry [pinsFirst] opened it on. Without [pinsFirst], no offer then replaces that SDK.
         */
        fun followStored() {
            splits = readSplits()
            showAppsLines()
            val before = stored
            val now = readStored().also { stored = it }
            // A rename keeps the SDK, and an SDK taken out of the table leaves its name.
            val same = if (now?.sdk != null) now.sdk === before?.sdk else now?.name == before?.name
            if (same) return
            val keepsPick = touched && !showsStored && !givesNothing
            initial = itemOf(own)
            if (keepsPick || pinsFirst && holdsEntry) return
            if (touched || !pinsFirst) showsStoredSince = true
            touched = false
            bySelf {
                if (rowTarget != null) return@bySelf reopen()
                select(combo, initial)
                projectRowChanged()
            }
        }

        private fun readSplits(): Map<Module, ElixirSdkAssignment.Entry> = module?.let { root ->
            ReadAction.computeBlocking<Map<Module, ElixirSdkAssignment.Entry>, Throwable> {
                ElixirSdkAssignment.splitsIn(apps.associateWith { root })
            }
        }.orEmpty()

        private fun showAppsLines() {
            val lines = appsLines
            for ((index, label) in appsLabels.withIndex()) {
                label.text = lines.getOrNull(index)
                panelRows[index + 1].visible(index < lines.size)
            }
        }

        /** Hides the row, whose module is gone. */
        fun hide() {
            panelRows.forEach { it.visible(false) }
            say(null)
        }

        /** Calls the row's planned module [name]. */
        fun rename(name: String) {
            (rowTarget as PlannedModule).name = name
            showName()
        }

        private fun showName() {
            label.text = "$name:"
            combo.accessibleContext.accessibleName = name
            edit.accessibleContext.accessibleName = "Edit SDK for $name"
            lineText.text = saying?.invoke(name)
        }

        /**
         * Offers [offers] instead of what the row offered, opening it again when the entry it held is gone. An entry the
         * user picked takes its tool manager's new pins, and stays when there are none. A facet-only row offers none: its
         * pins count only toward the Project SDK row's.
         */
        fun offer(offers: List<OfferedPins>) {
            if (facetOnly) return
            val held = held
            val picked = held?.takeIf { touched }?.pins?.toolManagerName
            val kept = held?.takeIf { picked != null && offers.none { it.pins.toolManagerName == picked } }
            // A new scan of the same pins leaves their entries. Other pins' entry equals the one held: items are equal by name.
            this.offers = (offers + listOfNotNull(kept)).map { offer -> this.offers.find(offer::sameAs) ?: offer }
            listEntries()
            if (this.held !== held) bySelf {
                reopen()
                entries.entries.find { (offer, _) -> offer.pins.toolManagerName == picked }?.let { combo.selectedItem = it.value }
            }
        }

        /** Picks the entry of the tool manager [name], if its pins are installed, where [offerPicks]. */
        fun preselectEntry(name: String) {
            val entry = entries.entries.find { (offer, _) -> offer.pins.toolManagerName == name && offer.pins.isConfigurable } ?: return
            if (offerPicks) bySelf { combo.selectedItem = entry.value }
        }

        /** Opens the row again, unless the user changed it, when it holds an entry of a tool manager other than [name]. */
        fun letGoOfOthers(name: String?) {
            if (!touched && heldPins != null && heldPins?.toolManagerName != name) bySelf(::reopen)
        }

        /** Lists the entries of [offers], less another tool manager's while another row holds one's. */
        fun listEntries() {
            val elsewhere = managerHeldBy(rows.filter { it !== this })
            val listed = offers.filter { elsewhere == null || it.pins.toolManagerName == elsewhere }
            for (gone in entries.keys - listed.toSet()) combo.model.modelBuilder.removeSdkReferenceItem(entries.remove(gone)!!)
            for (offer in listed) entries.getOrPut(offer) { combo.addEntry(offer.entryName) }
        }

        /**
         * Takes out the entry, which OK made no working SDK of, picking the model's copy of [instead], else what the row
         * opens on now, and says [why] under the rows.
         */
        fun dropEntry(instead: Sdk?, why: ((String) -> String)?) {
            unlistEntries()
            val copy = instead?.let { model.projectSdks[it] }
            if (copy != null) pinsPick(copy) else bySelf(::reopen)
            refuseEntry(why)
        }

        /** Says under the rows [why] the entry made no SDK the row takes, and holds it as [entryRefusal]. */
        fun refuseEntry(why: ((String) -> String)?) {
            refusedFor = why
            say(why)
        }

        fun forgetRefusedEntry() {
            refusedFor = null
        }

        /** Takes the entries out of the list, leaving the row's selection. */
        private fun unlistEntries() {
            offers = emptyList()
            made = null
            listEntries()
        }

        /** Takes back what the tool managers' answers gave the row, which opens again unless the user picked an SDK in it. */
        fun withdraw() {
            if (holdsEntry) touched = false
            unlistEntries()
            if (!touched) bySelf(::reopen)
            refuseEntry(null)
        }

        /** Picks the table's [sdk], where [offerPicks]. */
        fun preselect(sdk: Sdk) {
            val copy = model.projectSdks[sdk] ?: return
            if (offerPicks) pinsPick(copy)
        }

        /** Picks [copy], which the row's pins gave, so no newer SDK is offered in its place. */
        private fun pinsPick(copy: Sdk) {
            bySelf { combo.setSelectedSdk(copy) }
            if (this === offeredRow) offered = null
        }

        /** Says under the rows what [text] makes of the row's name, or nothing when null, with Check again when [retry]. */
        fun say(text: ((String) -> String)?, retry: Boolean = false) {
            saying = text
            lineText.text = text?.invoke(name)
            checkAgain.isVisible = retry
            line.isVisible = text != null
        }
    }

    val projectRow: Row? = (projectSdk as? ProjectSdkRow)?.let(::projectRow)

    var moduleRows: List<Row> = rowTargets.map { rowTarget ->
        when (rowTarget) {
            is RowModule -> moduleRow(rowTarget)
            is PlannedModule -> plannedRow(rowTarget)
            is JoinedModule -> joinedRow(rowTarget)
            is UmbrellasApp -> appRow(rowTarget)
        }
    }
        private set

    /** The rows of the modules not made yet. */
    val plannedRows: List<Row> get() = moduleRows.filter { it.rowTarget is PlannedModule }

    /** The row that opens on the newest working SDK, if any. */
    private val offeredRow: Row? get() = projectRow ?: opensOn?.let { plannedRows.single() }

    /** The module rows whose pins count toward the Project SDK row's: those with a folder. */
    private val askedRows: List<Row> get() = moduleRows.filter { it.folder != null }

    val rows: List<Row> get() = listOfNotNull(projectRow) + moduleRows
    val manageSdksLink = manageSdksLink()

    private val environmentBox = JBCheckBox()

    /** The environment box, shown while a row holds the entry of a tool manager that provides one. */
    private val environment = panel { row { cell(environmentBox).comment(SAVED_FOR_YOU) } }.apply { isVisible = false }

    /** The tool manager the environment box names. */
    private var environmentManager: ElixirToolManager? = null

    /** Why the last pick, an SDK on another machine than [target], wasn't taken. */
    private lateinit var notTakenLine: JEditorPane

    /**
     * The rows, scrolling past [SHOWN_ROWS], under them each row's line, [notTakenLine], the environment box, and Manage
     * SDKs...
     */
    val rowsPanel: JComponent = panel {
        row { cell(RowsScroll(fields(), rows.size)).align(AlignX.FILL) }
        row { cell(JPanel(VerticalLayout(0)).apply { for (row in rows) add(row.line) }) }
        row { notTakenLine = text("").visible(false).component }
        row { cell(environment) }
        row { cell(manageSdksLink) }
    }

    /** Each row's field, labelled with its name, and under an umbrella root's its apps' lines. */
    private fun fields(): JComponent = panel {
        for (row in rows) {
            val field = row(row.label) {
                cell(row.combo)
                cell(row.editPlace)
            }
            row.panelRows = listOf(field) + row.appsLabels.map { row("") { cell(it) } }
        }
    }

    private val scope = service<ElixirAppCoroutineService>().supervisedChildScope(javaClass.simpleName)

    /** True while the chooser itself selects in a row, so the selection isn't taken for the user's. */
    private var selecting = false

    /** The pins of each module row's folder, once known. */
    private val answered = mutableMapOf<Row, List<OfferedPins>>()

    private var entrySdk: Sdk? = null

    /** The Project SDK row's entry [name] as the module rows show it: an Elixir SDK of its name, never in the table. */
    private fun entrySdk(name: String): Sdk =
        entrySdk?.takeIf { it.name == name } ?: ProjectJdkTable.getInstance().createSdk(name, Type.instance).also { sdk ->
            (sdk as? Disposable)?.let { Disposer.register(this, it) }
            entrySdk = sdk
        }

    init {
        Disposer.register(parent, this)
        for (row in rows) {
            row.combo.addItemListener {
                if (it.stateChange == ItemEvent.DESELECTED) {
                    row.previous = it.item as? SdkListItem
                    row.touchedBefore = row.touched
                    row.usersSdkBefore = row.usersSdk
                }
                if (it.stateChange == ItemEvent.SELECTED && selecting) picked(row)
            }
            // The user's pick, which fires no item event when it is what the row shows.
            row.combo.addActionListener {
                if (selecting) return@addActionListener
                row.touched = true
                row.usersSdk = tableSdkOf(row.combo.selectedItem)
                notTakenLine.say(null)
                picked(row)
            }
        }
        // As Manage SDKs... changes them.
        followTableAt(this, rowsPanel) {
            followTable(it)
            followed()
        }
        // Project Structure, or Settings, which Manage SDKs... opens, changes the project's SDK and the modules' too.
        followStoredAt(this, project, rowsPanel) {
            followStored()
            followed()
        }
        // An SDK's versions are read off the thread that registers it, so a warning or offer worked out before then is
        // worked out again on each read, and the offer once now, for a read while the rows were built.
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            SdkVersionsListener.TOPIC,
            SdkVersionsListener { _, _ ->
                ApplicationManager.getApplication().invokeLater({
                    warnings.clear()
                    reoffer()
                }, ModalityState.any()) { !scope.isActive }
                // Apart, so the host's check can't land while [makeEntries] runs.
                invokeLaterAtModalityOf(rowsPanel, { !scope.isActive }) { followed() }
            },
        )
        opensOn?.sdk?.let { elixirSdks[it] }?.let { pick ->
            plannedRows.single().combo.setSelectedSdk(pick)
        }
        reoffer()
        readHomes()
        // Each folder on its own.
        plannedRows.forEach(::ask)
        if (moduleRows.any { it.module != null }) followAnalysis()
    }

    /** What every pick in [row] brings, the user's or the row's own. */
    private fun picked(row: Row) {
        // Making the entries reopens rows after it says why one made no SDK.
        if (!confirming) row.forgetRefusedEntry()
        if (row === projectRow) projectRowChanged()
        // "<None>" stands in only while there is no project SDK; a module row picking it reads the project SDK.
        if (row.showsNone && row.rowTarget != null && model.projectSdk != null) bySelf(row::reopen)
        entriesFollow()
        // Later, once the change that selected it is done.
        invokeLaterAtModalityOf(rowsPanel, { !scope.isActive }) { followed() }
    }

    private fun bySelf(select: () -> Unit) {
        val before = selecting
        selecting = true
        try {
            select()
        } finally {
            selecting = before
        }
    }

    /**
     * The Project SDK row, opening on the project SDK that [source] reads when it is Elixir, else the newest working
     * Elixir SDK, which the model takes as its project SDK. A JDK project SDK is listed as "Keep <JDK>", which keeps it,
     * and with no Elixir SDK to offer the row opens on it; with no project SDK at all, on "<No Project SDK>".
     */
    private fun projectRow(source: ProjectSdkRow): Row {
        val combo = field()
        var keep: SdkListItem.SdkReferenceItem? = null
        val itemOf = { stored: ElixirSdkLookup.OwnSdk? ->
            keep?.let(combo.model.modelBuilder::removeSdkReferenceItem)
            keep = stored?.sdk?.takeIf { it.sdkType !== Type.instance }?.let {
                combo.addSdkReferenceItem(it.sdkType as SdkType, "Keep ${it.name}", it.versionString, true) as SdkListItem.SdkReferenceItem
            }
            keep ?: stored?.takeIf { it.sdk != null }?.let { ownItem(combo, it) } ?: SdkListItem.ProjectSdkItem()
        }
        return Row(null, combo, { inModel(source.stored) }, itemOf) { stored ->
            val saved = stored?.sdk?.takeIf { it.sdkType === Type.instance }?.let { model.projectSdks[it] }
            val first = saved ?: newestOffered()
            model.projectSdk = first
            // With no Elixir SDK to offer, "<No SDK>" is listed, so the row can leave a tool manager's entry it is offered.
            if (first == null) combo.showNoneSdkItem()
            if (first != null) combo.setSelectedSdk(first) else select(combo, keep ?: SdkListItem.ProjectSdkItem())
        }
    }

    /** What [read] answers, an Elixir SDK only while the model or [dialogSdks] has it: the rows bring in no JDK added since. */
    private fun inModel(read: () -> ElixirSdkLookup.OwnSdk?): ElixirSdkLookup.OwnSdk? =
        ReadAction.computeBlocking<ElixirSdkLookup.OwnSdk?, Throwable> { read() }
            ?.let { own -> own.copy(sdk = own.sdk?.let(::tableSdk)?.takeIf { it.sdkType !== Type.instance || isHeld(it) }) }

    /** Whether the model or [dialogSdks] has [sdk], as [tableSdk] answers it. */
    private fun isHeld(sdk: Sdk): Boolean = sdk in model.projectSdks || onlyInDialog(sdk)

    /** Whether [sdk], as [tableSdk] answers it, is the open Project Structure's copy of one the rows don't list. */
    private fun onlyInDialog(sdk: Sdk): Boolean = dialogSdks?.findSdk(sdk) != null

    /**
     * The model's copy of [own]'s SDK as [combo] lists it, or its name when it doesn't, shown invalid unless [dialogSdks]
     * has it and it is [visible].
     */
    private fun ownItem(combo: SdkComboBox, own: ElixirSdkLookup.OwnSdk): SdkListItem {
        combo.reloadModel()
        val sdk = own.sdk ?: return combo.showInvalidSdkItem(own.name)
        if (onlyInDialog(sdk) && visible(sdk)) return combo.addSdkReferenceItem(Type.instance, sdk.name, sdk.versionString, true)
        return tableItem(combo, sdk)
    }

    /** The model's copy of the table's [sdk] as [combo] lists it, or its name when it doesn't, shown invalid. */
    private fun tableItem(combo: SdkComboBox, sdk: Sdk): SdkListItem =
        combo.model.listModel.findSdkItem(model.projectSdks[sdk]) ?: combo.showInvalidSdkItem(sdk.name)

    private fun select(combo: SdkComboBox, item: SdkListItem) {
        when (item) {
            is SdkListItem.SdkItem -> combo.setSelectedSdk(item.sdk)
            // Set on the field's model, so its list doesn't carry the item: a field never drops a listed "Project SDK",
            // which in the Project SDK row would name its own pick.
            is SdkListItem.ProjectSdkItem -> combo.model.selectedItem = item
            else -> combo.selectedItem = item
        }
    }

    /**
     * A row's field over the rows' model, offering Elixir's Add and the Elixir installs found on disk, or when [facetOnly]
     * over no SDK and offering nothing.
     */
    private fun field(facetOnly: Boolean = false): SdkComboBox {
        val sdks = if (facetOnly) ProjectSdkOnly(model) else model
        val creates = if (facetOnly) noType else elixirOnly
        return SdkComboBox(SdkComboBoxModel.createSdkComboBoxModel(project, sdks, elixirOnly, creates) { visible(it) })
    }

    /** [planned]'s row, opening as a module's with no SDK of its own does, or with [opensOn] on the newest working SDK. */
    private fun plannedRow(planned: PlannedModule): Row {
        val combo = field()
        return Row(planned, combo, { null }, { moduleItem(combo, it) }) { own ->
            val newest = if (opensOn != null) newestOffered() else null
            if (newest != null) combo.setSelectedSdk(newest) else openModuleRow(combo, own)
        }
    }

    /** [joined]'s row, which lists only "Project SDK" and writes nothing. */
    private fun joinedRow(joined: JoinedModule): Row {
        val combo = field(facetOnly = true)
        return Row(joined, combo, { null }, { moduleItem(combo, it) }, facetOnly = true) { openModuleRow(combo, it) }
    }

    /** [app]'s row, opening on its umbrella's own SDK, as that module's row does. */
    private fun appRow(app: UmbrellasApp): Row {
        val combo = field()
        val stored = { inModel { ElixirSdkLookup.ownSdkResolved(app.umbrellaRoots()) } }
        return Row(app, combo, stored, { moduleItem(combo, it) }) { openModuleRow(combo, it) }
    }

    /** [rowModule]'s row, opening on what [openModuleRow] selects. */
    private fun moduleRow(rowModule: RowModule): Row {
        val module = rowModule.module
        val facetOnly = ElixirSdkAssignment.target(module) == Target.PROJECT_SDK
        // A facet-only row's field lists no SDK and offers no Add, only "Project SDK", so the user never changes it.
        val combo = field(facetOnly)
        val folder = ReadAction.computeBlocking<Path?, Throwable> { module.takeIf(SdkConditions::covers)?.toolManagerFolder }
        val stored = { inModel { ElixirSdkLookup.ownSdkResolved(module) } }
        return Row(rowModule, combo, stored, { moduleItem(combo, it) }, facetOnly, folder) { openModuleRow(combo, it) }
    }

    /** The item that leaves a module row's [combo] unchanged: a module naming no SDK of its [own] reads [projectSdk]'s, if any. */
    private fun moduleItem(combo: SdkComboBox, own: ElixirSdkLookup.OwnSdk?): SdkListItem = when {
        own != null -> ownItem(combo, own)
        projectSdk != null -> SdkListItem.ProjectSdkItem()
        else -> combo.showNoneSdkItem()
    }

    /**
     * Selects in a module row's [combo] what it opens on: its [own] Elixir SDK, by [ownItem], else "Project SDK" while the
     * model has a project SDK, else none.
     */
    private fun openModuleRow(combo: SdkComboBox, own: ElixirSdkLookup.OwnSdk?) {
        combo.selectedItem = when {
            own != null -> ownItem(combo, own)
            model.projectSdk != null -> combo.showProjectSdkItem()
            // An empty field has no selection, and the platform's renderer throws on a null value.
            else -> combo.showNoneSdkItem()
        }
    }

    /** Reads again what is stored for the project and its modules, of which one that is gone loses its row. */
    private fun followStored() {
        val gone = moduleRows.filter { it.module?.isDisposed == true }
        if (gone.isNotEmpty()) {
            moduleRows = moduleRows - gone.toSet()
            gone.forEach(Row::hide)
            answered -= gone.toSet()
            // The rows left may agree now.
            preselect(emptyList())
        }
        followInherited()
        rows.forEach(Row::followStored)
    }

    /**
     * The Project SDK row changed: the model's project SDK follows its Elixir pick, or the SDK standing for its entry,
     * and the module rows follow it. A pick the SDK dialog has open moves them only once the dialog saves it, as no field
     * can stop listing "Project SDK" once it has.
     */
    private fun projectRowChanged() {
        val projectRow = projectRow!!
        val picked = (projectRow.combo.selectedItem as? SdkListItem.SdkItem)?.sdk
        if (picked != null && !inTable(picked)) return
        model.projectSdk = projectRow.heldName?.let(::entrySdk) ?: picked
        followProjectSdk()
    }

    /**
     * Every module field re-reads the model's project SDK, listing "Project SDK" while there is one. A row that
     * [Row.followsProjectSdk] opens again on it.
     */
    private fun followProjectSdk() {
        bySelf {
            for (row in moduleRows) {
                if (model.projectSdk != null) row.combo.showProjectSdkItem()
                // Reopening selects, and a field reloads as it selects.
                if (row.followsProjectSdk) row.reopen() else row.combo.reloadModel()
                // Its field fires nothing as it stays on "Project SDK", though the SDK it gives is another.
                if (!confirming && row.inherits) row.forgetRefusedEntry()
            }
        }
    }

    /**
     * Offers the modules' rows the pins of the latest analysis, now and after each new one, and asks for a new scan: until
     * a tool manager is chosen, nothing else notices an install or a config trusted since the last one.
     */
    private fun followAnalysis() {
        val analyser = ToolManagerSdkAnalyser.getInstanceIfRegistered(project) ?: return
        analyser.subscribeWithLatest(this) { scope.launch { inChooser { analyser.latestAnalysisResult?.let(::offer) } } }
        ToolManagerSdkCheckerService.getInstance(project).requestScan()
    }

    /** Offers each module's row its folder's pins in [analysis]. */
    private fun offer(analysis: ToolManagerAnalysisResult) {
        val answers = moduleRows.filter { it.module != null }.associateWith { analysis.pins[it.name].orEmpty() }
        val offers = answers.mapValues { (_, results) ->
            results.pinned.map { OfferedPins(it, analysis.use) }
        }
        for ((row, results) in answers) {
            val errors = results.filterIsInstance<ToolManagerResult.Error>()
            row.say(errors.takeIf { it.isNotEmpty() }?.let { { name -> errorsText(name, it) } })
            row.offer(offers.getValue(row))
            if (row in askedRows) answered[row] = offers.getValue(row)
        }
        preselect(answers.keys)
    }

    private fun errorsText(name: String, errors: List<ToolManagerResult.Error>): String =
        XmlStringUtil.wrapInHtml(errors.joinToString("<br>") { "${StringUtil.escapeXmlEntities(name)}: ${it.description}" })

    /** Runs [action] on the EDT in the chooser's own modality, so it can't land while [makeEntries] runs. */
    private suspend fun inChooser(action: () -> Unit) {
        val modality = modalityOf(rowsPanel)
        // Selecting in a row validates it, which reads the SDK model under a read lock that `Dispatchers.UI` lacks.
        @Suppress("ObsoleteDispatchersEdt")
        withContext(Dispatchers.EDT + modality.asContextElement()) { action() }
    }

    /**
     * Asks the tool managers about a planned [row]'s folder off the EDT once [after] has passed, and acts on what
     * [ToolManagerPins.plan] makes of the pins.
     */
    private fun ask(row: Row, after: Duration = Duration.ZERO) {
        row.check?.cancel()
        val folder = row.folder ?: return
        row.check = scope.launch {
            delay(after)
            val (use, answer, plan) = withContext(Dispatchers.IO) {
                val asked = nearestExisting(folder)
                val use = ToolManagerUse.of(project, startOf(folder))
                val answer = asked?.let { resolveFirst(use::pinReaders, listOf(it))[it] }
                Triple(use, answer, (answer as? ToolManagerResult.Success)?.let { ToolManagerPins.plan(it.versions) })
            }
            inChooser {
                val pins = (answer as? ToolManagerResult.Success)?.versions
                val offer = pins?.takeIf { plan is PinsPlan.Paired }?.let { OfferedPins(it, use) }
                row.say(null)
                when (plan) {
                    is PinsPlan.Paired -> row.offer(listOfNotNull(offer))
                    is PinsPlan.OnInstall -> row.preselect(plan.sdk)
                    PinsPlan.NeedsErlang -> row.say({ specified(it, pins!!, "Elixir ${pins.elixir?.version} but no Erlang") })
                    is PinsPlan.NotInstalled -> if (plan.tool == PinnedTool.ERLANG) {
                        row.say({ specified(it, pins!!, "Erlang ${plan.version}, which isn't installed") })
                    } else {
                        val elixir = "Elixir ${plan.version}, which isn't installed. Run `${pins!!.installCommand}`, then Check again."
                        row.say({ specified(it, pins, elixir) }, retry = true)
                    }
                    is PinsPlan.Several -> {}
                    null -> (answer as? ToolManagerResult.Error)?.let { error ->
                        row.say({ errorsText(it, listOf(error)) }, retry = true)
                    }
                }
                answered[row] = listOfNotNull(offer)
                preselect(listOf(row))
            }
        }
    }

    /**
     * Picks one tool manager's entry in the Project SDK row and [answering], in place of any other's: the one whose entry
     * the user picked, else the first to pin any row. Once every row asked has answered, the Project SDK row offers each
     * tool manager's pins that all of them have.
     */
    private fun preselect(answering: Collection<Row>) {
        val manager = managerHeldBy(rows.filter { it.touched })
            ?: pinningManagers(answered.values.flatten().map { it.pins }).firstOrNull()?.name
        for (row in rows) row.letGoOfOthers(manager)
        if (answered.size == askedRows.size) projectRow?.offer(agreed())
        entriesFollow()
        if (manager != null) for (row in listOfNotNull(projectRow) + answering) row.preselectEntry(manager)
    }

    /** The pins of each tool manager that every row asked has the same. */
    private fun agreed(): List<OfferedPins> = answered.values.firstOrNull().orEmpty().filter { offer ->
        agreedPins(answered.values.map { row -> row.find { it.pins.toolManagerName == offer.pins.toolManagerName }?.pins }) != null
    }

    private fun specified(name: String, pins: ToolManagerVersions, what: String): String = "$name: ${pins.displayName} specifies $what"

    /** The name of the tool manager whose entry [rows] hold: one, as [Row.listEntries] lists no other's beside it. */
    private fun managerHeldBy(rows: List<Row>): String? = rows.firstNotNullOfOrNull { it.heldPins }?.toolManagerName

    /** The tool manager whose entry any row holds. */
    private val heldManager: ElixirToolManager? get() = BuiltInToolManagers.getInstance().named(managerHeldBy(rows))

    /**
     * The rows list the held tool manager's entries alone, and its environment box shows, ticked as the project's choice
     * has it.
     */
    private fun entriesFollow() {
        for (row in rows) row.listEntries()
        val manager = heldManager?.takeIf(::providesEnvironment)
        environment.isVisible = manager != null
        if (manager == null || manager == environmentManager) return
        environmentManager = manager
        environmentBox.text = environmentText(manager.displayName)
        environmentBox.isSelected = opensOn?.environment?.takeIf { it.manager == manager.name }?.environment
            ?: ToolManagerSettings.getInstance(project).isEnvironmentEnabled(manager)
    }

    /** Whether OK applies the held tool manager's environment. */
    private val appliesEnvironment: Boolean get() = environment.isVisible && environmentBox.isSelected

    /** The tool manager whose entry a planned module's row holds, or the Project SDK row over them, chosen by OK. */
    private fun optIns(): ToolManagerOptIns? = heldManager
        ?.takeIf { plannedRows.isNotEmpty() }
        ?.let { ToolManagerOptIns(it.name, appliesEnvironment) }

    /**
     * The entries the modules' rows hold, for OK to hand over, or null with none. Each row OK sets to inherit goes with
     * the Project SDK row's, as nothing is there to inherit until its pins make an SDK.
     */
    private fun use(): ToolManagerUseAnswer? {
        val manager = heldManager?.takeIf { moduleRows.any { it.module != null } } ?: return null
        val targets = buildList {
            projectRow?.heldPins?.let { pins ->
                val inheriting = moduleRows.filter { it.inherits }.mapNotNull { row -> row.module?.let { it to row.apps } }.toMap()
                add(PinsTarget.ProjectSdk(pins, inheriting))
            }
            for (row in moduleRows) if (!row.inherits) row.heldPins?.let { add(PinsTarget.OfModule(row.module!!, it, row.apps)) }
        }
        return ToolManagerUseAnswer(manager, appliesEnvironment, targets)
    }

    /** A row's Add or Detected pick made [copy], which that row has picked: the SDK dialog opens at it once the pick is done. */
    private fun added(copy: Sdk) {
        // The model also takes in the table's own SDKs, as the rows follow the table.
        if (copy.sdkType !== Type.instance || inTable(copy)) return
        val sdk = checkNotNull(model.findSdk(copy))
        ApplicationManager.getApplication().invokeLater({ openAdded(copy, sdk) }, ModalityState.stateForComponent(rowsPanel)) { !scope.isActive }
    }

    /** Whether the table holds the SDK [copy] is the model's copy of: false for a row's pick the SDK dialog hasn't saved. */
    private fun inTable(copy: Sdk): Boolean = model.findSdk(copy)?.let(service<SdksService>()::inTable) == true

    /**
     * Opens the SDK dialog at [sdk], whose page pairs it, while [copy]'s row stays on [copy]. Then the rows follow the
     * table, which takes the row to the saved SDK; the dialog's Cancel first puts the row back on what it held and takes
     * [copy] out of the model. When the row was changed first, or never took [copy] as on another machine than [target],
     * [copy] goes out of the model with no dialog.
     */
    private fun openAdded(copy: Sdk, sdk: Sdk) {
        val row = rows.firstOrNull { (it.combo.selectedItem as? SdkListItem.SdkItem)?.sdk === copy }
        if (row != null && !savedInSdkDialog(sdk, made = true)) putBack(row, copy)
        if (row == null) target?.takeUnless { visible(copy) }?.let { notTakenLine.say(SdkEnvironment.otherMachineReason(sdk, it)) }
        followTable(setOf(sdk))
    }

    /** Puts [row] back on what it held before its pick of [copy], and takes [copy] out of the model. */
    private fun putBack(row: Row, copy: Sdk) {
        // Read first: the restore deselects the copy, which the row's listener takes for a new pick.
        val previous = row.previous
        val touched = row.touchedBefore
        val usersSdk = row.usersSdkBefore
        dropCopy(copy)
        bySelf { previous?.let { select(row.combo, it) } }
        row.touched = touched
        row.usersSdk = usersSdk
    }

    private fun dropCopy(copy: Sdk) {
        model.removeSdk(copy)
        (copy as? Disposable)?.let(Disposer::dispose)
    }

    /**
     * Gives each SDK the table [touched] a fresh copy in the model, or none once the table no longer has it. A row on a
     * copy that went picks the fresh one, or shows its SDK invalid.
     */
    private fun followTable(touched: Collection<Sdk>) {
        refusals.clear()
        warnings.clear()
        val picked = rows.associateWith { tableSdkOf(it.combo.selectedItem) }
        val opened = rows.associateWith { tableSdkOf(it.initial) }
        for (sdk in touched) model.projectSdks[sdk]?.let(::dropCopy)
        service<SdksService>().heldByAFreshModel(touched, project).forEach(model::addSdk)
        addTargetsSdks()
        followInherited()
        bySelf {
            for (row in rows) {
                row.combo.reloadModel()
                opened[row]?.takeIf { it in touched }?.let { row.initial = tableItem(row.combo, it) }
                picked[row]?.takeIf { it in touched }?.let { row.combo.selectedItem = tableItem(row.combo, it) }
            }
        }
        // An SDK the project or a module was given may have come into the model only now.
        followStored()
        reoffer()
        readHomes()
    }

    /** The table's SDK [item] is the model's copy of, or null when it is no SDK. */
    private fun tableSdkOf(item: SdkListItem?): Sdk? = (item as? SdkListItem.SdkItem)?.let { model.findSdk(it.sdk) }

    /**
     * Each row whose module OK would give an SDK a pick refuses, or set to inherit no Elixir SDK, or whose split apps OK
     * would give no SDK, saying why: refused at OK once the user changed it, outlined but allowed while unchanged. A row
     * [makeEntries] left with no SDK it takes is refused for that, and an [UmbrellasApp]'s only for a pick of its own. Each
     * row giving a refused SDK shows its Edit SDK..., where the table has that SDK. A row with a [Row.warning] warns, OK
     * allowed. Until the host is [refusing], a row that is refused is left out and shows no Edit SDK....
     */
    @RequiresEdt
    fun check(refusing: Boolean = true): List<ValidationInfo> = rows.mapNotNull { it.problem(refusing) }

    /** [check] for a wizard, which makes no module with no SDK: a row that holds nothing is refused too. */
    @RequiresEdt
    fun wizardCheck(refusing: Boolean = true): List<ValidationInfo> {
        val checked = check(refusing)
        if (!refusing) return checked
        val refused = checked.filterNot { it.okEnabled }.map { it.component }
        return checked + rows.filter { it.holdsNothing && it.combo !in refused }.map { ValidationInfo(pickRefusal(), it.combo) }
    }

    /** What to run, and where, when a version the entry [row] holds names isn't installed, else null. */
    private fun notInstalled(row: Row): String? {
        val pins = row.heldPins?.takeIf { it.notInstalled != null } ?: return null
        val folder = (row.folder ?: askedRows.firstOrNull()?.folder)?.fileName ?: return null
        return "Run `${pins.installCommand}` in $folder, then reopen."
    }

    /** Opens the SDK dialog at the SDK [row] gives, and once that saves it the rows follow it. */
    private fun editGiven(row: Row) {
        val sdk = row.given ?: return
        if (savedInSdkDialog(sdk, made = false)) followTable(setOf(sdk))
    }

    /** Opens the SDK dialog at [sdk]; whether its OK saved it, to [dialogSdks]' copies too. */
    private fun savedInSdkDialog(sdk: Sdk, made: Boolean): Boolean {
        fun edit() = SdkPageInDialog.getInstance().editInSdkDialog(project, sdk, rowsPanel, made)
        return if (dialogSdks == null) edit() else service<SdksService>().takingSaved(dialogSdks, sdk, ::edit)
    }

    /** The model's copy of each Elixir SDK in [target]'s environment. */
    private val elixirSdks: Map<Sdk, Sdk> get() = model.projectSdks.filterKeys { it.sdkType === Type.instance && visible(it) }

    /**
     * The newest of [elixirSdks] that a pick would not refuse, by its home's version with unread homes last, as the
     * model's copy.
     */
    private fun newestWorkingElixir(): Sdk? {
        val store = SdkVersionsStore.getInstance()

        // Each version is read once: a fill off the EDT can record one during the sort.
        return elixirSdks.entries
            .map { it to ElixirLanguageLevel.parse(store.elixirVersions(it.key.homePath)?.elixirVersion) }
            .sortedWith(compareByDescending(nullsFirst(ElixirLanguageLevel.ELIXIR_ORDER)) { it.second })
            .firstOrNull { (entry, _) -> refusals[entry.key] == null }
            ?.first?.value
    }

    /** [newestWorkingElixir], as what [offeredRow] offers. */
    private fun newestOffered(): Sdk? = newestWorkingElixir().also { offered = Offer(it?.let(model::findSdk)) }

    /** Holds the homes the offer is ranked by until the chooser closes, and reads the unread ones off the EDT. */
    private fun readHomes() {
        if (offeredRow == null) return
        val homes = elixirSdks.keys.mapNotNull { it.homePath }
        SdkHomeHolds.getInstance().hold(this, homes)
        scope.launch(Dispatchers.IO) { homes.forEach { SdkVersionsFiller.fillIfUnread(it) } }
    }

    /**
     * Offers [offeredRow]'s newest again once it has changed, while neither the user nor a tool manager has moved the row
     * off the last offer.
     */
    private fun reoffer() {
        if (!confirming) reofferNow()
    }

    private fun reofferNow() {
        val row = offeredRow ?: return
        val last = offered ?: return
        val shown = tableSdkOf(row.combo.selectedItem)
        if (!row.offerPicks || shown != last.sdk) return
        // The Project SDK row stays on "Keep <JDK>" or no SDK.
        if (shown == null && (row.holdsEntry || row === projectRow)) return
        // With none to offer instead, the row keeps its SDK and says why it is refused.
        val newest = newestWorkingElixir()?.let(model::findSdk) ?: return
        if (newest != last.sdk) bySelf(row::reopen)
    }

    /** Whether [retarget] published a folder, which goes with the rows. */
    private var published = false

    /**
     * Lists the SDKs of [target]'s environment, with [folders] where the planned modules go now, in [plannedRows]' order, and
     * publishes [directory], where the host works, for Add...'s home chooser and detection. A row whose folder changed
     * loses what the tool managers' answers gave it, and they are asked again.
     */
    @RequiresEdt
    fun retarget(target: EelDescriptor?, folders: List<Path?>, directory: String?) {
        SdkDetectionContext.set(directory)
        published = true
        if (target != this.target) listFor(target)
        val moved = plannedRows.zip(folders).filter { (row, folder) -> row.folder != folder }
        if (moved.isEmpty()) return
        projectRow?.withdraw()
        for ((row, folder) in moved) {
            (row.rowTarget as PlannedModule).folder = folder
            row.withdraw()
            answered -= row
            // A location typed in changes with each key, so one the next key drops never runs a tool manager.
            ask(row, after = TYPING_PAUSE)
        }
        // A row left with no folder answers nothing, so the others' answers may agree now.
        preselect(emptyList())
    }

    /** Lists the SDKs of [target]'s environment instead: a row on an SDK that isn't in it opens again. */
    private fun listFor(target: EelDescriptor?) {
        this.target = target
        notTakenLine.say(null)
        visible = SdkEnvironment.visibleFor(target)
        // Before the hidden rows open again.
        followInherited()
        val hidden = rows.filter { row -> tableSdkOf(row.combo.selectedItem)?.let(visible) == false }
        bySelf {
            for (row in hidden) {
                row.touched = false
                row.reopen()
            }
        }
        followTable(ProjectJdkTable.getInstance().allJdks.filter(Sdk::isElixirOrItsErlang))
        offeredRow?.takeUnless { it.touched || it.holdsEntry }?.let { bySelf(it::reopen) }
    }

    /** What each planned module's row gives, changed or not, once [makeEntries] made their entries; a row on none is left out. */
    @RequiresEdt
    fun plannedPicks(): Map<PlannedModule, RowPick> =
        moduleRows.mapNotNull { row -> (row.rowTarget as? PlannedModule)?.let { planned -> row.pick?.let { planned to it } } }.toMap()

    /** What the rows give a wizard, once [wizardCheck] refuses none and [makeEntries] made their entries. */
    @RequiresEdt
    fun planned(): PlannedSdks {
        val answer = answer()
        return PlannedSdks(answer.projectSdk, plannedPicks(), moduleRows.firstOrNull()?.given, answer.optIns, appFolders)
    }

    /** What the lone planned row holds, for the host's next rows to open on. */
    @RequiresEdt
    fun startingPick(): StartingPick {
        val row = plannedRows.single()
        return StartingPick(
            tableSdkOf(row.combo.selectedItem)?.takeIf { row.touched && it === row.usersSdk },
            // Kept while no entry shows the box too: the folder's pins may not have come yet.
            environmentManager?.let { ToolManagerOptIns(it.name, environmentBox.isSelected) } ?: opensOn?.environment,
        )
    }

    /** The folders of each umbrella's apps not made yet, which take what its own module ends up with, by its folder. */
    private val appFolders: Map<Path, List<Path>>
        get() = moduleRows
            .flatMap { row ->
                when (val target = row.rowTarget) {
                    is PlannedModule -> target.apps.map { target.folder to it.folder }
                    is JoinedModule -> target.planned.flatMap { umbrella -> umbrella.apps.map { umbrella.folder to it.folder } }
                    is UmbrellasApp -> listOf(target.umbrellaFolder to target.app.folder)
                    is RowModule, null -> emptyList()
                }
            }
            .mapNotNull { (umbrella, app) -> if (umbrella != null && app != null) umbrella to app else null }
            .groupBy({ (umbrella) -> umbrella }, { (_, app) -> app })

    /** What the modules' rows that differ from what is stored give, the entries they hold apart. */
    @RequiresEdt
    fun answer(): SdkRowsAnswer {
        val use = use()
        val used = use?.targets?.flatMapTo(mutableSetOf()) { it.modules }.orEmpty()
        val changed = moduleRows.filter { it.changed && it.module !in used }
        return SdkRowsAnswer(
            projectRow?.takeIf { it.changed }?.sdk,
            changed.mapNotNull { row -> row.module?.let { module -> row.pick?.let { module to it } } }.toMap(),
            optIns(),
            changed.filter { it.apps.isNotEmpty() }.associate { it.module!! to it.apps },
            use,
        )
    }

    /**
     * For planned modules: makes an Elixir SDK from each distinct pins the rows' entries hold, as the tool manager does,
     * under modal progress over the chooser, and gives it to each row holding them. True when every one made an SDK a
     * pick takes; otherwise each row whose pins didn't says why, and OK writes nothing. A row whose pins made an SDK it
     * can't take drops its entry for that SDK, and one whose install has several drops it for what it opens on; one
     * whose pins made nothing keeps it and opens on what it opened on.
     */
    @RequiresEdt
    fun makeEntries(): Boolean {
        confirming = true
        try {
            return makeHeldEntries().also { if (!it) reofferNow() }
        } finally {
            confirming = false
        }
    }

    /** Has [check] refuse no row for an entry an earlier [makeEntries] made no SDK of, so OK can be tried again. */
    @RequiresEdt
    fun forgetRefusedEntries() = rows.forEach { it.forgetRefusedEntry() }

    private fun makeHeldEntries(): Boolean {
        val held = rows.filter { it.holdsEntry }
        var holding = held
        while (holding.isNotEmpty()) {
            val pins = holding.first().heldPins!!
            val (same, rest) = holding.partition { it.heldPins!!.samePins(pins) }
            val made = modelUnderProgress(project, rowsPanel, pins)
            // Making it can pair an SDK the table had, so the model's copy and its refusal are read afresh.
            val found = (made as? PinsModel.Found)?.sdk
            found?.let { followTable(setOf(it)) }
            val sdk = found?.takeIf { refusals[it] == null }
            for (row in same) {
                row.made = sdk
                if (sdk != null) continue
                when (made) {
                    is PinsModel.Found -> row.dropEntry(found, null)
                    is PinsModel.Several -> row.dropEntry(null) { "${severalSdks(it, pins)}; pick one" }
                    // The entry stays, so picking it again makes its pins again.
                    PinsModel.Cancelled, PinsModel.Failed, PinsModel.NotInstalled -> {
                        bySelf(row::reopen)
                        row.refuseEntry { madeNoSdk(it, pins) }
                    }
                }
            }
            holding = rest
        }
        return held.all { it.made != null }
    }

    override fun dispose() {
        if (published) SdkDetectionContext.clear()
        scope.cancel()
        model.disposeUIResources()
    }

    /** The rows' model. Its project SDK is what a module row shows as "Project SDK", which the table needn't hold. */
    private class RowsModel : ProjectSdksModel() {
        private var shown: Sdk? = null

        override fun getProjectSdk(): Sdk? = shown

        override fun setProjectSdk(projectSdk: Sdk?) {
            shown = projectSdk
        }
    }

    /** A model with no SDKs of its own, whose project SDK is [rows]': a field over it lists only "Project SDK". */
    private class ProjectSdkOnly(private val rows: ProjectSdksModel) : ProjectSdksModel() {
        override fun getSdks(): Array<Sdk> = emptyArray()

        override fun getProjectSdk(): Sdk? = rows.projectSdk
    }
}

/** The [sdk] a row last offered, or null when there was none to offer. */
private class Offer(val sdk: Sdk?)

/** A tool manager's [pins] a row can offer, whose entry goes by [name]. */
internal class OfferedPins(val pins: ToolManagerVersions, use: ToolManagerUse) {
    val entryName = PinnedEntryName(pins, use)
    val name: String get() = entryName.toString()

    fun sameAs(other: OfferedPins): Boolean = name == other.name && pins.samePins(other.pins)
}

/** Lists the entry [name]. The platform cuts an item's name at 50 characters, and its version nowhere. */
private fun SdkComboBox.addEntry(name: PinnedEntryName): SdkListItem.SdkReferenceItem =
    addSdkReferenceItem(Type.instance, name.toolManager, name.versions, true) as SdkListItem.SdkReferenceItem

/** How long a folder typed in stands before the tool managers are asked about it. */
internal val TYPING_PAUSE = 300.milliseconds

/** A new project's folder does not exist yet; the one it goes in decides its pins. */
@RequiresBackgroundThread
internal fun nearestExisting(folder: Path): Path? = generateSequence(folder) { it.parent }.firstOrNull(Files::isDirectory)

/** How many rows the chooser shows before they scroll. */
private const val SHOWN_ROWS = 10

/** [fields], [count] rows of them, shown whole up to [SHOWN_ROWS] and scrolling past them. */
private class RowsScroll(private val fields: JComponent, private val count: Int) :
    JBScrollPane(fields, VERTICAL_SCROLLBAR_AS_NEEDED, HORIZONTAL_SCROLLBAR_NEVER) {
    init {
        border = JBUI.Borders.empty()
    }

    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply {
        if (count <= SHOWN_ROWS) return@apply
        height = fields.preferredSize.height * SHOWN_ROWS / count
        width += verticalScrollBar.preferredSize.width
    }
}

private val elixirOnly = Predicate<SdkTypeId> { it === Type.instance }

private val noType = Predicate<SdkTypeId> { false }

/**
 * The lines under the field of [root]'s SDK, none with no [apps]: its umbrella [apps], then each of [splits], those of them
 * whose entry differs from its, which [button], if any, gives it.
 */
internal fun umbrellaLines(
    root: Module,
    apps: List<Module>,
    splits: Map<Module, ElixirSdkAssignment.Entry>,
    button: String?,
): List<String> {
    val whole = appsLine(root.name, apps.map(Module::getName)) ?: return emptyList()
    return listOf(whole) +
        splits.map { (app, entry) -> "${app.name} uses ${entry.said}" + button?.let { "; $it gives it ${root.name}'s" }.orEmpty() }
}

/** "umbrella: alpha, beta use hub's SDK", of the umbrella [root]'s [apps], by name; null with none. */
private fun appsLine(root: String, apps: List<String>): String? =
    if (apps.isEmpty()) null else "umbrella: ${apps.joinToString()} ${if (apps.size == 1) "uses" else "use"} $root's SDK"

/** Why [splits], the apps split from their umbrella, can't be made whole, null when they can or there are none. */
internal fun noSdkToGive(splits: Collection<Module>, given: Boolean, name: (Module) -> String = Module::getName): String? =
    if (given || splits.isEmpty()) null else "No Elixir SDK to give ${splits.joinToString(transform = name)}."

/** [line], one of [umbrellaLines], as the field shows it. */
internal fun umbrellaLabel(line: String): JBLabel = JBLabel(line, UIUtil.ComponentStyle.SMALL, UIUtil.FontColor.BRIGHTER)

/** Shows [reason], plain text, in this line, or hides the line when null. */
internal fun JEditorPane.say(reason: String?) {
    text = reason?.let(StringUtil::escapeXmlEntities).orEmpty()
    isVisible = reason != null
}

/** "Manage SDKs...", which opens the SDK pages: Project Structure > SDKs, or Settings > Elixir > SDKs on the small IDEs. */
internal fun manageSdksLink() = AnActionLink("Manage SDKs...", object : DumbAwareAction() {
    override fun actionPerformed(e: AnActionEvent) = SdkSettingsOpener.getInstance().open(e, SettingsPage.SDKS)
})

/** A tool manager's environment box: "Use mise's environment for Mix and the build". */
internal fun environmentText(manager: String) = "Use $manager's environment for Mix and the build"

/** "mise's Elixir 1.20.4 and Erlang 29.0.6": the tool manager [manager] and the versions [pins] names. */
internal fun pinsText(manager: String, pins: ToolManagerVersions) =
    "$manager's ${pins.versions.inSentence()}"
