package org.elixir_lang.facet

import com.intellij.facet.Facet
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.options.UnnamedConfigurable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkComboBoxModel
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.Facet as ElixirFacet
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.choice.invokeLaterAtModalityOf
import org.elixir_lang.sdk.choice.noSdkToGive
import org.elixir_lang.sdk.choice.pairingHomes
import org.elixir_lang.sdk.choice.umbrellaLabel
import org.elixir_lang.sdk.choice.umbrellaLines
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.toolManagerOffers
import org.elixir_lang.sdk.condition.touchesAHome
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ElixirSdkLookup.OwnSdk
import org.elixir_lang.sdk.elixir.ModuleSdkStatus
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.elixir.summaryHtml
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.util.ElixirCoroutineService
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The dialog's model with its SDK list captured on the EDT. `ProjectSdksModel` keeps its SDKs in a plain `HashMap`
 * that only the EDT mutates and the read lock does not cover, so reading it from a coroutine while the sibling SDKs
 * page adds or removes one can throw or see a half-updated list.
 */
internal class CapturedSdkModel(private val live: SdkModel, private val captured: Array<Sdk>) : SdkModel by live {
    override fun getSdks(): Array<Sdk> = captured

    // Kotlin's `by` forwards only the interface's abstract members, so a Java `default` method would run the
    // interface's own body against this wrapper rather than whatever the live model overrides it with.
    override fun addListener(listener: SdkModel.Listener, parentDisposable: Disposable) =
        live.addListener(listener, parentDisposable)
}

/** [module]'s Elixir SDK, which its umbrella's apps, [umbrellaApps], take too. */
abstract class Configurable(val module: Module, private val umbrellaApps: List<Module> = emptyList()) : UnnamedConfigurable {
    abstract fun applySdk(sdk: Sdk?)

    /** [umbrellaApps] without those removed from the project while the page is open. */
    protected val apps: List<Module> get() = umbrellaApps.filterNot(Module::isDisposed)

    private val project get() = module.project

    private var scope = newScope()

    private fun newScope() =
        module.project.service<ElixirCoroutineService>().supervisedChildScope("ElixirFacetSdk")
    private val sdksService by lazy { SdksService.getInstance()!! }
    private lateinit var projectSdksModel: ProjectSdksModel
    private var rootPanel: DialogPanel? = null
    private lateinit var sdkField: SdkComboBox

    /** Live status line under the selector, mirroring the status-bar widget's per-module state. */
    private lateinit var statusLabel: JBLabel

    /** The [umbrellaLines] of [module] as last read. */
    private val umbrellaPanel = JPanel(VerticalLayout(0))

    /**
     * [module]'s own entry and the one the field shows, each null for none. An SDK is held as the shared model's key, as the
     * model can replace its copy while the field shows it; one the model doesn't have is null.
     */
    private var opened: OwnSdk? = null
    private var shown: OwnSdk? = null

    /** What the field showed before [shown]. */
    private var previous: OwnSdk? = null

    /**
     * The SDK the field shows, as Apply writes it: the table's own, whose copy may hold an edit another page couldn't
     * apply, else the shared model's copy. Null when the field shows none or one the model doesn't have.
     */
    internal val selected: Sdk?
        get() = shown?.sdk?.let { key -> projectSdksModel.projectSdks[key]?.let { copy -> key.takeIf(sdksService::inTable) ?: copy } }

    /** The shared model's Elixir SDKs that the field left out as on another machine than [project]'s. */
    private val unlisted = mutableSetOf<Sdk>()

    /** The [selected] the status line last said can run. */
    private var runnable: Sdk? = null

    private val follow: () -> Unit = ::followModel
    private val sdkModelListener = object : SdkModel.Listener {
        override fun sdkAdded(sdk: Sdk) {
            // The field's Add and Detected rows list and pick the SDK they make before the model tells of it.
            val key = projectSdksModel.findSdk(sdk)
            if (key != null && (key === shown?.sdk || sdk in unlisted)) openAdded(key)
            followModel()
        }

        override fun beforeSdkRemove(sdk: Sdk) = followModel()
    }

