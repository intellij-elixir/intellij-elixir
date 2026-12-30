package org.elixir_lang.sdk.choice

import com.intellij.ide.JavaUiBundle
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.erlang_dependent.popupMessage
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.trustFolder
import org.elixir_lang.trust.untrusted
import org.elixir_lang.trust.withTrustCheck
import java.nio.file.Files
import java.nio.file.Path

/** A wizard's step over the rows, for the modules the wizard will make, driven as the wizard drives it. */
class SdkRowsStepTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()
    private val asked = Asked()
    private var defaultProjectSdk: Sdk? = null

    /** What the step handed over at each Next. */
    private val given = mutableListOf<PlannedSdks>()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        asked.recordMessages(testRootDisposable)
        toolManager.install(testRootDisposable)
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
        defaultProjectSdk = defaultProjectRoots().projectSdk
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
        val step = importStep(openProject(), folder())

        assertEquals("Project SDK Step project", step.moduleRow.drawn)
    }

    fun testTheImportShowsTheRootsRowOnly() {
        val umbrella = tempDir.createVirtualDir()
        for (app in listOf("alpha", "beta")) mixExs(VfsTestUtil.createDir(umbrella, "apps/$app"), app)
        val root = umbrella.toNioPath()

        assertEquals(listOf(umbrella.name), importStep(openProject(), root).sdkRows.rows.map { it.name })
        assertEquals(listOf("Project SDK", umbrella.name), importStep(newProject(), root).sdkRows.rows.map { it.name })
    }

    @Suppress("KotlinMisorderedAssertEqualsArguments", "UsePropertyAccessSyntax")
    fun testOnImportModuleTheRowIsTheFolderChosens() {
        val (open, chosen) = folder() to folder()
        toolManager.pinsAnotherIn(chosen)
        val builder = Builder()
        // Import Module's wizard works in the open project's folder, and hands the folder chosen to the builder once the steps are built.
        val step = mixImportStep(openProject().apply { setProjectFileDirectory(open.toString()) }, builder)
        builder.fileToImport = chosen.toString()

        step.updateStep()

        assertEquals(chosen.fileName.toString(), step.moduleRow.name)
        assertEquals(chosen, SdkDetectionContext.resolve())
        waitForEntry(step.moduleRow, FOLDER_ENTRY)
    }

    fun testOverAnUntrustedFolderTheImportAsksNoToolManager() {
        toolManager.pinsTheOffer()
        val folder = folder()

        untrusted(folder) {
            val row = importStep(newProject(), folder).moduleRow
            SdkFixtures.waitUntil("the folder's check has ended") { row.check?.isCompleted == true }

            assertEquals(emptyList<Path>(), toolManager.asked)
        }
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

    /** The rows read the folder as given, as the platform does: a trusted link lists its pins, whatever it names. */
    fun testOverATrustedLinkToAnUntrustedFolderThePinsAreListed() {
        toolManager.pinsTheOffer()
        val target = folder()
        val links = folder()
        val link = Files.createSymbolicLink(links.resolve("link"), target)

        untrusted(target) {
            trustFolder(links)

            waitForEntry(step(newProject(), link).moduleRow)
        }
    }

    fun testOverATrustedFolderThePinsAreListed() = withTrustCheck {
        toolManager.pinsTheOffer()
        val folder = folder()
        trustFolder(folder)

        waitForEntry(step(newProject(), folder).moduleRow)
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

    private fun defaultProjectRoots() = ProjectRootManager.getInstance(ProjectManager.getInstance().defaultProject)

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
        SdkRowsStep(context, given::add, ProcessStart::InFolder, { folder.toString() }, planned).apply { updateStep() }

    /** The Mix import's step in [context]'s wizard, shown, importing [folder]. */
    @Suppress("UsePropertyAccessSyntax")
    private fun importStep(context: WizardContext, folder: Path): SdkRowsStep =
        mixImportStep(context.apply { setProjectFileDirectory(folder.toString()) }, Builder()).apply { updateStep() }

    private fun waitUntilBothHoldTheEntry(step: SdkRowsStep) =
        SdkFixtures.waitUntil("both rows hold the entry") { step.sdkRows.rows.all { it.holdsEntry } }

    /** Next keeps [step], hands nothing over and outlines exactly [refused], each reason on its row. */
    private fun assertRefused(step: SdkRowsStep, vararg refused: Pair<String, SdkRows.Row>) {
        assertFalse(step.next())
        assertEmpty(given)
        assertEquals(refused.associate { (reason, row) -> row.name to reason }, step.outlined())
    }

    private companion object {
        val NO_SDK: String = JavaUiBundle.message("title.no.jdk.specified")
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
