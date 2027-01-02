package org.elixir_lang.sdk.choice

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.ImportWizard
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.mix.project._import.mixProjectIn
import org.elixir_lang.mix.project._import.mixUmbrella
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.OpenedStructure
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.asStored
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.delete
import org.elixir_lang.sdk.condition.namingMissing
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.condition.readOtpMismatch
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.elixir.ProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.node
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.homeField
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.erlang_dependent.popupMessage
import org.elixir_lang.sdk.pendingModel
import org.elixir_lang.sdk.withProjectStructure
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.untrusted
import java.nio.file.Path

/** A wizard's step over the rows, for the modules the wizard will make, driven as the wizard drives it. */
class SdkRowsStepTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()
    private val asked = Asked()
    private var defaultProjectSdk: Sdk? = null

    /** The folder the Mix import's wizard is opened on. */
    private lateinit var workspace: VirtualFile

    /** What the step handed over at each Next. */
    private val given = mutableListOf<PlannedSdks>()

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        table = SdkFixtures.TableSnapshot()
        asked.recordMessages(testRootDisposable)
        toolManager.install(testRootDisposable)
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
        defaultProjectSdk = defaultProjectRoots().projectSdk
        workspace = tempDir.createVirtualDir("workspace")
    }

    override fun tearDown() = runAll(
        { WriteAction.run<Throwable> { defaultProjectRoots().projectSdk = defaultProjectSdk } },
        { SdkDetectionContext.clear() },
        { table.restore() },
        { super.tearDown() },
    )

    fun testANewProjectShowsTheProjectSdkRowThenItsModulesRow() {
        val rows = step(newProject()).sdkRows

        assertEquals(listOf("Project SDK", "demo"), rows.rows.map { it.name })
    }

    fun testTheProjectSdkRowOpensOnTheNewestWorkingElixir() {
        val older = working("Step older", "1.17.3")
        val newest = working("Step newest")
        SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.19.0", "27")), testRootDisposable)
        // Every new project takes the default project's SDK, so it isn't one the user chose for this one.
        WriteAction.run<Throwable> { defaultProjectRoots().projectSdk = older }
        val step = step(newProject())

        assertEquals("Step newest", step.sdkRows.projectRow!!.shown)

        assertTrue(step.next())
        assertSame(newest, given.single().projectSdk)
    }

    fun testTheModulesRowOpensOnProjectSdk() {
        val newest = working("Step newest")
        val step = step(newProject())

        assertEquals(PROJECT_SDK, step.moduleRow.shown)

        assertTrue(step.next())
        assertEquals(listOf<RowPick>(RowPick.Inherit), given.single().picks.values.toList())
        assertSame("what mix new runs on", newest, given.single().sdk)
    }

    fun testNewModuleOffersProjectSdkWhenTheOpenProjectsIsElixir() {
        val sdk = SdkFixtures.makeProjectSdk(project, working("Step project"))
        working("Step newer", "1.19.0")
        val step = step(openProject())

        assertNull("a Project SDK row", step.sdkRows.projectRow)
        assertEquals(PROJECT_SDK, step.moduleRow.shown)
        assertEquals("Project SDK Step project", step.moduleRow.drawn)

        assertTrue(step.next())
        assertNull(given.single().projectSdk)
        assertEquals(listOf<RowPick>(RowPick.Inherit), given.single().picks.values.toList())
        assertSame("what mix new runs on", sdk, given.single().sdk)
    }

    fun testAModuleInheritingTheOpenProjectsSdkFollowsItsRepair() {
        val sdk = SdkFixtures.makeProjectSdk(project, SdkFixtures.register(SdkFixtures.elixirSdk("Step project", elixirInstall("1.18.4", "27"))))
        val step = step(openProject())
        assertFalse(step.next())

        SdkFixtures.commitPairing(sdk, registeredErlang("Step Erlang", install("27", "27.3.4")))
        SdkFixtures.settle()

        assertEquals("Project SDK Step project", step.moduleRow.drawn)
        assertEquals(emptyMap<String, String>(), step.outlined())
        assertTrue(step.next())
    }

    /** Manage SDKs... opens Project Structure, whose Project page changes the project's SDK. */
    fun testAModuleInheritsTheSdkTheProjectIsGivenWhileTheWizardIsOpen() {
        SdkFixtures.makeProjectSdk(project, working("Step project"))
        val step = step(openProject())

        val other = SdkFixtures.makeProjectSdk(project, working("Step other"))
        SdkFixtures.settle()

        assertEquals("Project SDK Step other", step.moduleRow.drawn)
        assertTrue(step.next())
        assertSame("what mix new runs on", other, given.single().sdk)
    }

    fun testAProjectGivenItsFirstElixirSdkWhileTheWizardIsOpenOffersIt() {
        val step = step(openProject())
        assertEquals(NONE, step.moduleRow.shown)

        SdkFixtures.makeProjectSdk(project, working("Step project"))
        SdkFixtures.settle()

        assertEquals("Project SDK Step project", step.moduleRow.drawn)
        assertTrue(step.next())
    }

    fun testAWorkingSdkGivenToTheProjectEndsTheOutlineOfARowThatInherits() {
        SdkFixtures.makeProjectSdk(project, SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.18.4", "27"))))
        val working = working("Step working")
        val step = step(openProject())
        assertRefused(step, UNPAIRED to step.moduleRow)

        SdkFixtures.makeProjectSdk(project, working)
        SdkFixtures.settle()

        assertEquals(emptyMap<String, String>(), step.outlined())
        assertTrue(step.next())
    }

    fun testARowOpensOnNoneOnceTheProjectHasNoElixirSdk() {
        SdkFixtures.makeProjectSdk(project, working("Step project"))
        val step = step(openProject())
        assertEquals(PROJECT_SDK, step.moduleRow.shown)

        SdkFixtures.setProjectSdk(project, null)
        SdkFixtures.settle()

        assertEquals(NONE, step.moduleRow.shown)
        assertRefused(step, NO_SDK to step.moduleRow)
    }

    fun testTheImportInAnOpenElixirProjectOpensOnProjectSdk() {
        SdkFixtures.makeProjectSdk(project, working("Step project"))
        mixExs(workspace, "app")

        assertEquals("Project SDK Step project", import(project).showRows().moduleRows.single().drawn)
    }

    @Suppress("KotlinMisorderedAssertEqualsArguments")
    fun testOnImportModuleTheRowIsTheFolderChosens() {
        val open = tempDir.createVirtualDir("open").also { mixExs(it, "open") }
        mixExs(workspace, "chosen")
        toolManager.pinsAnotherIn(workspace.toNioPath())
        // Import Module's wizard works in the open project's folder, and hands the folder chosen to the builder once the steps are built.
        val row = ImportWizard(project, workspace, testRootDisposable, directory = open.path).showRows().moduleRows.single()

        assertEquals("chosen", row.name)
        assertEquals(workspace.toNioPath(), SdkDetectionContext.resolve())
        waitForEntry(row, FOLDER_ENTRY)
    }

    fun testTheImportShowsARowPerTopLevelMixProject() {
        mixUmbrella(workspace, "hub", "alpha", "beta")
        mixUmbrella(workspace, "portal", "gate")
        mixProjectIn(VfsTestUtil.createDir(workspace, "solo"), "solo")

        assertEquals(listOf("hub", "portal", "solo"), import(project).showRows().rows.map { it.name })
        assertEquals(listOf("Project SDK", "hub", "portal", "solo"), import(null).showRows().rows.map { it.name })
    }

    fun testAnUmbrellasRowListsItsApps() {
        mixUmbrella(workspace, "hub", "alpha", "beta", "gamma")

        val all = import(project).apply { showRows() }
        assertNotNull(all.rows.component.shown { it == "umbrella: alpha, beta, gamma use hub's SDK" })

        val some = import(project).apply { showRows("hub", "beta") }
        assertNotNull("the ticked ones only", some.rows.component.shown { it == "umbrella: beta uses hub's SDK" })
    }

    fun testAnUntickedAppHasNoRow() {
        for (name in listOf("one", "other")) mixProjectIn(VfsTestUtil.createDir(workspace, name), name)

        assertEquals(listOf("other"), import(project).showRows("other").rows.map { it.name })
    }

    fun testCreatingAProjectOffersAnUntrustedFoldersPins() {
        toolManager.pinsTheOffer()
        mixExs(workspace, "app")

        untrusted(workspace.toNioPath()) {
            waitForEntry(import(null).showRows().moduleRows.single())
        }
    }

    fun testAddingToATrustedProjectOffersAnOutsideFoldersPins() {
        toolManager.pinsTheOffer()
        mixExs(workspace, "app")

        untrusted(workspace.toNioPath()) {
            waitForEntry(import(project).showRows().moduleRows.single())
        }
    }

    fun testImportingAModuleHasNoProjectSdkRow() {
        mixExs(workspace, "app")

        assertNull(import(project).showRows().projectRow)
    }

    fun testImportingAModuleUnderAJdkProjectOpensOnNone() {
        SdkFixtures.projectJdk(project, "Step JDK", testRootDisposable)
        working("Step working")
        mixExs(workspace, "app")
        val wizard = import(project)

        val row = wizard.showRows().moduleRows.single()

        assertTrue(row.showsNone)
        assertRefused(wizard.rows, NO_SDK to row)
    }

    fun testAnAppWhoseUmbrellaHasAModuleTakesItsSdk() {
        val hubs = working("Step hub")
        SdkFixtures.makeProjectSdk(project, working("Step project"))
        val umbrellas = mapOf<String, (VirtualFile) -> Unit>(
            "inherits" to { moduleAt("inherits", it) },
            "names" to { on(moduleAt("names", it), hubs) },
            "java" to { moduleAt("java", it, JAVA_MODULE) },
        )
        for ((name, stage) in umbrellas) stage(mixUmbrella(workspace, name, "${name}_app"))
        val wizard = import(project)

        val rows = wizard.showRows("inherits_app", "names_app", "java_app")

        assertEquals(
            mapOf("inherits_app" to "Project SDK Step project", "java_app" to "Project SDK Step project", "names_app" to hubs.name),
            rows.rows.associate { it.name to if (it.shown == PROJECT_SDK) it.drawn else it.shown }.toSortedMap(),
        )
        for (name in umbrellas.keys) {
            assertNotNull(name, wizard.rows.component.shown { it == "umbrella: ${name}_app uses $name's SDK" })
        }
        assertTrue(wizard.rows.next())

        withProjectStructure {
            val unapplied = mixUmbrella(workspace, "unapplied", "unapplied_app")
            add("unapplied", ELIXIR_MODULE_TYPE_ID, unapplied)
            val inDialog = import(project, wizards)
            assertEquals("Project SDK Step project", inDialog.showRows("unapplied_app").rows.single().drawn)
            assertNotNull(inDialog.rows.component.shown { it == "umbrella: unapplied_app uses unapplied's SDK" })
        }

        withProjectStructure {
            // Its module page, once opened, holds the dialog's copy of the SDK.
            structure.pendingModel(ModuleManager.getInstance(project).findModuleByName("names")!!)
            val opened = import(project, wizards)
            val row = opened.showRows("names_app").rows.single()
            assertEquals(hubs.name, row.shown)
            assertTrue(opened.rows.next())
        }
    }

    fun testChangingThatAppsSdkIsRefused() {
        on(moduleAt("hub", mixUmbrella(workspace, "hub", "gamma")), working("Step hub"))
        working("Step other")
        val wizard = import(project)
        val row = wizard.showRows().moduleRows.single()

        row.pick("Step other")

        assertFalse(wizard.rows.next())
        assertEquals(mapOf("gamma" to "gamma is an app of hub, so it uses hub's Elixir SDK."), wizard.rows.outlined())
        row.pick("Step hub")
        assertTrue("picked back", wizard.rows.next())
    }

    fun testAnAppShowsItsUmbrellasMissingSdkAndCreateGoesOn() {
        val broken = SdkFixtures.register(SdkFixtures.elixirSdk("Step broken", elixirInstall("1.18.4", "27")))
        moduleAt("none", mixUmbrella(workspace, "none", "none_app"))
        on(moduleAt("broken", mixUmbrella(workspace, "broken", "broken_app")), broken)
        val wizard = import(project)

        val rows = wizard.showRows()

        assertEquals(mapOf("broken_app" to broken.name, "none_app" to NONE), rows.rows.associate { it.name to it.shown }.toSortedMap())
        for (condition in listOf("none has no Elixir SDK.", "Elixir SDK 'Step broken' has no Erlang SDK.")) {
            assertNotNull(condition, wizard.rows.component.shown { it == condition })
        }
        assertTrue(wizard.rows.next())

        val erlang = registeredErlang("Step Erlang", install("27", "27.3.4"))
        withProjectStructure {
            SdkFixtures.commitPairing(structure.projectJdksModel.projectSdks.getValue(broken), erlang)
            val paired = import(project, wizards)
            assertEquals(broken.name, paired.showRows("broken_app").rows.single().shown)
            assertNull("paired in the dialog", paired.rows.component.shown { "has no Erlang SDK" in it })
        }
    }

    fun testAnAppsEditSdkShowsBesideItsReasonAndStaysOnceNextIsRefusedForAnotherRow() {
        val broken = SdkFixtures.register(SdkFixtures.elixirSdk("Step broken", elixirInstall("1.18.4", "27")))
        on(moduleAt("broken", mixUmbrella(workspace, "broken", "broken_app")), broken)
        mixProjectIn(VfsTestUtil.createDir(workspace, "plain"), "plain")
        val wizard = import(project)
        val rows = wizard.showRows().rows
        assertEquals(setOf("broken_app", "plain"), rows.map { it.name }.toSet())
        val app = rows.single { it.name == "broken_app" }
        val plain = rows.single { it.name == "plain" }
        assertTrue("as the step opens", app.edit.isVisible)
        assertEquals(emptyMap<String, String>(), wizard.rows.outlined())

        assertFalse(wizard.rows.next())
        assertTrue(app.edit.isVisible)
        plain.pick(broken.name)
        SdkFixtures.settle()

        assertEquals(setOf("plain"), wizard.rows.outlined().keys)
        assertTrue(app.edit.isVisible)
    }

    fun testAnSdkOnlyProjectStructureHoldsIsNoMissingSdk() {
        val hub = moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        val erlang = registeredErlang("Step Erlang", install("27", "27.3.4"))
        val inTable = working("Step table")
        val forms = mapOf<String, OpenedStructure.() -> Pair<Sdk, String>>(
            "added in the dialog" to {
                val added = SdkFixtures.commitPairing(SdkFixtures.elixirSdk("Step dialog", elixirInstall("1.18.4", "27")), erlang)
                SdkFixtures.loadHome(added)
                structure.projectJdksModel.addSdk(added)
                structure.projectJdksModel.projectSdks.getValue(added) to "Step dialog"
            },
            // The rows list the table's SDKs by their names there.
            "renamed in the dialog" to {
                val copy = structure.projectJdksModel.projectSdks.getValue(inTable)
                SdkFixtures.commit(copy) { name = "Step renamed" }
                copy to "Step table"
            },
        )
        val wanted = mutableMapOf<String, String>()
        val left = mutableMapOf<String, String>()

        for ((form, make) in forms) withProjectStructure {
            val (sdk, shown) = make()
            structure.pendingModel(hub).sdk = sdk
            val wizard = import(project, wizards)
            val rows = wizard.showRows("hub_app")

            assertNull(form, wizard.rows.component.shown { "doesn't exist" in it })
            wanted[form] = shown
            left[form] = rows.rows.single().shown
            assertTrue(form, wizard.rows.next())
        }

        assertEquals(wanted.entries.joinToString("\n"), left.entries.joinToString("\n"))
    }

    fun testAnSdkOnlyProjectStructureHoldsIsInvalidWhereItDoesNotRun() {
        val folder = mixUmbrella(workspace, "hub", "hub_app")
        val hub = moduleAt("hub", folder)
        withProjectStructure {
            val sdks = structure.projectJdksModel
            val added = SdkFixtures.elixirSdk("Step dialog", elixirInstall("1.18.4", "27")).also(SdkFixtures::loadHome).also(sdks::addSdk)
            structure.pendingModel(hub).sdk = sdks.projectSdks.getValue(added)
            val app = UmbrellasApp(PlannedModule("hub_app", folder.toNioPath()), hub, folder.toNioPath()) { structure.pendingModel(hub) }

            val rows = SdkRows(
                project, anotherMachine(testRootDisposable), InheritedSdk(sdks), listOf(app), { ProcessStart.InProject(project) }, wizards,
            )

            assertEquals("invalid Step dialog", rows.rows.single().shown)
        }
    }

    fun testAnUnchangedRowWarnsOfItsModulesOtpMismatch() {
        val (mismatched, erlang) = otpMismatched("Step mismatched")
        working("Step good")
        SdkFixtures.makeProjectSdk(project, mismatched)
        val umbrellas = listOf("inherits", "names").map { moduleAt(it, mixUmbrella(workspace, it, "${it}_app")) }
        on(umbrellas.last(), mismatched)
        moduleAt("java", VfsTestUtil.createDir(workspace, "plain").also { mixExs(it, "plain") }, JAVA_MODULE)
        fun ImportWizard.warned(): Map<String, String> =
            rows.sdkRows.check().associate { info ->
                assertTrue(info.message, info.warning && info.okEnabled)
                rows.sdkRows.rows.single { it.combo === info.component }.name to info.message
            }
        val apps = listOf("inherits_app", "names_app").associateWith { OTP_MISMATCH }

        val wizard = import(project)
        val rows = wizard.showRows("inherits_app", "names_app", "plain")
        assertEquals(apps + ("java" to OTP_MISMATCH), wizard.warned())
        rows.rows.single { it.name == "inherits_app" }.pick("Step good")
        assertEquals(
            "the umbrella's present SDK says nothing of a pick",
            setOf("inherits_app is an app of inherits, so it uses inherits's Elixir SDK.", OTP_MISMATCH),
            rows.check().map(ValidationInfo::message).toSet(),
        )
        rows.rows.single { it.name == "inherits_app" }.pick(PROJECT_SDK)
        assertTrue(wizard.rows.next())

        withProjectStructure {
            val sdks = structure.projectJdksModel
            val added = SdkFixtures.commitPairing(SdkFixtures.elixirSdk("Step dialog", mismatched.homePath!!), erlang)
            sdks.addSdk(added.also(SdkFixtures::loadHome))
            for (module in umbrellas) structure.pendingModel(module).sdk = sdks.projectSdks.getValue(added)
            readOtpMismatch(erlang.homePath!!, mismatched.homePath!!)

            val inDialog = import(project, wizards).also { it.showRows("inherits_app", "names_app") }

            assertEquals("only in the dialog", apps, inDialog.warned())
        }
    }

    fun testAJavaModuleOnItsOwnSdkUnderAJdkWarnsOfItsOtpMismatch() {
        val (mismatched, _) = otpMismatched("Step mismatched")
        SdkFixtures.projectJdk(project, "Step JDK", testRootDisposable)
        val java = moduleAt("java", VfsTestUtil.createDir(workspace, "plain").also { mixExs(it, "plain") }, JAVA_MODULE)
        ModuleRootModificationUtil.setModuleSdk(java, mismatched)
        val wizard = import(project)

        val rows = wizard.showRows()

        assertTrue(rows.rows.single().showsNone)
        val said = rows.check()
        assertEquals(listOf(OTP_MISMATCH), said.map(ValidationInfo::message))
        assertTrue(said.all { it.warning && it.okEnabled })
        assertTrue(wizard.rows.next())
    }

    fun testAnAppPickedBackToNoneTakesTheSdkItsUmbrellaIsGivenMeanwhile() {
        val hub = moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        working("Step picked")
        val given = working("Step given")
        val wizard = import(project)
        val rows = wizard.showRows()
        val app = rows.rows.single()
        app.pick("Step picked")
        app.pick(NONE)

        on(hub, given)
        SdkFixtures.settle()

        assertEquals("Step given" to emptyList<String>(), app.shown to rows.check().map(ValidationInfo::message))
        assertTrue(wizard.rows.next())
    }

    fun testAnAppWhoseUmbrellasSdkIsThenRemovedShowsItMissingAndCreateGoesOn() {
        val removed = working("Step hub")
        on(moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app")), removed)
        val wizard = import(project)
        val rows = wizard.showRows()

        delete(removed)
        SdkFixtures.settle()

        assertEquals("invalid Step hub" to emptyList<String>(), rows.rows.single().shown to rows.check().map(ValidationInfo::message))
        assertNotNull(wizard.rows.component.shown { it == "hub's Elixir SDK 'Step hub' doesn't exist." })
        assertTrue(wizard.rows.next())
    }

    fun testAnAppsPickThatIsThenRemovedIsRefused() {
        moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        val picked = working("Step picked")
        val wizard = import(project)
        val rows = wizard.showRows()
        rows.rows.single().pick("Step picked")

        delete(picked)
        SdkFixtures.settle()

        assertEquals(
            "invalid Step picked" to listOf("hub_app is an app of hub, so it uses hub's Elixir SDK."),
            rows.rows.single().shown to rows.check().map(ValidationInfo::message),
        )
        assertFalse(wizard.rows.next())
    }

    fun testAnAppWhosePickIsRemovedTakesTheSdkItsUmbrellaIsGiven() {
        val hub = moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        val picked = working("Step picked")
        val given = working("Step given")
        val wizard = import(project)
        val rows = wizard.showRows()
        rows.rows.single().pick("Step picked")
        delete(picked)
        SdkFixtures.settle()

        on(hub, given)
        SdkFixtures.settle()

        assertEquals("Step given" to emptyList<String>(), rows.rows.single().shown to rows.check().map(ValidationInfo::message))
        assertTrue(wizard.rows.next())
    }

    fun testAnAppPickedToNoneOverItsUmbrellasSdkTakesTheNextOneTheUmbrellaIsGiven() {
        val hub = moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        val first = working("Step first")
        val given = working("Step given")
        val wizard = import(project)
        val rows = wizard.showRows()
        on(hub, first)
        SdkFixtures.settle()
        assertEquals("Step first", rows.rows.single().shown)
        rows.rows.single().pick(NONE)

        on(hub, given)
        SdkFixtures.settle()

        assertEquals("Step given" to emptyList<String>(), rows.rows.single().shown to rows.check().map(ValidationInfo::message))
        assertTrue(wizard.rows.next())
    }

    fun testAnAppNamesTheProjectSdkItsUmbrellaInheritsThatTheTableLost() {
        moduleAt("hub", mixUmbrella(workspace, "hub", "hub_app"))
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).setProjectSdkName("Step gone", Type.instance.name) }
        val wizard = import(project)

        assertTrue(wizard.showRows().rows.single().showsNone)

        assertNotNull(wizard.rows.component.shown { it == "hub's Elixir SDK 'Step gone' doesn't exist." })
        assertTrue(wizard.rows.next())
    }

    fun testAppsOfAnUntickedUmbrellaWithNoModuleHaveARowEach() {
        val sdks = listOf("Step one", "Step other").map(::working)
        mixUmbrella(workspace, "hub", "alpha", "beta")
        val wizard = import(project)

        val rows = wizard.showRows("alpha", "beta")

        assertEquals(listOf("alpha", "beta"), rows.rows.map { it.name })
        for ((row, sdk) in rows.moduleRows zip sdks) row.pick(sdk.name)
        assertTrue(wizard.rows.next())
        assertEquals(sdks.map(RowPick::Own), wizard.builder.plannedSdks!!.picks.values.toList())
    }

    fun testProjectStructuresUnappliedProjectSdkIsOffered() {
        mixExs(workspace, "app")
        val otp = install("27", "27.3.4")
        // Project Structure lists what the table has as it opens.
        val inTable = working("Step table")
        val tableErlang = registeredErlang("Step Erlang", otp)
        val unpaired = SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.18.4", "27")), testRootDisposable)
        val (mismatched, tableMismatched) = otpMismatched("Step mismatched")
        val newErlang = registeredErlang("Step new Erlang", install("29", "29.0.6"))
        fun OpenedStructure.addedInDialog(sdk: Sdk): Sdk = sdk.also(SdkFixtures::loadHome).also(structure.projectJdksModel::addSdk)
        fun elixir(name: String, erlang: Sdk) = SdkFixtures.commitPairing(SdkFixtures.elixirSdk(name, elixirInstall("1.18.4", "27")), erlang)
        val forms = mapOf<String, OpenedStructure.() -> Sdk>(
            "in the table" to { inTable },
            "only in the dialog" to { addedInDialog(elixir("Step dialog", tableErlang)) },
            "only in the dialog, as its Erlang SDK" to {
                addedInDialog(elixir("Step both", addedInDialog(SdkFixtures.erlangSdk("Step dialog Erlang", otp))))
            },
            "in the table, paired with the right OTP in the dialog" to {
                // The pages Project Structure opened read the homes, which hold no versions.
                readOtpMismatch(tableMismatched.homePath!!, mismatched.homePath!!)
                SdkFixtures.commitPairing(structure.projectJdksModel.projectSdks.getValue(mismatched), newErlang)
            },
            "in the table, paired in the dialog" to {
                SdkFixtures.commitPairing(structure.projectJdksModel.projectSdks.getValue(unpaired), tableErlang)
            },
        )

        for ((form, sdk) in forms) withProjectStructure {
            val picked = sdk().also(::pickProjectSdk)
            val wizard = import(project, wizards)

            val row = wizard.showRows().moduleRows.single()

            assertEquals(form, "Project SDK ${picked.name}", row.drawn)
            val goesOn = wizard.rows.next()
            assertEquals(form, emptyList<String>(), wizard.rows.sdkRows.check().map(ValidationInfo::message))
            assertTrue(form, goesOn)
        }
    }

    fun testWhatEditSdkSavesOverProjectStructureOutlivesItsOk() {
        mixExs(workspace, "app")
        val erlang = registeredErlang("Step Erlang", install("27", "27.3.4"))
        val home = elixirInstall("1.18.4", "27")
        // The link's page saves another home, an Erlang SDK, and a name when it has one.
        var savedName: String? = null
        sdkDialogSaves { sdk ->
            SdkFixtures.commitHome(sdk, home)
            SdkFixtures.commitPairing(sdk, erlang)
            savedName?.let { SdkFixtures.commit(sdk) { name = it } }
        }
        // What Project Structure holds unapplied, and the name its OK then leaves the SDK.
        val unapplied = mapOf<String, OpenedStructure.(Sdk) -> String>(
            "another SDK" to {
                structure.projectJdksModel.addSdk(SdkFixtures.erlangSdk("Step added", install("26", "26.2.5")))
                "Step renamed".also { savedName = it }
            },
            "a name typed on its page" to { sdk ->
                savedName = null
                val copy = structure.projectJdksModel.projectSdks.getValue(sdk)
                "Step typed".also { SdkPageInDialog.getInstance().sdkListOf(structure.projectJdksModel, null, copy)!!.rename(copy, it) }
            },
        )

        for ((change, make) in unapplied) {
            val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Step $change", elixirInstall("1.18.4", "27")), testRootDisposable)
            withProjectStructure {
                structure.select(structure.projectJdksModel.projectSdks.getValue(sdk), false)
                SdkFixtures.settle()
                val name = make(sdk)
                val wizard = import(project, wizards)
                val row = wizard.showRows().moduleRows.single()
                row.pick(sdk.name)
                assertFalse(change, wizard.rows.next())
                assertEquals(change, mapOf("app" to UNPAIRED), wizard.rows.outlined())

                row.edit.doClick()
                SdkFixtures.settle()

                assertEquals(change, emptyMap<String, String>(), wizard.rows.outlined())
                assertTrue(change, wizard.rows.next())

                structure.apply()
                assertEquals(change, Triple(name, asStored(home), erlang.name), Triple(sdk.name, sdk.homePath, storedErlangName(sdk)))
            }
        }
    }

    fun testAnErlangSdkAddedInTheSdkDialogOverProjectStructurePairsTheRow() {
        mixExs(workspace, "app")
        for (pageOpen in listOf(false, true)) {
            val case = if (pageOpen) "its page open" else "no page open"
            val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Step $case", elixirInstall("1.18.4", "27")), testRootDisposable)
            sdkDialogSaves { SdkFixtures.commitPairing(it, registeredErlang("Step added $case", install("27", "27.3.4"))) }

            withProjectStructure {
                val sdks = structure.projectJdksModel
                // Its OK writes its SDKs only when one has something unapplied.
                sdks.addSdk(SdkFixtures.erlangSdk("Step unapplied $case", install("26", "26.2.5")))
                if (pageOpen) structure.select(sdks.projectSdks.getValue(sdk), false)
                SdkFixtures.settle()
                val wizard = import(project, wizards)
                val row = wizard.showRows().moduleRows.single()
                row.pick(sdk.name)
                assertFalse(case, wizard.rows.next())
                assertEquals(case, mapOf("app" to UNPAIRED), wizard.rows.outlined())

                row.edit.doClick()
                SdkFixtures.settle()

                assertEquals(case, emptyMap<String, String>(), wizard.rows.outlined())
                assertTrue(case, wizard.rows.next())
                structure.apply()
            }

            assertEquals(case, "Step added $case", storedErlangName(sdk))
        }
    }

    fun testAnErlangSdkMovedInTheSdkDialogOverProjectStructureStaysMoved() {
        mixExs(workspace, "app")
        val ways = mapOf<String, (SdkRows.Row, Sdk) -> Unit>(
            "edited" to { row, sdk ->
                row.pick(sdk.name)
                SdkFixtures.settle()
                row.edit.doClick()
            },
            "added" to { row, _ -> row.pickDetected() },
        )
        SdkFixtures.detectsElixir(elixirInstall("1.18.4", "27"), testRootDisposable)
        val wanted = mutableMapOf<String, Triple<Map<String, String>, String?, String?>>()
        val left = mutableMapOf<String, Triple<Map<String, String>, String?, String?>>()

        for ((way, open) in ways) {
            val erlang = registeredErlang("Step $way moved", fakeHome("erlang/gone-$way"))
            val other = registeredErlang("Step $way other", install("26", "26.2.5"))
            val sdk = SdkFixtures.commitPairing(working("Step $way"), erlang)
            val (moved, unapplied) = install("27", "27.3.4") to install("28", "28.0.1")
            sdkDialogSaves {
                SdkFixtures.commitHome(erlang, moved)
                SdkFixtures.commitPairing(it, erlang)
            }
            withProjectStructure {
                val sdks = structure.projectJdksModel
                sdks.addSdk(SdkFixtures.erlangSdk("Step $way unapplied", install("26", "26.2.5")))
                SdkFixtures.commitHome(sdks.projectSdks.getValue(other), unapplied)
                val wizard = import(project, wizards)

                open(wizard.showRows().moduleRows.single(), sdk)
                SdkFixtures.settle()

                wizard.rows.next()
                val refused = wizard.rows.outlined()
                structure.apply()

                wanted[way] = Triple(emptyMap(), asStored(moved), asStored(unapplied))
                left[way] = Triple(refused, erlang.homePath, other.homePath)
            }
        }

        assertEquals(wanted.entries.joinToString("\n"), left.entries.joinToString("\n"))
    }

    fun testAnErlangSdkChangedAgainInTheSdkDialogOverProjectStructureKeepsTheLastSave() {
        mixExs(workspace, "app")
        // What each of the SDK dialog's saves leaves the Erlang SDK; the first is still refused.
        val saves = mapOf(
            "moved twice" to listOf(null to fakeHome("erlang/gone too"), null to install("27", "27.3.4")),
            "moved and renamed" to listOf("Step new name" to install("28", "28.0.1")),
        )
        val wanted = mutableMapOf<String, Pair<String, String?>>()
        val left = mutableMapOf<String, Pair<String, String?>>()

        for ((case, changes) in saves) {
            val erlang = registeredErlang("Step $case", fakeHome("erlang/gone $case"))
            val sdk = SdkFixtures.commitPairing(working("Step Elixir $case"), erlang)
            val next = changes.iterator()
            sdkDialogSaves {
                val (newName, home) = next.next()
                SdkFixtures.commitHome(erlang, home)
                newName?.let { name -> SdkFixtures.commit(erlang) { this.name = name } }
                SdkFixtures.commitPairing(it, erlang)
            }

            withProjectStructure {
                val sdks = structure.projectJdksModel
                // Its OK writes its SDKs only when one has something unapplied, and applies the pages only when a page opened has.
                sdks.addSdk(SdkFixtures.erlangSdk("Step $case unapplied", install("26", "26.2.5")))
                structure.select(sdks.projectSdks.getValue(erlang), false)
                SdkFixtures.settle()
                val row = import(project, wizards).showRows().moduleRows.single()
                row.pick(sdk.name)
                SdkFixtures.settle()
                repeat(changes.size) {
                    row.edit.doClick()
                    SdkFixtures.settle()
                }
                structure.apply()
            }

            assertFalse("$case: every save ran", next.hasNext())
            wanted[case] = (changes.last().first ?: "Step $case") to asStored(changes.last().second)
            left[case] = erlang.name to erlang.homePath
        }

        assertEquals(wanted.entries.joinToString("\n"), left.entries.joinToString("\n"))
    }

    fun testAHomeAppliedInProjectStructureGivesWayToTheSdkDialogs() {
        mixExs(workspace, "app")
        val erlang = registeredErlang("Step moved", fakeHome("erlang/gone"))
        val sdk = SdkFixtures.commitPairing(working("Step working"), erlang)
        val applied = mapOf(erlang to fakeHome("erlang/gone too"), working("Step other") to fakeHome("elixir/gone"))
        val saved = applied.keys.zip(listOf(install("27", "27.3.4"), elixirInstall("1.17.3", "27"))).toMap()
        sdkDialogSaves {
            saved.forEach(SdkFixtures::commitHome)
            SdkFixtures.commitPairing(it, erlang)
        }

        withProjectStructure {
            applied.forEach { (changed, home) -> pickHome(changed, home) }
            structure.apply()
            assertEquals("Apply saved them", applied.values.map(SdkFixtures::asStored), applied.keys.map { it.homePath })
            val row = import(project, wizards).showRows().moduleRows.single()
            row.pick(sdk.name)
            SdkFixtures.settle()

            row.edit.doClick()
            SdkFixtures.settle()
            structure.apply()
        }

        assertEquals(saved.values.map(SdkFixtures::asStored), saved.keys.map { it.homePath })
    }

    /** Its page, once built, lists its Erlang SDK's code paths, which it lacks. */
    fun testAnSdkLackingItsErlangPathsAndLeftAloneInProjectStructureTakesTheSdkDialogsHome() {
        mixExs(workspace, "app")
        val sdk = SdkFixtures.commitPairing(working("Step working"), registeredErlang("Step gone", fakeHome("erlang/gone")))
        val erlang = SdkFixtures.withCodePaths(registeredErlang("Step Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4")))
        val other = pairedElixir("Step other", elixirInstall("1.18.4", "27"), erlang)
        assertFalse("precondition", SdkFixtures.hasErlangClasspath(other, erlang))
        val saved = elixirInstall("1.17.3", "27")
        sdkDialogSaves { SdkFixtures.commitHome(other, saved) }

        withProjectStructure {
            // Its OK writes its SDKs only when one has something unapplied.
            structure.projectJdksModel.addSdk(SdkFixtures.erlangSdk("Step unapplied", install("26", "26.2.5")))
            val row = import(project, wizards).showRows().moduleRows.single()
            row.pick(sdk.name)
            SdkFixtures.settle()

            row.edit.doClick()
            SdkFixtures.settle()
            structure.apply()
        }

        assertEquals(asStored(saved), other.homePath)
    }

    fun testANameAPageInProjectStructureGaveItsSdkGivesWayToTheSdkDialogs() {
        mixExs(workspace, "app")
        val erlang = registeredErlang("Step Erlang", install("27", "27.3.4"))
        val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Step named", fakeHome("elixir/gone")), testRootDisposable)
        SdkFixtures.commitPairing(sdk, erlang, namedByPlugin = true)
        val (picked, saved) = elixirInstall("1.18.4", "27") to elixirInstall("1.17.3", "27")
        sdkDialogSaves { SdkFixtures.commitHome(it, saved) }

        withProjectStructure {
            val sdks = structure.projectJdksModel
            val copy = sdks.projectSdks.getValue(sdk)
            val list = SdkPageInDialog.getInstance().sdkListOf(sdks, null, copy)!!
            pickHome(sdk, picked)
            SdkFixtures.waitUntil("the page names its row for the home picked") { list.nameOf(copy) != sdk.name }
            val row = import(project, wizards).showRows().moduleRows.single()
            row.pick(sdk.name)
            SdkFixtures.settle()

            row.edit.doClick()
            SdkFixtures.settle()
            structure.apply()
        }

        assertEquals("Step named" to asStored(saved), sdk.name to sdk.homePath)
    }

    fun testAHomePickedOnAnotherSdksPageInProjectStructureOutlivesTheSdkDialog() {
        mixExs(workspace, "app")
        val erlang = registeredErlang("Step moved", fakeHome("erlang/gone"))
        val sdk = SdkFixtures.commitPairing(working("Step working"), erlang)
        val (moved, picked) = install("27", "27.3.4") to install("28", "28.0.1")
        sdkDialogSaves {
            SdkFixtures.commitHome(erlang, moved)
            SdkFixtures.commitPairing(it, erlang)
        }

        withProjectStructure {
            pickHome(erlang, picked)
            val row = import(project, wizards).showRows().moduleRows.single()
            row.pick(sdk.name)
            SdkFixtures.settle()

            row.edit.doClick()
            SdkFixtures.settle()
            assertEquals("the SDK dialog moved it", asStored(moved), erlang.homePath)
            structure.apply()
        }

        assertEquals(asStored(picked), erlang.homePath)
    }

    fun testAJavaModulesRowOffersOnlyTheProjectSdkAndCreateGoesOn() {
        val root = VfsTestUtil.createDir(workspace, "app").also { mixExs(it, "app") }
        val java = moduleAt("java", root, JAVA_MODULE)
        val other = working("Step other")
        val projects = SdkFixtures.makeProjectSdk(project, working("Step project"))

        val elixir = import(project)
        val row = elixir.showRows().rows.single()
        assertEquals("java", row.name)
        assertEquals("Project SDK ${projects.name}", row.drawn)
        assertEquals(listOf(PROJECT_SDK), row.listed)
        assertTrue(elixir.rows.next())

        SdkFixtures.projectJdk(project, "Step JDK", testRootDisposable)
        val jdk = import(project)
        assertTrue(jdk.showRows().rows.single().showsNone)
        assertNotNull(jdk.rows.component.shown { it == "java has no Elixir SDK." })
        assertTrue(jdk.rows.next())

        ModuleRootModificationUtil.setModuleSdk(java, other)
        val own = import(project)
        own.showRows()
        assertNull("it reads its own", own.rows.component.shown { "Elixir SDK" in it })
        assertTrue(own.rows.next())

        namingMissing(java, "Step gone")
        val gone = import(project)
        gone.showRows()
        assertNotNull(gone.rows.component.shown { it == "java's Elixir SDK 'Step gone' doesn't exist." })
        assertTrue(gone.rows.next())
    }

    fun testNewModuleUnderAJdkProjectOpensOnNone() {
        SdkFixtures.projectJdk(project, "Step JDK", testRootDisposable)
        working("Step working")

        val step = step(openProject())

        assertTrue(step.moduleRow.showsNone)
        assertFalse(PROJECT_SDK in step.moduleRow.listed)
        assertRefused(step, NO_SDK to step.moduleRow)
    }

    fun testANewModuleInheritingABrokenProjectSdkIsRefused() {
        SdkFixtures.makeProjectSdk(project, SdkFixtures.register(SdkFixtures.elixirSdk("Step broken", elixirInstall("1.18.4", "27"))))
        val step = step(openProject())

        assertEquals(PROJECT_SDK, step.moduleRow.shown)
        assertRefused(step, UNPAIRED to step.moduleRow)
    }

    fun testNextIsRefusedForARowWithNoSdk() {
        val step = step(newProject())

        assertRefused(step, NO_SDK to step.sdkRows.projectRow!!, NO_SDK to step.moduleRow)
    }

    fun testNextIsRefusedForARefusedSdk() {
        working("Step working")
        SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.18.4", "27")))
        val step = step(newProject())

        step.moduleRow.pick("Step unpaired")

        assertRefused(step, UNPAIRED to step.moduleRow)
    }

    fun testARefusedRowIsOutlinedWithNoErrorDialog() {
        working("Step working")
        SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.18.4", "27")))
        val step = step(newProject())
        step.moduleRow.pick("Step unpaired")
        assertEquals("nothing is outlined before Next", emptyMap<String, String>(), step.outlined())
        SdkFixtures.settle()
        assertEquals("nor after the rows are checked again", emptyMap<String, String>(), step.outlined())
        assertFalse("its Edit SDK... waits for Next", step.moduleRow.edit.isVisible)

        assertFalse(step.next())

        assertEquals(mapOf(step.moduleRow.name to UNPAIRED), step.outlined())
        assertTrue("its Edit SDK... shows", step.moduleRow.edit.isVisible)
        assertEmpty(asked.events)

        step.moduleRow.pick("Step working")
        SdkFixtures.settle()
        assertEquals("the outline goes with a working pick", emptyMap<String, String>(), step.outlined())
        assertTrue(step.next())
    }

    fun testAnOtpMismatchWarningLetsNextGoOn() {
        val (mismatched, _) = otpMismatched("Step mismatched")
        val step = step(newProject())
        assertEquals(mismatched.name, step.sdkRows.projectRow!!.shown)
        assertEquals(setOf(OTP_MISMATCH), step.sdkRows.check().map(ValidationInfo::message).toSet())

        assertTrue(step.next())

        assertSame(mismatched, given.single().projectSdk)
    }

    fun testAnOtpMismatchShowsAsTheStepOpens() {
        otpMismatched("Step mismatched")

        val step = step(newProject())

        assertEquals(OTP_MISMATCH, step.outlined()[step.sdkRows.projectRow!!.name])
    }

    fun testAnOtpMismatchShowsOnceTheVersionsItIsOfAreRead() {
        val (mismatched, erlang) = otpMismatched("Step mismatched")
        SdkVersionsStore.getInstance().setElixirVersions(mismatched.homePath!!, ElixirVersions("1.20.4", OtpMajor.Known("28")))
        val step = step(newProject())
        val projectRow = step.sdkRows.projectRow!!
        assertEquals(mismatched.name, projectRow.shown)
        assertEquals(emptyMap<String, String>(), step.outlined())

        readOtpMismatch(erlang.homePath!!, mismatched.homePath!!)

        SdkFixtures.waitUntil("the row warns") { step.outlined()[projectRow.name] == OTP_MISMATCH }
    }

    fun testAnOtpMismatchPickedShowsAndARefusedPickWaitsForNext() {
        // The newest, which the Project SDK row opens on.
        working("Step working", "1.21.0")
        val (mismatched) = otpMismatched("Step mismatched")
        SdkFixtures.register(SdkFixtures.elixirSdk("Step unpaired", elixirInstall("1.18.4", "27")))
        val step = step(newProject())
        val projectRow = step.sdkRows.projectRow!!

        step.moduleRow.pick("Step unpaired")
        SdkFixtures.settle()
        assertEquals(emptyMap<String, String>(), step.outlined())
        projectRow.pick(mismatched.name)
        SdkFixtures.settle()
        assertEquals(mapOf(projectRow.name to OTP_MISMATCH), step.outlined())

        assertFalse(step.next())

        assertEquals(mapOf(projectRow.name to OTP_MISMATCH, step.moduleRow.name to UNPAIRED), step.outlined())
    }

    fun testTheMiseEntryIsMadeAtNext() {
        val pins = toolManager.pinsTheOffer()
        val home = pins.elixir!!.installPath
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertEmpty("made before Next", elixirSdksAt(home))

        assertTrue(step.next())

        val made = elixirSdksAt(home).single()
        assertSame(made, given.single().projectSdk)
        assertEquals(listOf<RowPick>(RowPick.Inherit), given.single().picks.values.toList())
        assertSame(made, given.single().sdk)
        assertEquals(toolManager.name, given.single().optIns?.manager)
    }

    fun testAnEntryThatMakesNoSdkKeepsTheStepAndSaysWhyOnItsRows() {
        working("Step working")
        toolManager.pinsWhoseErlangIsGone()
        val step = step(newProject())
        SdkFixtures.waitUntil("the module's row holds the entry") { step.moduleRow.holdsEntry }

        assertFalse(step.next())
        SdkFixtures.settle()

        assertEmpty(given)
        val reason = step.outlined().getValue(step.moduleRow.name)
        assertNotNull("the row's line says it too", step.component.shown { it == reason })
        assertEmpty(asked.events)
        assertTrue("the row opened again on a working SDK", step.next())
    }

    fun testAPickInARowWhoseEntryMadeNoSdkEndsItsReason() {
        working("Step working")
        toolManager.pinsWhoseErlangIsGone()
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertFalse(step.next())

        step.moduleRow.pick("Step working")
        SdkFixtures.settle()

        assertEquals("only the other row keeps it", setOf(step.sdkRows.projectRow!!.name), step.outlined().keys)
    }

    fun testPickingWhatARowShowsEndsTheReasonOfItsEntry() {
        working("Step working")
        toolManager.pinsWhoseErlangIsGone()
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertFalse(step.next())
        val projectRow = step.sdkRows.projectRow!!
        assertEquals(setOf(projectRow.name, step.moduleRow.name), step.outlined().keys)

        step.moduleRow.pick(step.moduleRow.shown)
        SdkFixtures.settle()
        assertEquals("only the other row keeps it", setOf(projectRow.name), step.outlined().keys)

        projectRow.pick("Step working")
        SdkFixtures.settle()
        assertEquals(emptyMap<String, String>(), step.outlined())
    }

    fun testPickingTheProjectSdkShownEndsTheReasonOfARowThatInheritsIt() {
        working("Step working")
        toolManager.pinsWhoseErlangIsGone()
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertFalse(step.next())
        assertTrue(step.moduleRow.inherits)

        step.sdkRows.projectRow!!.pick("Step working")
        SdkFixtures.settle()

        assertEquals(emptyMap<String, String>(), step.outlined())
    }

    fun testAProjectSdkPickedEndsTheReasonOfARowThatInheritsIt() {
        working("Step newer", "1.19.0")
        working("Step older")
        toolManager.pinsWhoseErlangIsGone()
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertFalse(step.next())
        assertTrue(step.moduleRow.inherits)

        step.sdkRows.projectRow!!.pick("Step older")
        SdkFixtures.settle()

        assertEquals(emptyMap<String, String>(), step.outlined())
    }

    fun testTheOutlineOfARefusedSdkAnEntryMadeGoesOnceTheSdkIsRepaired() {
        val elixirHome = elixirInstall("1.18.4", "27")
        // Its version was read before its files went, so it registers, and the SDK paired with it is refused.
        val erlangHome = fakeHome("erlang/read-then-gone").also { SdkVersionsStore.getInstance().setOtpVersion(it, "27.3.4") }
        toolManager.pins(elixirHome, erlangHome)
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        assertFalse(step.next())
        assertEquals(step.sdkRows.rows.map { it.name }.toSet(), step.outlined().keys)

        SdkFixtures.commitPairing(elixirSdksAt(elixirHome).single(), registeredErlang("Step Erlang", install("27", "27.3.4")))
        SdkFixtures.settle()

        assertEquals(emptyMap<String, String>(), step.outlined())
    }

    fun testAPinWhoseErlangIsNotInstalledSaysWhy() {
        toolManager.pinsAnUninstalledErlang()
        val step = step(newProject())

        step.component.waitForLine("demo: mise specifies Erlang 27.3, which isn't installed")

        assertTrue(step.moduleRow.listsNoEntry)
        assertFalse(step.next())
    }

    fun testAConfigMiseCantReadIsSaidUnderThePlannedModulesRow() {
        toolManager.answer = { toolManager.unreadableConfig(it.resolve("mise.toml")) }
        val step = step(newProject())

        step.component.waitFor("why mise can't read demo's config") { line ->
            toolManager.asked.toList().any {
                "demo: mise can't read ${it.fileName}/mise.toml (line 2: invalid basic string, expected `\"`), " +
                    "so the plugin can't tell which versions it needs." in StringUtil.unescapeXmlEntities(line)
            }
        }
        assertTrue(step.moduleRow.listsNoEntry)
    }

    fun testAModulesOwnPinsShowInItsRow() {
        val (one, other) = folder() to folder()
        toolManager.pinsAnotherIn(other)
        val step = step(newProject(), planned = { listOf(PlannedModule("one", one), PlannedModule("other", other)) })

        val rows = step.sdkRows.moduleRows
        SdkFixtures.waitUntil("each row holds its folder's entry") { rows.all { it.holdsEntry } }

        assertEquals(listOf(ENTRY, FOLDER_ENTRY), rows.map { it.shown })
    }

    fun testWithNoEntryTakenNoToolManagerIsSaved() {
        working("Step working")
        toolManager.pinsTheOffer()
        val step = step(newProject())
        waitForEntry(step.moduleRow)
        for (row in step.sdkRows.rows) row.pick("Step working")

        assertTrue(step.next())

        assertNull(given.single().optIns)
    }

    fun testTheEnvironmentBoxGoesWithTheEntry() {
        toolManager.pinsTheOffer()
        val step = step(newProject())
        waitUntilBothHoldTheEntry(step)
        step.component.waitFor(ENVIRONMENT).doClick()

        assertTrue(step.next())

        assertEquals(ToolManagerOptIns(toolManager.name, true), given.single().optIns)
    }

    fun testCancelMakesNothingAndAnSdkAddMadeStays() {
        toolManager.pinsTheOffer()
        val erlang = registeredErlang("Step Erlang", install("27", "27.3.4"))
        ScriptedFileChooserFactory(Asked(), elixirInstall("1.17.3", "27")).install(testRootDisposable)
        ScriptedSdkDialog(save = { SdkFixtures.commitPairing(it, erlang) }).install(testRootDisposable)
        val step = step(newProject())
        waitForEntry(step.moduleRow)
        val before = ProjectJdkTable.getInstance().allJdks.toSet()

        step.moduleRow.addFromDisk()
        step.disposeUIResources()

        val added = ProjectJdkTable.getInstance().allJdks.single { it !in before }
        assertEquals("Step Erlang", storedErlangName(added))
        assertEmpty(given)
    }

    @Suppress("KotlinMisorderedAssertEqualsArguments")
    fun testTheFolderIsPublishedForDetectionThenCleared() {
        val folder = folder()
        val step = step(newProject(), folder)
        assertEquals(folder, SdkDetectionContext.resolve())

        step.disposeUIResources()

        assertNull(SdkDetectionContext.resolve())
    }

    fun testComingBackToTheSameModulesKeepsTheirPicks() {
        working("Step working")
        working("Step older", "1.17.3")
        val folder = folder()
        val step = step(newProject(), planned = { listOf(PlannedModule("demo", folder)) })
        val row = step.moduleRow
        row.pick("Step older")

        step.updateStep()

        assertSame(row, step.moduleRow)
        assertEquals("Step older", step.moduleRow.shown)
    }

    @Suppress("KotlinMisorderedAssertEqualsArguments")
    fun testComingBackToOtherModulesBuildsTheirRows() {
        val (first, second) = folder() to folder()
        var planned = listOf(PlannedModule("one", first))
        val step = step(newProject(), first) { planned }

        planned = listOf(PlannedModule("one", first), PlannedModule("two", second))
        step.updateStep()

        assertEquals(listOf("one", "two"), step.sdkRows.moduleRows.map { it.name })
        assertSame("the step shows them", step.component, step.sdkRows.rowsPanel.parent)
        assertEquals(1, step.component.componentCount)
        assertEquals("still published", first, SdkDetectionContext.resolve())
    }

    fun testAPairingCommittedWhileTheStepIsOpenSurvivesNext() {
        val elixir = working("Step working")
        val repaired = registeredErlang("Step Erlang 2", install("27", "27.3.4"))
        val step = step(newProject())

        SdkFixtures.commitPairing(elixir, repaired)
        assertTrue(step.next())

        assertEquals("Step Erlang 2", storedErlangName(elixir))
        assertSame(elixir, given.single().projectSdk)
    }

    /** Opens [sdk]'s page in this Project Structure and picks [home] in its home field. */
    private fun OpenedStructure.pickHome(sdk: Sdk, home: String) {
        val sdks = structure.projectJdksModel
        val copy = sdks.projectSdks.getValue(sdk)
        structure.select(copy, false)
        SdkFixtures.settle()
        val page = node(SdkPageInDialog.getInstance().treeOf(sdks)!!, copy)!!.configurable!!.createComponent()!!
        SdkFixtures.showBesideTabs(page)
        homeField(page).text = home
        SdkFixtures.settle()
    }

    /** The SDK dialog's OK does what [save] does, to the SDK it was opened on. */
    private fun sdkDialogSaves(save: (Sdk) -> Unit) {
        ScriptedSdkDialog(pages = ProjectStructureSdkPage(), save = save).install(testRootDisposable)
    }

    private fun defaultProjectRoots() = ProjectRootManager.getInstance(ProjectManager.getInstance().defaultProject)

    /** The Mix import of the workspace into [project], or into a new one when null. */
    private fun import(project: Project?, parent: Disposable = testRootDisposable) = ImportWizard(project, workspace, parent)

    private fun folder(): Path = tempDir.createVirtualDir().toNioPath()

    private fun newProject(): WizardContext = wizard(null)

    private fun openProject(): WizardContext = wizard(project)

    private fun wizard(project: Project?) = WizardContext(project, Disposer.newDisposable(testRootDisposable))

    /** The step of [context]'s wizard, shown, importing [folder] as [planned] says, by default as one module "demo" there. */
    private fun step(
        context: WizardContext,
        folder: Path = folder(),
        planned: () -> List<PlannedModule> = { listOf(PlannedModule("demo", folder)) },
    ): SdkRowsStep =
        SdkRowsStep(context, given::add, { folder.toString() }, planned).apply { updateStep() }

    private fun waitUntilBothHoldTheEntry(step: SdkRowsStep) =
        SdkFixtures.waitUntil("both rows hold the entry") { step.sdkRows.rows.all { it.holdsEntry } }

    /** Next keeps [step], hands nothing over and outlines exactly [refused], each reason on its row. */
    private fun assertRefused(step: SdkRowsStep, vararg refused: Pair<String, SdkRows.Row>) {
        assertFalse(step.next())
        assertEmpty(given)
        assertEquals(refused.associate { (reason, row) -> row.name to reason }, step.outlined())
    }

    private companion object {
        const val NO_SDK = "An Elixir SDK must be chosen."
        const val UNPAIRED = "Internal Erlang SDK is not configured. Set it before picking this Elixir SDK."
    }
}

internal val SdkRowsStep.sdkRows: SdkRows get() = rows.sdkRows

internal val SdkRowsStep.moduleRow: SdkRows.Row get() = sdkRows.moduleRows.single()

/** Presses Next, as `AbstractProjectWizard.commitStepData` does; whether the wizard goes on. */
internal fun SdkRowsStep.next(): Boolean = validate().also { if (it) updateDataModel() }

/** What the step outlines, each row's name to its reason. */
private fun SdkRowsStep.outlined(): Map<String, String> = sdkRows.rows.mapNotNull { row ->
    popupMessage(row.combo)?.let { row.name to it }
}.toMap()
