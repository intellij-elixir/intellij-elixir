package org.elixir_lang.status_bar_widget

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.ListPopup
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.impl.status.EditorBasedStatusBarPopup
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.elixir_lang.Icons
import org.elixir_lang.isElixirModule
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.elixir.ModuleSdkStatus
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.summaryHtml

private val LOG = logger<ElixirEditorBasedSdkWidget>()

/** The open file's module's Elixir SDK, with the SDK conditions' reason when its home is gone. It posts nothing. */
class ElixirEditorBasedSdkWidget(
    project: Project,
    scope: CoroutineScope,
) : EditorBasedStatusBarPopup(project, isWriteableFileRequired = false, scope = scope) {

    companion object {
        const val ID = "ElixirSdkStatus"
    }

    // Cached count of Elixir modules in the project.  Updated on rootsChanged (which is the
    // only event that can add/remove modules) so that getWidgetState() remains O(1) and does
    // not iterate all modules on every editor switch.  Initialised to -1 (unknown) so the
    // first getWidgetState() call computes it lazily; subsequent rootsChanged events refresh it.
    @Volatile
    private var cachedElixirModuleCount: Int = -1

    private val conditions = project.service<ProjectSdkConditions>()

    init {
        // The widget's own triggers fire before the service's debounced scan answers.
        val answers = scope.launch { conditions.latest.collect { update() } }
        // Stopped with this widget, not its scope, which outlives it.
        Disposer.register(this) { answers.cancel() }

        subscribeToChanges()
    }

    override fun ID(): String = ID

    // -------------------------------------------------------------------------
    // EditorBasedStatusBarPopup required overrides
    // -------------------------------------------------------------------------

    /**
     * Returns the widget state for the currently open file.
     *
     * This method is called by the platform inside a readAction on a background thread
     * (see EditorBasedStatusBarPopup.doUpdate). Do NOT nest another readAction here.
     */
    @RequiresBackgroundThread
    override fun getWidgetState(file: VirtualFile?): WidgetState {
        if (file == null) return WidgetState.HIDDEN
        val module = ModuleUtilCore.findModuleForFile(file, project)
            ?: return WidgetState.HIDDEN
        if (!module.isElixirModule()) return WidgetState.HIDDEN
        return buildModuleWidgetState(module)
    }

    override fun createPopup(context: DataContext): ListPopup {
        return JBPopupFactory.getInstance().createActionGroupPopup(
            "Elixir SDK",
            popupActions(),
            context,
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,
            false
        )
    }

    internal fun popupActions(): DefaultActionGroup = DefaultActionGroup().apply {
        val actionManager = ActionManager.getInstance()
        actionManager.getAction("Elixir.ChooseElixirSdk")?.let { add(it) }
        actionManager.getAction("Elixir.RefreshAllElixirSdks")?.let { add(it) }
        actionManager.getAction("Elixir.InstallMixDependencies")?.let { add(it) }
        add(Separator.getInstance())
        actionManager.getAction("Elixir.ReconfigureModuleSetup")?.let { add(it) }
    }

    override fun createInstance(project: Project): StatusBarWidget =
            ElixirEditorBasedSdkWidget(project, scope)

    /**
     * Subscribes from this class's own `init`, after every property the listeners read: `EditorBasedWidget`'s `init`
     * calls `registerCustomListeners` before the subclass's fields exist, so an event published meanwhile finds them null.
     */
    private fun subscribeToChanges() {
        // A rename can leave the service's answer equal, so `latest` doesn't emit, yet the widget shows the SDK's name.
        myConnection.subscribe(ProjectJdkTable.JDK_TABLE_TOPIC, object : ProjectJdkTable.Listener {
            override fun jdkNameChanged(jdk: Sdk, previousName: String) {
                if (jdk.sdkType is Type) update()
            }
        })

        // Module root changes - update the widget (platform debounces at 300ms).
        myConnection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) {
                cachedElixirModuleCount = -1  // invalidate; recomputed lazily in getWidgetState()
                update()
            }
        })
    }

    // -------------------------------------------------------------------------
    // Per-module widget state
    // -------------------------------------------------------------------------

    private fun buildModuleWidgetState(module: Module): WidgetState {
        LOG.trace("buildModuleWidgetState: ${module.name}")
        // The service's answer, else, before its first scan, the reader's.
        val status = ModuleSdkStatus.of(conditions.latest.value?.modules?.get(module.name) ?: SdkConditions.of(module))

        // Determine whether to show module name in tooltip (only in multi-module projects).
        // Uses the cached count (refreshed on rootsChanged) to keep getWidgetState() O(1).
        var count = cachedElixirModuleCount
        if (count < 0) {
            // First call before any rootsChanged - compute lazily and cache.
            count = ModuleManager.getInstance(project).modules.count { it.isElixirModule() }
            cachedElixirModuleCount = count
        }
        val moduleName = if (count > 1) module.name else null

        val toolTip = status.summaryHtml(moduleName)
        return when (status) {
            is ModuleSdkStatus.NoSdk ->
                WidgetState(toolTip, "No Elixir SDK", true)

            is ModuleSdkStatus.HomeGone ->
                WidgetState(toolTip, status.refusal.sdk, true).apply { icon = AllIcons.General.Warning }

            is ModuleSdkStatus.MissingErlang ->
                WidgetState(toolTip, "Elixir: SDK Error", true).apply { icon = AllIcons.General.Error }

            is ModuleSdkStatus.Ready ->
                WidgetState(toolTip, status.elixirSdk.name, true).apply { icon = Icons.LANGUAGE }
        }
    }
}
