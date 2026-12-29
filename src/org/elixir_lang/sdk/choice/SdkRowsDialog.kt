package org.elixir_lang.sdk.choice

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import org.elixir_lang.isElixirModule
import org.elixir_lang.sdk.ProcessOutput.isSmallIde
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.trust.ProcessStart
import org.jetbrains.annotations.VisibleForTesting
import java.awt.Component
import javax.swing.JComponent

/**
 * The chooser of the Elixir SDKs of [project], on [machine], asking with [SdkRows]: a row for each of its Elixir modules
 * and each of [modules], an umbrella's apps under its root's, [focus]'s first, the rest by name. OK answers the rows that
 * differ from what they opened on, a held entry's among them. With [pinsFirst], the rows of [modules] open on
 * their tool manager's entry, also over an SDK of their own.
 */
@Suppress("UnstableApiUsage") // EelDescriptor is the platform's only name for an environment.
class SdkRowsDialog(
    private val project: Project,
    machine: EelDescriptor,
    parent: Component?,
    modules: List<Module>,
    focus: Module?,
    pinsFirst: Boolean = false,
) : DialogWrapper(project, parent, true, IdeModalityType.IDE) {
    /** The modules with a row or an umbrella's: each Elixir module, each asked for, and the banner's. */
    private val rowModules = ModuleManager.getInstance(project).modules.filter { it.isElixirModule() || it in modules || it == focus }

    /**
     * Each umbrella app among [rowModules] that [ElixirSdkAssignment.takesRootEntry], to its root, which has the row the
     * app's pick is made in, the apps by name.
     */
    private val roots: Map<Module, Module> = rootsUnderProgress(parent)

    /** The module whose row the focused module's pick is made in. */
    private val focusRowModule: Module? = focus?.let { roots[it] ?: it }

    internal val sdkRows = SdkRows(
        project,
        target = machine,
        projectSdk = if (isSmallIde) null else ProjectSdkRow(projectSdkName()),
        umbrellaRows(),
        startOf = { ProcessStart.InProject(project) },
        handsOverOptIns = true,
        disposable,
    )

    internal var answer: SdkRowsAnswer? = null
        private set

    init {
        title = "Choose Elixir SDK"
        if (pinsFirst) for (module in modules) rowOf(roots[module] ?: module)?.pinsFirst = true
        init()
    }

    /** [roots], read from each `mix.exs` off the EDT under modal progress over [parent], else the project. */
    private fun rootsUnderProgress(parent: Component?): Map<Module, Module> {
        // An app and its root are two modules, so one module reads no `mix.exs`.
        if (rowModules.size < 2) return emptyMap()
        val owner = parent?.let(ModalTaskOwner::component) ?: ModalTaskOwner.project(project)
        return runWithModalProgressBlocking(owner, "Reading Mix projects") {
            readAction {
                ElixirSdkAssignment.appRoots(rowModules)
                    .toList().sortedWith(byName { (app, _) -> app.name }).toMap()
            }
        }
    }

    /** The modules with a row, those of [rowModules] that are no app in [roots], each with its apps. */
    private fun umbrellaRows(): List<RowModule> {
        val splits = ReadAction.computeBlocking<Map<Module, ElixirSdkAssignment.Entry>, Throwable> {
            ElixirSdkAssignment.splitsIn(roots)
        }
        val appsByRoot = roots.keys.groupBy(roots::getValue)
        return rowModules
            .filter { it !in roots }
            .sortedWith(compareBy<Module> { it != focusRowModule }.then(byName { it.name }))
            .map { module ->
                val apps = appsByRoot[module].orEmpty()
                RowModule(module, apps, splits.filterKeys(apps::contains))
            }
    }

    /** The project SDK's name now: the stored one's, or the one it was renamed to since. */
    private fun projectSdkName(): String? = ReadAction.computeBlocking<String?, Throwable> {
        ElixirSdkLookup.resolve(project).sdk?.name ?: ProjectRootManager.getInstance(project).projectSdkName
    }

    override fun createCenterPanel(): JComponent = sdkRows.rowsPanel

    /** The row whose pick reaches [module], which has a row of its own: the Project SDK row when [module] takes only its SDK. */
    private fun rowOf(module: Module?): SdkRows.Row? =
        sdkRows.moduleRows.find { it.module == module }?.let { row -> row.takeUnless { it.facetOnly } ?: sdkRows.projectRow }

    /** The row whose pick reaches the focused module, else the first module row with a pick of its own, else the Project SDK row. */
    override fun getPreferredFocusedComponent(): JComponent? =
        (rowOf(focusRowModule) ?: sdkRows.moduleRows.firstOrNull { !it.facetOnly } ?: sdkRows.projectRow)?.combo

    // A Kotlin UI DSL panel turns continuous validation off, and postponed validation would start only at the first OK.
    override fun continuousValidation(): Boolean = true

    override fun postponeValidation(): Boolean = false

    @VisibleForTesting
    public override fun doValidateAll(): List<ValidationInfo> = sdkRows.check()

    /** Clicks OK, as the user does. */
    @VisibleForTesting
    internal fun clickOk() = okAction.actionPerformed(null)

    /** Shows the chooser and answers what OK picked, or null on Cancel. */
    internal fun showAndAnswer(): SdkRowsAnswer? = if (showAndGet()) answer else null

    override fun doOKAction() {
        answer = sdkRows.answer()
        super.doOKAction()
    }
}
