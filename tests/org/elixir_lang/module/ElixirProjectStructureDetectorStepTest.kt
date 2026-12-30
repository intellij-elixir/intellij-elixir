package org.elixir_lang.module

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetModel
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.util.projectWizard.importSources.DetectedProjectRoot
import com.intellij.ide.util.projectWizard.importSources.ProjectStructureDetector
import com.intellij.ide.util.projectWizard.importSources.impl.ProjectFromSourcesBuilderImpl
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.util.containers.MultiMap
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project._import.assertPhoenixIsALibraryOf
import org.elixir_lang.mix.project._import.mixAppUsingPhoenix
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FOLDER_ENTRY
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.SdkRowsStep
import org.elixir_lang.sdk.choice.assertSavedNothing
import org.elixir_lang.sdk.choice.assertSavedOnce
import org.elixir_lang.sdk.choice.moduleRow
import org.elixir_lang.sdk.choice.next
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.sdk.choice.pickAndNext
import org.elixir_lang.sdk.choice.sdkRows
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.takeTheEntry
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.choice.waitForEntry
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.trust.trustFolder
import org.elixir_lang.trust.untrusted
import org.elixir_lang.trust.withTrustCheck
import java.io.File
import java.nio.file.Path

/** "Create project from existing sources": the Elixir detector's step, and what committing the sources gives its modules. */
class ElixirProjectStructureDetectorStepTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()
    private val detector by lazy { ProjectStructureDetector.EP_NAME.findExtensionOrFail(ElixirProjectStructureDetector::class.java) }
    private lateinit var sources: File

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
        sources = FileUtil.createTempDirectory("sources", null).also { File(it, "hello.ex").writeText("defmodule Hello do\nend\n") }
    }

    override fun tearDown() = runAll(
        { MixSyncTestHelpers.awaitMixDepsSyncs(project) },
        { MixSyncTestHelpers.removeAllLibraries(project) },
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheDetectorShowsARowPerModuleItFound() {
        val (one, other) = listOf("one", "other").map(::root)

        val open = step(builder(project, DefaultModulesProvider.createForProject(project), roots = listOf(one, other))).apply { updateStep() }
        val new = step(builder(null, ModulesProvider.EMPTY_MODULES_PROVIDER, roots = listOf(one, other))).apply { updateStep() }

        assertEquals(listOf("one", "other"), open.sdkRows.rows.map { it.name })
        assertEquals(listOf("Project SDK", "one", "other"), new.sdkRows.rows.map { it.name })
    }

    fun testGoingBackToOtherRootsRebuildsTheDetectorsRows() {
        val (one, other) = listOf("one", "other").map(::root)
        val builder = builder(project, DefaultModulesProvider.createForProject(project), roots = listOf(one))
        val step = step(builder).apply { updateStep() }
        assertEquals(listOf("one"), step.sdkRows.rows.map { it.name })

        builder.found(listOf(one, other))
        step.updateStep()

        assertEquals(listOf("one", "other"), step.sdkRows.rows.map { it.name })
    }

    fun testEachModuleGetsItsRowsPick() {
        val sdks = listOf("Module A", "Module B").map { pairedForNext(it, "$it Erlang", testRootDisposable) }
        val roots = listOf("one", "other").map(::root)
        val builder = builder(project, DefaultModulesProvider.createForProject(project), roots = roots)
        val step = step(builder).apply { updateStep() }
        step.sdkRows.moduleRows.zip(sdks).forEach { (row, sdk) -> row.pick(sdk.name) }
        assertTrue(step.next())

        val modules = builder.commit(project, null, null).associateBy { it.name }

        assertEquals(sdks, listOf("one", "other").map { ModuleRootManager.getInstance(modules.getValue(it)).sdk })
    }

    fun testWithNoModuleFoundThePageShowsOnlyForTheProjectSdk() {
        fun shows(project: Project?) = step(builder(project, ModulesProvider.EMPTY_MODULES_PROVIDER, roots = emptyList())).isStepVisible

        assertFalse("in an open project", shows(project))
        assertTrue("in a new one", shows(null))
    }

    fun testThePickIsTheModuleSdkOfTheDetectorsModulesOnly() {
        val elixir = pairedForNext("Module Elixir", "Module Erlang", testRootDisposable)
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        step(builder).pickAndNext(elixir.name)

        val other = otherElixirModule()
        val projectSdk = ProjectRootManager.getInstance(project).projectSdk

        val detected = builder.commit(project, null, null).single()

        assertSame(elixir, ModuleRootManager.getInstance(detected).sdk)
        assertTrue("the other Elixir module still inherits", ModuleRootManager.getInstance(other).isSdkInherited)
        assertSame(projectSdk, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testInANewProjectTheEntryTurnsTheToolManagerOnOnceAfterTheModuleSdk() {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, install("27", "27.3.4"))
        val builder = builder(null, ModulesProvider.EMPTY_MODULES_PROVIDER)
        step(builder).takeTheEntry()
        val heard = settingsChanges(project, testRootDisposable) { detectedModules().map { ModuleRootManager.getInstance(it).sdk } }

        builder.commit(project, null, null)

        assertEquals(listOf(elixirSdksAt(elixirHome)), heard)
        assertEquals(toolManager.name, toolManagerState(project).chosen)
    }

    fun testInAnOpenProjectTheToolManagerAndItsEnvironmentAreSaved() {
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        val heard = tookTheEntry(builder)

        builder.commit(project, null, null)

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureOkSavesTheToolManagerAndItsEnvironmentOnce() {
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        val heard = tookTheEntry(builder)
        val model = ModuleManager.getInstance(project).getModifiableModel()
        builder.commit(project, model, modulesOf(model))
        assertSavedNothing(heard)

        WriteAction.run<Throwable> { model.commit() }

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureCancelSavesNeither() {
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        val heard = tookTheEntry(builder)
        val model = ModuleManager.getInstance(project).getModifiableModel()
        builder.commit(project, model, modulesOf(model))

        WriteAction.run<Throwable> { model.dispose() }

        assertSavedNothing(heard)
    }

    fun testAnImportInProjectStructureThatAddsNoModuleSavesNeither() {
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        otherElixirModule(builder.getProjectDescriptor(detector).modules.single().name)
        val heard = tookTheEntry(builder)
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val errors = mutableListOf<String>()
        TestDialogManager.setTestDialog({ errors += it; Messages.OK }, testRootDisposable)

        assertEmpty(builder.commit(project, model, modulesOf(model)))

        assertSize(1, errors)
        assertSavedNothing(heard)
        WriteAction.run<Throwable> { model.dispose() }
    }

    fun testTheMixAppsDependenciesBecomeItsLibraries() {
        val root = sourcesUsingPhoenix()
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        step(builder)

        val detected = builder.commit(project, null, null).single()

        assertPhoenixIsALibraryOf(project, detected, root)
    }

    fun testOnceAHandedModelCommitsTheMixAppsDependenciesBecomeItsLibraries() {
        val root = sourcesUsingPhoenix()
        val builder = builder(project, DefaultModulesProvider.createForProject(project))
        step(builder)
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val detected = builder.commit(project, model, modulesOf(model)).single()

        WriteAction.run<Throwable> { model.commit() }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertPhoenixIsALibraryOf(project, detected, root)
    }

    fun testOnImportModuleTheEntryIsForTheFolderChosen() {
        toolManager.pinsAnotherIn(sources.toPath())
        // Import Module's wizard works in the open project's folder, and hands the folder chosen to the builder.
        val open = FileUtil.createTempDirectory("open", null).path
        val step = step(builder(project, DefaultModulesProvider.createForProject(project), open))

        step.updateStep()

        waitForEntry(step.moduleRow, FOLDER_ENTRY)
    }

    fun testWithNoProjectOverUntrustedSourcesNoToolManagerIsAsked() = untrusted(sources.toPath()) {
        toolManager.pinsTheOffer()
        val step = step(builder(null, ModulesProvider.EMPTY_MODULES_PROVIDER))
        step.updateStep()
        SdkFixtures.waitUntil("the folder's check has ended") { step.moduleRow.check?.isCompleted == true }

        assertEquals(emptyList<Path>(), toolManager.asked)
    }

    fun testWithNoProjectOverUntrustedSourcesThePinsAreListed() = untrusted(sources.toPath()) {
        toolManager.pinsTheOffer()
        val step = step(builder(null, ModulesProvider.EMPTY_MODULES_PROVIDER))
        step.updateStep()

        waitForEntry(step.moduleRow)
    }

    fun testWithNoProjectOverTrustedSourcesThePinsAreListed() = withTrustCheck {
        toolManager.pinsTheOffer()
        trustFolder(sources.toPath())
        val step = step(builder(null, ModulesProvider.EMPTY_MODULES_PROVIDER))
        step.updateStep()

        waitForEntry(step.moduleRow)
    }

    /** The import of [sources] in a wizard for [project] under [modulesProvider], working in [directory], with the detector's [roots] found there. */
    private fun builder(
        project: Project?,
        modulesProvider: ModulesProvider,
        directory: String = sources.path,
        roots: List<File> = listOf(sources),
    ): ProjectFromSourcesBuilderImpl {
        val context = WizardContext(project, Disposer.newDisposable(testRootDisposable))
        context.setProjectFileDirectory(directory)
        return ProjectFromSourcesBuilderImpl(context, modulesProvider).apply {
            baseProjectPath = sources.path
            found(roots)
        }
    }

    /** Hands the detector [roots] as the ones it found and the user left ticked. */
    private fun ProjectFromSourcesBuilderImpl.found(roots: List<File>) =
        setupProjectStructure(MultiMap<ProjectStructureDetector, DetectedProjectRoot>().apply {
            for (root in roots) {
                putValue(detector, object : DetectedProjectRoot(root) {
                    override fun getRootTypeName() = "Elixir"
                })
            }
        })

    /** A folder [name] in the sources, holding an Elixir file. */
    private fun root(name: String): File =
        File(sources, name).also { it.mkdirs(); File(it, "$name.ex").writeText("defmodule Hello do\nend\n") }

    /** The sources made a Mix app declaring `phoenix`, which they have fetched and built; their folder. */
    private fun sourcesUsingPhoenix(): VirtualFile =
        writtenFolder(sources).also { mixAppUsingPhoenix(project, it, "hello") }

    /** The modules of [model], as Project Structure's modules configurator hands them to an import with that model. */
    private fun modulesOf(model: ModifiableModuleModel): ModulesProvider = object : ModulesProvider {
        override fun getModules(): Array<Module> = model.modules
        override fun getModule(name: String): Module? = model.findModuleByName(name)
        override fun getRootModel(module: Module): ModuleRootModel = ModuleRootManager.getInstance(module)
        override fun getFacetModel(module: Module): FacetModel = FacetManager.getInstance(module)
    }

    private fun step(builder: ProjectFromSourcesBuilderImpl): SdkRowsStep =
        detector.createWizardSteps(builder, builder.getProjectDescriptor(detector), null).single() as SdkRowsStep

    /** The changes of the tool manager's settings heard since its entry was taken with its environment in [builder]'s step. */
    private fun tookTheEntry(builder: ProjectFromSourcesBuilderImpl): List<*> {
        toolManager.pinsTheOffer()
        val heard = settingsChanges(project, testRootDisposable) {}
        step(builder).takeTheEntry(environment = true)
        return heard
    }

    /** An Elixir module [name] already in the project, over its own directory, inheriting the project SDK. */
    private fun otherElixirModule(name: String = "other"): Module {
        val root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(FileUtil.createTempDirectory("other", null))!!
        return createModuleAt(name, project, ElixirModuleType.getInstance(), root.toNioPath()).also { module ->
            ModuleRootModificationUtil.updateModel(module) { it.addContentEntry(root); it.inheritSdk() }
        }
    }

    /** The modules other than the test's own. */
    private fun detectedModules(): List<Module> = ModuleManager.getInstance(project).modules.filter { it !== module }
}
