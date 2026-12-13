package org.elixir_lang.sdk.elixir

import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.util.Disposer
import com.intellij.ui.navigation.Place
import com.intellij.util.ui.UIUtil
import java.awt.Component
import java.awt.Dialog
import java.awt.Window
import java.util.concurrent.atomic.AtomicReference

/**
 * Moves Project Structure to a new SDK's page once it is added in the Project page's or a module's SDK field, which give the
 * plugin no callback of their own.
 */
@Service(Service.Level.PROJECT)
internal class ProjectStructureJump(private val project: Project) : Disposable {
    /** Armed from a pooled thread and ended on the EDT; a path set-up with no add after it leaves its arm until the next. */
    private val current = AtomicReference<Disposable?>()

    /** Once [sdk], being set up over [structure]'s model, is added there, jumps to its page if it was added in a field. */
    fun arm(structure: ProjectStructureConfigurable, sdk: Sdk) {
        val arm = Disposer.newDisposable("Project Structure jump to ${sdk.name}")
        Disposer.register(this, arm)
        current.getAndSet(arm)?.let(Disposer::dispose)
        val model = structure.projectJdksModel
        model.addListener(object : SdkModel.Listener {
            override fun sdkAdded(added: Sdk) {
                if (model.findSdk(added) !== sdk || !current.compareAndSet(arm, null)) return
                Disposer.dispose(arm)
                if (!addedInAField(structure)) return
                ApplicationManager.getApplication().invokeLater(
                    { if (structure.isUiInitialized) showPage(structure, added) },
                    ModalityState.current(),
                    project.disposed,
                )
            }
        }, arm)
    }

    /**
     * Whether an SDK added now was added in Project Structure's Project or Module SDK field: its UI is up on one of those pages,
     * and it is in the innermost modal dialog, not under a dialog such as a facet's SDK dialog over Modules.
     */
    private fun addedInAField(structure: ProjectStructureConfigurable): Boolean {
        if (!structure.isUiInitialized) return false
        val page = Place().also(structure::queryPlace).getPath(ProjectStructureConfigurable.CATEGORY)
        if (page !== structure.projectConfig && page !== structure.modulesConfig) return false
        val dialog = InnermostModalDialog.getInstance().find() ?: return false
        return UIUtil.uiTraverser(dialog).any {
            ProjectStructureConfigurable.KEY.getData(DataManager.getInstance().getDataContext(it)) === structure
        }
    }

    override fun dispose() {}

    companion object {
        fun getInstance(project: Project): ProjectStructureJump = project.service()

        /** Project Structure on SDKs, at [sdk]'s page. */
        fun showPage(structure: ProjectStructureConfigurable, sdk: Sdk) {
            structure.select(sdk, true)
        }
    }
}

/** The innermost showing modal dialog: the one with the most owners above it. */
internal open class InnermostModalDialog {
    open fun find(): Component? =
        Window.getWindows()
            .filterIsInstance<Dialog>()
            .filter { it.isShowing && it.isModal }
            .maxByOrNull { dialog -> generateSequence(dialog.owner) { it.owner }.count() }

    companion object {
        fun getInstance(): InnermostModalDialog =
            ApplicationManager.getApplication().getService(InnermostModalDialog::class.java)
    }
}
