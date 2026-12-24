package org.elixir_lang.facet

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
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.UnnamedConfigurable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.facet.sdk.ComboBox
import org.elixir_lang.facet.sdk.Model
import org.elixir_lang.sdk.choice.noSdkToGive
import org.elixir_lang.sdk.choice.pairingHomes
import org.elixir_lang.sdk.choice.umbrellaLabel
import org.elixir_lang.sdk.choice.umbrellaLines
import org.elixir_lang.sdk.condition.toolManagerOffers
import org.elixir_lang.sdk.condition.touchesAHome
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ModuleSdkStatus
import org.elixir_lang.sdk.elixir.summaryHtml
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.util.ElixirCoroutineService
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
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

/** [module]'s Elixir SDK, which its umbrella [apps] take too. */
abstract class Configurable(val module: Module, private val apps: List<Module> = emptyList()) : UnnamedConfigurable {
    abstract fun initSdk(): Sdk?
    abstract fun applySdk(sdk: Sdk?)
    private val project get() = module.project

    private var scope = newScope()

    private fun newScope() =
        module.project.service<ElixirCoroutineService>().supervisedChildScope("ElixirFacetSdk")
    private val sdksService by lazy { SdksService.getInstance()!! }
    private val projectSdksModel by lazy { sdksService.modelFor(project) }
    var sdk: Sdk? = null
    private var rootPanel: DialogPanel? = null
    private lateinit var sdkComboBox: ComboBox

    /** Live status line under the selector, mirroring the status-bar widget's per-module state. */
    private lateinit var statusLabel: JBLabel

    /** The [umbrellaLines] of [module] as last read. */
    private val umbrellaPanel = JPanel(VerticalLayout(0))

    /**
     * The SDK [reset] or [apply] left selected; another selection is the user's change. The module's own SDK doesn't tell,
     * because an SDKs page can remove it while this panel is open.
     */
    private var unchanged: Sdk? = null

    /** The selected SDK's [pairingHomes] at the latest status read. Set on the EDT. */
    @Volatile
    private var selectedHomes: Set<String> = emptySet()

    override fun createComponent(): JComponent {
        rootPanel?.let { return it }

        // A panel rebuilt after [disposeUIResources] needs a live scope. The old one is cancelled, not just replaced,
        // because as a child of the project's scope it would otherwise outlive the dialog.
        scope.cancel()
        scope = newScope()
        sdkComboBox = ComboBox(project)
        statusLabel = JBLabel()
        val toolManagerButton = createToolManagerButton()

        val dialogPanel = panel {
            row("Elixir SDK:") {
                cell(sdkComboBox)
                toolManagerButton?.let { cell(it) }
            }
            if (apps.isNotEmpty()) row("") { cell(umbrellaPanel) }
            row { cell(statusLabel) }
        }
        rootPanel = dialogPanel

        sdkComboBox.addActionListener {
            updateStatusLabel()
            updateUmbrellaPanel()
        }
        updateStatusLabel()
        updateUmbrellaPanel()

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

        return dialogPanel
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
                sdkComboBox.isEnabled = false
                isEnabled = false
                val job = ToolManagerSdkCheckerService.getInstance(project).configure(listOf(PinsTarget.OfModule(module, versions, apps)), this)
                val modality = ModalityState.stateForComponent(this)
                scope.launch {
                    job.join()
                    // Selecting in the combo reads the SDK model under a lock that `Dispatchers.UI` lacks.
                    @Suppress("ObsoleteDispatchersEdt")
                    withContext(Dispatchers.EDT + modality.asContextElement()) {
                        isEnabled = true
                        sdkComboBox.isEnabled = true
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
        if (apps.isEmpty()) return
        val button = "Apply".takeIf { isModified && sdkComboBox.selectedItem != null }
        umbrellaPanel.removeAll()
        umbrellaLines(module, apps, splits(), button).forEach { umbrellaPanel.add(umbrellaLabel(it)) }
        umbrellaPanel.revalidate()
        umbrellaPanel.repaint()
    }

    /** Off the EDT: classifying takes a read action to resolve the paired Erlang SDK, which a writer can hold up. */
    private fun updateStatusLabel() {
        if (!::statusLabel.isInitialized) return
        val selected = sdkComboBox.selectedItem as? Sdk
        // This dialog's model, so an Erlang SDK added on a sibling page and not yet applied is found.
        val sdkModel = CapturedSdkModel(projectSdksModel, projectSdksModel.sdks)
        // Without this the UI dispatcher falls back to `NON_MODAL`, which queues behind the modal Settings dialog, so
        // the label would only be set once the dialog showing it had closed.
        val modality = ModalityState.current().asContextElement()

        scope.launch {
            // A slower result for an earlier pick must not overwrite a later one.
            fun stillPicked() = sdkComboBox.selectedItem as? Sdk === selected

            val homes = selected?.let { elixir -> readAction { pairingHomes(elixir, sdkModel) } }.orEmpty()
            // Before the read they guard, so a home changed during it redraws again.
            withContext(Dispatchers.UI + modality) {
                if (stillPicked()) selectedHomes = homes
            }
            val summary = "<html>${readAction { ModuleSdkStatus.of(selected, sdkModel) }.summaryHtml()}</html>"

            withContext(Dispatchers.UI + modality) {
                if (stillPicked()) statusLabel.text = summary
            }
        }
    }

    override fun isModified(): Boolean = ::sdkComboBox.isInitialized && sdkComboBox.selectedItem !== unchanged

    /** Settings applies every panel shown, changed or not, so an unchanged one writes nothing. */
    override fun apply() {
        if (!isModified) return
        val selected = sdkComboBox.selectedItem as Sdk?
        noSdkToGive(splits().keys, given = selected != null)?.let { throw ConfigurationException(it) }
        applySdk(selected)
        unchanged = selected
        updateUmbrellaPanel()
    }

    override fun reset() {
        if (::sdkComboBox.isInitialized) {
            val name = initSdk()?.name
            // One the combo lists, since it ignores any other and would keep its earlier selection.
            unchanged = (0 until sdkComboBox.itemCount).map(sdkComboBox::getItemAt).firstOrNull { it?.name == name }
            sdkComboBox.selectedItem = unchanged
            updateStatusLabel()
            updateUmbrellaPanel()
        }
    }

    override fun disposeUIResources() {
        scope.cancel()
        // Otherwise a later [createComponent] hands back a panel whose scope is cancelled and never updates.
        rootPanel = null
        // The combo's Model subscribes to the application-lifetime ProjectSdksModel; unsubscribe
        // so listeners don't accumulate across Settings opens (one Model is created per module per
        // Settings open). ModuleAwareProjectConfigurable.disposeUIResources() propagates here for
        // every instantiated per-module configurable.
        if (::sdkComboBox.isInitialized) {
            (sdkComboBox.model as? Model)?.detach()
        }
    }
}
