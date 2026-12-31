package org.elixir_lang.tool_manager

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PsiTestUtil
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.job
import org.elixir_lang.jps.shared.tool_manager.ToolManagerSettingsState
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.reportedByTheFileWatcher
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.DISPOSE
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.INSTALL
import org.elixir_lang.sdk.choice.scanAfter
import org.elixir_lang.trust.untrusted
import org.elixir_lang.util.ElixirCoroutineService
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CopyOnWriteArrayList

/** The scan service follows the project's trust: it scans once trusted, and stops watching once untrusted. It trusts a config where asked to. */
class ToolManagerSdkCheckerServiceTest : HeavyTestCase() {
    private val a = FakeToolManager("a", "A")
    private lateinit var waitForScan: (() -> Unit) -> Unit

    /** The folder the tool managers are asked about. */
    private lateinit var app: Path

    override fun setUp() {
        super.setUp()
        a.install(testRootDisposable)
        a.pins("/a/installs/elixir/1.18.4", null)
        app = moduleIn("app")
        waitForScan = scanAfter(project, testRootDisposable)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))
        SdkFixtures.waitUntil("a scan installs A's trigger") { a.triggers.lastOrNull() == INSTALL }
    }

    fun testTrustingTheProjectScansIt() {
        untrusted(project) {
            scanned()
            a.asked.clear()
        }

        SdkFixtures.waitUntil("A is asked once the project is trusted") { a.asked.isNotEmpty() }
    }

    fun testUntrustingTheProjectDisposesItsTriggers() {
        untrusted(project) {
            SdkFixtures.waitUntil("A's trigger is disposed") { a.triggers.lastOrNull() == DISPOSE }
        }
    }

    fun testUntrustingTheProjectEndsTheCycleATriggerInstallsIn() {
        val cycle = a.cycle

        untrusted(project) {
            SdkFixtures.waitUntil("the cycle A's trigger was installed in has ended") { cycle?.isDisposed == true }
        }
    }

    /** A project can close while a scan is ending, here once the scan has disposed the trigger before. */
    fun testDisposingTheServiceWhileAScanReplacesTheTriggerLeavesNone() {
        val service = ToolManagerSdkCheckerService.getInstance(project)
        val scopes = project.service<ElixirCoroutineService>().scope.coroutineContext.job.children.filter { it is CompletableJob }.toList()
        Disposer.register(a.cycle!!) { Disposer.dispose(service) }

        service.requestScan()

        SdkFixtures.waitUntil("the scan has ended") { scopes.any { it.isCompleted } }
        assertEquals(DISPOSE, a.triggers.lastOrNull())
    }

    fun testTrustingAConfigRunsItsToolManagerAndScans() {
        waitForScan { trust(a) }

        assertEquals(listOf(folder to CONFIG.path), a.trusted)
        a.assertNeverOnTheEdtOrUnderAReadLock()
    }

    fun testNothingIsTrustedInAProjectNoLongerTrusted() {
        untrusted(project) { runBlockingMaybeCancellable { trust(a).join() } }

        assertEquals(emptyList<Pair<Path, String>>(), a.trusted)
    }

    fun testNothingIsTrustedForAToolManagerNoLongerAsked() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false, enabled = false))

        runBlockingMaybeCancellable { trust(a).join() }

        assertEquals(emptyList<Pair<Path, String>>(), a.trusted)
    }

    fun testMendingAnUnreadableConfigStartsAScan() = assertScansOnceUnreadable(::mend)

    fun testDeletingAnUnreadableConfigStartsAScan() = assertScansOnceUnreadable(::delete)

    fun testRenamingAnUnreadableConfigStartsAScan() = assertScansOnceUnreadable { config ->
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(config)!!
        WriteAction.runAndWait<Throwable> { file.rename(this, "mise.toml.bak") }
    }

    fun testGivingAnUnreadableConfigItsPermissionsBackStartsAScan() {
        val config = write(app.resolve("mise.toml"))
        config.toFile().setWritable(false)
        a.answer = { a.unreadableConfig(config) }
        watched()

        waitForScan {
            config.toFile().setWritable(true)
            reportedByTheFileWatcher(config)
        }
    }

    fun testMendingAnUnreadableConfigStartsAScanBeforeAToolManagerIsChosen() {
        chooseNone()
        assertScansOnceUnreadable(::mend)
    }

    fun testDeletingAnUnreadableConfigStartsAScanBeforeAToolManagerIsChosen() {
        chooseNone()
        assertScansOnceUnreadable(::delete)
    }

    /** Nothing listens for its change by then, as no scan has said which config to watch. */
    fun testAnUnreadableConfigMendedDuringTheScanThatFindsItIsReadAgain() {
        chooseNone()
        val config = write(app.resolve("mise.toml"))
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(config)
        val answers = CopyOnWriteArrayList<ToolManagerResult>()
        a.answer = {
            val answer = if (answers.isEmpty()) a.unreadableConfig(config) else a.success("/a/installs/elixir/1.20.4", null)
            if (answers.isEmpty()) mend(config)
            answer.also(answers::add)
        }
        scanned()

        SdkFixtures.waitUntil("A is asked again, and can read it") { answers.lastOrNull() is ToolManagerResult.Success }
    }

    /** Without what needed the permission, it is read untrusted. */
    fun testEditingAnUntrustedConfigStartsAScan() = assertScansOnce(a::untrustedConfig, ::mend)

    fun testDeletingAnUntrustedConfigStartsAScan() = assertScansOnce(a::untrustedConfig, ::delete)

    fun testEditingAnUntrustedConfigStartsAScanBeforeAToolManagerIsChosen() {
        chooseNone()
        assertScansOnce(a::untrustedConfig, ::mend)
    }

    fun testDeletingAnUntrustedConfigStartsAScanBeforeAToolManagerIsChosen() {
        chooseNone()
        assertScansOnce(a::untrustedConfig, ::delete)
    }

    fun testMendingAnUnreadableConfigStartsAScanWhileAnotherFoldersScanFails() {
        val web = moduleIn("web")
        val config = write(web.resolve("mise.toml"))
        a.answer = { if (it == web) a.unreadableConfig(config) else ToolManagerResult.Failed(a.name) }
        watched()

        waitForScan { mend(config) }
    }

    /** A trigger installed in place of the one there would be asked which files to watch, which mise can't say as it fails. */
    fun testAFailedScanLeavesTheTriggerInstalled() {
        watched()
        a.fails()
        watched()
        val cycle = a.cycle!!
        watched()

        assertFalse("A's trigger is still the one installed", cycle.isDisposed)
        assertSame(cycle, a.cycle)
    }

    fun testAFailedScanLeavesTheTriggerInstalledWhileAnotherFoldersPinsStayTheSame() {
        val cycle = cycleOnceAppFails(moduleIn("web"))
        watched()

        assertSame(cycle, a.cycle)
    }

    /** The trigger there waits for the installs of the pins before. */
    fun testAFailedScanInstallsATriggerForAnotherFoldersNewPins() {
        val web = moduleIn("web")
        val cycle = cycleOnceAppFails(web)

        val newPins = a.success(ToolEntry("1.20.4", "/a/installs/elixir/1.20.4", false), null)
        a.answer = { if (it == web) newPins else ToolManagerResult.Failed(a.name) }
        scanned()

        SdkFixtures.waitUntil("a trigger is installed for the new pins") { a.cycle !== cycle }
    }

    fun testAFailedScanOfOtherFoldersInstallsATrigger() {
        watched()
        a.fails()
        watched()
        val cycle = a.cycle!!

        moduleIn("web")

        SdkFixtures.waitUntil("a trigger is installed for the folder added") { a.cycle !== cycle }
    }

    fun testAFailedScanAfterASettingsChangeInstallsATrigger() {
        watched()
        a.fails()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = true))
        SdkFixtures.waitUntil("A's trigger is installed again") { a.triggers.takeLast(2) == listOf(DISPOSE, INSTALL) }

        waitForScan { a.changed() }
    }

    /** The cycle of the trigger there once A fails in [app] and still answers in [web], having answered in both. */
    private fun cycleOnceAppFails(web: Path): CheckedDisposable {
        val pins = { a.success("/a/installs/elixir/1.18.4", null) }
        a.answer = { pins() }
        watched()
        a.answer = { if (it == web) pins() else ToolManagerResult.Failed(a.name) }
        watched()

        return a.cycle!!
    }

    private fun assertScansOnceUnreadable(change: (Path) -> Unit) = assertScansOnce({ a.unreadableConfig(it) }, change)

    /** Asserts that [change] to a config A gives [error] for starts a scan; A's own trigger watches nothing. */
    private fun assertScansOnce(error: (Path) -> ToolManagerResult.Error, change: (Path) -> Unit) {
        val config = write(app.resolve("mise.toml"))
        a.answer = { error(config) }
        watched()

        waitForScan { change(config) }
    }

    /** Scans, twice so that what is watched after the first scan is by the time the second is told. */
    private fun watched() = repeat(2) { scanned() }

    private fun chooseNone() {
        ToolManagerSettings.getInstance(project).loadState(ToolManagerSettingsState())
    }

    /** The folder of a new Elixir module [name]. */
    private fun moduleIn(name: String): Path =
        tempDir.createVirtualDir().also { PsiTestUtil.addContentRoot(elixirModule(name), it) }.toNioPath()

    /** Writes a config at [config] behind the IDE's back; returns it. */
    private fun write(config: Path): Path = Files.writeString(config, "[tools]\nelixir = \"1.20.4\n")

    /** Mends [config] in another editor. */
    private fun mend(config: Path) {
        Files.writeString(config, "[tools]\nelixir = \"1.20.4\"\n")
        // A file system whose times are coarse would tell no change.
        Files.setLastModifiedTime(config, FileTime.fromMillis(System.currentTimeMillis() + 5_000))
        reportedByTheFileWatcher(config)
    }

    private fun delete(config: Path) {
        Files.delete(config)
        reportedByTheFileWatcher(config)
    }

    private val folder = Path.of("/project/hub")

    private fun trust(manager: FakeToolManager) = ToolManagerSdkCheckerService.getInstance(project).trust(manager, folder, CONFIG, "Trust in A")

    private companion object {
        val CONFIG = UntrustedConfig("/project/hub/mise.toml", null)
    }

    /** Requests a scan and waits for it. */
    private fun scanned() = waitForScan(ToolManagerSdkCheckerService.getInstance(project)::requestScan)
}
