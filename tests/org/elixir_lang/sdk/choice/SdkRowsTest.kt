package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.util.Disposer
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.EelOsFamily
import com.intellij.platform.eel.provider.EelMachineResolver
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.LEGACY_WSL_PREFIX
import org.elixir_lang.sdk.wsl.MODERN_WSL_PREFIX
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.tool_manager.sdkDialog
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.untrusted
import org.mockito.Mockito
import java.nio.file.Path

/** The rows a wizard asks with, for modules not made yet, in the environment their project goes in. */
@Suppress("UnstableApiUsage") // EelDescriptor is the platform's only name for an environment.
class SdkRowsTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    /** The rows for a Project SDK row and a module planned in each of [folders]. */
    private fun rows(
        vararg folders: Path?,
        project: Project = this.project,
        target: EelDescriptor? = null,
        handsOverOptIns: Boolean = true,
        parent: Disposable = testRootDisposable,
        startOf: (Path) -> ProcessStart = { ProcessStart.InProject(project) },
    ): SdkRows {
        val planned = folders.mapIndexed { index, folder -> PlannedModule("planned$index", folder) }
        return SdkRows(project, target, ProjectSdkRow(null), planned, startOf, handsOverOptIns, parent)
    }

    private fun folder(): Path = tempDir.createVirtualDir().toNioPath()

    /** An Elixir SDK [vsn] paired with an installed Erlang SDK, which the rows take. */
    private fun working(name: String, vsn: String = "1.18.4"): Sdk =
        pairedElixir(name, elixirInstall(vsn, "27"), registeredErlang("$name Erlang", install("27", "27.3.4")))

    private fun waitForAsk() = SdkFixtures.waitUntil("the tool manager is asked") { toolManager.asked.isNotEmpty() }

    fun testAPlannedRowAsksTheNearestExistingFolder() {
        toolManager.pinsTheOffer()
        val folder = folder()

        val row = rows(folder.resolve("new/project")).moduleRows.single()

        waitForEntry(row)
        assertEquals(ENTRY, row.shown)
        assertEquals(listOf(folder), toolManager.asked)
        toolManager.assertNeverOnTheEdtOrUnderAReadLock()
    }

    fun testAPlannedRowIsAnsweredUnchanged() {
        val sdk = working("Rows newest")
        val rows = rows(null)
        val row = rows.moduleRows.single()
        val planned = row.rowTarget as PlannedModule
        assertEquals(PROJECT_SDK, row.shown)

        assertEquals(mapOf(planned to RowPick.Inherit), rows.plannedPicks())
        assertEmpty(rows.answer().rows.keys)

        row.pick("Rows newest")
        assertEquals(mapOf(planned to RowPick.Own(sdk)), rows.plannedPicks())
    }

    fun testAPlannedRowInheritingARefusedSdkIsRefused() {
        SdkFixtures.register(SdkFixtures.elixirSdk("Rows unpaired", elixirInstall("1.18.4", "27")), testRootDisposable)
        val rows = rows(null)

        rows.projectRow!!.pick("Rows unpaired")

        val refusal = rows.check().singleOrNull { it.component === rows.moduleRows.single().combo }
        assertNotNull("the planned row is refused", refusal)
        assertFalse(refusal!!.okEnabled)
    }

    fun testAPlannedRowPickingNoneOpensOnTheProjectSdk() {
        val rows = rows(null)
        val row = rows.moduleRows.single()
        assertEquals(NONE, row.shown)
        working("Rows later")
        SdkFixtures.settle()
        rows.projectRow!!.pick("Rows later")

        row.pick(NONE)

        assertEquals(PROJECT_SDK, row.shown)
    }

    fun testAWslTargetListsThatDistrosSdksOnce() {
        val home = "${LEGACY_WSL_PREFIX}IntellijElixirWSLDistribution\\home\\user\\elixir"
        val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Rows WSL", home), testRootDisposable)
        val rows = wslTargetRows()

        // The rows list the table again.
        SdkFixtures.commit(sdk) { versionString = "1.18.4" }
        SdkFixtures.settle()

        // Without WSL both paths are local, and `reset` keeps the SDK; with it, the sync adds it back. Either way, once.
        assertListedOnce("Rows WSL", rows)
    }

    fun testAnSdkWithNoHomeIsListedOnce() {
        SdkFixtures.register(ProjectJdkImpl("Rows homeless", Type.instance), testRootDisposable)

        assertListedOnce("Rows homeless", wslTargetRows())
    }

    fun testATargetOnAnotherMachineListsNoSdkOfThisOne() {
        working("Rows here")

        val rows = rows(null, target = anotherMachine())

        assertFalse("Rows here" in rows.moduleRows.single().listed)
        assertNull("the Project SDK row's offer", rows.projectRow!!.sdk)
    }

    fun testANewTargetListsTheTableAgain() {
        val rows = rows(null)
        val row = rows.moduleRows.single()
        val later = SdkFixtures.elixirSdk("Rows later", fakeHome("elixir/Rows later"))
        // Not `SdkFixtures.register`: its wait for the version reads runs the rows' own pass over the table.
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(later, testRootDisposable) }
        assertFalse("the table's event waits", "Rows later" in row.listed)

        rows.retarget(Elsewhere, listOf(null))

        assertEquals(1, row.listed.count { it == "Rows later" })
    }

    fun testARowOnAnSdkTheNewTargetHasNotOpensAgain() {
        working("Rows here")
        val rows = rows(null)
        val row = rows.moduleRows.single()
        row.pick("Rows here")

        rows.retarget(anotherMachine(), listOf(null))

        assertEquals(NONE, row.shown)
        assertEmpty(rows.plannedPicks().keys)
    }

    fun testARowAsksWithTheStartItsHostGives() {
        toolManager.pinsTheOffer()
        val folder = folder().resolve("new")
        val starts = mutableSetOf<Path>()

        // An untrusted project's own start asks no tool manager.
        untrusted(project) {
            val rows = rows(folder, startOf = { ProcessStart.NewLocation(it.also(starts::add)) })
            waitForEntry(rows.moduleRows.single())
        }

        assertEquals(setOf(folder), starts)
    }

    fun testATypedFolderIsAskedOnceTheTypingPauses() {
        val rows = rows(folder())
        waitForAsk()
        toolManager.asked.clear()
        val typed = folder()

        rows.retarget(null, listOf(folder()))
        rows.retarget(null, listOf(folder()))
        rows.retarget(null, listOf(typed))

        waitForAsk()
        dispatchForAWhile()
        assertEquals(listOf(typed), toolManager.asked)
    }

    fun testANewFoldersPinsReplaceTheOldOnes() {
        val pinned = folder()
        toolManager.pinsAnotherIn(pinned)
        val rows = rows(folder(), null)
        val (row, unasked) = rows.moduleRows
        waitForEntry(row)
        assertEquals(ENTRY, rows.projectRow!!.shown)
        assertEquals(PROJECT_SDK, unasked.shown)

        rows.retarget(null, listOf(pinned, null))

        assertFalse("the old folder's entry", ENTRY in row.listed || ENTRY in rows.projectRow.listed)
        SdkFixtures.waitUntil("the new folder's entry is listed") { FOLDER_ENTRY in row.listed }
        assertEquals(listOf(FOLDER_ENTRY, FOLDER_ENTRY), listOf(row.shown, rows.projectRow.shown))
        assertEquals(FOLDER_ENTRY, rows.model.projectSdk?.name)
    }

    fun testAPlannedModuleIsAnsweredWithTheFolderItGoesInNow() {
        working("Rows newest")
        val rows = rows(folder())
        val typed = folder()

        rows.retarget(null, listOf(typed))

        assertEquals(typed, rows.plannedPicks().keys.single().folder)
    }

    fun testANewFolderKeepsTheUsersPick() {
        working("Rows picked")
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick("Rows picked")
        toolManager.answer = { null }

        rows.retarget(null, listOf(folder()))

        assertEquals("Rows picked", row.shown)
        assertFalse(ENTRY in row.listed)
    }

    fun testANewFoldersPinsReplaceAnEntryTheUserPicked() {
        val pinned = folder()
        toolManager.pinsAnotherIn(pinned)
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick(PROJECT_SDK)
        row.pick(ENTRY)

        rows.retarget(null, listOf(pinned))

        SdkFixtures.waitUntil("the new folder's entry is listed") { FOLDER_ENTRY in row.listed }
        assertEquals(FOLDER_ENTRY, row.shown)
    }

    fun testANewFolderWithNoPinsOpensTheRowsAgain() {
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        waitForEntry(rows.moduleRows.single())
        toolManager.answer = { null }

        rows.retarget(null, listOf(folder()))

        assertEquals(NONE, rows.moduleRows.single().shown)
        assertFalse(rows.projectRow!!.holdsEntry)
    }

    fun testARowLeftWithNoFolderLeavesTheProjectSdkRowTheOtherRowsPins() {
        toolManager.pinsTheOffer()
        val kept = folder()
        val rows = rows(kept, folder())
        val projectRow = rows.projectRow!!
        SdkFixtures.waitUntil("the rows' pins are offered") { projectRow.shown == ENTRY }

        rows.retarget(null, listOf(kept, null))

        assertEquals(ENTRY, projectRow.shown)
        assertEquals(listOf(ENTRY, PROJECT_SDK), rows.moduleRows.map { it.shown })
    }

    fun testALateAnswerKeepsAPickThatACancelledDetectedPickGaveBack() {
        working("Rows kept")
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        val dialog = sdkDialog(null, testRootDisposable)
        val release = toolManager.holdsTheOffer()
        val row = rows(folder()).moduleRows.single()
        row.pick("Rows kept")

        row.pickDetected()
        assertEquals(1, dialog.opened.size)
        release.countDown()
        waitForEntry(row)

        assertEquals("Rows kept", row.shown)
    }

    fun testTheOfferLeavesAPickOfTheSdkItOffered() {
        working("Rows older", "1.17.3")
        working("Rows offered")
        val row = rows(null).projectRow!!
        assertEquals("Rows offered", row.shown)
        row.pick("Rows older")
        row.pick("Rows offered")

        val newer = working("Rows newer", "1.19.0")

        SdkFixtures.waitUntil("the newer SDK's home is read") { SdkVersionsStore.getInstance().elixirVersions(newer.homePath) != null }
        SdkFixtures.settle()
        assertTrue("Rows newer" in row.listed)
        assertEquals("Rows offered", row.shown)
    }

    fun testAFailedOkOffersTheNewestSdkItMade() {
        working("Rows offered")
        val failing = folder()
        val newer = elixirInstall("1.19.0", "27")
        val made = toolManager.success(ToolEntry("1.19.0-otp-27", newer, true), ToolEntry("27.3.4", install("27", "27.3.4"), true))
        // Its Erlang registers nothing, so its entry makes no SDK.
        val makesNone = toolManager.success(elixirInstall("1.18.4", "27"), fakeHome("erlang/gone"))
        toolManager.answer = { if (it == failing) makesNone else made }
        val rows = rows(folder(), failing)
        SdkFixtures.waitUntil("both entries are held") { rows.moduleRows.all { it.holdsEntry } }
        assertEquals("Rows offered", rows.projectRow!!.shown)

        assertFalse(rows.makeEntries())

        assertEquals(elixirSdksAt(newer).single().name, rows.projectRow.shown)
    }

    fun testARowChangedOnceItsEntryIsMadeGivesItsNewPick() {
        val picked = working("Rows picked")
        val rows = rowsWithTheEntryMade()
        val row = rows.moduleRows.single()

        row.pick("Rows picked")

        assertEquals(mapOf(row.rowTarget to RowPick.Own(picked)), rows.plannedPicks())
    }

    fun testARowKeepsTheSdkItsEntryMadeOnceTheProjectSdkRowIsChanged() {
        working("Rows picked")
        val rows = rowsWithTheEntryMade()
        val row = rows.moduleRows.single()
        val made = row.sdk!!

        rows.projectRow!!.pick("Rows picked")

        assertEquals(mapOf(row.rowTarget to RowPick.Own(made)), rows.plannedPicks())
    }

    fun testANewFoldersEntryHoldsNoSdkUntilItIsMade() {
        val rows = rowsWithTheEntryMade()
        val row = rows.moduleRows.single()
        val pinned = folder()
        toolManager.pinsAnotherIn(pinned)

        rows.retarget(null, listOf(pinned))

        SdkFixtures.waitUntil("the new folder's entry is offered") { row.shown == FOLDER_ENTRY }
        assertNull(row.sdk)
    }

    /** Rows whose Project SDK and one planned module both hold the entry, made as Next makes it before the user comes back. */
    private fun rowsWithTheEntryMade(): SdkRows {
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        SdkFixtures.waitUntil("both rows hold the entry") { rows.moduleRows.single().holdsEntry && rows.projectRow!!.holdsEntry }
        assertTrue(rows.makeEntries())
        assertEquals(listOf<RowPick>(RowPick.Inherit), rows.plannedPicks().values.toList())
        return rows
    }

    fun testTheRowsHoldTheHomesTheyRankAndTheirModelUntilTheyGo() {
        val home = working("Rows held").homePath!!
        assertFalse("precondition: nothing else wants the home", SdkFixtures.isWatched(home))
        val parent = Disposer.newDisposable(testRootDisposable)
        val rows = rows(null, parent = parent)
        assertTrue(SdkFixtures.isWatched(home))

        Disposer.dispose(parent)

        assertFalse(SdkFixtures.isWatched(home))
        assertEmpty(rows.model.projectSdks.keys)
    }

    fun testAPickOfADetectedSdkOpensNoSdkDialogOnceTheRowsGo() {
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        val dialog = sdkDialog(null, testRootDisposable)
        val parent = Disposer.newDisposable(testRootDisposable)
        val combo = rows(null, parent = parent).moduleRows.single().combo
        combo.selectedItem = combo.openPopup().single { it is SdkListItem.SuggestedItem }
        assertEmpty("the SDK dialog waits for the pick to end", dialog.opened)

        Disposer.dispose(parent)
        SdkFixtures.settle()

        assertEmpty(dialog.opened)
    }

    fun testAnAskRunningWhenTheRowsGoIsDropped() {
        val release = toolManager.holdsTheOffer()
        val parent = Disposer.newDisposable(testRootDisposable)
        val row = try {
            rows(folder(), parent = parent).moduleRows.single().also {
                waitForAsk()
                Disposer.dispose(parent)
            }
        } finally {
            release.countDown()
        }

        dispatchForAWhile()
        assertFalse(ENTRY in row.listed)
    }

    fun testTheBoxesAreDisabledAndNotAnsweredWhereTheirOptInsAreNotHandedOver() {
        keepToolManagerSettings(project, testRootDisposable)
        toolManager.pinsTheOffer()
        val rows = rows(folder(), handsOverOptIns = false)

        assertFalse(rows.rowsPanel.waitFor(IN_STEP).isEnabled)
        assertFalse(rows.rowsPanel.waitFor(ENVIRONMENT).isEnabled)

        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))
        assertNull(rows.answer().optIns)
    }

    fun testTheEnvironmentBoxIsEnabledUnderATickedFirstBox() {
        keepToolManagerSettings(project, testRootDisposable)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = true))
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        val inStep = rows.rowsPanel.waitFor(IN_STEP)
        val environment = rows.rowsPanel.waitFor(ENVIRONMENT)
        assertTrue(environment.isEnabled)

        inStep.doClick()
        assertFalse(environment.isEnabled)

        inStep.doClick()
        assertTrue(environment.isEnabled)
    }

    fun testANewTargetOffersItsNewestInTheProjectSdkRow() {
        working("Rows here")
        val rows = rows(null, target = anotherMachine())
        assertEquals(NONE, rows.moduleRows.single().shown)

        rows.retarget(null, listOf(null))

        assertEquals("Rows here", rows.projectRow!!.shown)
        assertEquals(PROJECT_SDK, rows.moduleRows.single().shown)
    }

    /** [name] once in the Project SDK row's list, and in the module row's. */
    private fun assertListedOnce(name: String, rows: SdkRows) =
        assertEquals(listOf(1, 1), listOf(rows.projectRow!!, rows.moduleRows.single()).map { row -> row.listed.count { it == name } })

    /** A wizard's rows: the default project's, for a project directory in a WSL distro. */
    private fun wslTargetRows(): SdkRows {
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
        val target = SdkEnvironment.eelDescriptor("${MODERN_WSL_PREFIX}IntellijElixirWSLDistribution\\home\\user\\project")
        return rows(null, project = ProjectManager.getInstance().defaultProject, target = target)
    }

    /** An environment on a machine that no SDK's home in this test is on. */
    private fun anotherMachine(): EelDescriptor {
        val machine = Mockito.mock(EelMachine::class.java)
        // Answered for whichever method asks, as the resolver's own are internal.
        val resolver = Mockito.mock(EelMachineResolver::class.java) { call -> machine.takeIf { AnotherMachine in call.arguments } }
        ApplicationManager.getApplication().extensionArea
            .getExtensionPoint<EelMachineResolver>("com.intellij.eelMachineResolver")
            .registerExtension(resolver, testRootDisposable)
        return AnotherMachine
    }

    private object AnotherMachine : EelDescriptor {
        override val name = "another machine"
        override val osFamily = EelOsFamily.Posix
    }

    /** An environment no Eel resolver knows, so every SDK is visible for it. */
    private object Elsewhere : EelDescriptor {
        override val name = "elsewhere"
        override val osFamily = EelOsFamily.Posix
    }
}

private const val FOLDER_ENTRY = "mise: Elixir 1.17.3-otp-27, Erlang 27.3.4"
