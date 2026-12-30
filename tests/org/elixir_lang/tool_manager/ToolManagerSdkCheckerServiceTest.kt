package org.elixir_lang.tool_manager

import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.DISPOSE
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.INSTALL
import org.elixir_lang.sdk.choice.scanAfter
import org.elixir_lang.trust.untrusted
import java.nio.file.Path

/** The scan service follows the project's trust: it scans once trusted, and stops watching once untrusted. It trusts a config where asked to. */
class ToolManagerSdkCheckerServiceTest : HeavyTestCase() {
    private val a = FakeToolManager("a", "A")
    private lateinit var waitForScan: (() -> Unit) -> Unit

    override fun setUp() {
        super.setUp()
        a.install(testRootDisposable)
        a.pins("/a/installs/elixir/1.18.4", null)
        moduleIn("app")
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

    /** Scans, twice so that what is watched after the first scan is by the time the second is told. */
    private fun watched() = repeat(2) { scanned() }

    /** The folder of a new Elixir module [name]. */
    private fun moduleIn(name: String): Path =
        tempDir.createVirtualDir().also { PsiTestUtil.addContentRoot(elixirModule(name), it) }.toNioPath()

    private val folder = Path.of("/project/hub")

    private fun trust(manager: FakeToolManager) = ToolManagerSdkCheckerService.getInstance(project).trust(manager, folder, CONFIG, "Trust in A")

    private companion object {
        val CONFIG = UntrustedConfig("/project/hub/mise.toml", null)
    }

    /** Requests a scan and waits for it. */
    private fun scanned() = waitForScan(ToolManagerSdkCheckerService.getInstance(project)::requestScan)
}
