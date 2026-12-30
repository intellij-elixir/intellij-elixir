package org.elixir_lang.sdk.choice

import com.intellij.ide.util.projectWizard.ModuleWizardStep
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.ComponentValidator
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.toNioPathOrNull
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.trust.ProcessStart
import java.awt.BorderLayout
import java.awt.event.ItemEvent
import java.nio.file.Path
import java.util.function.Consumer
import java.util.function.Supplier
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * A wizard step that asks for the Elixir SDKs of the modules [context]'s wizard will make, which [planned] names, with
 * [WizardSdkRows], working in [directory]. Next hands [onNext] what the rows give. The step writes nothing: the modules
 * don't exist yet, so whoever [onNext] hands the answer to writes it once they do.
 */
class SdkRowsStep @RequiresEdt internal constructor(
    private val context: WizardContext,
    private val onNext: Consumer<PlannedSdks>,
    private val directory: () -> String?,
    private val planned: () -> List<PlannedModule>,
    private val targets: (List<PlannedModule>) -> List<RowTarget> = { it },
    private val dialogSdks: () -> ProjectSdksModel? = { null },
) : ModuleWizardStep() {
    /** The step of a wizard that makes one module, where it creates it. */
    @RequiresEdt
    constructor(context: WizardContext, onNext: Consumer<PlannedSdks>) :
        this(
            context, onNext,
            directory = { wizardFolder(context, null) },
            // A later step names it.
            planned = { listOf(PlannedModule("New module", wizardFolder(context, null)?.toNioPathOrNull())) },
        )

    /** The step of a wizard that makes, in the existing [directory], the modules [modules] names by their folders. */
    @RequiresEdt
    constructor(
        context: WizardContext,
        onNext: Consumer<PlannedSdks>,
        directory: Supplier<String?>,
        modules: Supplier<Map<Path, String>>,
    ) : this(
        context, onNext,
        directory = directory::get,
        planned = { plannedAt(modules.get()) },
    )

    private val panel = JPanel(BorderLayout())

    /** The rows shown, those of the modules planned when the step was last shown. */
    internal lateinit var rows: WizardSdkRows
        private set

    /** What [rows] go with, null until the step is first shown. */
    private var rowsDisposable: Disposable? = null

    /** The names and folders of the modules planned when [rows] were made. */
    private var shown = emptyList<Pair<String, Path?>>()

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent? = if (rowsDisposable == null) null else rows.sdkRows.rows.firstOrNull()?.combo
    override fun getIcon(): Icon? = context.stepIcon

    /**
     * An earlier step may have changed the folder or the modules found in it, and Project Structure's Import Module hands
     * the folder chosen to the builder only once the steps are built. The same modules keep their rows, and their picks.
     */
    override fun updateStep() {
        val planned = planned()
        if (rowsDisposable == null || planned.map { it.name to it.folder } != shown) {
            show(planned)
        } else {
            rows.follow(directory())
        }
    }

    private fun show(planned: List<PlannedModule>) {
        rowsDisposable?.let(Disposer::dispose)
        val disposable = Disposer.newDisposable(context.disposable, javaClass.simpleName).also { rowsDisposable = it }
        shown = planned.map { it.name to it.folder }
        rows = WizardSdkRows(context, directory(), targets(planned), disposable, dialogSdks())
        panel.removeAll()
        panel.add(rows.sdkRows.rowsPanel, BorderLayout.NORTH)
        panel.revalidate()
        panel.repaint()
    }

    /** With no Project SDK row and no module, the page would have no row. */
    override fun isStepVisible(): Boolean = context.isCreatingNewProject || planned().isNotEmpty()

    override fun validate(): Boolean = rows.refusals().isEmpty()

    override fun updateDataModel() = onNext.accept(rows.planned())

    override fun disposeUIResources() {
        rowsDisposable?.let(Disposer::dispose)
        super.disposeUIResources()
    }

    companion object {
        /** The step of a wizard that imports, from [directory], the Mix projects [modules] names by their folders: one row for each top-level one. */
        @JvmStatic
        @RequiresEdt
        fun forMixImport(
            context: WizardContext,
            onNext: Consumer<PlannedSdks>,
            directory: Supplier<String?>,
            modules: Supplier<Map<Path, String>>,
        ): SdkRowsStep = SdkRowsStep(
            context, onNext,
            directory = directory::get,
            planned = { plannedAt(modules.get()) },
            targets = { topLevelTargets(context.project, it) },
            dialogSdks = { context.project?.let(SdkPageInDialog.getInstance()::projectStructureOf)?.sdks },
        )

        private fun plannedAt(modules: Map<Path, String>): List<PlannedModule> =
            modules.map { (folder, name) -> PlannedModule(name, folder) }
    }
}

