package org.elixir_lang.sdk.erlang_dependent

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.trace
import com.intellij.openapi.observable.util.whenTextChanged
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.currentOrDefaultProject
import com.intellij.openapi.projectRoots.AdditionalDataConfigurable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.ComponentValidator
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.update.UiNotifyConnector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.facet.sdk.rootEdits
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirErlangClasspath.addNewCodePathsFromInternErlangSdk
import org.elixir_lang.sdk.elixir.ElixirErlangClasspath.removeCodePathsFromInternalErlangSdk
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.elixir.ElixirSdkValidation
import org.elixir_lang.sdk.elixir.ElixirSdkValidation.hasErlangClasspathInRoots
import org.elixir_lang.sdk.elixir.OtpMatch
import org.elixir_lang.sdk.elixir.SdkList
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.resetEditorFromCopy
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.ElixirPageEdits
import org.elixir_lang.sdk.erlang.PairingRepairs
import org.elixir_lang.sdk.erlang.PluginsNames
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.ElixirAppCoroutineService
import org.elixir_lang.util.ReadActions
import org.elixir_lang.util.WriteActions
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.event.ItemEvent
import java.util.function.Supplier
import javax.swing.*

class AdditionalDataConfigurable(
    private val sdkModel: SdkModel,
    private val sdkModificator: SdkModificator,
) : AdditionalDataConfigurable {
    private val internalErlangSdkLabel = JLabel("Internal Erlang SDK:")
    private val erlangNotChosenLabel = JLabel(SdkAdditionalData.ERLANG_SDK_NOT_CHOSEN).apply {
        foreground = NamedColorUtil.getErrorForeground()
        isVisible = false
    }
    private val classpathWarningLabel = JLabel("Erlang classpath entries missing from Elixir SDK").apply {
        icon = AllIcons.General.Warning
        isVisible = false
    }
    private val otpMismatchWarningLabel = JLabel("").apply {
        icon = AllIcons.General.Warning
        isVisible = false
    }
    private val suppressOtpMismatchWarningCheckBox = JBCheckBox("Suppress OTP version mismatch warning")
    private val saveHintLabel =
        JLabel("After changing the Erlang SDK, save settings and reopen this dialog to see updates").apply {
            icon = AllIcons.General.Information
            isVisible = false
        }

    private val projectStructureProject: Project? = SdkPageInDialog.getInstance().projectOf(sdkModel)
    private val onProjectStructure: Boolean get() = projectStructureProject != null
    private val pairsOnThePage: Boolean = SdkPageInDialog.pairsOnItsPage(sdkModel)

    /** Settings has no project of its own, so the field is over the last focused frame's, else the default project. */
    private fun fieldProject(): Project =
        currentOrDefaultProject(projectStructureProject ?: IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project)

    private val erlangSdkField: ErlangSdkField =
        if (pairsOnThePage) PlatformErlangSdkField(fieldProject(), sdkModel as ProjectSdksModel) else ComboErlangSdkField(sdkModel)

    /**
     * The model this editor is over, while it is open, whose Elixir SDK copies [PairingRepairs] repairs too when an Erlang
     * SDK is renamed or moved. No platform registry lists the open models, but Project Structure builds an editor for
     * each SDK, so a model holding an Elixir SDK holds one of these.
     */
    private var opened: ProjectSdksModel? = (sdkModel as? ProjectSdksModel)?.also { PairingRepairs.getInstance().open(it) }

    /**
     * Cancelling a detection cannot interrupt a read already inside the blocking filesystem calls,
     * so they are serialised rather than merely superseded.
     *
     * Per instance, not per application: a home on a dead WSL distro can block indefinitely, and an
     * application-wide limit would park every other editor's detection behind it.
     */
    private val otpDetectionDispatcher = Dispatchers.IO.limitedParallelism(1, "Elixir OTP mismatch detection")

    private var otpMismatchJob: Job? = null

    private var otpScope: CoroutineScope? = null
    private var elixirSdk: Sdk? = null

    /** The user picked an Erlang SDK in the combo; only then does [apply] write the pairing. */
    private var pairingPicked = false

    /** A write at the pick moved the stored Erlang home, so what follows a move is still owed at [apply]. */
    private var homeMoved = false

    /** The copy's pairing before the first pick since the last reset or Apply, for a pick written to the copy and then voided. */
    private var pairingBeforePick: SdkAdditionalData? = null

    /** Also holds the homes this page reads until it is disposed; a read after that holds nothing. */
    private val validatorDisposable = Disposer.newCheckedDisposable("Elixir SDK page's Erlang SDK field")

    /** The suppress checkbox as the SDK stores it, when last reset or applied. */
    private var suppressedAsStored = false
    private val suppressionChanged: Boolean get() = suppressOtpMismatchWarningCheckBox.isSelected != suppressedAsStored

    /** Set while the configurable changes the combo itself, so its item events are not taken for a pick. */
    private var freeze = false

    /** The Erlang SDKs this page's field added to the model since the page opened. */
    private val madeByTheField = mutableListOf<Sdk>()

    internal fun erlangsMade(): List<Sdk> = madeByTheField

    private val sdkModelListener = object : SdkModel.Listener {
        override fun sdkAdded(sdk: Sdk) {
            if (Type.staticIsValidDependency(sdk)) {
                // A row's add picks the SDK just before this, and the platform's tree then moves away from this page.
                val addedByThisField = erlangSdkField.selectedSdk === sdk
                erlangSdkField.added(sdk)
                if (addedByThisField) {
                    madeByTheField += sdk
                    selectThisPageLater()
                }
            }
        }

        override fun beforeSdkRemove(sdk: Sdk) {
            if (Type.staticIsValidDependency(sdk)) {
                dropRemovedErlangSdks()
            }
        }

        // The small IDEs' SDK editor fires it with a clone of the copy it edits; IntelliJ IDEA's throws before it fires.
        override fun sdkHomeSelected(sdk: Sdk, newSdkHome: String) {
            if (sdk.sdkType is ElixirSdkType && sdk.name == elixirSdk?.name) {
                homeChanged(newSdkHome)
                // That editor set the paths up for it before firing.
                pathsSetUpFor = newSdkHome
            }
        }

        // The plugin's own write to the copy, from outside this page.
        override fun sdkChanged(sdk: Sdk, previousName: String?) {
            if (sdk === elixirSdk) copyWritten(sdk, previousName)
        }
    }

    /**
     * The home the copy's paths and version were set up for. IntelliJ IDEA's browse sets nothing up (IDEA-396709): it throws
     * before, and its Apply commits the new home with the old home's paths and version.
     */
    private var pathsSetUpFor: String? = null

    /** The home the SDK editor's home field holds, which the copy takes only at Apply. */
    private var pendingHome: String? = null

    /** The home this page's Model has, or takes at Apply. */
    private val pageHome: String? get() = pendingHome ?: elixirSdk?.homePath

    /** The rename owed once its homes' versions are read, which [apply] makes itself if it comes first. */
    private var owedFollow: Follow? = null

    private class Follow(val list: SdkList, val home: String, val erlangHome: String?) {
        var job: Job? = null
        val homes: List<String> get() = listOfNotNull(home, erlangHome)
    }

    /** The copy's roots, by type, when last reset or applied. */
    private var rootsAsStored: Map<OrderRootType, List<VirtualFile>> = emptyMap()

    init {
        sdkModel.addListener(sdkModelListener)
    }

    override fun setSdk(sdk: Sdk) {
        LOG.debug("[setSdk] Setting Elixir SDK: ${sdk.name} (additionalData=${sdk.sdkAdditionalData?.javaClass?.simpleName})")
        if (elixirSdk == null) ElixirPageEdits.register(edits)
        elixirSdk = sdk
        nameWritten = sdk.name
        pathsSetUpFor = sdk.homePath
        if (sdk.sdkAdditionalData == null && madeInThisDialog(sdk)) installEmptyPairing(sdk, namedByPlugin = true)
    }

    /** By the object behind [sdk], as a Model can take the name of an SDK removed in this dialog, which the table still holds. */
    private fun madeInThisDialog(sdk: Sdk): Boolean =
        pairsOnThePage && (sdkModel as ProjectSdksModel).findSdk(sdk)?.let { !SdkPageInDialog.savedBefore(sdkModel, it) } == true

    /**
     * Where the page pairs, until an Erlang SDK is picked: a Model made in this dialog with no Erlang SDK chosen, or a saved one
     * whose pairing doesn't resolve. A saved one with no data holds its pick only from [apply].
     */
    private fun asksForAnErlangSdk(): Boolean {
        val sdk = elixirSdk?.takeIf { pairsOnThePage && !pairingPicked } ?: return false
        val result = ReadActions.compute { ErlangSdkResolver.getInstance().resolveErlangSdkResult(sdk, sdkModel) }
        return if (madeInThisDialog(sdk)) result.erlangNotChosen else result is ErlangSdkResult.Missing
    }

    /** `ProjectSdksModel.canApply` skips an SDK with no data, and this page's own modificator refuses data. */
    private fun installEmptyPairing(sdk: Sdk, namedByPlugin: Boolean = false) =
        commitOntoCopy(sdk) { sdkAdditionalData = SdkAdditionalData(sdk).apply { setNamedByPlugin(namedByPlugin) } }

    /**
     * A modificator can't take data away: `SdkBridgeImpl.reloadAdditionalData` keeps the old on a blank. So a saved SDK with
     * none, which the check skips, is written by [apply] and is left with none if its pick is voided.
     */
    private val writesAtThePick: Boolean get() = onProjectStructure && pairingBeforePick != null

    private fun commitOntoCopy(sdk: Sdk, change: SdkModificator.() -> Unit) {
        val modificator = sdk.sdkModificator.apply(change)
        WriteActions.runWriteAction(modificator::commitChanges)
    }

    override fun createComponent(): JComponent {
        val wholePanel = JPanel(GridBagLayout())

        wholePanel.add(
            internalErlangSdkLabel,
            GridBagConstraints(
                0,
                GridBagConstraints.RELATIVE,
                1,
                1,
                0.0,
                1.0,
                GridBagConstraints.WEST,
                GridBagConstraints.NONE,
                JBUI.emptyInsets(),
                0,
                0,
            ),
        )
        wholePanel.add(
            erlangSdkField.component,
            GridBagConstraints(
                1,
                GridBagConstraints.RELATIVE,
                1,
                1,
                1.0,
                1.0,
                GridBagConstraints.EAST,
                GridBagConstraints.HORIZONTAL,
                JBUI.insetsLeft(30),
                0,
                0,
            ),
        )
        wholePanel.add(
            erlangNotChosenLabel,
            GridBagConstraints(
                1,
                GridBagConstraints.RELATIVE,
                1,
                1,
                1.0,
                0.0,
                GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL,
                JBUI.insets(4, 30, 0, 0),
                0,
                0,
            ),
        )
        fun fullWidthRow(component: JComponent, topInset: Int) = wholePanel.add(
            component,
            GridBagConstraints(
                0,
                GridBagConstraints.RELATIVE,
                2, 1, 1.0, 0.0,
                GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL,
                JBUI.insetsTop(topInset),
                0, 0,
            ),
        )
        fullWidthRow(classpathWarningLabel, topInset = 8)
        fullWidthRow(saveHintLabel, topInset = 4)
        fullWidthRow(otpMismatchWarningLabel, topInset = 8)
        fullWidthRow(suppressOtpMismatchWarningCheckBox, topInset = 4)
        suppressOtpMismatchWarningCheckBox.addItemListener { updateOtpMismatchWarning() }
        erlangSdkField.addSelectionListener(::selectionChanged)

        if (pairsOnThePage) {
            installAskingOutline()
            // Project Structure builds a page for every Model when it opens, shown or not.
            UiNotifyConnector.doWhenFirstShown(wholePanel, ::preselect, validatorDisposable)
        }
        updateWarningLabel()
        updateOtpMismatchWarning()
        // IntelliJ IDEA's browse sets the SDK editor's home field but fires no `sdkHomeSelected`.
        UiNotifyConnector.doWhenFirstShown(
            wholePanel,
            { listenToHomeFieldBeside(wholePanel, validatorDisposable) { homeChanged(it.trim()) } },
            validatorDisposable,
        )

        return wholePanel
    }

    /** [home] is the one the Model takes at Apply: the OTP warning reads it, and the name follows it. */
    private fun homeChanged(home: String) {
        if (home.isBlank() || wslCompat.pathsEqualWslAware(pageHome, home)) return
        pendingHome = home
        updateOtpMismatchWarning()
        followName(erlangSdkField.selectedSdk ?: return)
    }

    private fun selectionChanged(stateChange: Int, internalErlangSdk: Sdk) {
        if (freeze) return
        val myElixirSdk = elixirSdk ?: return

        when (stateChange) {
            ItemEvent.DESELECTED -> removeCodePathsFromInternalErlangSdk(myElixirSdk, internalErlangSdk, sdkModificator)
            ItemEvent.SELECTED -> {
                addNewCodePathsFromInternErlangSdk(myElixirSdk, internalErlangSdk, sdkModificator)
                if (!pairingPicked) pairingBeforePick = myElixirSdk.elixirAdditionalData?.clone()
                pairingPicked = true
                if (writesAtThePick) homeMoved = writeInternalErlangSdk(myElixirSdk) || homeMoved
                updateLabels(saveHint = !pairsOnThePage)
                followName(internalErlangSdk)
            }
        }
    }

    /** The last name this page gave its Model; until it gives one, the name the Model had at the page's last set or reset. */
    private var nameWritten: String? = null

    /**
     * Names the Model after its home and [erlangSdk], unique among the other Models' names, while its Name is the one this
     * page last gave it or was last reset to: any other is the user's. A Model made in this dialog is renamed at once. A
     * saved one is renamed only while the plugin names it, once both homes' versions are read, and only if its Name is
     * unchanged by then.
     */
    private fun followName(erlangSdk: Sdk?) {
        val sdk = elixirSdk ?: return
        val home = pageHome ?: return
        val list = sdkList(sdk) ?: return
        if (typed(list.nameOf(sdk))) return
        val erlangHome = erlangSdk?.homePath
        if (madeInThisDialog(sdk)) return renameUnique(sdk, list, home, erlangHome)
        if (sdk.elixirAdditionalData?.isNamedByPlugin() != true) return

        val follow = Follow(list, home, erlangHome)
        owedFollow?.job?.cancel()
        owedFollow = follow
        follow.job = afterVersionsRead(follow.homes, read = {}) { finish(follow) }
    }

    private fun finish(follow: Follow) {
        if (owedFollow !== follow) return
        owedFollow = null
        val sdk = elixirSdk ?: return
        if (!typed(follow.list.nameOf(sdk))) renameUnique(sdk, follow.list, follow.home, follow.erlangHome)
    }

    /** The follow owed, if any, left unmade. */
    private fun dropOwedFollow() {
        owedFollow?.job?.cancel()
        owedFollow = null
    }

    /** The rename a follow still owes, made now, onto the copy too: the editor has already written its Name to it. */
    private fun finishOwedFollow(sdk: Sdk) {
        val follow = owedFollow ?: return
        follow.job?.cancel()
        SdkVersionsFiller.fillIfUnreadBlocking(follow.homes, heldBy = validatorDisposable)
        finish(follow)
        val name = follow.list.nameOf(sdk) ?: return
        if (sdk.name != name) commitOntoCopy(sdk) { this.name = name }
    }

    private fun renameUnique(sdk: Sdk, list: SdkList, home: String, erlangHome: String?) {
        val others = PluginsNames.taken(sdkModel.sdks.asList(), listOf(sdk), listOf(sdkModel), erlangSdkField.component)
        nameRow(list, sdk, PluginsNames.name(home, erlangHome, others))
    }

    /** Whether [name] is the user's: not the one this page last gave the row, or was last reset to. */
    private fun typed(name: String?): Boolean = name != nameWritten

    /** [sdk]'s row named [name], as this page last gave it. */
    private fun nameRow(list: SdkList, sdk: Sdk, name: String) {
        list.rename(sdk, name)
        nameWritten = name
    }

    /** This page's edits, for an Erlang SDK's move to read before they reach the copy. */
    private val edits = object : ElixirPageEdits {
        override val model: SdkModel get() = sdkModel
        override val copy: Sdk get() = elixirSdk!!
        override val nameShown: String get() = sdkList(copy)?.nameOf(copy) ?: copy.name
        override fun typed(name: String): Boolean = this@AdditionalDataConfigurable.typed(name)
        override val pendingHome: String? get() = this@AdditionalDataConfigurable.pendingHome
        override val pendingPick: Sdk? get() = erlangSdkField.selectedSdk.takeIf { pairingPicked }

        override fun followTo(name: String) {
            val list = sdkList(copy) ?: return
            dropOwedFollow()
            nameRow(list, copy, name)
        }
    }

    /** The list holding this page: its dialog's tree, else the one showing the field on it. */
    private fun sdkList(sdk: Sdk): SdkList? = SdkPageInDialog.getInstance().sdkListOf(sdkModel, erlangSdkField.component, sdk)

    /**
     * A rename reaches only the row, since it may come while this page holds edits still to apply. A re-root comes at
     * Apply: on IntelliJ IDEA [sdk]'s editor, shown or not, takes it, which resets this page; on the small IDEs each
     * page's `modelChanged` resets its editors.
     */
    private fun copyWritten(sdk: Sdk, previousName: String?) {
        if (sdk.name == previousName) {
            SdkPageInDialog.getInstance().treeOf(sdkModel)?.let { resetEditorFromCopy(it, sdk) }
            return
        }
        sdkList(sdk)?.rename(sdk, sdk.name)
        nameWritten = sdk.name
    }

    /**
     * After the tree's own move to the added row. By then a new Model's page has left the window, which leaves the field
     * no modality to give.
     */
    private fun selectThisPageLater() {
        val myElixirSdk = elixirSdk ?: return
        val project = projectStructureProject ?: return
        // Found now, while the page still shows.
        val list = sdkList(myElixirSdk) ?: return
        ApplicationManager.getApplication().invokeLater(
            { list.select(myElixirSdk) },
            ModalityState.current(),
            project.disposed,
        )
    }

    /** Whether the page has had its one preselection, on its first showing; until then it doesn't ask. */
    private var preselectionTried = false

    /** A Model made in this dialog with no Erlang chosen gets [preselection]'s Erlang SDK, picked through the field. */
    private fun preselect() {
        preselectionTried = true
        val best = elixirSdk
            ?.takeIf { madeInThisDialog(it) && asksForAnErlangSdk() }
            ?.homePath
            ?.let { preselection(erlangSdkField.sdkRows(), it, heldBy = validatorDisposable) }
        if (best != null) erlangSdkField.show(best) else updateLabels(saveHint = false)
    }

    private fun installAskingOutline() {
        val field = erlangSdkField.component
        ComponentValidator(validatorDisposable)
            .withValidator(Supplier { if (erlangNotChosenLabel.isVisible) ValidationInfo(SdkAdditionalData.ERLANG_SDK_NOT_CHOSEN, field) else null })
            .installOn(field)
    }

    override fun isModified(): Boolean = pairingPicked || suppressionChanged

    /** Writes the pairing only after a pick: what the combo shows otherwise is the model's selection, not the user's. */
    @Throws(ConfigurationException::class)
    override fun apply() {
        val myElixirSdk = elixirSdk ?: return
        finishOwedFollow(myElixirSdk)
        // The check skips an SDK with no data, so an edited saved one gets empty data and is checked.
        if (pairsOnThePage && myElixirSdk.sdkAdditionalData == null && !SdkAdditionalData.unchangedSavedCopy(myElixirSdk, sdkModel)) {
            installEmptyPairing(myElixirSdk)
        }
        // The plugin no longer names an SDK whose Name the user typed.
        if (myElixirSdk.elixirAdditionalData?.isNamedByPlugin() == true && typed(myElixirSdk.name)) {
            WriteActions.runWriteAction { ElixirSdkMutation.unmarkNamedByPlugin(myElixirSdk) }
        }
        // The small IDEs' editor stores its home field's text, the platform's a system-independent path.
        val newElixirHome = myElixirSdk.homePath?.takeUnless { it == pathsSetUpFor || wslCompat.pathsEqualWslAware(it, pathsSetUpFor) }
        newElixirHome?.let { setVersion(myElixirSdk, it) }
        if (!pairingPicked && suppressionChanged) {
            WriteActions.runWriteAction {
                ElixirSdkMutation.setOtpMismatchWarningSuppressed(myElixirSdk, suppressOtpMismatchWarningCheckBox.isSelected)
            }
        }
        val rehomed = pairingPicked && (writeInternalErlangSdk(myElixirSdk) || homeMoved)
        if (rehomed || newElixirHome != null) {
            val edited = rootsOf(myElixirSdk)
            ElixirSdkPathConfigurator.followErlangHome(listOf(myElixirSdk), sdkModel)
            keepPathEdits(myElixirSdk, edited)
        }
        if (newElixirHome != null) refillPathLists(myElixirSdk)

        markStored()
    }

    /** Through the copy's own modificator, as the editor's refuses a version. Read first: the store reads nothing under write access. */
    private fun setVersion(sdk: Sdk, home: String) {
        hold(listOf(home))
        val versionString = (sdk.sdkType as SdkType).getVersionString(home)
        commitOntoCopy(sdk) { this.versionString = versionString }
    }

    /** The editor's path lists take the copy's, as the platform's browse refills them, so a later Apply or OK writes them back. */
    private fun refillPathLists(sdk: Sdk) {
        for ((type, roots) in rootsOf(sdk)) {
            sdkModificator.removeRoots(type)
            roots.forEach { sdkModificator.addRoot(it, type) }
        }
    }

    private fun rootsOf(sdk: Sdk): Map<OrderRootType, List<VirtualFile>> =
        OrderRootType.getAllTypes()
            .filter((sdk.sdkType as SdkType)::isRootTypeApplicable)
            .associateWith { sdk.rootProvider.getFiles(it).toList() }

    /** The roots [edited] adds to or removes from [rootsAsStored], put back onto the copy after a set-up rebuilt its roots. */
    private fun keepPathEdits(sdk: Sdk, edited: Map<OrderRootType, List<VirtualFile>>) =
        commitOntoCopy(sdk) {
            for ((type, roots) in edited) {
                val (removed, added) = rootEdits(getRoots(type).toList(), rootsAsStored[type].orEmpty().toSet(), roots)
                removed.forEach { removeRoot(it, type) }
                added.forEach { addRoot(it, type) }
            }
        }

    /** What the combo, the checkbox and the path lists show is now what the SDK stores. */
    private fun markStored() {
        dropOwedFollow()
        rootsAsStored = elixirSdk?.let(::rootsOf).orEmpty()
        pathsSetUpFor = elixirSdk?.homePath
        pendingHome = null
        pairingPicked = false
        homeMoved = false
        suppressedAsStored = suppressOtpMismatchWarningCheckBox.isSelected
    }

    /** Returns whether the stored Erlang home changed. */
    private fun writeInternalErlangSdk(myElixirSdk: Sdk): Boolean {
        val erlangSdk = erlangSdkField.selectedSdk
        LOG.trace { "[${myElixirSdk.name}] Persisting Erlang SDK dependency: ${erlangSdk?.name ?: "null"}" }

        var rehomed = false
        WriteActions.runWriteAction {
            rehomed = ElixirSdkMutation.applyDependencySelection(
                elixirSdk = myElixirSdk,
                erlangSdk = erlangSdk,
                suppressOtpMismatchWarning = suppressOtpMismatchWarningCheckBox.isSelected,
            )
        }
        return rehomed
    }

    override fun reset() {
        val sdk = elixirSdk
        val sdkName = sdk?.name ?: "null"
        LOG.debug("[$sdkName] reset() called")
        nameWritten = sdk?.name

        frozen {
            erlangSdkField.reload()

            if (sdk == null) {
                LOG.debug("[$sdkName] No Elixir SDK set, skipping Erlang SDK selection")
                return
            }

            // Restore the suppress checkbox state from persisted additional data
            suppressOtpMismatchWarningCheckBox.isSelected = sdk.elixirAdditionalData?.isSuppressOtpMismatchWarning() ?: false

            showStoredPairing(sdk)
        }

        markStored()
        updateLabels(saveHint = false)
    }

    private fun updateLabels(saveHint: Boolean) {
        saveHintLabel.isVisible = saveHint
        erlangNotChosenLabel.isVisible = preselectionTried && asksForAnErlangSdk()
        ComponentValidator.getInstance(erlangSdkField.component).ifPresent(ComponentValidator::revalidate)
        updateWarningLabel()
        updateOtpMismatchWarning()
    }

    /** Selects the Erlang SDK [sdk]'s pairing resolves to in [sdkModel], and adds its code paths when they are missing. */
    private fun showStoredPairing(sdk: Sdk) {
        val erlangSdk = sdk.elixirAdditionalData?.getErlangSdk(sdkModel)
        erlangSdkField.show(erlangSdk)
        if (erlangSdk == null) {
            LOG.debug("[${sdk.name}] No Erlang SDK found to select")
            return
        }

        if (!hasErlangClasspathInRoots(sdkModificator.getRoots(OrderRootType.CLASSES), erlangSdk)) {
            addNewCodePathsFromInternErlangSdk(sdk, erlangSdk, sdkModificator)
        }
    }

    override fun disposeUIResources() {
        otpMismatchJob = null
        otpScope?.cancel()
        otpScope = null
        sdkModel.removeListener(sdkModelListener)
        ElixirPageEdits.unregister(edits)
        opened?.let(PairingRepairs.getInstance()::release)
        opened = null
        madeByTheField.clear()
        Disposer.dispose(validatorDisposable)
    }

    private fun hold(homes: List<String>) = SdkHomeHolds.getInstance().hold(validatorDisposable, homes)

    private fun otpScope(): CoroutineScope =
        otpScope?.takeIf { it.isActive }
            ?: service<ElixirAppCoroutineService>()
                .supervisedChildScope("AdditionalDataConfigurable.otpMismatch")
                .also { otpScope = it }

    /**
     * `ProjectSdksModel.removeSdk` fires with the table's SDK once its copy, which the combo lists and which may carry
     * another name, has left the model. Removing the picked SDK voids the pick: the page shows the stored pairing again,
     * with its code paths in place of the pick's.
     */
    private fun dropRemovedErlangSdks() {
        val picked = frozen { erlangSdkField.dropGone() }?.takeIf { pairingPicked }
        val myElixirSdk = elixirSdk
        if (picked == null || myElixirSdk == null) return

        pairingPicked = false
        if (writesAtThePick) restorePairingBeforePick(myElixirSdk)
        removeCodePathsFromInternalErlangSdk(myElixirSdk, picked, sdkModificator)
        frozen { showStoredPairing(myElixirSdk) }
        updateLabels(saveHint = false)
        followName(erlangSdkField.selectedSdk)
    }

    private fun restorePairingBeforePick(sdk: Sdk) {
        homeMoved = false
        commitOntoCopy(sdk) { sdkAdditionalData = pairingBeforePick!! }
        sdk.putUserData(Type.ERLANG_SDK_KEY, null)
    }

    private inline fun <T> frozen(block: () -> T): T {
        freeze = true
        return try {
            block()
        } finally {
            freeze = false
        }
    }

    /**
     * Computes whether the currently selected Erlang SDK's OTP major matches the OTP major that
     * the Elixir SDK was compiled against, and updates [otpMismatchWarningLabel] accordingly.
     *
     * Runs on the application coroutine scope, not [org.elixir_lang.util.runWithEdtGuard]: the
     * platform calls this from inside its own read action, and that helper would not drop it - see
     * its KDoc.
     *
     * The combo box and the suppress checkbox both re-enter here, so a superseded result must not
     * overwrite a newer one.
     *
     * Informational only - never prevents applying settings.
     */
    @RequiresEdt
    private fun updateOtpMismatchWarning() {
        ThreadingAssertions.assertEventDispatchThread()

        otpMismatchJob?.cancel()
        otpMismatchJob = null

        val selectedErlangSdk = erlangSdkField.selectedSdk

        if (elixirSdk == null || selectedErlangSdk == null || suppressOtpMismatchWarningCheckBox.isSelected) {
            hideOtpMismatchWarning()
            return
        }

        // Read on the EDT: these are the dialog's editable copies, which SdkEditor commits to
        // inside a write action on apply and reset.
        val elixirHome = pageHome ?: return hideOtpMismatchWarning()
        val erlangHome = selectedErlangSdk.homePath ?: return hideOtpMismatchWarning()

        // This label's state is owned by the asynchronous detection below and is written once, when
        // the result lands. Touching it here would repaint the row twice and, because GridBagLayout
        // skips invisible components, reflow every row under it in between.
        otpMismatchJob = afterVersionsRead(
            listOf(elixirHome, erlangHome),
            read = { ElixirSdkValidation.otpMatch(elixirHome, erlangHome) as? OtpMatch.Mismatch },
        ) { mismatch ->
            if (mismatch != null) {
                otpMismatchWarningLabel.text = mismatch.warning
            }
            otpMismatchWarningLabel.isVisible = mismatch != null
        }
    }

    private fun <T> afterVersionsRead(homes: List<String>, read: () -> T, onEdt: (T) -> Unit): Job =
        otpScope().afterVersionsRead(validatorDisposable, otpDetectionDispatcher, homes, read, onEdt)

    private fun hideOtpMismatchWarning() {
        otpMismatchWarningLabel.isVisible = false
    }

    private fun updateWarningLabel() {
        val erlangSdk = erlangSdkField.selectedSdk.takeIf { elixirSdk != null }
        // Check if Erlang classpath is in the UI modificator (not the persisted SDK).
        // This allows the warning to update immediately when the user changes the Erlang SDK selection,
        // even before clicking Apply. The sdkModificator reads from the UI path editors.
        classpathWarningLabel.isVisible =
            erlangSdk != null && !hasErlangClasspathInRoots(sdkModificator.getRoots(OrderRootType.CLASSES), erlangSdk)
    }

    companion object {
        // Qualified because an explicit import outranks a declaration in the same file: the bare
        // name resolves to the imported com.intellij.openapi.projectRoots.AdditionalDataConfigurable.
        private val LOG = Logger.getInstance(org.elixir_lang.sdk.erlang_dependent.AdditionalDataConfigurable::class.java)
    }
}