    /** The selected SDK's [pairingHomes] at the latest status read. Set on the EDT. */
    @Volatile
    private var selectedHomes: Set<String> = emptySet()

    override fun createComponent(): JComponent {
        rootPanel?.let { return it }

        // A panel rebuilt after [disposeUIResources] needs a live scope. The old one is cancelled, not just replaced,
        // because as a child of the project's scope it would otherwise outlive the dialog.
        scope.cancel()
        scope = newScope()
        projectSdksModel = sdksService.modelFor(project)
        sdkField = elixirField()
        statusLabel = JBLabel()
        val toolManagerButton = createToolManagerButton()

        val dialogPanel = panel {
            row("Elixir SDK:") {
                cell(sdkField)
                toolManagerButton?.let { cell(it) }
            }
            if (apps.isNotEmpty()) row("") { cell(umbrellaPanel) }
            row { cell(statusLabel) }
        }
        rootPanel = dialogPanel

        sdkField.addActionListener { selectionChanged() }
        projectSdksModel.addListener(sdkModelListener)
        sdksService.addModelListener(follow)
        reset()

        // The status reads the selected SDK's homes on disk. `any()` because the label must change while the modal
        // dialog is open; setting it touches no model.
        ApplicationManager.getApplication().messageBus.connect(scope).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    if (touchesAHome(selectedHomes, events)) {
                        ApplicationManager.getApplication().invokeLater({ updateStatusLabel() }, ModalityState.any())
                    }
                }
            },
        )

        followFacets(dialogPanel)

        return dialogPanel
    }

    /**
     * Follows the facets of [module] and its [apps] until this panel is disposed, at [panel]'s modality: the platform
     * publishes a change inside its write action, maybe off the EDT.
     */
    private fun followFacets(panel: JComponent) {
        val scope = scope
        val queued = AtomicBoolean()
        fun follow(facet: Facet<*>) {
            if (facet.typeId != ElixirFacet.ID || facet.module != module && facet.module !in apps) return
            // One pass for a burst, as Apply writes each of an umbrella's apps.
            if (!queued.compareAndSet(false, true)) return
            invokeLaterAtModalityOf(panel, { !scope.isActive }) {
                queued.set(false)
                // The table's listener takes a new SDK into the model only on a later EDT pass.
                sdksService.modelFor(project)
                followModel()
            }
        }
        project.messageBus.connect(scope).subscribe(FacetManager.FACETS_TOPIC, object : FacetManagerListener {
            override fun facetAdded(facet: Facet<*>) = follow(facet)

            override fun facetRemoved(facet: Facet<*>) = follow(facet)

            override fun facetConfigurationChanged(facet: Facet<*>) = follow(facet)
        })
    }

    /** The platform's field over the shared model's Elixir SDKs on [project]'s machine, with "None" always listed. */
    @Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
    private fun elixirField(): SdkComboBox {
        val visible = SdkEnvironment.visibleFor(project.getEelDescriptor())
        val model = SdkComboBoxModel.createSdkComboBoxModel(project, projectSdksModel, { it === Type.instance }) { sdk ->
            visible(sdk).also { if (!it) unlisted += sdk }
        }
        return SdkComboBox(model).apply { showNoneSdkItem() }
    }

    /**
     * [module]'s own entry as saved, with the SDK its name means: one renamed since, or one added on a sibling page and not
     * yet applied.
     */
    private fun savedEntry(): OwnSdk? {
        if (module.isDisposed) return opened
        val (own, sdk) = ReadAction.computeBlocking<Pair<OwnSdk, Sdk?>?, Throwable> {
            ElixirSdkLookup.ownSdk(module)?.let { it to ElixirSdkLookup.resolve(module).sdk }
        } ?: return null
        val sdks = projectSdksModel.projectSdks
        val key = if (sdk != null) sdk.takeIf(sdks::containsKey)
        else sdks.entries.firstOrNull { (key, copy) ->
            copy.sdkType === Type.instance && copy.name == own.name && !sdksService.inTable(key)
        }?.key
        return own.copy(sdk = key)
    }

    /** Selects [entry], or [opened] when the field no longer lists [entry]'s SDK. */
    private fun show(entry: OwnSdk?) {
        sdkField.reloadModel()
        val row = sdkField.model.listModel.findSdkItem(entry?.sdk)
        when {
            entry == null -> sdkField.selectedItem = sdkField.showNoneSdkItem()
            row != null -> sdkField.selectedItem = row
            entry == opened -> sdkField.selectedItem = sdkField.showInvalidSdkItem(entry.name)
            else -> show(opened)
        }
    }

    private fun selectionChanged() {
        // The platform's list keeps an invalid row once it has shown one, though the module's entry has changed since. The
        // combo tells of no selection made while it tells of another, so what it shows is read after this one.
        if (sdkField.selectedItem is SdkListItem.InvalidSdkItem) show(opened)
        val picked = when (val item = sdkField.selectedItem) {
            is SdkListItem.SdkItem -> OwnSdk(item.sdk.name, projectSdksModel.findSdk(item.sdk))
            is SdkListItem.InvalidSdkItem -> opened
            else -> null
        }
        if (!sameSdk(picked, shown)) previous = shown
        shown = picked
        updateStatusLabel()
        updateUmbrellaPanel()
    }

    /**
     * Opens the page of [added], the shared model's key of the SDK the field's pick made, over the field once that pick is
     * done. The field holds the SDK its OK saves, and goes back to what it showed before the pick on its Cancel. When the
     * pick was changed or this panel closed first, or the SDK is [unlisted], no page opens. An SDK not saved leaves the
     * shared model.
     */
    private fun openAdded(added: Sdk) {
        val before = previous
        val edited = !sameSdk(before, opened)
        val scope = scope
        ApplicationManager.getApplication().invokeLater({
            if (scope.isActive && shown?.sdk === added) {
                if (SdkPageInDialog.getInstance().editInSdkDialog(project, added, sdkField, made = true)) return@invokeLater
                show(if (edited) before else opened)
            }
            if (!sdksService.inTable(added)) sdksService.takeOut(listOfNotNull(projectSdksModel.projectSdks[added]))
        }, ModalityState.stateForComponent(sdkField))
    }

    /**
     * The shared model or the module's entry changed: the field lists the model's SDKs again and keeps the user's pick,
     * while the model has it.
     */
    private fun followModel() {
        val edited = isModified
        opened = savedEntry()
        show(if (edited) shown else opened)
    }

    /**
     * A "Configure from <tool manager>" button, present only when the tool manager (e.g. mise) has
     * an installed Elixir version assigned to **this** module.
     */
    private fun createToolManagerButton(): JButton? {
        val versions = toolManagerOffers(project)[module.name] ?: return null

        return JButton("Configure from ${versions.toolManagerName}").apply {
            addActionListener {
                // The job writes the module's SDK, so no other pick is taken until it ends.
                reset()
                sdkField.isEnabled = false
                isEnabled = false
                val job = ToolManagerSdkCheckerService.getInstance(project).configure(listOf(PinsTarget.OfModule(module, versions, apps)), this)
                val modality = ModalityState.stateForComponent(this)
                scope.launch {
                    job.join()
                    // Selecting in the combo reads the SDK model under a lock that `Dispatchers.UI` lacks.
                    @Suppress("ObsoleteDispatchersEdt")
                    withContext(Dispatchers.EDT + modality.asContextElement()) {
                        isEnabled = true
                        sdkField.isEnabled = true
                        // The table's listener takes a new SDK into the model only on a later EDT pass.
                        sdksService.modelFor(project)
                        reset()
                    }
                }
            }
        }
    }

    /** Each of [apps] split from [module]. */
    private fun splits(): Map<Module, ElixirSdkAssignment.Entry> =
        ReadAction.computeBlocking<Map<Module, ElixirSdkAssignment.Entry>, Throwable> {
            ElixirSdkAssignment.splitsIn(apps.associateWith { module })
        }

    private fun updateUmbrellaPanel() {
        if (umbrellaApps.isEmpty() || module.isDisposed) return
        val button = "Apply".takeIf { isModified && selected?.let { it === runnable } == true }
        umbrellaPanel.removeAll()
        umbrellaLines(module, apps, splits(), button).forEach { umbrellaPanel.add(umbrellaLabel(it)) }
        umbrellaPanel.revalidate()
        umbrellaPanel.repaint()
    }

    /** Off the EDT: classifying takes a read action to resolve the paired Erlang SDK, which a writer can hold up. */
    private fun updateStatusLabel() {
        val row = sdkField.selectedItem
        val entry = shown
        val elixir = selected
        // This dialog's model, so an Erlang SDK added on a sibling page and not yet applied is found.
        val sdkModel = CapturedSdkModel(projectSdksModel, projectSdksModel.sdks)
        // Without this the UI dispatcher falls back to `NON_MODAL`, which queues behind the modal Settings dialog, so
        // the label would only be set once the dialog showing it had closed.
        val modality = ModalityState.current().asContextElement()

        scope.launch {
            // A slower result for an earlier pick must not overwrite a later one.
            fun stillPicked() = sdkField.selectedItem == row

            val homes = elixir?.let { readAction { pairingHomes(it, sdkModel) } }.orEmpty()
            // Before the read they guard, so a home changed during it redraws again.
            withContext(Dispatchers.UI + modality) {
                if (stillPicked()) selectedHomes = homes
            }
            val status = readAction {
                // The module's own entry, whose SDK the table may still have, such as one on another machine.
                if (entry != null && elixir == null && !module.isDisposed) ModuleSdkStatus.of(SdkConditions.of(module))
                else ModuleSdkStatus.of(elixir, sdkModel)
            }

            // The umbrella's lines read the project model under a lock that `Dispatchers.UI` lacks.
            @Suppress("ObsoleteDispatchersEdt")
            withContext(Dispatchers.EDT + modality) {
                if (!stillPicked()) return@withContext
                statusLabel.text = "<html>${status.summaryHtml()}</html>"
                runnable = selected.takeIf { status is ModuleSdkStatus.Ready }
                updateUmbrellaPanel()
            }
        }
    }

    override fun isModified(): Boolean = !module.isDisposed && !sameSdk(shown, opened)

    private fun sameSdk(one: OwnSdk?, other: OwnSdk?): Boolean = (one == null) == (other == null) && one?.sdk === other?.sdk

    /** Why the SDK of an umbrella can't be cleared: an app split from it has one of its own to lose. Null when it can. */
    internal fun clearingRefusal(): String? {
        val losing = ReadAction.computeBlocking<List<Module>, Throwable> { splits().keys.filter { ElixirSdkLookup.resolve(it).sdk != null } }
        return noSdkToGive(losing, given = selected != null)
    }

    /** Settings applies every panel shown, changed or not, so an unchanged one writes nothing. */
    override fun apply() {
        if (!isModified) return
        applySdk(selected)
        opened = shown
        updateUmbrellaPanel()
    }

    override fun reset() {
        if (rootPanel == null) return
        opened = savedEntry()
        show(opened)
    }

    override fun disposeUIResources() {
        scope.cancel()
        if (rootPanel == null) return
        // Otherwise a later [createComponent] hands back a panel whose scope is cancelled and never updates.
        rootPanel = null
        // The shared model outlives Settings, and would hold every panel ever opened.
        projectSdksModel.removeListener(sdkModelListener)
        sdksService.removeModelListener(follow)
    }
}
