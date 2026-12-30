package org.elixir_lang.mix.project._import

import com.intellij.ide.util.ElementsChooser
import com.intellij.ide.util.projectWizard.ModuleWizardStep
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.UIUtil
import junit.framework.TestCase.assertTrue
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project._import.step.Root
import org.elixir_lang.mix.project._import.step.SelectOtpApps
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.sdk.choice.SdkRowsStep
import org.elixir_lang.sdk.choice.sdkRows
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JTable

/** The Mix import's pages in [context], as `Provider` makes them over [builder]. */
internal fun importPages(context: WizardContext, builder: Builder): List<ModuleWizardStep> =
    object : Provider() {
        override fun doGetBuilder() = builder
    }.createSteps(context).toList()

/**
 * The Mix import's wizard over the folder [chosen], in [project], or making one when null, driven as the platform drives
 * it. The wizard works in [directory], which from Import Module is the open project's own folder.
 */
internal class ImportWizard(
    project: Project?,
    chosen: VirtualFile,
    disposable: Disposable,
    val builder: Builder = Builder(),
    directory: String = chosen.path,
) {
    private val context = WizardContext(project, Disposer.newDisposable(disposable)).apply { setProjectFileDirectory(Path.of(directory), true) }
    private val pages = importPages(context, builder)
    val root: Root = pages.filterIsInstance<Root>().single()
    val apps: SelectOtpApps = pages.filterIsInstance<SelectOtpApps>().single()
    val rows: SdkRowsStep = pages.filterIsInstance<SdkRowsStep>().single()

    init {
        builder.fileToImport = chosen.path
        context.projectBuilder = builder
    }

    /** Shows the root page and presses Next, which lists the apps found. */
    fun listApps(): ImportWizard = apply {
        root.updateStep()
        assertTrue("the root page goes on", root.validate())
        root.updateDataModel()
        apps.updateStep()
    }

    /** Lists the apps, ticks only [names], or leaves the ticks as they open when none is given, and shows the SDK rows. */
    fun showRows(vararg names: String): SdkRows {
        listApps()
        if (names.isNotEmpty()) tickOnly(*names)
        return leaveApps()
    }

    /** Presses Next on the found apps, which shows the SDK rows. */
    fun leaveApps(): SdkRows {
        assertTrue("the found apps go on, listed $listed, ticked $ticked, greyed $greyed", apps.validate())
        apps.onStepLeaving()
        rows.updateStep()
        return rows.sdkRows
    }

    /** The names of the apps listed. */
    val listed: List<String> get() = elements.map(OtpApp::name)

    /** The names of the apps ticked. */
    val ticked: List<String> get() = chooser.markedElements.map(OtpApp::name)

    /** The names of the apps whose tick can't be changed. */
    val greyed: List<String>
        get() {
            val table = UIUtil.findComponentOfType(chooser, JTable::class.java)!!
            return elements.filterIndexed { row, _ -> !table.model.isCellEditable(row, 0) }.map(OtpApp::name)
        }

    /** The names of the apps the builder was last given to import. */
    val selected: List<String> get() = builder.list.filter(builder::isMarked).map(OtpApp::name)

    /** The box "Open Project Structure after import". */
    val opensProjectStructure: JCheckBox get() = UIUtil.findComponentsOfType(apps.component, JCheckBox::class.java).single()

    fun tickOnly(vararg names: String) = elements.forEach { chooser.setElementMarked(it, it.name in names) }

    /** Presses Select All. */
    fun selectAll() = UIUtil.findComponentsOfType(apps.component, JButton::class.java).first().doClick()

    private val elements: List<OtpApp> get() = (0 until chooser.elementCount).map(chooser::getElementAt)

    @Suppress("UNCHECKED_CAST")
    private val chooser: ElementsChooser<OtpApp>
        get() = UIUtil.findComponentOfType(apps.component, ElementsChooser::class.java) as ElementsChooser<OtpApp>
}