/**
 * The rows [context]'s wizard asks with, for [targets], over the table's Elixir SDKs that run where
 * [directory] is: a Project SDK row when the wizard makes the project, else none, the modules inheriting the open
 * project's Elixir SDK, as [InheritedSdk] reads it with [dialogSdks], if it has one that runs there. They go with [parent].
 */
internal class WizardSdkRows @RequiresEdt constructor(
    context: WizardContext,
    directory: String?,
    targets: List<RowTarget>,
    parent: Disposable,
    dialogSdks: ProjectSdksModel? = null,
) {
    val sdkRows = SdkRows(
        context.project ?: ProjectManager.getInstance().defaultProject,
        targetOf(directory),
        if (context.project == null) ProjectSdkRow() else InheritedSdk(dialogSdks),
        targets,
        startOf = { ProcessStart.of(context.project, it) },
        parent,
    )

    private val validators = sdkRows.rows.associateWith { ComponentValidator(parent).installOn(it.combo) }

    /** Whether the wizard was last refused, so the outlines follow what the user changes since. */
    private var outlined = false

    init {
        val alive = Disposer.newCheckedDisposable(parent)
        for (row in sdkRows.rows) {
            row.combo.addItemListener {
                // Later: the rows take the selection in too, as listeners of their own.
                if (it.stateChange == ItemEvent.SELECTED) {
                    invokeLaterAtModalityOf(sdkRows.rowsPanel, alive::isDisposed, ::outlineAgain)
                }
            }
        }
        sdkRows.followed = ::outlineAgain
        follow(directory)
    }

    private fun outlineAgain() {
        if (outlined) outline(check())
    }

    /**
     * Lists the Elixir SDKs that run in [directory], where the wizard works now, and opens Add...'s home chooser there,
     * with [folders] where the modules it makes go now, in their rows' order.
     */
    @RequiresEdt
    fun follow(directory: String?, folders: List<Path?> = sdkRows.plannedRows.map { it.folder }) {
        sdkRows.retarget(targetOf(directory), folders, directory)
        outlineAgain()
    }

    /** Calls the one module planned [name]. */
    @RequiresEdt
    fun rename(name: String) {
        sdkRows.moduleRows.single().rename(name)
        outlineAgain()
    }

    /**
     * Why the wizard may not go on, one reason per row, each outlined on it: the row holds no SDK or a refused one, or
     * the entry it held, made into an SDK now, made none the row takes. Empty when it may, a warning or not. An entry is
     * made only when [restPasses], which says whether the rest of the page lets the wizard go on.
     */
    @RequiresEdt
    fun refusals(restPasses: () -> Boolean = { true }): List<ValidationInfo> {
        sdkRows.forgetRefusedEntries()
        var infos = check()
        if (infos.all { it.okEnabled } && restPasses() && !sdkRows.makeEntries()) infos = check()
        val refused = infos.filterNot { it.okEnabled }
        outlined = refused.isNotEmpty()
        outline(infos)
        return refused
    }

    /** What the rows' own check says, and a refusal of each other row that holds nothing. */
    private fun check(): List<ValidationInfo> {
        val checked = sdkRows.check()
        return checked + sdkRows.rows.filter { it.holdsNothing && !checked.refuse(it) }.map { ValidationInfo(pickRefusal(), it.combo) }
    }

    private fun List<ValidationInfo>.refuse(row: SdkRows.Row): Boolean = any { !it.okEnabled && it.component === row.combo }

    private fun outline(infos: List<ValidationInfo>) {
        for ((row, validator) in validators) validator.updateInfo(infos.lastOrNull { it.component === row.combo })
    }

    /** What the rows give, once [refusals] has none. */
    @RequiresEdt
    fun planned(): PlannedSdks {
        val answer = sdkRows.answer()
        return PlannedSdks(answer.projectSdk, sdkRows.plannedPicks(), sdkRows.moduleRows.firstOrNull()?.given, answer.optIns, sdkRows.appFolders)
    }
}

private fun targetOf(directory: String?) = directory?.let { SdkEnvironment.eelDescriptor(it) }

/**
 * The folder [context]'s wizard works in: [imported], the folder its builder imports, when there is one, as Project
 * Structure's Import Module hands it only to the builder; else the wizard's project file directory.
 */
fun wizardFolder(context: WizardContext, imported: String?): String? =
    imported?.takeUnless(String::isBlank) ?: context.projectFileDirectory.takeUnless(String::isBlank)
