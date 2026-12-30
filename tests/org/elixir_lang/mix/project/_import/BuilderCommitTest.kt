package org.elixir_lang.mix.project._import

import com.intellij.compiler.CompilerWorkspaceConfiguration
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
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.configuration.ElixirCompilerSettings
import org.elixir_lang.isElixirModule
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.FoundProjects
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.PROJECT_SDK
import org.elixir_lang.sdk.choice.assertSavedNothing
import org.elixir_lang.sdk.choice.assertSavedOnce
import org.elixir_lang.sdk.choice.mixImportStep
import org.elixir_lang.sdk.choice.next
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.sdk.choice.pickAndNext
import org.elixir_lang.sdk.choice.picking
import org.elixir_lang.sdk.choice.row
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.takeTheEntry
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.noticesOf
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Inherited
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Named
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.pendingModel
import org.elixir_lang.sdk.reroot
import org.elixir_lang.sdk.withProjectStructure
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

    fun testAJavaModuleWhoseMixProjectWasDeletedSinceItWasListedStaysAsItIs() {
        importing(app("alpha"))
        val java = moduleAt("java", appRoot("alpha"), JAVA_MODULE)
        VfsTestUtil.deleteFile(appRoot("alpha").findChild("mix.exs")!!)

        assertEmpty(commit())

        assertFalse("it is an Elixir module", java.isElixirModule())
    }

    fun testEachAppTakesItsTopLevelRowsPick() {
        val projects = SdkFixtures.makeProjectSdk(project, pairedForNext("Import project", "Project Erlang", testRootDisposable))
        val hubs = pairedForNext("Import hub", "Hub Erlang", testRootDisposable)
        val solos = pairedForNext("Import solo", "Solo Erlang", testRootDisposable)
        mixUmbrella(umbrella, "hub", "alpha", "beta")
        mixUmbrella(umbrella, "portal", "gate")
        mixExs(VfsTestUtil.createDir(umbrella, "solo"), "solo")
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder)
        val rows = wizard.showRows()

        rows.row("hub").pick(hubs.name)
        rows.row("portal").pick(PROJECT_SDK)
        rows.row("solo").pick(solos.name)
        assertTrue(wizard.rows.next())
        val made = commit()

        assertEquals(
            mapOf(
                "alpha" to Named(hubs.name), "beta" to Named(hubs.name), "gate" to Inherited,
                "hub" to Named(hubs.name), "portal" to Inherited, "solo" to Named(solos.name),
            ),
            made.associate { rootOf(it).name to ElixirSdkAssignment.entry(it) }.toSortedMap(),
        )
        assertSame("the project's", projects, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testAnOldModuleFileAsksNothing() {
        val sdk = pairedForNext("Import Elixir", "Import Erlang", testRootDisposable)
        val asked = mutableListOf<String>()
        TestDialogManager.setTestDialog({ asked += it; Messages.CANCEL }, testRootDisposable)
        for (name in listOf("alpha", "beta")) {
            app(name)
            for (extension in listOf("iml", "eml")) {
                VfsTestUtil.createFile(appRoot(name), "$name-apps-$name.$extension", "<module type=\"ELIXIR_MODULE\" version=\"4\" />")
            }
        }

        val made = listOf("alpha" to null, "beta" to ModuleManager.getInstance(project).getModifiableModel()).map { (name, model) ->
            val wizard = ImportWizard(project, umbrella, testRootDisposable, builder)
            wizard.showRows(name).row(name).pick(sdk.name)
            assertTrue(wizard.rows.next())
            assertTrue(name, builder.validate(null, project))
            commit(model).also { if (model != null) WriteAction.run<Throwable>(model::commit) }.single()
        }

        assertEmpty(asked)
        for ((name, module) in listOf("alpha", "beta") zip made) {
            assertIsAnElixirModuleWithItsMixFoldersMarked(module, appRoot(name))
            assertSame(name, sdk, ModuleRootManager.getInstance(module).sdk)
        }
    }

    fun testOpenProjectStructureAfterIsKept() {
        app("alpha")
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder).listApps()
        assertFalse("as it opens", wizard.opensProjectStructure.isSelected)

        wizard.opensProjectStructure.isSelected = true
        wizard.leaveApps()

        assertTrue(builder.isOpenProjectSettingsAfter)
        builder.cleanup()
        assertFalse("after the import", builder.isOpenProjectSettingsAfter)
    }

    fun testAnAppWithAModuleIsNotMadeAgain() {
        importing(app("alpha"), app("beta"))
        val there = moduleAt("another_name", appRoot("alpha"))

        val made = commit()

        assertEquals(listOf(appRoot("beta")), made.map(::rootOf))
        assertEquals(listOf(there), modulesAt(appRoot("alpha")))
    }

    fun testImportingAgainAfterCancelStartsAfresh() {
        toolManager.pinsTheOffer()
        app("alpha")
        app("beta")
        val cancelled = ImportWizard(project, umbrella, testRootDisposable, builder).listApps()
        cancelled.tickOnly("alpha")
        cancelled.opensProjectStructure.isSelected = true
        cancelled.leaveApps()
        cancelled.rows.takeTheEntry(environment = true)
        app("gamma")

        val again = ImportWizard(project, umbrella, testRootDisposable, builder)

        assertNull("the picks", builder.plannedSdks)
        again.listApps()
        assertEquals(listOf("alpha", "beta", "gamma"), again.listed.sorted())
        assertEquals(listOf("alpha", "beta", "gamma"), again.ticked.sorted())
        assertFalse("Open Project Structure after import", again.opensProjectStructure.isSelected)
    }

    fun testAJavaModuleAtAMixProjectsRootGetsTheFacet() {
        val jdk = SdkFixtures.projectJdk(project, "Import JDK", testRootDisposable)
        app("alpha")
        app("beta")
        val named = moduleAt("alpha", appRoot("alpha"), JAVA_MODULE)
        val other = moduleAt("java_beta", appRoot("beta"), JAVA_MODULE)
        val before = ModuleManager.getInstance(project).modules.toSet()
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder).apply { showRows() }

        assertTrue(wizard.rows.next())
        val made = commit()

        assertEquals(setOf(named, other), made.toSet())
        assertEquals("the project's modules", before, ModuleManager.getInstance(project).modules.toSet())
        assertIsAnElixirModuleWithItsMixFoldersMarked(named, appRoot("alpha"))
        assertIsAnElixirModuleWithItsMixFoldersMarked(other, appRoot("beta"))
        assertSame(jdk, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testAppsOfAnUmbrellaAtAJavaModulesRootInheritTheProjectSdk() {
        val projects = SdkFixtures.makeProjectSdk(project, pairedForNext("Import project", "Project Erlang", testRootDisposable))
        val hub = mixUmbrella(umbrella, "hub", "alpha", "beta")
        val java = moduleAt("java", hub, JAVA_MODULE)
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder)
        assertEquals(listOf("java"), wizard.showRows().moduleRows.map { it.name })

        assertTrue(wizard.rows.next())
        val made = commit()

        assertEquals(setOf("hub", "alpha", "beta"), made.map { rootOf(it).name }.toSet())
        for (app in made - java) assertTrue("${app.name} inherits", ModuleRootManager.getInstance(app).isSdkInherited)
        assertSame(projects, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testAnEmptyModuleIsReplacedNotJoined() {
        val sdk = pairedForNext("Import Elixir", "Import Erlang", testRootDisposable)
        app("alpha")
        val empty = emptyModuleIn(appRoot("alpha"))
        val before = ModuleManager.getInstance(project).modules.size
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder)
        wizard.showRows().row("alpha").pick(sdk.name)

        assertTrue(wizard.rows.next())
        val made = commit().single()

        assertTrue("the empty module is gone", empty.isDisposed)
        assertEquals("alpha", made.name)
        assertEquals("modules", before, ModuleManager.getInstance(project).modules.size)
        assertIsAnElixirModuleWithItsMixFoldersMarked(made, appRoot("alpha"))
        assertSame(sdk, ModuleRootManager.getInstance(made).sdk)
    }

    fun testInAHandedModelAnExistingModuleIsLeftAsItIs() {
        val names = listOf("alpha", "beta", "gamma", "delta").onEach { app(it) }
        val others = pairedForNext("Import other", "Other Erlang", testRootDisposable)
        val elixir = moduleAt("mix_alpha", appRoot("alpha")).also { on(it, others) }
        val java = moduleAt("java_beta", appRoot("beta"), JAVA_MODULE)
        val empty = emptyModuleIn(appRoot("gamma"))
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder).listApps()

        val made = withModelHolding { model ->
            val made = commit(model).map { rootOf(it).name }
            assertContainsElements(model.modules.toList(), elixir, java, empty)
            made
        }

        assertEquals(names.sorted(), wizard.listed.sorted())
        assertEquals(listOf("delta"), made)
        assertSame(others, ModuleRootManager.getInstance(elixir).sdk)
        assertFalse("beta's module is an Elixir one", java.isElixirModule())
        assertEmpty(ModuleRootManager.getInstance(empty).contentEntries)
    }

    fun testAModuleMovedElsewhereInProjectStructureIsLeftAsItIs() {
        val sdk = pairedForNext("Import pick", "Pick Erlang", testRootDisposable)
        val others = pairedForNext("Import other", "Other Erlang", testRootDisposable)
        val elsewhere = tempDir.createVirtualDir("elsewhere")
        for ((name, typeId) in mapOf(app("alpha") to ELIXIR_MODULE_TYPE_ID, app("beta") to JAVA_MODULE)) {
            val moved = moduleAt(name, appRoot(name), typeId).also { ModuleRootModificationUtil.setModuleSdk(it, others) }
            val wasElixir = moved.isElixirModule()

            val made = withProjectStructure {
                structure.reroot(moved, elsewhere)
                importing(name)
                builder.plannedSdks = picking(sdk, folder = appRoot(name).toNioPath())
                commit(structure.context.modulesConfigurator.moduleModel).map { it.name to rootOf(it) }
            }

            assertEquals(name, listOf("$name-apps-$name" to appRoot(name)), made)
            assertSame("$name's SDK", others, ModuleRootManager.getInstance(moved).sdk)
            assertEquals("$name is an Elixir module", wasElixir, moved.isElixirModule())
        }
    }

    fun testAModelDroppedOnCancelLeavesNoBuildSetting() {
        val build = CompilerWorkspaceConfiguration.getInstance(project).apply { CLEAR_OUTPUT_DIRECTORY = true }
        importing(app("alpha"))

        withModelHolding { model -> commit(model) }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        assertTrue("after Cancel", build.CLEAR_OUTPUT_DIRECTORY)

        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)
        assertTrue("before OK", build.CLEAR_OUTPUT_DIRECTORY)
        WriteAction.run<Throwable>(model::commit)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        assertFalse("after OK", build.CLEAR_OUTPUT_DIRECTORY)
    }

    fun testAnImportInProjectStructureThatAddsNoModuleLeavesTheBuildSetting() {
        val build = CompilerWorkspaceConfiguration.getInstance(project).apply { CLEAR_OUTPUT_DIRECTORY = true }
        app("alpha")
        val cases = mapOf<String, () -> Unit>(
            "none selected" to { builder.list = emptyList() },
            "every one has a module by then" to { moduleAt("alpha", appRoot("alpha")) },
        )

        for ((case, stage) in cases) {
            importing("alpha")
            stage()
            val model = ModuleManager.getInstance(project).getModifiableModel()

            commit(model)
            WriteAction.run<Throwable>(model::commit)
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

            assertTrue(case, build.CLEAR_OUTPUT_DIRECTORY)
        }
    }

    fun testAnAppTakesItsUmbrellasEntryAsItStands() {
        val hubs = pairedForNext("Import hub", "Hub Erlang", testRootDisposable)
        val broken = SdkFixtures.register(SdkFixtures.elixirSdk("Import broken", fakeHome("elixir/broken")), testRootDisposable)
        // Each names the umbrella's folder, whose module takes the entry.
        val umbrellas = mapOf<String, (Module) -> Unit>("none" to {}, "named" to { on(it, hubs) }, "broken" to { on(it, broken) })
        for ((name, stage) in umbrellas) {
            val folder = mixUmbrella(umbrella, name, "${name}_app")
            stage(moduleAt(name, folder))
        }

        val made = importWith { ticked -> assertEquals(umbrellas.keys.map { "${it}_app" }.sorted(), ticked.sorted()) }

        assertEquals(
            mapOf("broken_app" to Named(broken.name), "named_app" to Named(hubs.name), "none_app" to Inherited),
            made.associate { rootOf(it).name to ElixirSdkAssignment.entry(it) }.toSortedMap(),
        )
        rescan()
        val notices = noticesOf(project.service<ProjectSdkConditions>().latest.value!!, analysis = null).flatMap { it.lines }
        assertEquals(listOf("none has no Elixir SDK."), notices.filter { "no Elixir SDK" in it })

        SdkFixtures.makeProjectSdk(project, hubs)
        val inheriting = mixUmbrella(umbrella, "inherits", "inherits_app")
        moduleAt("inherits", inheriting)
        val app = importWith { ticked -> assertEquals(listOf("inherits_app"), ticked) }.single()
        assertTrue("inherits_app inherits", ModuleRootManager.getInstance(app).isSdkInherited)
    }

    fun testAnAppImportedUnderAnUmbrellaChangedInProjectStructureHasItsSdkOnceApplied() {
        val (saved, changed) = listOf("Import saved", "Import changed").map { pairedForNext(it, "$it Erlang", testRootDisposable) }
        for (backToSaved in listOf(false, true)) {
            val name = if (backToSaved) "back" else "stays"
            val hub = moduleAt(name, mixUmbrella(umbrella, name, "${name}_app")).also { on(it, saved) }

            val app = withProjectStructure {
                fun pickForHub(sdk: Sdk) {
                    structure.pendingModel(hub).sdk = structure.projectJdksModel.projectSdks.getValue(sdk)
                }
                pickForHub(changed)
                val wizard = ImportWizard(project, umbrella, wizards, builder).listApps()
                wizard.leaveApps()
                assertTrue(name, wizard.rows.next())
                val made = commit(structure.context.modulesConfigurator.moduleModel).single()
                if (backToSaved) pickForHub(saved)
                structure.apply()
                made
            }

            val expected = Named((if (backToSaved) saved else changed).name)
            assertEquals(name, listOf(expected, expected), listOf(hub, app).map(ElixirSdkAssignment::entry))
        }
    }

    fun testImportingAModuleLeavesTheProjectSdkAndOtherModules() {
        val projects = SdkFixtures.makeProjectSdk(project, pairedForNext("Import project", "Project Erlang", testRootDisposable))
        val others = pairedForNext("Import other", "Other Erlang", testRootDisposable)
        val other = moduleAt("other", tempDir.createVirtualDir("other")).also { on(it, others) }
        val picked = pairedForNext("Import picked", "Picked Erlang", testRootDisposable)
        app("alpha")
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder)
        wizard.showRows().moduleRows.single().pick(picked.name)

        assertTrue(wizard.rows.next())
        val alpha = commit().single()

        assertSame(picked, ModuleRootManager.getInstance(alpha).sdk)
        assertSame(projects, ProjectRootManager.getInstance(project).projectSdk)
        assertSame(others, ModuleRootManager.getInstance(other).sdk)
    }

    fun testAnUntickedAppGetsNoModuleAndIsRecordedAsSeen() {
        importing(app("alpha"), app("beta"))
        builder.list = builder.list.filter { it.name == "alpha" }

        val made = commit()

        assertEquals(listOf(appRoot("alpha")), made.map(::rootOf))
        assertEquals(setOf(appRoot("beta")), project.service<SeenMixProjects>().heldAmong(listOf(appRoot("beta"))))
    }

    fun testAModelDroppedOnCancelLeavesNoModuleAtTheNextOpen() {
        project.service<SeenMixProjects>().seed(emptyList())
        importing(app("alpha"))
        PsiTestUtil.addContentRoot(module, umbrella)
        val before = ModuleManager.getInstance(project).modules.toSet()
        withModelHolding { model -> commit(model) }

        val made = MixSyncTestHelpers.runSuspendOnPooledThread { FoundProjects(project).makeAtOpen() }

        assertEmpty(made)
        assertEquals(before, ModuleManager.getInstance(project).modules.toSet())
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
        val step = mixImportStep(wizard(null), builder)
        importing(app("alpha"), app("beta"))
        step.updateStep()

        assertTrue(step.next())
        val modules = commit()

        assertSame(sdk, ProjectRootManager.getInstance(project).projectSdk)
        assertSize(2, modules)
        for (module in modules) assertTrue("${module.name} inherits", ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testInANewProjectTakingTheEntryTurnsTheToolManagerOn() {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, install("27", "27.3.4"))
        val step = mixImportStep(wizard(null), builder)
        importing(app("alpha"))
        step.takeTheEntry()

        commit()

        assertEquals(elixirSdksAt(elixirHome), listOfNotNull(moduleSdk("alpha")))
        assertEquals(toolManager.name, toolManagerState(project).chosen)
    }

    fun testInAnOpenProjectTheToolManagerAndItsEnvironmentAreSaved() {
        val heard = tookTheEntry(app("alpha"))

        commit()

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureOkSavesTheToolManagerAndItsEnvironmentOnce() {
        val heard = tookTheEntry(app("alpha"), app("beta", reused = true))
        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)
        assertSavedNothing(heard)

        WriteAction.run<Throwable> { model.commit() }

        assertSavedOnce(project, toolManager, heard)
    }

    fun testInProjectStructureCancelSavesNeither() {
        val heard = tookTheEntry(app("alpha"))
        val model = ModuleManager.getInstance(project).getModifiableModel()
        commit(model)

        WriteAction.run<Throwable> { model.dispose() }

        assertSavedNothing(heard)
    }

    fun testAnImportInProjectStructureThatAddsNoModuleSavesNeither() {
        val heard = tookTheEntry(app("alpha"))
        moduleAt("alpha", appRoot("alpha"), JAVA_MODULE)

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
        val alpha = moduleAt("alpha", appRoot("alpha"), JAVA_MODULE)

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
    private fun <T> withModelHolding(vararg names: String, body: (ModifiableModuleModel) -> T): T {
        val model = ModuleManager.getInstance(project).getModifiableModel()
        return try {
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
     * step, in the open project, importing [names].
     */
    private fun tookTheEntry(vararg names: String): List<*> {
        toolManager.pinsTheOffer()
        val heard = settingsChanges(project, testRootDisposable) {}
        val step = mixImportStep(wizard(project), builder)
        importing(*names)
        step.takeTheEntry(environment = true)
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

    /** The modules an import of the whole folder makes with its rows left as they open, once [ticked] checks the apps ticked. */
    private fun importWith(ticked: (List<String>) -> Unit): List<Module> {
        val wizard = ImportWizard(project, umbrella, testRootDisposable, builder).listApps()
        ticked(wizard.ticked)
        wizard.leaveApps()
        assertTrue(wizard.rows.next())
        return commit()
    }

    private fun modulesAt(root: VirtualFile): List<Module> =
        ModuleManager.getInstance(project).modules.filter { root in ModuleRootManager.getInstance(it).contentRoots }

    private fun rootOf(module: Module): VirtualFile = ModuleRootManager.getInstance(module).contentRoots.single()

    /** The root of the app [name] under the umbrella's `apps/`. */
    private fun appRoot(name: String): VirtualFile = umbrella.findFileByRelativePath("apps/$name")!!

    /** The name the import gives app [name]'s module. */
    private fun moduleName(name: String) = moduleNames.getValue(name)

    private fun commit(model: ModifiableModuleModel? = null): List<Module> =
        builder.commit(project, model, DefaultModulesProvider.createForProject(project), null)

    private fun moduleSdk(name: String): Sdk? =
        ModuleManager.getInstance(project).findModuleByName(moduleName(name))?.let { ModuleRootManager.getInstance(it).sdk }
}
