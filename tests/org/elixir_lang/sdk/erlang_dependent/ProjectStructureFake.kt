package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.testFramework.replaceService
import com.intellij.ui.treeStructure.Tree
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.SdkList
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.sdkListIn
import java.awt.Component
import javax.swing.JComponent

/**
 * A Project Structure on [onProject] over every model, as no bare `ProjectSdksModel` otherwise is, or none when null, whose
 * SDK list holds each SDK editor's Name, which reaches the copy only when the editor applies, and records the SDKs the list
 * is moved to. With a [tree], its nodes' editors hold the Names of the SDKs they edit.
 */
internal class ProjectStructureFake(private val onProject: Project?) : SdkPageInDialog, SdkList {
    val selectedInList = mutableListOf<Sdk>()
    private val names = mutableMapOf<Sdk, String>()

    /** Each name the page wrote, in order. */
    val renames = mutableListOf<String>()

    /** The tree [treeOf] answers for every model, as Project Structure's while its UI is up. */
    var tree: Tree? = null

    override fun projectOf(sdkModel: SdkModel): Project? = onProject

    override fun treeOf(sdkModel: SdkModel): Tree? = tree

    override fun editInSdkDialog(project: Project, sdk: Sdk, parent: Component, made: Boolean): Boolean = false

    /** The list a dialog shows [page] beside, as the real one finds it, else this one. */
    override fun listOf(page: JComponent, sdk: Sdk): SdkList = super.listOf(page, sdk) ?: this

    private fun inTree(sdk: Sdk): SdkList? = tree?.let { sdkListIn(it, sdk) }

    override fun nameOf(sdk: Sdk): String = inTree(sdk)?.nameOf(sdk) ?: names[sdk] ?: sdk.name

    override fun rename(sdk: Sdk, name: String) {
        type(sdk, name)
        renames += name
    }

    override fun select(sdk: Sdk) {
        selectedInList += sdk
    }

    override fun resetEditor(sdk: Sdk) {
        inTree(sdk)?.resetEditor(sdk)
    }

    /** [name] typed into [sdk]'s Name field. */
    fun type(sdk: Sdk, name: String) {
        inTree(sdk)?.rename(sdk, name) ?: names.set(sdk, name)
    }

    /** [SdkFixtures.projectStructureEditors] over [project], disposed with [parent], their editors in [tree]. */
    fun openEditors(project: Project, parent: Disposable): SdkFixtures.ProjectStructureEditors =
        SdkFixtures.projectStructureEditors(project, parent).also { tree = SdkFixtures.editorTree(it.editors) }

    companion object {
        /** The fake, in place of the application's [SdkPageInDialog] until [parentDisposable] is disposed. */
        fun install(project: Project?, parentDisposable: Disposable): ProjectStructureFake =
            ProjectStructureFake(project).also {
                ApplicationManager.getApplication().replaceService(SdkPageInDialog::class.java, it, parentDisposable)
            }
    }
}
