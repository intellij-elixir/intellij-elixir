package org.elixir_lang.new_project_wizard

import com.intellij.execution.ExecutionException
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.NewProjectWizardBaseStep
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.ide.wizard.RootNewProjectWizardStep
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.UIBundle
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.system.OS
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.assertBuildsUnder
import org.elixir_lang.mix.project.found.FolderChange
import org.elixir_lang.mix.project.found.FolderChanges
import org.elixir_lang.mix.project.found.FoundProjects
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.ENVIRONMENT
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.sdk.choice.TOOL_MANAGER_PROBE
import org.elixir_lang.sdk.choice.TOOL_MANAGER_PROBE_LINE
import org.elixir_lang.sdk.choice.assertSavedNothing
import org.elixir_lang.sdk.choice.assertSavedOnce
import org.elixir_lang.sdk.choice.listed
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.sdk.condition.cantRunNotices
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** File > New > Module with the Elixir generator, in this test's project, as the wizard builds its steps. */
class NewModuleTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        // The row asks the tool managers about its location, and a real mise there answers from this machine's config.
        toolManager.install(testRootDisposable)
    }

    override fun tearDown() = runAll(
        { SdkDetectionContext.clear() },
        { table.restore() },
        { super.tearDown() },
    )

    fun testANameAModuleAlreadyHasRefusesCreate() {
        val wizard = Wizard()

        wizard.base.name = module.name

        assertContainsElements(
            wizard.panel.validateAll().map { it.message },
            UIBundle.message("label.project.wizard.new.module.name.exists.error", module.name),
        )
    }

    fun testACreateTheAppsNameRefusesMakesNoSdkAndTheNextMakesOne() {
        val home = toolManager.pinsTheOffer().elixir!!.installPath
        val wizard = Wizard(newProject())
        SdkFixtures.waitUntil("both rows hold the entry") { wizard.rows.rows.all { it.holdsEntry } }

        wizard.base.name = "my-app"
        assertSize(1, wizard.panel.validateAll())
        assertEmpty("made by a Create that was refused", elixirSdksAt(home))

        wizard.base.name = "my_app"
        assertEmpty(wizard.panel.validateAll())
        assertSize(1, elixirSdksAt(home))
    }

    fun testACreateTheModulesNameRefusesMakesNoSdk() {
        val home = toolManager.pinsTheOffer().elixir!!.installPath
        val wizard = Wizard()
        SdkFixtures.waitUntil("the row holds the entry") { wizard.moduleRow.holdsEntry }

        wizard.base.name = module.name
        wizard.step.mixNewApp = "app"

        assertSize(1, wizard.panel.validateAll())
        assertEmpty(elixirSdksAt(home))
    }

    fun testTheNewModulesFileIsUnderItsNameAtItsLocation() {
        val sdk = fakeSdk()
        val wizard = Wizard()

        wizard.commit(sdk)

        // One save at a time: beside the pick's own, another returns before the module's file is written.
        runSuspendOnPooledThread { saveModules(project) }
        assertTrue("no module file at <location>/extra/extra.iml", Files.isRegularFile(Path.of(wizard.location, "extra", "extra.iml")))
    }

    fun testTheMixNewModuleHasATestOutput() {
        val wizard = Wizard()
        wizard.step.mixNewApp = "other_app"

        val made = wizard.commit(fakeSdk())

        assertBuildsUnder(CompilerModuleExtension.getInstance(made)!!, wizard.made(), "other_app")
    }

    fun testAnUmbrellaRootInheritsItsOutput() {
        val wizard = Wizard()
        wizard.step.mixNewUmbrella = true

        val made = wizard.commit(fakeSdk())

        assertTrue("the umbrella root's output is inherited", CompilerModuleExtension.getInstance(made)!!.isCompilerOutputPathInherited)
    }

    fun testABlankAppNamesTheOutputAfterTheProject() {
        val wizard = Wizard()

        val made = wizard.commit(fakeSdk())

        assertBuildsUnder(CompilerModuleExtension.getInstance(made)!!, wizard.made(), "extra")
    }

    fun testTheOffersModelWithTheToolManagerTickedTurnsItOnInTheProject() = assertTakingTheOfferTickedTurnsTheToolManagerOn { Wizard() }

    fun testOnNewProjectTheOffersModelWithTheToolManagerTickedTurnsItOnInTheProjectMade() =
        assertTakingTheOfferTickedTurnsTheToolManagerOn { Wizard(newProject()) }

    fun testMixNewGetsTheTickedEnvironmentOfTheToolManagerAskedAboutTheLocation() =
        assertMixNewGetsTheTickedEnvironment { Wizard() }

    fun testOnNewProjectMixNewGetsTheTickedEnvironmentOfTheToolManagerAskedAboutTheLocation() =
        assertMixNewGetsTheTickedEnvironment { Wizard(newProject()) }

    fun testInAnUntrustedProjectStayingInSafeModeStartsNothing() {
        val sdk = fakeSdk()
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val wizard = Wizard()
        val directory = wizard.answer(sdk)

        val failure = untrusted(project) { runCatching { wizard.step.setupProject(project) }.exceptionOrNull() }

        assertEquals("asked", 1, question.asked)
        assertNull(failure)
        assertTrue("the location was deleted", Files.isDirectory(directory))
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testWithAnElixirSdkThatCantRunMixNewSaysWhyInTheProjectAndMakesNothing() {
        val refusals = cantRunNotices(project.messageBus, testRootDisposable)
        val applicationRefusals = cantRunNotices(ApplicationManager.getApplication().messageBus, testRootDisposable)
        val wizard = Wizard()
        val directory = wizard.answer(fakeSdk())

        val failure = runCatching { wizard.step.setupProject(project) }.exceptionOrNull()

        assertNull(failure)
        assertEquals(
            listOf("Can't run 'mix new': Elixir SDK 'New module Elixir' has no Erlang SDK."),
            refusals().map { it.first },
        )
        assertEquals(emptyList<Pair<String, List<String>>>(), applicationRefusals())
        assertTrue("the location was deleted", Files.isDirectory(directory))
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testCreateKeepsTheFilesInItsLocation() = withLegSdk { sdk ->
        val location = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")
        val kept = mapOf(".git/HEAD" to "ref: refs/heads/main\n", "README.md" to "# Mine\n")
        write(location, kept)

        create(location, sdk)

        assertEquals(kept, kept.mapValues { (path, _) -> Files.readString(location.resolve(path)) })
        assertTrue("mix new made no mix.exs", Files.isRegularFile(location.resolve("mix.exs")))
    }

    fun testALocationWithAMixProjectIsRefusedWithNothingWritten() = withLegSdk { sdk ->
        val location = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")
        val before = mapOf("mix.exs" to "# mine\n", "lib/mine.ex" to "# mine\n")
        write(location, before)
        val refusals = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title to it.content }

        create(location, sdk)

        assertEquals(listOf("mix new failed" to "$location already has a Mix project"), refusals.filter { it.first == "mix new failed" })
        assertEquals(before, filesIn(location))
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testALocationInAWslDistributionThatIsntInstalledMakesNoModuleAndThrowsNothing() = withLegSdk { sdk ->
        val location = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")
        val notices = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title to it.content }
        ApplicationManager.getApplication().replaceService(
            WslCompatService::class.java,
            object : WslCompatService by wslCompat {
                override fun requireReachable(path: String, what: String) = throw ExecutionException("$what is out of reach")
            },
            testRootDisposable,
        )

        create(location, sdk)

        assertEquals(listOf("mix new failed" to "Working directory is out of reach"), notices.filter { "mix new" in it.first })
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testAFailedMixNewMakesNoModuleAndThrowsNothing() = withLegSdk { sdk ->
        val location = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")
        val notices = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title to it.content }

        create(location, sdk) { mixNewModule = "String" }

        val said = notices.single { it.first == "mix new failed" }.second
        assertTrue(said, "Module name String is already taken, please choose another name" in said)
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testACancelledMixNewMakesNoModule() = withLegSdk { sdk ->
        val location = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")
        val notices = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title }
        val ended = cancelsMix("mix new", testRootDisposable)

        create(location, sdk)

        ended()
        assertDoesntContain(notices, "mix new failed")
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testAnEmptyAndAMissingLocationGiveTheSameProject() = withLegSdk { sdk ->
        val empty = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra").also(Files::createDirectories)
        val missing = Path.of(FileUtil.createTempDirectory("newModule", null).path, "extra")

        create(empty, sdk)
        // The second project's module takes the same name.
        ModuleManager.getInstance(project).run { WriteAction.run<Throwable> { disposeModule(findModuleByName("extra")!!) } }
        create(missing, sdk)

        val made = filesIn(empty)
        assertContainsElements(made.keys, "mix.exs", "lib/extra.ex")
        assertEquals(made, filesIn(missing))
    }

    fun testTheNewProjectIsRefreshedOffTheEdt() = withLegSdk { sdk ->
        val parent = writtenFolder(FileUtil.createTempDirectory("newModule", null))
        // Unlisted, the parent would find the new folder with no event.
        assertEmpty(parent.children)
        val onEdt = CopyOnWriteArrayList<Boolean>()
        VirtualFileManager.getInstance().addAsyncFileListener(
            { events ->
                if (events.any { it is VFileCreateEvent && it.path == "${parent.path}/extra" }) {
                    onEdt += ApplicationManager.getApplication().isDispatchThread
                }
                null
            },
            testRootDisposable,
        )

        create(parent.toNioPath().resolve("extra"), sdk)

        assertEquals(listOf(false), onEdt)
    }

    fun testInProjectStructureOkSavesTheToolManagerAndItsEnvironmentOnce() {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val heard = tookTheOfferInProjectStructure(model)

        WriteAction.run<Throwable> { model.commit() }

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureCancelSavesNeither() {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val heard = tookTheOfferInProjectStructure(model)

        WriteAction.run<Throwable> { model.dispose() }

        assertSavedNothing(heard)
    }

    fun testInProjectStructuresModelCancelLeavesNoModule() {
        val sdk = fakeSdk()
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val wizard = Wizard(projectStructure(model))

        wizard.commit(sdk)
        WriteAction.run<Throwable> { model.dispose() }

        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
    }

    fun testInProjectStructuresModelCreateRecordsTheMixProjectAsSeen() {
        val seen = project.service<SeenMixProjects>()

        val extra = createdThenCancelled()

        assertEquals(setOf(extra), seen.heldAmong(listOf(extra)))
        assertFalse("seeded", seen.isSeeded)
    }

    fun testAfterCancelTheFolderStaysAndGetsNoModule() {
        val extra = createdThenCancelled()

        assertGetsNoModuleBesideOther(extra)
    }

    fun testAfterCancelTheFolderStaysAndGetsNoModuleAtTheNextOpen() {
        project.service<SeenMixProjects>().seed(emptyList())
        val extra = createdThenCancelled()

        makeFound { makeAtOpen() }

        assertTrue("the folder stays", extra.isValid)
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
        assertNotNull("a Mix project beside it", ModuleManager.getInstance(project).findModuleByName("other"))
    }

    fun testInProjectStructuresModelApplyLeavesTheModuleWithThePick() {
        val sdk = fakeSdk()
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val wizard = Wizard(projectStructure(model))

        wizard.commit(sdk)
        WriteAction.run<Throwable> { model.commit() }

        assertSame(sdk, ModuleManager.getInstance(project).findModuleByName("extra")?.let { ModuleRootManager.getInstance(it).sdk })
    }

    fun testCreateSetsTheProjectSdkAndTheModuleInherits() {
        val erlang = registeredErlang("New project Erlang", install("27", "27.3.4"))
        val elixir = pairedElixir("New project Elixir", elixirInstall("1.18.4", "27"), erlang)
        val wizard = Wizard(newProject())

        assertEmpty(wizard.panel.validateAll())
        val made = wizard.commit()

        assertSame(elixir, ProjectRootManager.getInstance(project).projectSdk)
        assertTrue("the module inherits", ModuleRootManager.getInstance(made).isSdkInherited)
        assertSame("what mix new runs on", elixir, wizard.step.plannedSdks?.sdk)
    }

    fun testAModuleInheritingTheOpenProjectsSdkIsMadeInheriting() {
        val erlang = registeredErlang("Project Erlang", install("27", "27.3.4"))
        val elixir = SdkFixtures.makeProjectSdk(project, pairedElixir("Project Elixir", elixirInstall("1.18.4", "27"), erlang))
        val wizard = Wizard()

        assertEmpty(wizard.panel.validateAll())
        val made = wizard.commit()

        assertTrue("the module inherits", ModuleRootManager.getInstance(made).isSdkInherited)
        assertSame("what mix new runs on", elixir, wizard.step.plannedSdks?.sdk)
    }

    fun testACancelAsTheNewFilesAreReadGetsNoModuleLater() = withLegSdk { sdk ->
        val location = besideOther()
        val cancelled = cancelsMixNewAsItsFilesAreRead(location, testRootDisposable)

        create(location, sdk)

        assertTrue("nothing was read", cancelled())
        assertGetsNoModuleBesideOther(writtenFolder(location.toFile()))
    }

    fun testAMixNewThatFailsHalfwayGetsNoModuleLater() = withLegSdk { sdk ->
        val location = halfMadeLocation()

        create(location, sdk)

        assertTrue("no mix.exs was left", Files.isRegularFile(location.resolve("mix.exs")))
        assertGetsNoModuleBesideOther(writtenFolder(location.toFile()))
    }

    /** Opened later, it is a Mix project that lacks a module. */
    fun testOnNewProjectAMixNewThatFailsHalfwayIsntRecordedAsSeen() = withLegSdk { sdk ->
        val location = halfMadeLocation()

        assertThrows(ProcessCanceledException::class.java) { create(location, sdk, newProject()) }

        assertNotSeen(location)
    }

    fun testALocationRefusedForItsMixProjectIsntRecordedAsSeen() = withLegSdk { sdk ->
        val location = besideOther()
        write(location, mapOf("mix.exs" to mixExs("extra")))
        writtenFolder(location.toFile())

        create(location, sdk)

        assertNotSeen(location)
    }

    /** [block] with the leg's Elixir SDK, whose `mix new` runs. */
    private fun withLegSdk(block: (Sdk) -> Unit) {
        disableMixDepsCheck(testRootDisposable)
        try {
            block(LegSdk.setUp(module, testRootDisposable))
        } finally {
            LegSdk.tearDown(module)
        }
    }

    /** Creates a module at [location], as the wizard does after its last page, with this plugin's step [answered]. */
    private fun create(location: Path, sdk: Sdk, context: WizardContext = newModule(), answered: Step.() -> Unit = {}) {
        val wizard = Wizard(context)
        wizard.base.name = location.fileName.toString()
        wizard.base.path = location.parent.toString()
        wizard.moduleRow.pick(sdk.name)
        wizard.step.answered()
        wizard.panel.apply()
        wizard.step.setupProject(project)
    }

    /** A location not there yet, in a content root that also holds the Mix project `other`. */
    private fun besideOther(): Path {
        val root = FileUtil.createTempDirectory("newModule", null)
        write(root.toPath(), mapOf(*mixProject("other")))
        PsiTestUtil.addContentRoot(module, writtenFolder(root).also { it.children })
        return root.toPath().resolve("extra")
    }

    /** [besideOther], now with a file where `mix new` makes `test`, after `lib` and its other files. The IDE hasn't read it. */
    private fun halfMadeLocation(): Path = besideOther().also { write(it, mapOf("test" to "")) }

    /** Asserts that the scan after [extra] and the folder it is in appeared makes no module of it, and one of `other`. */
    private fun assertGetsNoModuleBesideOther(extra: VirtualFile) {
        makeFound { makeNew(FolderChanges(mapOf(extra to FolderChange.CREATED, extra.parent to FolderChange.CREATED))) }

        assertTrue("the folder stays", extra.isValid)
        assertNull(ModuleManager.getInstance(project).findModuleByName("extra"))
        assertNotNull("a Mix project beside it", ModuleManager.getInstance(project).findModuleByName("other"))
    }

    private fun assertNotSeen(location: Path) =
        assertEmpty(project.service<SeenMixProjects>().heldAmong(listOf(writtenFolder(location.toFile()))))

    private fun write(directory: Path, textByPath: Map<String, String>) {
        for ((path, text) in textByPath) {
            Files.createDirectories(directory.resolve(path).parent)
            Files.writeString(directory.resolve(path), text)
        }
    }

    /** The text of each file under [directory], by its path there, but the module file the IDE writes. */
    private fun filesIn(directory: Path): Map<String, String> = Files.walk(directory).use { files ->
        files.filter { Files.isRegularFile(it) && !it.toString().endsWith(".iml") }.toList()
            .associate { FileUtil.toSystemIndependentName(directory.relativize(it).toString()) to Files.readString(it) }
    }

    private fun fakeSdk(): Sdk =
        SdkFixtures.register(SdkFixtures.elixirSdk("New module Elixir", fakeHome("elixir/new-module")), testRootDisposable)

    /** Project Structure's New Module, which hands the wizard its uncommitted [model]. */
    @Suppress("DEPRECATION") // The key Project Structure's wizard hands its model under; its replacement is @Internal.
    private fun projectStructure(model: ModifiableModuleModel) = WizardContext(project, Disposer.newDisposable(testRootDisposable)).apply {
        modulesProvider = ModulesProvider.EMPTY_MODULES_PROVIDER
        putUserData(NewProjectWizardStep.MODIFIABLE_MODULE_MODEL_KEY, model)
    }

    /**
     * The folder of the Mix project that Project Structure's New Module made before Cancel, in a content root that also holds
     * the Mix project `other`.
     */
    private fun createdThenCancelled(): VirtualFile {
        val sdk = fakeSdk()
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val wizard = Wizard(projectStructure(model))
        write(Path.of(wizard.location), mapOf(*mixProject("extra"), *mixProject("other")))
        PsiTestUtil.addContentRoot(module, writtenFolder(File(wizard.location)))

        wizard.commit(sdk)
        WriteAction.run<Throwable> { model.dispose() }

        return wizard.made()
    }

    /** Runs [scan] as the service that makes missing modules does; this test's project has it stopped. */
    private fun makeFound(scan: suspend FoundProjects.() -> Unit) = runSuspendOnPooledThread { FoundProjects(project).scan() }

    /**
     * The changes of the tool manager's settings heard since, in Project Structure's New Module over [model], the offer
     * was taken with its environment ticked and the module made in the model.
     */
    private fun tookTheOfferInProjectStructure(model: ModifiableModuleModel): List<*> {
        toolManager.pinsTheOffer()
        val wizard = Wizard(projectStructure(model))
        val heard = settingsChanges(project, testRootDisposable) {}
        wizard.takeTheEntry(environment = true)
        wizard.commit()
        assertSavedNothing(heard)
        return heard
    }

    /**
     * In the wizard [opened] once mise pins an installed Elixir and Erlang, the offer taken gives the module made the offer's
     * Model and turns the tool manager on.
     */
    private fun assertTakingTheOfferTickedTurnsTheToolManagerOn(opened: () -> Wizard) {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, install("27", "27.3.4"))
        val wizard = opened()

        wizard.takeTheEntry()
        val made = wizard.commit()

        assertEquals(elixirSdksAt(elixirHome), listOfNotNull(ModuleRootManager.getInstance(made).sdk))
        assertEquals(toolManager.name, toolManagerState(project).chosen)
    }

    /**
     * In the wizard [opened] once mise pins an installed Elixir and Erlang, the offer taken with mise's environment
     * ticked gives `mix new` that environment, which mise reads for the location, as the offer did, before the project
     * adopts it.
     */
    private fun assertMixNewGetsTheTickedEnvironment(opened: () -> Wizard) {
        val askedAbout = mutableListOf<Path>()
        replaceToolManagerEnvironments(
            testRootDisposable,
            mapOf(toolManager.name to ToolManagerEnvironmentResolver { dir, _ ->
                askedAbout.add(dir)
                ToolManagerEnvironment.Variables(TOOL_MANAGER_PROBE)
            }),
        )
        toolManager.pinsTheOffer()
        val wizard = opened()
        wizard.takeTheEntry(environment = true)
        wizard.base.name = "extra"
        wizard.panel.apply()
        // A process can't start in a missing folder.
        Files.createDirectories(wizard.step.context.projectDirectory)

        val lines = onPooledThread(60_000) {
            val commandLine = wizard.step.mixNewCommandLine(project, wizard.step.plannedSdks!!).apply {
                parametersList.clearAll()
                if (OS.CURRENT == OS.Windows) {
                    exePath = "cmd.exe"
                    addParameters("/c", "set")
                } else {
                    exePath = "env"
                }
            }
            val process = commandLine.createProcess()
            process.inputStream.bufferedReader().readText().also { process.waitFor(30, TimeUnit.SECONDS) }
        }.lines().map { it.trim() }

        assertTrue(lines.joinToString("\n"), TOOL_MANAGER_PROBE_LINE in lines)
        assertEquals(listOf(Path.of(wizard.location)), askedAbout)
        assertFalse("adopted before the module is made", toolManagerState(project).chosen == toolManager.name)
    }

    private fun newModule() = WizardContext(project, Disposer.newDisposable(testRootDisposable))
        .apply { modulesProvider = DefaultModulesProvider.createForProject(project) }

    private fun newProject() = WizardContext(null, Disposer.newDisposable(testRootDisposable))

    /** The wizard's name and location step, then this plugin's, on one panel, for File > New > Module unless [context] is given. */
    private inner class Wizard(private val context: WizardContext = newModule()) {
        val base = NewProjectWizardBaseStep(RootNewProjectWizardStep(context))
        val step = Step(base)
        val panel: DialogPanel = panel {
            base.setupUI(this)
            step.setupUI(this)
        }.apply { registerValidators(context.disposable) }

        /** A new folder, set as the location before any pick: a changed location takes the offer away. */
        val location: String = FileUtil.createTempDirectory("newModule", null).path.also { base.path = it }

        val rows: SdkRows get() = step.rows.sdkRows
        val moduleRow: SdkRows.Row get() = rows.moduleRows.single()

        /** Waits for the tool manager's entry, which the rows then hold, and makes its SDK, with [environment] ticked if set. */
        fun takeTheEntry(environment: Boolean = false) {
            SdkFixtures.waitUntil("the first row holds the entry") { rows.rows.first().holdsEntry }
            if (environment) panel.waitFor(ENVIRONMENT).doClick()
            assertEmpty(panel.validateAll())
        }

        /** Takes the step's answers for a module "extra" at [location], with [sdk] picked in its row if given; its folder, made. */
        fun answer(sdk: Sdk? = null): Path {
            base.name = "extra"
            sdk?.let { picked ->
                // The rows follow the table in a later event.
                SdkFixtures.waitUntil("the row lists the SDK") { picked.name in moduleRow.listed }
                moduleRow.pick(picked.name)
            }
            panel.apply()
            return Path.of(location, "extra").also(Files::createDirectories)
        }

        /** [answer]s, and makes the module as the wizard does once `mix new` has run. */
        fun commit(sdk: Sdk? = null): Module {
            answer(sdk)
            return step.commitModule(project, step.plannedSdks!!).single()
        }

        /** The folder [commit] made the module in. */
        fun made(): VirtualFile = writtenFolder(Path.of(location, "extra").toFile())
    }
}
