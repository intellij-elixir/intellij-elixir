package org.elixir_lang.mix.project._import

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.configuration.ElixirCompilerSettings
import org.elixir_lang.isElixirModule
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.assertSavedNothing
import org.elixir_lang.sdk.choice.assertSavedOnce
import org.elixir_lang.sdk.choice.mixImportStep
import org.elixir_lang.sdk.choice.next
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.pickAndNext
import org.elixir_lang.sdk.choice.picking
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.takeTheEntry
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.elixirSdksAt

/** What committing a Mix import gives the apps it imports, with what its step's rows gave `Builder`. */
class BuilderCommitTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()
    /** The import's `Builder`, which `Provider` hands its steps. */
    private val builder = Builder()
    private lateinit var umbrella: VirtualFile
    private val reused = mutableSetOf<String>()
    private var moduleNames = emptyMap<String, String>()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
        // Its installs' `erl` is an empty file, which Windows can't start, so a deps check on a `mix.exs` here fails.
        disableMixDepsCheck(testRootDisposable)
        umbrella = tempDir.createVirtualDir("umbrella")
    }

    override fun tearDown() = runAll(
        { MixSyncTestHelpers.awaitMixDepsSyncs(project) },
        { MixSyncTestHelpers.removeAllLibraries(project) },
        { table.restore() },
        { super.tearDown() },
    )

    fun testEachAppGetsThePick() = assertEachAppGetsThePick(app("alpha"), app("beta"))

    fun testAHandedModelWithNewAppsIsLeftForItsCallerAndEachAppGetsThePick() =
        assertAHandedModelIsLeftForItsCallerThenEachAppGetsThePick(app("alpha"), app("beta"))

    fun testAReusedAppAmongNewOnesGetsThePick() = assertEachAppGetsThePick(app("alpha", reused = true), app("beta"))

    fun testWhenEveryAppIsReusedEachGetsThePick() =
        assertEachAppGetsThePick(app("alpha", reused = true), app("beta", reused = true))

    fun testOnlyReusedAppsInAHandedModelAreLeftForItsCaller() =
        assertAHandedModelIsLeftForItsCallerThenEachAppGetsThePick(app("alpha", reused = true), app("beta", reused = true))

    fun testAnAppDeletedSinceItWasListedIsLeftOutAndNewIfItComesBack() {
        importing(app("alpha"), app("beta"))
        VfsTestUtil.deleteFile(appRoot("beta"))

        assertTrue(builder.validate(null, project))
        val modules = commit()

        assertEquals(listOf(moduleName("alpha")), modules.map(Module::getName))
        app("beta")
        assertEquals(setOf(appRoot("alpha")), project.service<SeenMixProjects>().heldAmong(listOf(appRoot("alpha"), appRoot("beta"))))
    }

    fun testAnAppDeletedWhileTheImportAsksToReuseModuleFilesIsLeftOut() {
        importing(app("alpha", reused = true), app("beta", reused = true))
        TestDialogManager.setTestDialog({ VfsTestUtil.deleteFile(appRoot("beta")); Messages.NO }, testRootDisposable)

        assertTrue(builder.validate(null, project))

        assertEquals(listOf(moduleName("alpha")), commit().map(Module::getName))
    }

    fun testAnAppKeepsTheNameOfItsModuleFileWhenAnotherOfItsNameIsDeleted() {
        val (kept, deleted) = listOf("kept", "deleted").map { folder ->
            VfsTestUtil.createDir(umbrella, "apps/$folder").also { mixExs(it, "web") }
        }
        VfsTestUtil.createFile(kept, "web-apps-kept.iml", "<module type=\"ELIXIR_MODULE\" version=\"4\" />")
        builder.setProjectRoot(umbrella)
        builder.list = builder.list.filter { it.name == "web" }
        TestDialogManager.setTestDialog({ VfsTestUtil.deleteFile(deleted); Messages.YES }, testRootDisposable)

        assertTrue(builder.validate(null, project))

        assertEquals(listOf("web-apps-kept"), commit().map(Module::getName))
    }

    fun testTheAppsDependenciesBecomeTheirLibraries() {
        importing(appUsingPhoenix("alpha"))
        builder.plannedSdks = picking(elixirSdk())

        commit()

        assertPhoenixIsALibraryOf("alpha")
    }

    fun testOnceAHandedModelCommitsTheAppsDependenciesBecomeTheirLibraries() {
        importing(appUsingPhoenix("alpha"))
        builder.plannedSdks = picking(elixirSdk())
        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)

        WriteAction.run<Throwable> { model.commit() }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertPhoenixIsALibraryOf("alpha")
    }

    fun testTheOptInsAreWrittenOnceAfterThePick() {
        val sdk = elixirSdk()
        importing(app("alpha"))
        builder.plannedSdks = picking(sdk, ToolManagerOptIns(toolManager.name, false))
        val heard = settingsChanges(project, testRootDisposable) { moduleSdk("alpha") }

        commit()

        assertEquals(listOf(sdk), heard)
        assertEquals(toolManager.name, toolManagerState(project).chosen)
    }

    fun testEveryAppTakesTheRootRowsPick() {
        val (project, older) = pairedForNext("Import project", "Project Erlang", testRootDisposable) to
            pairedForNext("Import older", "Older Erlang", testRootDisposable)
        SdkFixtures.makeProjectSdk(this.project, project)
        importing(app("alpha"), app("beta"))

        mixImportStep(wizard(this.project), builder).pickAndNext(older.name)
        commit()

        assertEquals(listOf(older, older), listOf("alpha", "beta").map(::moduleSdk))
        assertSame("the project's", project, ProjectRootManager.getInstance(this.project).projectSdk)
    }

    fun testInANewProjectEveryAppInheritsTheProjectSdkRowsPick() {
        val sdk = pairedForNext("Import Elixir", "Import Erlang", testRootDisposable)
        importing(app("alpha"), app("beta"))
        val step = mixImportStep(wizard(null), builder).apply { updateStep() }

        assertTrue(step.next())
        val modules = commit()

        assertSame(sdk, ProjectRootManager.getInstance(project).projectSdk)
        assertSize(2, modules)
        for (module in modules) assertTrue("${module.name} inherits", ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testInANewProjectTakingTheEntryTurnsTheToolManagerOn() {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, install("27", "27.3.4"))
        importing(app("alpha"))
        mixImportStep(wizard(null), builder).takeTheEntry()

        commit()

        assertEquals(elixirSdksAt(elixirHome), listOfNotNull(moduleSdk("alpha")))
        assertEquals(toolManager.name, toolManagerState(project).chosen)
    }

    fun testInAnOpenProjectTheToolManagerAndItsEnvironmentAreSaved() {
        importing(app("alpha"))
        val heard = tookTheEntry()

        commit()

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureOkSavesTheToolManagerAndItsEnvironmentOnce() {
        importing(app("alpha"), app("beta", reused = true))
        val heard = tookTheEntry()
        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)
        assertSavedNothing(heard)

        WriteAction.run<Throwable> { model.commit() }

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureCancelSavesNeither() {
        importing(app("alpha"))
        val heard = tookTheEntry()
        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)

        WriteAction.run<Throwable> { model.dispose() }

        assertSavedNothing(heard)
    }

    fun testAnImportInProjectStructureThatAddsNoModuleSavesNeither() {
        importing(app("alpha"))
        committedPlainModule("alpha", appRoot("alpha"))
        val heard = tookTheEntry()

        withModelHolding { model ->
            assertSize(1, commit(model))
            assertSavedNothing(heard)
        }

        builder.list = emptyList()
        withModelHolding { model ->
            assertEmpty(commit(model))
            assertSavedNothing(heard)
        }
    }

    fun testWithNoOptInsTheToolManagerSettingsAreLeftAlone() {
        importing(app("alpha"))
        builder.plannedSdks = picking(elixirSdk())
        val heard = settingsChanges(project, testRootDisposable) {}

        commit()

        assertEquals(0, heard.size)
        assertFalse(toolManagerState(project).chosen == toolManager.name)
    }

    fun testCommitLeavesTheProjectsMixCompilerSettingAlone() {
        val settings = ElixirCompilerSettings.getInstance(project)
        settings.isUseMixCompilerEnabled = false
        importing(app("alpha"))

        commit()

        assertFalse("Use Mix compiler", settings.isUseMixCompilerEnabled)
    }

    fun testAnotherFolderPickedAfterGoingBackListsItsOwnApps() {
        app("alpha")
        builder.setProjectRoot(umbrella)
        assertEquals(listOf("alpha"), builder.list.map { it.name })
        val other = tempDir.createVirtualDir("other")
        mixExs(VfsTestUtil.createDir(other, "apps/beta"), "beta")

        builder.setProjectRoot(other)

        assertEquals(listOf("beta"), builder.list.map { it.name })
    }

    fun testAnAppsDepsPathHoldsNoAppAndIsExcluded() {
        val alpha = VfsTestUtil.createDir(umbrella, "apps/alpha")
        VfsTestUtil.createFile(alpha, "mix.exs", mixExsReturning("""[app: :alpha, deps_path: "vendor"]"""))
        mixExs(VfsTestUtil.createDir(alpha, "vendor/jason"), "jason")
        importing("alpha", "jason")
        assertEquals(listOf("alpha"), builder.list.map { it.name })

        commit()

        val module = ModuleManager.getInstance(project).findModuleByName(moduleName("alpha"))!!
        val excluded = ModuleRootManager.getInstance(module).contentEntries.single().excludeFolderUrls
        assertTrue("alpha's entry excludes vendor/: $excluded", "${alpha.url}/vendor" in excluded)
    }

    fun testAModuleOfAnAppsNameElsewhereGivesTheAppItsPathName() {
        importing(app("alpha"))
        withModelHolding("alpha") { model ->
            commit(model)

            assertNotNull(model.findModuleByName("alpha-apps-alpha"))
        }
    }

    fun testAnAppWithItsOwnModuleFileNamedLikeAModuleElsewhereGetsItsPathNameRootedAtTheApp() {
        importing(app("alpha", reused = true))
        withModelHolding("alpha") { model ->
            commit(model)

            val module = model.findModuleByName("alpha-apps-alpha")!!
            assertEquals(listOf(appRoot("alpha")), ModuleRootManager.getInstance(module).contentRoots.toList())
        }
    }

    fun testAModuleOfTheRootAppsNameGivesItItsFolderName() {
        mixExs(umbrella, "hub")
        importing("hub")
        withModelHolding("hub") { model ->
            commit(model)

            assertNotNull(model.findModuleByName("hub-${umbrella.name}"))
        }
    }

    fun testATakenPathNameGivesTheAppTheNextFreeName() {
        importing(app("alpha"))
        withModelHolding("alpha", "alpha-apps-alpha") { model ->
            commit(model)

            assertNotNull(model.findModuleByName("alpha-apps-alpha-2"))
        }
    }

    fun testAModuleOfTheAppsPathNameRootedAtTheAppIsReused() {
        importing(app("alpha"))
        withModelHolding("alpha") { model ->
            model.newPlainModule("alpha-apps-alpha", appRoot("alpha"))
            val modules = commit(model)

            assertEquals(listOf(model.findModuleByName("alpha-apps-alpha")), modules)
            assertNull(model.findModuleByName("alpha-apps-alpha-2"))
        }
    }

    fun testAReusedPlainModuleBecomesAnElixirModule() {
        importing(app("alpha"))
        val alpha = committedPlainModule("alpha", appRoot("alpha"))

        assertEquals(listOf(alpha), commit())

        assertIsAnElixirModuleWithItsMixFoldersMarked(alpha, appRoot("alpha"))
    }

    fun testInAHandedModelAReusedPlainModuleBecomesAnElixirModule() {
        importing(app("alpha"))
        val alpha = committedPlainModule("alpha", appRoot("alpha"))
        withModelHolding { model ->
            assertEquals(listOf(alpha), commit(model))

            assertIsAnElixirModuleWithItsMixFoldersMarked(alpha, appRoot("alpha"))
        }
    }

    fun testInAHandedModelAReusedPlainModuleNotYetInTheProjectBecomesAnElixirModuleOnceItIs() {
        importing(app("alpha"))
        val model = ModuleManager.getInstance(project).getModifiableModel()
        val alpha = model.newPlainModule("alpha", appRoot("alpha"))

        assertEquals(listOf(alpha), commit(model))
        WriteAction.run<Throwable>(model::commit)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertIsAnElixirModuleWithItsMixFoldersMarked(alpha, appRoot("alpha"))
    }

    /** [module] is an Elixir module whose content root [root] marks `lib` as sources and `test` as test sources, as ExUnit's run icons need. */
    private fun assertIsAnElixirModuleWithItsMixFoldersMarked(module: Module, root: VirtualFile) {
        assertTrue("${module.name} is an Elixir module", module.isElixirModule())
        val contentEntry = ModuleRootManager.getInstance(module).contentEntries.single { it.file == root }
        val isTestSource = contentEntry.sourceFolders.associate { it.url to it.isTestSource }
        assertEquals("${module.name}'s lib", false, isTestSource["${root.url}/lib"])
        assertEquals("${module.name}'s test", true, isTestSource["${root.url}/test"])
    }

    /** A module [name] of the IDE's default type in the project, its file outside the umbrella, rooted at [root]. */
    private fun committedPlainModule(name: String, root: VirtualFile): Module =
        createModuleAt(name, project, ModuleTypeManager.getInstance().defaultModuleType, tempDir.createVirtualDir("elsewhere-$name").toNioPath())
            .also { ModuleRootModificationUtil.addContentRoot(it, root) }

    /** A new module [name] of the IDE's default type in this model, its file outside the umbrella, rooted at [root] or else there. */
    private fun ModifiableModuleModel.newPlainModule(name: String, root: VirtualFile? = null): Module {
        val elsewhere = tempDir.createVirtualDir("elsewhere-$name")
        return newModule("${elsewhere.path}/$name.iml", ModuleTypeManager.getInstance().defaultModuleType.id)
            .also { ModuleRootModificationUtil.addContentRoot(it, root ?: elsewhere) }
    }

    /** [body] given a module model holding a module of each of [names], each outside the umbrella and rooted where its file is, then disposed. */
    private fun withModelHolding(vararg names: String, body: (ModifiableModuleModel) -> Unit) {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        try {
            for (name in names) {
                model.newPlainModule(name)
            }
            body(model)
        } finally {
            WriteAction.run<Throwable>(model::dispose)
        }
    }

    /**
     * The changes of the tool manager's settings heard since its entry was taken with its environment in the import's
     * step, in the open project.
     */
    private fun tookTheEntry(): List<*> {
        toolManager.pinsTheOffer()
        val heard = settingsChanges(project, testRootDisposable) {}
        mixImportStep(wizard(project), builder).takeTheEntry(environment = true)
        return heard
    }

    /** The import wizard over the umbrella, in [project], or making one when null. */
    private fun wizard(project: Project?) = WizardContext(project, Disposer.newDisposable(testRootDisposable)).apply {
        setProjectFileDirectory(umbrella.path)
        projectBuilder = builder
    }

    /** Committing an import of [names] with no module model gives each app, as `commit` returns it, the pick. */
    private fun assertEachAppGetsThePick(vararg names: String) {
        val sdk = elixirSdk()
        importing(*names)
        builder.plannedSdks = picking(sdk)

        val modules = commit()

        assertEquals(names.map { sdk }, modules.map { ModuleRootManager.getInstance(it).sdk })
    }

    /** Committing an import of [names] into a handed model leaves it uncommitted, and once it commits each app has the pick. */
    private fun assertAHandedModelIsLeftForItsCallerThenEachAppGetsThePick(vararg names: String) {
        val sdk = elixirSdk()
        importing(*names)
        builder.plannedSdks = picking(sdk)
        val model = ModuleManager.getInstance(project).getModifiableModel()

        commit(model)

        assertTrue("the handed model is left uncommitted", model.isChanged)
        assertNull(ModuleManager.getInstance(project).findModuleByName(moduleName(names.first())))
        WriteAction.run<Throwable> { model.commit() }
        assertEquals(names.map { sdk }, names.map { moduleSdk(it) })
    }

    private fun elixirSdk(): Sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Import Elixir", fakeHome("elixir/import")), testRootDisposable)

    /** The app [name] under the umbrella's `apps/`, declaring `phoenix`, which it has fetched and built. */
    private fun appUsingPhoenix(name: String): String {
        mixAppUsingPhoenix(project, VfsTestUtil.createDir(umbrella, "apps/$name"), name)
        return name
    }

    private fun assertPhoenixIsALibraryOf(name: String) = assertPhoenixIsALibraryOf(
        project,
        ModuleManager.getInstance(project).findModuleByName(moduleName(name))!!,
        appRoot(name),
    )

    /** The app [name] under the umbrella's `apps/`, whose module file the import finds when [reused]. */
    private fun app(name: String, reused: Boolean = false): String {
        val root = VfsTestUtil.createDir(umbrella, "apps/$name")
        mixExs(root, name)
        if (reused) this.reused += name
        return name
    }

    /** The apps [names], as the import finds them in the umbrella and selects them, each [app] made reused with its module file. */
    private fun importing(vararg names: String) {
        builder.setProjectRoot(umbrella)
        val apps = builder.list.filter { it.name in names }
        builder.list = apps
        moduleNames = org.elixir_lang.mix.Project.moduleNameForOtpApps(apps, umbrella).mapKeys { it.key.name }
        for (app in apps.filter { it.name in reused }) {
            app.ideaModuleFile = VfsTestUtil.createFile(
                app.root,
                "${moduleName(app.name)}.iml",
                $$"""<?xml version="1.0" encoding="UTF-8"?>
                  |<module type="ELIXIR_MODULE" version="4">
                  |  <component name="NewModuleRootManager"><content url="file://$MODULE_DIR$" /></component>
                  |</module>
                  |""".trimMargin(),
            )
        }
    }

    /** The root of the app [name] under the umbrella's `apps/`. */
    private fun appRoot(name: String): VirtualFile = umbrella.findFileByRelativePath("apps/$name")!!

    /** The name the import gives app [name]'s module. */
    private fun moduleName(name: String) = moduleNames.getValue(name)

    private fun commit(model: ModifiableModuleModel? = null): List<Module> =
        builder.commit(project, model, DefaultModulesProvider.createForProject(project), null)

    private fun moduleSdk(name: String): Sdk? =
        ModuleManager.getInstance(project).findModuleByName(moduleName(name))?.let { ModuleRootManager.getInstance(it).sdk }
}
