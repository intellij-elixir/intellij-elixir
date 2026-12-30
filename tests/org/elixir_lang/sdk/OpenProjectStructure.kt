package org.elixir_lang.sdk

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ui.configuration.JdkComboBox
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.UIUtil
import org.elixir_lang.junit.HeavyTestCase
import java.awt.BorderLayout
import javax.swing.JPanel

/** [body] run while the test project's Project Structure is open, which is then closed as Cancel closes it. */
internal fun <T> HeavyTestCase.withProjectStructure(body: OpenedStructure.() -> T): T {
    val opening = Disposer.newDisposable(testRootDisposable, "Project Structure")
    val wizards = Disposer.newDisposable(opening, "wizards over Project Structure")
    HeadlessDataManager.fallbackToProductionDataManager(opening)
    val structure = ProjectStructureConfigurable.getInstance(project)
    val window = JPanel(BorderLayout())
    return try {
        structure.openIn(window)
        OpenedStructure(structure, window, wizards).body()
    } finally {
        Disposer.dispose(wizards)
        if (structure.isUiInitialized) structure.disposeUIResources()
        structure.projectJdksModel.reset(project)
        Disposer.dispose(opening)
    }
}

/** Opens this Project Structure in [window], as File | Project Structure... does. */
internal fun ProjectStructureConfigurable.openIn(window: JPanel) {
    window.add(createComponent()!!, BorderLayout.CENTER)
    reset()
    SdkFixtures.settle()
}

/** Goes to the Project page of this Project Structure, open in [window]; its SDK field. */
internal fun ProjectStructureConfigurable.projectField(window: JPanel): JdkComboBox {
    selectProjectGeneralSettings(false)
    SdkFixtures.settle()
    return UIUtil.uiTraverser(window).filter(JdkComboBox::class.java).single()!!
}

/** The roots of [module] in this Project Structure, applied or not. */
internal fun ProjectStructureConfigurable.pendingModel(module: Module): ModifiableRootModel =
    context.modulesConfigurator.getOrCreateModuleEditor(module).modifiableRootModelProxy

/** Makes [folder] the one content root of [module] in this Project Structure. */
internal fun ProjectStructureConfigurable.reroot(module: Module, folder: VirtualFile) = pendingModel(module).run {
    contentEntries.forEach(::removeContentEntry)
    addContentEntry(folder)
}

/** What a user changes in an open Project Structure, [structure], before Apply. The [wizards] opened over it close before it does. */
internal class OpenedStructure(val structure: ProjectStructureConfigurable, private val window: JPanel, val wizards: Disposable) {
    private val modules get() = structure.context.modulesConfigurator

    /** Adds the module [name] of the type [typeId], its file in [folder], rooted there unless it is [empty]. */
    fun add(name: String, typeId: String, folder: VirtualFile, empty: Boolean = false): Module =
        modules.moduleModel.newModule("${folder.path}/$name.iml", typeId).also { if (!empty) structure.pendingModel(it).addContentEntry(folder) }

    fun remove(module: Module) = modules.moduleModel.disposeModule(module)

    /** Picks [sdk] of the table, or of this dialog alone, in the Project page's SDK field. */
    fun pickProjectSdk(sdk: Sdk) {
        structure.projectField(window).selectedJdk = structure.projectJdksModel.projectSdks[sdk] ?: sdk
        SdkFixtures.settle()
    }
}
