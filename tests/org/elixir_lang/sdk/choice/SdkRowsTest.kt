package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelOsFamily
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.hold
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.SdkDialogModel
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.LEGACY_WSL_PREFIX
import org.elixir_lang.sdk.wsl.MODERN_WSL_PREFIX
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.tool_manager.sdkDialog
import org.elixir_lang.tool_manager.twoSdksOnTheInstall
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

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
        parent: Disposable = testRootDisposable,
        projectSdk: ProjectSdkSource = ProjectSdkRow(),
        startOf: (Path) -> ProcessStart = { ProcessStart.InProject(project) },
    ): SdkRows {
        val planned = folders.mapIndexed { index, folder -> PlannedModule("planned$index", folder) }
        return SdkRows(project, target, projectSdk, planned, startOf, parent)
    }

    /** A planned module's row alone, as a small IDE's New Project asks with. */
    private fun loneRow(folder: Path? = null, opensOn: StartingPick = StartingPick()): SdkRows = SdkRows(
        project,
        null,
        null,
        listOf(PlannedModule("planned0", folder)),
        { ProcessStart.InProject(project) },
        testRootDisposable,
        opensOn,
    )

    private fun folder(): Path = tempDir.createVirtualDir().toNioPath()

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

    fun testARowOpensOnTheNewestWorkingSdkWhenItsHostAsks() {
        val older = working("Rows older", "1.17.3")
        val newest = working("Rows newest")
        val rows = loneRow()
        val row = rows.moduleRows.single()
        assertEquals("Rows newest", row.shown)
        assertEquals(mapOf(row.rowTarget to RowPick.Own(newest)), rows.plannedPicks())

        SdkFixtures.awaitRead(older.homePath!!)
        SdkFixtures.writeElixirApp(File(older.homePath!!), "1.19.0")
        runSuspendOnPooledThread { SdkVersionsFiller.fill(older.homePath!!) }

        SdkFixtures.waitUntil("the SDK whose version was read is offered") { row.shown == "Rows older" }
    }

    fun testARowWithNoSdkToOpenOnTakesUpOneAdded() {
        val row = loneRow().moduleRows.single()
        assertEquals(NONE, row.shown)

        working("Rows added")

        SdkFixtures.waitUntil("the SDK added is offered") { row.shown == "Rows added" }
    }

    fun testARowTakesBackAPlainPickOverAnArrivingEntry() {
        toolManager.pinsTheOffer()
        val older = working("Rows older", "1.17.3")
        working("Rows newest")
        val row = loneRow(folder(), StartingPick(older)).moduleRows.single()
        assertEquals("Rows older", row.shown)

        waitForEntry(row)

        assertEquals("Rows older", row.shown)
    }

    fun testARowKeepsTheSdkItShowsOnceTheUserPicksItAgain() {
        val release = toolManager.holdsTheOffer()
        working("Rows newest")
        val row = loneRow(folder()).moduleRows.single()
        val projectRow = rows(folder()).projectRow!!
        for (asked in listOf(row, projectRow)) {
            assertEquals("Rows newest", asked.shown)
            asked.pick("Rows newest")
        }

        release.countDown()
        waitForEntry(row)
        waitForEntry(projectRow)

        assertEquals("Rows newest", row.shown)
        assertEquals("Rows newest", projectRow.shown)
    }

    fun testARowKeepsAPlainPickItWouldHaveOpenedOn() {
        val older = working("Rows older", "1.17.3")
        val row = loneRow(opensOn = StartingPick(working("Rows newest"))).moduleRows.single()
        val offered = loneRow().moduleRows.single()
        assertEquals("Rows newest", row.shown)
        assertEquals("Rows newest", offered.shown)

        SdkFixtures.awaitRead(older.homePath!!)
        SdkFixtures.writeElixirApp(File(older.homePath!!), "1.19.0")
        runSuspendOnPooledThread { SdkVersionsFiller.fill(older.homePath!!) }

        SdkFixtures.waitUntil("the row with no pick follows the newest") { offered.shown == "Rows older" }
        assertEquals("Rows newest", row.shown)
    }

    fun testARowKeepsTheSdkItsPinsPickedOnceANewerIsAdded() {
        val elixirHome = elixirInstall("1.18.4", "27")
        pairedElixir("Rows on the install", elixirHome, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        toolManager.pins(elixirHome, null)
        val pinned = loneRow(folder()).moduleRows.single()
        val offered = loneRow().moduleRows.single()
        SdkFixtures.waitUntil("the folder's check has ended") { pinned.check?.isCompleted == true }
        assertEquals("Rows on the install", pinned.shown)
        assertEquals("Rows on the install", offered.shown)

        working("Rows newer", "1.19.0")

        SdkFixtures.waitUntil("the row with no pins follows the newest") { offered.shown == "Rows newer" }
        assertEquals("Rows on the install", pinned.shown)
    }

    fun testARowWhosePinsMadeTheRefusedSdkItOpenedOnStaysOnIt() {
        working("Rows older", "1.17.3")
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        pairedElixir("Rows on the pins", elixirHome, registeredErlang("Rows on the pins Erlang", erlangHome))
        toolManager.pins(elixirHome, erlangHome)
        val rows = loneRow(folder())
        val row = rows.moduleRows.single()
        assertEquals("Rows on the pins", row.shown)
        waitForEntry(row)
        deleteOnDisk(erlangHome)

        assertFalse(rows.makeEntries())

        assertEquals("Rows on the pins", row.shown)
        assertFalse(rows.check().single { it.component === row.combo }.okEnabled)
    }

    fun testAnEntryTheUserPickedThatMadeNoSdkLeavesNoPickOfTheirs() {
        toolManager.pinsWhoseErlangIsGone()
        val newest = working("Rows newest")
        val rows = loneRow(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick("Rows newest")
        row.pick(ENTRY)

        assertFalse(rows.makeEntries())

        assertEquals("Rows newest", row.shown)
        assertNull(rows.startingPick().sdk)

        row.pick("Rows newest")

        assertSame("once they pick the SDK it fell back to", newest, rows.startingPick().sdk)
    }

    fun testAProjectSdkRowWhosePinsMadeTheRefusedSdkItOpenedOnStaysOnIt() {
        working("Rows older", "1.17.3")
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        pairedElixir("Rows on the pins", elixirHome, registeredErlang("Rows on the pins Erlang", erlangHome))
        toolManager.pins(elixirHome, erlangHome)
        val rows = rows(folder())
        val row = rows.projectRow!!
        assertEquals("Rows on the pins", row.shown)
        waitForEntry(row)
        deleteOnDisk(erlangHome)

        assertFalse(rows.makeEntries())

        assertEquals("Rows on the pins", row.shown)
        assertFalse(rows.check().single { it.component === row.combo }.okEnabled)
    }

    fun testAnEntryTheUserPickedThatMadeARefusedSdkLeavesNoPickOfTheirs() {
        working("Rows older", "1.17.3")
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        pairedElixir("Rows on the pins", elixirHome, registeredErlang("Rows on the pins Erlang", erlangHome))
        toolManager.pins(elixirHome, erlangHome)
        val rows = loneRow(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick("Rows older")
        row.pick(ENTRY)
        deleteOnDisk(erlangHome)

        assertFalse(rows.makeEntries())

        assertEquals("Rows on the pins", row.shown)
        assertNull(rows.startingPick().sdk)
    }

    fun testACancelledDetectedPickGivesBackASdkThatIsNoPickOfTheirs() {
        toolManager.pinsWhoseErlangIsGone()
        working("Rows newest")
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        val dialog = sdkDialog(null, testRootDisposable)
        val rows = loneRow(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick("Rows newest")
        row.pick(ENTRY)
        assertFalse(rows.makeEntries())

        row.pickDetected()

        assertEquals(1, dialog.opened.size)
        assertEquals("Rows newest", row.shown)
        assertNull(rows.startingPick().sdk)
    }

    fun testARowTheUserPickedInIsNotPickedForAfterAnEntryThatMadeNoSdk() {
        toolManager.pinsWhoseErlangIsGone()
        val rows = rows(folder(), null)
        val row = rows.moduleRows.first()
        waitForEntry(row)
        row.pick(PROJECT_SDK)
        row.pick(ENTRY)
        assertFalse(rows.makeEntries())

        rows.retarget(null, listOf(folder(), null), directory = null)
        SdkFixtures.waitUntil("the new folder's entry is listed") { row.check?.isCompleted == true && !row.listsNoEntry }

        assertEquals(PROJECT_SDK, row.shown)
    }

    fun testARowTakesBackAHeldEntryAndItsEnvironmentBox() {
        toolManager.pinsTheOffer()
        assertFalse(ToolManagerSettings.getInstance(project).isEnvironmentEnabled(toolManager))

        val rows = loneRow(folder(), StartingPick(environment = ToolManagerOptIns(toolManager.name, environment = true)))

        SdkFixtures.waitUntil("the entry is picked again") { rows.moduleRows.single().shown == ENTRY }
        assertTrue("the environment box", rows.rowsPanel.waitFor(ENVIRONMENT).isSelected)
        assertEquals(ToolManagerOptIns(toolManager.name, environment = true), rows.answer().optIns)
    }

    fun testTheEnvironmentBoxIsKeptByRowsThatGoBeforeTheFolderIsAnswered() {
        val ticked = rowsWithTheBoxTicked(folder())
        val release = toolManager.holdsTheOffer()
        val unanswered = loneRow(folder(), ticked.startingPick())

        val next = unanswered.startingPick()

        release.countDown()
        assertTheBoxIsTicked(loneRow(folder(), next))
    }

    fun testTheEnvironmentBoxIsKeptThroughAFolderWithNoPins() {
        val pinned = folder()
        val rows = rowsWithTheBoxTicked(pinned)
        val row = rows.moduleRows.single()
        rows.retarget(null, listOf(folder()), directory = null)
        SdkFixtures.waitUntil("the new folder's check has ended") { row.check?.isCompleted == true }
        assertNull(row.heldPins)

        assertTheBoxIsTicked(loneRow(pinned, rows.startingPick()))
    }

    fun testTheEnvironmentBoxIsKeptThroughAPlainPick() {
        working("Rows newest")
        val pinned = folder()
        val rows = rowsWithTheBoxTicked(pinned)
        rows.moduleRows.single().pick("Rows newest")

        val next = loneRow(pinned, rows.startingPick())

        val row = next.moduleRows.single()
        SdkFixtures.waitUntil("the folder's entry is listed") { ENTRY in row.listed }
        assertEquals("Rows newest", row.shown)
        row.pick(ENTRY)
        assertTheBoxIsTicked(next)
    }

    /** A lone row on the entry of [pinned], the only folder pinned, with the environment box ticked. */
    private fun rowsWithTheBoxTicked(pinned: Path): SdkRows {
        toolManager.pinsTheOffer(onlyIn = pinned)
        return loneRow(pinned).also { rows ->
            waitForEntry(rows.moduleRows.single())
            rows.rowsPanel.waitFor(ENVIRONMENT).doClick()
        }
    }

    private fun assertTheBoxIsTicked(rows: SdkRows) {
        waitForEntry(rows.moduleRows.single())
        assertTrue("the environment box", rows.rowsPanel.waitFor(ENVIRONMENT).isSelected)
    }

    fun testAHeldEntryIsNotTakenBackForOtherPinsOrNone() {
        working("Rows newest")
        val none = loneRow(folder(), StartingPick(environment = ToolManagerOptIns(toolManager.name, environment = true))).moduleRows.single()
        SdkFixtures.waitUntil("the folder's check has ended") { none.check?.isCompleted == true }
        assertEquals("Rows newest", none.shown)

        val other = FakeToolManager("asdf", "asdf").install(testRootDisposable)
        other.pinsTheOffer()
        val rows = loneRow(folder(), StartingPick(environment = ToolManagerOptIns(toolManager.name, environment = true)))
        SdkFixtures.waitUntil("the other's entry is picked") { rows.moduleRows.single().heldPins != null }
        assertEquals(ToolManagerOptIns(other.name, environment = false), rows.answer().optIns)
    }

    fun testAPlannedRowInheritingARefusedSdkIsRefused() {
        SdkFixtures.register(SdkFixtures.elixirSdk("Rows unpaired", elixirInstall("1.18.4", "27")), testRootDisposable)
        val rows = rows(null)

        rows.projectRow!!.pick("Rows unpaired")

        val refusal = rows.check().singleOrNull { it.component === rows.moduleRows.single().combo }
        assertNotNull("the planned row is refused", refusal)
        assertFalse(refusal!!.okEnabled)
    }

    /** As on the welcome screen, whose New Project no dialog's lock surrounds. */
    fun testTheRowsAreBuiltAndCheckedWithNoReadLockHeld() {
        working("Rows newest")
        var checked: Result<List<ValidationInfo>>? = null

        SwingUtilities.invokeLater {
            checked = runCatching {
                check(!ApplicationManager.getApplication().isReadAccessAllowed) { "the EDT holds a lock" }
                rows(null).check()
            }
        }
        // It lets the test's write-intent lock go while it dispatches.
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEmpty(checked!!.getOrThrow())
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

    fun testElixirSdksAreListedByNameIgnoringCase() {
        working("Rows C")
        working("rows b")

        assertEquals(listOf(PROJECT_SDK, "rows b", "Rows C"), rows(null).moduleRows.single().listed)
    }

    fun testAnSdkWithNoHomeIsListedOnce() {
        SdkFixtures.register(ProjectJdkImpl("Rows homeless", Type.instance), testRootDisposable)

        assertListedOnce("Rows homeless", wslTargetRows())
    }

    fun testATargetOnAnotherMachineListsNoSdkOfThisOne() {
        working("Rows here")

        val rows = rows(null, target = anotherMachine(testRootDisposable))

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

        rows.retarget(Elsewhere, listOf(null), directory = null)

        assertEquals(1, row.listed.count { it == "Rows later" })
    }

    fun testARowOnAnSdkTheNewTargetHasNotOpensAgain() {
        working("Rows here")
        val rows = rows(null)
        val row = rows.moduleRows.single()
        row.pick("Rows here")

        rows.retarget(anotherMachine(testRootDisposable), listOf(null), directory = null)

        assertEquals(NONE, row.shown)
        assertEmpty(rows.plannedPicks().keys)
    }

    fun testARowOnAnotherMachineThanTheSdkToInheritOpensOnNone() {
        SdkFixtures.makeProjectSdk(project, working("Rows here"))

        val rows = rows(null, target = anotherMachine(testRootDisposable), projectSdk = InheritedSdk())

        val row = rows.moduleRows.single()
        assertEquals(NONE, row.shown)
        assertFalse(PROJECT_SDK in row.listed)
        assertEmpty(rows.plannedPicks().keys)

        rows.retarget(null, listOf(null), directory = null)

        assertEquals("once it is on the SDK's machine", PROJECT_SDK, row.shown)
    }

    fun testAnInheritingRowInheritsOnlyWhereItsSdkRuns() {
        SdkFixtures.makeProjectSdk(project, working("Rows here"))
        val rows = rows(null, projectSdk = InheritedSdk())
        val row = rows.moduleRows.single()
        assertEquals(PROJECT_SDK, row.shown)

        rows.retarget(anotherMachine(testRootDisposable), listOf(null), directory = null)

        assertEquals(NONE, row.shown)
        assertEmpty(rows.plannedPicks().keys)

        rows.retarget(null, listOf(null), directory = null)

        assertEquals(PROJECT_SDK, row.shown)
        assertEquals(listOf<RowPick>(RowPick.Inherit), rows.plannedPicks().values.toList())
    }

    fun testAPickANewTargetHidesLeavesNothingToInheritThere() {
        SdkFixtures.makeProjectSdk(project, working("Rows here"))
        val rows = rows(null, projectSdk = InheritedSdk())
        val row = rows.moduleRows.single()
        row.pick("Rows here")

        rows.retarget(anotherMachine(testRootDisposable), listOf(null), directory = null)

        assertEquals(NONE, row.shown)
        assertEmpty(rows.plannedPicks().keys)
    }

    fun testAnSdkAddedFromAnotherMachineIsNotTakenAndTheRowsSayWhy() {
        val target = anotherMachine(testRootDisposable)
        val rows = rows(null, target = target)
        val row = rows.moduleRows.single()
        val dialog = sdkDialog(null, testRootDisposable)
        val table = ProjectJdkTable.getInstance().allJdks.toList()
        val held = rows.model.projectSdks.keys.toSet()
        val added = SdkFixtures.elixirSdk("Rows <b>added</b>", elixirInstall("1.18.4", "27")).also(SdkFixtures::loadHome)

        rows.model.doAdd(added) { row.combo.reloadModel() }
        SdkFixtures.settle()

        val reason = SdkEnvironment.otherMachineReason(added, target)
        assertNotNull("not said: $reason", rows.rowsPanel.shown { it.trim() == reason })
        assertEquals(NONE, row.shown)
        assertEmpty(dialog.opened)
        assertEquals(held, rows.model.projectSdks.keys)
        assertEquals(table, ProjectJdkTable.getInstance().allJdks.toList())
    }

    fun testTheReasonGoesAtTheNextPickAndAtANewTarget() {
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        // With no home it is on no known machine, so every target lists it.
        SdkFixtures.register(ProjectJdkImpl("Rows homeless", Type.instance), testRootDisposable)
        val rows = rows(null, target = anotherMachine(testRootDisposable))
        val row = rows.moduleRows.single()
        fun reason() = rows.rowsPanel.shown { it.trim().endsWith(" must be chosen.") }

        row.pickDetected()
        assertNotNull(reason())
        row.pick("Rows homeless")
        assertNull("after a pick", reason())

        row.pickDetected()
        assertNotNull(reason())
        rows.retarget(null, listOf(null), directory = null)
        assertNull("at a new target", reason())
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

        rows.retarget(null, listOf(folder()), directory = null)
        rows.retarget(null, listOf(folder()), directory = null)
        rows.retarget(null, listOf(typed), directory = null)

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

        rows.retarget(null, listOf(pinned, null), directory = null)

        assertFalse("the old folder's entry", ENTRY in row.listed || ENTRY in rows.projectRow.listed)
        SdkFixtures.waitUntil("the new folder's entry is listed") { FOLDER_ENTRY in row.listed }
        assertEquals(listOf(FOLDER_ENTRY, FOLDER_ENTRY), listOf(row.shown, rows.projectRow.shown))
        assertEquals(FOLDER_ENTRY, rows.model.projectSdk?.name)
    }

    fun testAFirstToolManagersLaterAnswerIsPreselectedInPlaceOfTheSeconds() {
        val (first, second) = List(2) { folder() }
        val asdf = FakeToolManager("asdf", "asdf")
        FakeToolManager.install(testRootDisposable, toolManager, asdf)
        asdf.pinsTheOffer(onlyIn = first)
        val release = toolManager.holdsTheOffer()
        toolManager.answersOnlyIn(second)
        val rows = rows(first, second)
        val (firstRow, secondRow) = rows.moduleRows
        waitForEntry(firstRow, ASDF_ENTRY)
        assertEquals(ASDF_ENTRY, firstRow.shown)

        release.countDown()

        waitForEntry(secondRow)
        assertEquals(ENTRY, secondRow.shown)
        assertTrue("asdf's while the second row holds mise's", firstRow.listsNoEntry)
    }

    fun testAPlannedModuleIsAnsweredWithTheFolderItGoesInNow() {
        working("Rows newest")
        val rows = rows(folder())
        val typed = folder()

        rows.retarget(null, listOf(typed), directory = null)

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

        rows.retarget(null, listOf(folder()), directory = null)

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

        rows.retarget(null, listOf(pinned), directory = null)

        SdkFixtures.waitUntil("the new folder's entry is listed") { FOLDER_ENTRY in row.listed }
        assertEquals(FOLDER_ENTRY, row.shown)
    }

    fun testANewFolderWithNoPinsOpensTheRowsAgain() {
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        waitForEntry(rows.moduleRows.single())
        toolManager.answer = { null }

        rows.retarget(null, listOf(folder()), directory = null)

        assertEquals(NONE, rows.moduleRows.single().shown)
        assertFalse(rows.projectRow!!.holdsEntry)
    }

    fun testANewFolderPinningTheSameKeepsTheEntryAndItsBox() {
        toolManager.pinsTheOffer()
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        rows.rowsPanel.waitFor(ENVIRONMENT).doClick()

        rows.retarget(null, listOf(folder()), directory = null)
        assertTrue("the old folder's entry", row.listsNoEntry)

        waitForEntry(row)
        assertEquals(ENTRY, row.shown)
        assertEquals(ToolManagerOptIns(toolManager.name, environment = true), rows.answer().optIns)
    }

    fun testAnErrorAtANewFolderOpensTheRowsAgainAndSaysWhy() {
        working("Rows newest")
        val failing = folder()
        val pins = toolManager.offeredPins()
        toolManager.answer = { if (it == failing) toolManager.untrustedConfig() else pins }
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)

        rows.retarget(null, listOf(failing), directory = null)

        rows.rowsPanel.waitFor("the row's error") { "planned0: " in it && "is not trusted." in it }
        assertTrue(row.listsNoEntry)
        assertEquals(PROJECT_SDK, row.shown)
    }

    fun testARowLeftWithNoFolderLeavesTheProjectSdkRowTheOtherRowsPins() {
        toolManager.pinsTheOffer()
        val kept = folder()
        val rows = rows(kept, folder())
        val projectRow = rows.projectRow!!
        SdkFixtures.waitUntil("the rows' pins are offered") { projectRow.shown == ENTRY }

        rows.retarget(null, listOf(kept, null), directory = null)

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

        rows.retarget(null, listOf(pinned), directory = null)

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

    fun testOnceMiseIsChosenAPlannedRowsEntrySaysSo() {
        keepToolManagerSettings(project, testRootDisposable)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))
        toolManager.pinsTheOffer()
        val row = rows(folder()).moduleRows.single()

        waitForEntry(row, CHOSEN_ENTRY)

        assertEquals(CHOSEN_ENTRY, row.shown)
    }

    fun testOnceMiseIsChosenNoOtherToolManagerIsAsked() {
        val asdf = FakeToolManager("asdf", "asdf")
        FakeToolManager.install(testRootDisposable, asdf, toolManager)
        toolManager.pinsTheOffer()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))

        val row = rows(folder()).moduleRows.single()

        waitForEntry(row, CHOSEN_ENTRY)
        assertEmpty(asdf.asked)
    }

    fun testANewerSdkMadeAtOkLeavesTheProjectSdkRowOnItsOffer() {
        working("Rows offered", "1.17.3")
        val rows = rowsPinnedInTheFirst { pinsTheOffer() }
        assertEquals("Rows offered", rows.projectRow!!.shown)

        assertTrue(rows.makeEntries())

        assertEquals("Rows offered", rows.projectRow.shown)
    }

    /** The rows of two planned modules, the first in a folder [pins] answers and the second in one with no pins, once offered. */
    private fun rowsPinnedInTheFirst(pins: FakeToolManager.() -> Unit): SdkRows {
        val pinned = folder()
        toolManager.pins()
        toolManager.answersOnlyIn(pinned)
        return rows(pinned, folder()).also { waitForEntry(it.moduleRows.first()) }
    }

    fun testAnEntryThatMakesNoSdkStaysOfferedAndSaysWhy() {
        toolManager.pinsWhoseErlangIsGone()
        val rows = rows(folder(), null)
        val row = rows.moduleRows.first()
        waitForEntry(row)

        assertFalse(rows.makeEntries())

        assertFalse("the entry is still offered", row.listsNoEntry)
        assertEquals(NONE, row.shown)
        rows.rowsPanel.waitForLine("planned0: $NO_SDK_MADE")

        row.pick(ENTRY)
        assertFalse(rows.makeEntries())
    }

    fun testAnEntryWhoseErlangFailsToRegisterDoesntTakeTheInstallsSdk() {
        pairedElixir("Rows on the install", toolManager.pinsWhoseErlangIsGone(), registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        val rows = rows(folder(), null)
        val row = rows.moduleRows.first()
        waitForEntry(row)

        assertFalse(rows.makeEntries())

        assertEquals(PROJECT_SDK, row.shown)
        rows.rowsPanel.waitForLine("planned0: $NO_SDK_MADE")
    }

    fun testTheOfferStillFollowsTheNewestAfterAnOkThatMadeNoSdk() {
        working("Rows older", "1.17.3")
        val moved = working("Rows moved", "1.16.3")
        val rows = rowsPinnedInTheFirst { pinsWhoseErlangIsGone() }
        val projectRow = rows.projectRow!!
        SdkFixtures.waitUntil("the newer SDK is offered") { projectRow.shown == "Rows older" }

        assertFalse(rows.makeEntries())
        assertEquals("Rows older", projectRow.shown)
        SdkFixtures.commitHome(moved, SdkFixtures.elixirHome("1.19.0"))

        SdkFixtures.waitUntil("the newest is offered") { projectRow.shown == "Rows moved" }
    }

    fun testAnEntryThatMakesARefusedSdkLeavesTheRowOnIt() {
        val elixirHome = elixirInstall("1.18.4", "27")
        // Its version was read before its files went, so it registers, and the SDK paired with it is refused.
        val erlangHome = fakeHome("erlang/read-then-gone").also { SdkVersionsStore.getInstance().setOtpVersion(it, "27.3.4") }
        toolManager.pins(elixirHome, erlangHome)
        val dialog = sdkDialog(null, testRootDisposable)
        val rows = rows(folder(), null)
        val row = rows.moduleRows.first()
        waitForEntry(row)

        assertFalse(rows.makeEntries())
        SdkFixtures.settle()

        assertEmpty("the table's SDK opens no SDK dialog", dialog.opened)
        assertEquals(elixirSdksAt(elixirHome).single().name, row.shown)
        assertFalse(rows.check().single { it.component === row.combo }.okEnabled)
    }

    fun testWithNoElixirSdkAProjectSdkRowEntryThatMakesNoSdkOpensAsItDid() {
        toolManager.pinsWhoseErlangIsGone()
        val rows = rows(folder())
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow)
        assertEquals(ENTRY, projectRow.shown)

        assertFalse(rows.makeEntries())

        assertEquals(NO_PROJECT_SDK, projectRow.drawn)
        assertFalse(projectRow.changed)
        assertEquals(NONE, rows.moduleRows.single().shown)
    }

    fun testAfterAFailedOkARowChangedBackToProjectSdkShowsNone() {
        toolManager.pinsWhoseErlangIsGone()
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)
        row.pick(ENTRY)
        row.pick(PROJECT_SDK)

        assertFalse(rows.makeEntries())

        assertEquals(NONE, row.shown)
    }

    fun testAProjectSdkRowEntryThatMakesNoSdkOpensOnTheSavedSdkAsTheTableNowHasIt() {
        val saved = working("Rows saved")
        toolManager.pinsWhoseErlangIsGone()
        val rows = rows(folder(), projectSdk = ProjectSdkRow { ElixirSdkLookup.OwnSdk("Rows saved", saved) })
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow)
        projectRow.pick(ENTRY)
        SdkFixtures.renameInTable("Rows saved", "Rows renamed")
        SdkFixtures.settle()

        assertFalse(rows.makeEntries())

        assertEquals("Rows renamed", projectRow.shown)
        assertFalse(projectRow.changed)
    }

    fun testAnEntryThatMakesAnSdkOnlyItsErlangRepairsIsTaken() {
        lateinit var offer: ToolManagerVersions
        val rows = rowsPinnedInTheFirst { offer = pinsTheOffer() }
        // Paired with the pinned Erlang's home, whose SDK the table has lost, so a pick refuses it until OK registers one.
        val repaired = pairedElixir("Rows repaired", offer.elixir!!.installPath, SdkFixtures.erlangSdk("Rows lost Erlang", offer.erlang!!.installPath))
        assertNotNull(pairingRefusal(repaired))

        assertTrue(rows.makeEntries())

        assertEquals(RowPick.Own(repaired), rows.plannedPicks().entries.single { it.key.name == "planned0" }.value)
    }

    fun testAnEntryMadeAtOkOpensNoDialog() {
        val failing = folder()
        val made = toolManager.offeredPins()
        val gone = toolManager.success(ToolEntry("1.19.0-otp-27", elixirInstall("1.19.0", "27"), true), ToolEntry("27.3.4", fakeHome("erlang/gone"), true))
        toolManager.answer = { if (it == failing) gone else made }
        val dialog = sdkDialog(null, testRootDisposable)
        val rows = rows(folder(), failing)
        SdkFixtures.waitUntil("both entries are held") { rows.moduleRows.all { it.holdsEntry } }

        assertFalse(rows.makeEntries())
        SdkFixtures.settle()

        val sdk = elixirSdksAt(made.versions.elixir!!.installPath).single()
        // The second row now holds the SDK the first's entry made, which the rows follow again once the table changes it.
        rows.moduleRows.last().pick(sdk.name)
        SdkFixtures.commit(sdk) { versionString = "${sdk.versionString} again" }
        SdkFixtures.settle()

        assertEmpty(dialog.opened)
    }

    fun testCancellingAnEntrysProgressKeepsTheRows() {
        toolManager.pinsTheOffer()
        // Making the entry reads the table's homes, so its progress is cancelled there.
        var cancelling = false
        val cancelledWhileRead = object : ProjectJdkImpl("Rows homeless", Type.instance) {
            override fun getHomePath(): String? = if (cancelling) throw ProcessCanceledException() else super.getHomePath()
        }
        SdkFixtures.register(cancelledWhileRead, testRootDisposable)
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        waitForEntry(row)

        cancelling = true
        val thrown = runCatching { rows.makeEntries() }.exceptionOrNull()
        cancelling = false

        assertInstanceOf(thrown, CancellationException::class.java)
        assertEquals(ENTRY, row.shown)
        assertNull(row.sdk)
        assertTrue("Next again makes it", rows.makeEntries())
    }

    fun testAnUninstalledErlangPinIsSaidAndNotOffered() {
        val onInstall = pairedElixir("Rows on the install", toolManager.pinsAnUninstalledErlang().elixir!!.installPath, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        working("Rows newer", "1.19.0")
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        val before = row.shown

        rows.rowsPanel.waitForLine("planned0: mise specifies Erlang 27.3, which isn't installed")

        assertEquals(before, row.shown)
        assertFalse("not picked", before == onInstall.name)
        assertTrue("still listed", onInstall.name in row.listed)
        assertTrue(row.listsNoEntry)
    }

    fun testAnUninstalledElixirPinIsSaidUntilCheckAgainOffers() {
        toolManager.pinsAnUninstalledElixir()
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        val line = "planned0: mise specifies Elixir 1.20.4-rc.0-otp-29, which isn't installed. " +
                "Run `${toolManager.executable} install`, then Check again."

        rows.rowsPanel.waitForLine(line)
        assertTrue(row.listsNoEntry)

        toolManager.pinsTheOffer()
        rows.rowsPanel.waitFor("Check again").doClick()

        waitForEntry(row)
        assertNull(rows.rowsPanel.shown { it == line })
    }

    fun testAnElixirPinWithNoErlangIsSaidAndNotOffered() {
        toolManager.pins(elixirInstall("1.18.4", "27"), null)
        val rows = rows(folder())

        rows.rowsPanel.waitForLine("planned0: mise specifies Elixir 1.18.4-otp-27 but no Erlang")

        assertTrue(rows.moduleRows.single().listsNoEntry)
    }

    fun testAToolManagersErrorIsSaidUntilCheckAgainOffers() {
        toolManager.answer = { toolManager.untrustedConfig() }
        val rows = rows(folder())
        val row = rows.moduleRows.single()

        rows.rowsPanel.waitFor("the row's error") { "planned0: " in it && "is not trusted." in it }
        assertTrue(row.listsNoEntry)

        toolManager.pinsTheOffer()
        rows.rowsPanel.waitFor("Check again").doClick()

        waitForEntry(row)
        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
    }

    fun testCheckAgainKeepsOnlyTheLatestCheck() {
        val pins = toolManager.offeredPins()
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        toolManager.answer = {
            when (calls.incrementAndGet()) {
                1 -> toolManager.untrustedConfig()
                2 -> toolManager.untrustedConfig().also { release.hold() }
                else -> pins
            }
        }
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        rows.rowsPanel.waitFor("the row's error") { "is not trusted." in it }

        rows.rowsPanel.waitFor("Check again").doClick()
        SdkFixtures.waitUntil("the second check is asking") { calls.get() == 2 }
        val second = row.check!!
        rows.rowsPanel.waitFor("Check again").doClick()
        waitForEntry(row)
        assertFalse("the second check must still be pending", second.isCompleted)
        release.countDown()
        SdkFixtures.waitUntil("the second check has ended") { second.isCompleted }
        dispatchForAWhile()

        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
        assertEquals(ENTRY, row.shown)
    }

    fun testOneSdkOnAnUnpairedPinsInstallIsPicked() {
        val elixirHome = elixirInstall("1.18.4", "27")
        val onInstall = pairedElixir("Rows on the install", elixirHome, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        working("Rows newer", "1.19.0")
        toolManager.pins(elixirHome, null)
        val row = rows(folder()).moduleRows.single()

        SdkFixtures.waitUntil("the install's SDK is picked") { row.shown == onInstall.name }

        assertTrue(row.listsNoEntry)
    }

    fun testSeveralSdksOnThePinnedInstallAreListedAndNonePicked() {
        val elixirHome = elixirInstall("1.18.4", "27")
        val several = twoSdksOnTheInstall(elixirHome, "Rows several")
        toolManager.pins(elixirHome, null)
        val rows = rows(folder())
        val row = rows.moduleRows.single()
        val before = row.shown

        SdkFixtures.waitUntil("the folder's check has ended") { row.check?.isCompleted == true }

        assertTrue(row.listed.containsAll(several.map { it.name }))
        assertTrue(row.listsNoEntry)
        assertEquals(before, row.shown)
        assertNull(rows.rowsPanel.shown { it.startsWith("planned0: mise specifies") })
    }

    fun testAHeldEntryAnswersItsToolManagerWithTheEnvironmentBox() {
        toolManager.pinsTheOffer()
        val rows = rows(folder(), null)
        val environment = rows.rowsPanel.waitFor(ENVIRONMENT)
        assertEquals(ToolManagerOptIns(toolManager.name, environment = false), rows.answer().optIns)

        environment.doClick()
        assertEquals(ToolManagerOptIns(toolManager.name, environment = true), rows.answer().optIns)

        for (row in listOf(rows.projectRow!!, rows.moduleRows.first())) row.pick(NONE)
        assertNull("no row holds an entry", rows.answer().optIns)
    }

    fun testANewTargetOffersItsNewestInTheProjectSdkRow() {
        working("Rows here")
        val rows = rows(null, target = anotherMachine(testRootDisposable))
        assertEquals(NONE, rows.moduleRows.single().shown)

        rows.retarget(null, listOf(null), directory = null)

        assertEquals("Rows here", rows.projectRow!!.shown)
        assertEquals(PROJECT_SDK, rows.moduleRows.single().shown)
    }

    /** The page an Add opens over a wizard's project, the default project, holds the new SDK and the Erlang SDKs. */
    fun testAddsPageHoldsTheNewSdkAndTheErlangSdks() {
        val erlang = registeredErlang("Rows add page Erlang", install("27", "27.3.4"))
        ScriptedFileChooserFactory(Asked(), elixirInstall("1.18.4", "27")).install(testRootDisposable)
        var made: Sdk? = null
        var held: Set<Sdk>? = null
        ScriptedSdkDialog(
            atOpen = { project, sdk ->
                made = sdk
                // As `SdkDialog` builds its model, whose `ProjectJdksConfigurable` resets it for the dialog's project.
                val model = SdkDialogModel(project, sdk).apply { reset(project) }
                held = model.projectSdks.keys.toSet()
                model.disposeUIResources()
            },
            save = null,
        ).install(testRootDisposable)

        rows(null, project = ProjectManager.getInstance().defaultProject).moduleRows.single().addFromDisk()

        assertContainsElements(checkNotNull(held), checkNotNull(made), erlang)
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

    /** An environment no Eel resolver knows, so every SDK is visible for it. */
    private object Elsewhere : EelDescriptor {
        override val name = "elsewhere"
        override val osFamily = EelOsFamily.Posix
    }
}

/** An Elixir SDK [vsn] paired with an installed Erlang SDK, which the rows take. */
internal fun working(name: String, vsn: String = "1.18.4"): Sdk =
    pairedElixir(name, elixirInstall(vsn, "27"), registeredErlang("$name Erlang", install("27", "27.3.4")))

internal const val NO_SDK_MADE = "no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4"
