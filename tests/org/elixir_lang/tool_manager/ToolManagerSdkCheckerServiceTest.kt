package org.elixir_lang.tool_manager

import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.DISPOSE
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.INSTALL
import org.elixir_lang.sdk.choice.scanAfter
import org.elixir_lang.trust.untrusted

/** The scan service follows the project's trust: it scans once trusted, and stops watching once untrusted. */
class ToolManagerSdkCheckerServiceTest : HeavyTestCase() {
    private val a = FakeToolManager("a", "A")
    private lateinit var waitForScan: (() -> Unit) -> Unit

    override fun setUp() {
        super.setUp()
        a.install(testRootDisposable)
        a.pins("/a/installs/elixir/1.18.4", null)
        PsiTestUtil.addContentRoot(elixirModule("app"), tempDir.createVirtualDir())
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

    /** Requests a scan and waits for it. */
    private fun scanned() = waitForScan(ToolManagerSdkCheckerService.getInstance(project)::requestScan)
}