/**
 * The newest of [erlangSdks] on the Elixir at [elixirHome]'s machine whose OTP major matches its build, the first on a
 * tie; null when none does or the build is unknown. Reads the homes it hasn't read, held by [heldBy] when given.
 */
internal fun preselection(
    erlangSdks: List<Sdk>,
    elixirHome: String,
    inEnvironment: (home: String) -> Boolean = SdkEnvironment.sameEnvironmentAs(elixirHome),
    heldBy: Disposable? = null,
): Sdk? {
    val homes = ErlangStep.listable(erlangSdks, inEnvironment).mapNotNull { erlang -> erlang.homePath?.let { erlang to it } }
    SdkVersionsFiller.fillIfUnreadBlocking(homes.map { it.second } + elixirHome, heldBy = heldBy)
    val store = SdkVersionsStore.getInstance()
    return homes
        .filter { (_, home) -> ElixirSdkValidation.otpMatch(elixirHome, home) == OtpMatch.Match }
        .maxWithOrNull(compareBy { (_, home) -> store.otpRelease(home) })
        ?.first
}

/**
 * Holds [homes] under [holder], reads their versions and then [read] on [dispatcher], and hands [read]'s result to [onEdt]:
 * an SDK page's update once the versions it reads are in.
 */
internal fun <T> CoroutineScope.afterVersionsRead(
    holder: Disposable,
    dispatcher: CoroutineDispatcher,
    homes: List<String>,
    read: () -> T,
    onEdt: (T) -> Unit,
): Job {
    SdkHomeHolds.getInstance().hold(holder, homes)

    return launch {
        val result = withContext(dispatcher) {
            homes.forEach { SdkVersionsFiller.fillIfUnread(it) }
            read()
        }

        // Unqualified UI dispatch defaults to nonModal, which would hold the update until this
        // modal dialog closes. any() is only legal because [onEdt] touches no PSI, VFS or
        // project model - keep it that way.
        withContext(Dispatchers.UI + ModalityState.any().asContextElement()) { onEdt(result) }
    }
}

/**
 * The SDK editor's home field, in an ancestor of [panel], an SDK type's own page, which calls [changed] with each text it
 * takes until [disposable] is disposed: later, once the editor has finished with the change.
 */
internal fun listenToHomeFieldBeside(
    panel: JComponent,
    disposable: CheckedDisposable,
    changed: (String) -> Unit,
): TextFieldWithBrowseButton? {
    val field = generateSequence(panel.parent) { it.parent }
        .firstNotNullOfOrNull { ancestor -> ancestor.components.firstNotNullOfOrNull { it as? TextFieldWithBrowseButton } }
        ?: return null
    field.whenTextChanged(disposable) { text ->
        ApplicationManager.getApplication().invokeLater(
            { changed(text) },
            ModalityState.any(),
            Condition<Any?> { disposable.isDisposed },
        )
    }
    return field
}
