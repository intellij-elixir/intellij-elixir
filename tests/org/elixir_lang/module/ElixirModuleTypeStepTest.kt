package org.elixir_lang.module

import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.SdkRowsStep
import org.elixir_lang.sdk.choice.assertSavedNothing
import org.elixir_lang.sdk.choice.assertSavedOnce
import org.elixir_lang.sdk.choice.moduleRow
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.pickAndNext
import org.elixir_lang.sdk.choice.picking
import org.elixir_lang.sdk.choice.sdkRows
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.takeTheEntry
import org.elixir_lang.sdk.choice.waitForEntry
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.trust.untrusted
import javax.swing.JComponent

/** The Elixir module type's wizard step and settings step, as File > New and Project Structure's New Module build them. */
class ElixirModuleTypeStepTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()
    private val builder = ElixirModuleBuilder()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheStepShowsARowForTheNewModule() {
        val open = step(project, DefaultModulesProvider.createForProject(project)).apply { updateStep() }
        val new = step(null, ModulesProvider.EMPTY_MODULES_PROVIDER).apply { updateStep() }

        assertEquals(listOf("New module"), open.sdkRows.rows.map { it.name })
        assertEquals(listOf("Project SDK", "New module"), new.sdkRows.rows.map { it.name })
    }

    fun testTheStepSetsTheBuildersElixirSdk() {
        val elixir = pairedForNext("Module Elixir", "Module Erlang", testRootDisposable)
        val step = step(project, DefaultModulesProvider.createForProject(project))

        step.pickAndNext(elixir.name)

        assertSame(elixir, builder.plannedSdks?.sdk)
    }

    fun testInProjectStructureOkSavesTheToolManagerAndItsEnvironmentOnce() {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val heard = tookTheEntryInProjectStructure(model)

        WriteAction.run<Throwable> { model.commit() }

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureCancelSavesNeither() {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val heard = tookTheEntryInProjectStructure(model)

        WriteAction.run<Throwable> { model.dispose() }

        assertSavedNothing(heard)
    }

    fun testUnderTheProjectsOwnModulesTheEntrysToolManagerReachesTheBuilder() {
        toolManager.pinsTheOffer()
        val step = step(project, DefaultModulesProvider.createForProject(project))

        step.takeTheEntry()

        assertEquals(toolManager.name, builder.plannedSdks?.optIns?.manager)
    }

    fun testInANewProjectTheEntrysSdkAndToolManagerAreWrittenAtCommit() {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, install("27", "27.3.4"))
        step(null, ModulesProvider.EMPTY_MODULES_PROVIDER).takeTheEntry()

        val module = commit()

        val made = elixirSdksAt(elixirHome).single()
        assertSame(made, ProjectRootManager.getInstance(project).projectSdk)
        assertTrue("the module inherits it", ModuleRootManager.getInstance(module).isSdkInherited)
        assertTrue(ToolManagerSettings.getInstance(project).isChosen(toolManager))
    }

    fun testInANewProjectAtAnUntrustedLocationThePinsAreListed() {
        toolManager.pinsTheOffer()
        val location = FileUtil.createTempDirectory("moduleType", null)
        val step = step(null, ModulesProvider.EMPTY_MODULES_PROVIDER, location.path)

        untrusted(location.toPath()) {
            step.updateStep()

            waitForEntry(step.moduleRow)
        }
    }

    fun testInProjectStructuresModelThePickIsTheModuleSdkOnceThatModelCommits() {
        val elixir = pairedForNext("Module Elixir", "Module Erlang", testRootDisposable)
        builder.plannedSdks = picking(elixir)
        val model = ModuleManager.getInstance(project).getModifiableModel()

        val module = commit(model)
        WriteAction.run<Throwable> { model.commit() }

        assertSame(elixir, ModuleRootManager.getInstance(module).sdk)
    }

    fun testTheSettingsStepAsksForNoSdkAndAddsNoSourceFolder() {
        val added = mutableListOf<JComponent>()
        val settingsStep = object : SettingsStep {
            override fun getContext() = WizardContext(project, Disposer.newDisposable(testRootDisposable))
            override fun addSettingsField(label: String, field: JComponent) { added += field }
            override fun addSettingsComponent(component: JComponent) { added += component }
            override fun addExpertPanel(panel: JComponent) { added += panel }
            override fun addExpertField(label: String, field: JComponent) { added += field }
        }

        builder.modifySettingsStep(settingsStep).updateDataModel()

        assertEquals(emptyList<JComponent>(), added)
        assertEquals(emptyList<Any>(), builder.sourcePaths)
    }

    /** The module type's one wizard step, in a wizard for [project] under [modulesProvider], over a new directory. */
    private fun step(
        project: Project?,
        modulesProvider: ModulesProvider,
        location: String = FileUtil.createTempDirectory("moduleType", null).path,
    ): SdkRowsStep {
        val context = WizardContext(project, Disposer.newDisposable(testRootDisposable))
        context.setProjectFileDirectory(location)
        context.modulesProvider = modulesProvider
        return ElixirModuleType.getInstance().createWizardSteps(context, builder, modulesProvider).single() as SdkRowsStep
    }

    /**
     * The changes of the tool manager's settings heard since, in Project Structure's New Module over [model], its
     * entry was taken with its environment and the module made in the model.
     */
    private fun tookTheEntryInProjectStructure(model: ModifiableModuleModel): List<*> {
        toolManager.pinsTheOffer()
        val heard = settingsChanges(project, testRootDisposable) {}
        step(project, ModulesProvider.EMPTY_MODULES_PROVIDER).takeTheEntry(environment = true)
        commit(model)
        assertSavedNothing(heard)
        return heard
    }

    /** Commits the builder's module into [model], or into the project's own when null. */
    private fun commit(model: ModifiableModuleModel? = null): Module {
        val directory = FileUtil.createTempDirectory("built", null).path
        builder.name = "built"
        builder.moduleFilePath = "$directory/built.iml"
        builder.contentEntryPath = directory
        return builder.commit(project, model, DefaultModulesProvider.createForProject(project))!!.single()
    }
}
