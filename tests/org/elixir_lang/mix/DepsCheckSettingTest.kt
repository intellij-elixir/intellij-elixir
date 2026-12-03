package org.elixir_lang.mix

import com.intellij.openapi.components.service
import com.intellij.testFramework.common.runAll
import org.elixir_lang.mix.sync.MixTestFixtures
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.package_manager.DepState
import org.elixir_lang.sdk.SdkFixtures.inADialog
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.Through
import org.elixir_lang.settings.ToggledSetting
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What turning the Mix deps check on or off does in an open project. */
class DepsCheckSettingTest : DepsCheckerServiceTestBase() {
    private lateinit var mixDepsCheck: ToggledSetting

    override fun setUp() {
        super.setUp()
        mixDepsCheck = ToggledSetting(ElixirExperimentalSettings.State::enableMixDepsCheck)
    }

    override fun tearDown() {
        runAll(
            { mixDepsCheck.restore() },
            { super.tearDown() },
        )
    }

    fun testTurningItOnChecksAnOpenProject() {
        val root = MixTestFixtures.createMixRoot(myFixture, "project_a")
        statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)

        for (through in Through.entries) {
            resetDepsStatusCallCounts()

            mixDepsCheck.toggle(true, through)

            waitUntil("no outdated notification, $through", condition = ::outdatedPosted)
            assertEquals("$through", 1, depsStatusCallCount(root))

            mixDepsCheck.toggle(false, through)
        }
    }

    fun testTurningItOnRechecksEveryRoot() {
        val rootA = MixTestFixtures.createMixRoot(myFixture, "project_a")
        val rootB = MixTestFixtures.createMixRoot(myFixture, "project_b")
        statusByRootUrl[rootA.url] = depsStatus(DepState.OUTDATED)
        statusByRootUrl[rootB.url] = depsStatus(DepState.OUTDATED)
        val service = project.service<DepsCheckerService>()

        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        runSuspendOnPooledThread { service.runCheck("seed") }
        assertTrue("posted", outdatedPosted())
        // What a project can hold when the setting goes off: both stay while it is off.
        service.setPendingRoots(setOf(rootA))
        service.cachedOnlyMode = true

        mixDepsCheck.toggle(false, Through.PAGE)
        statusByRootUrl[rootA.url] = depsStatus(DepState.OK)
        statusByRootUrl[rootB.url] = depsStatus(DepState.OK)
        resetDepsStatusCallCounts()

        mixDepsCheck.toggle(true, Through.PAGE)

        waitUntil("no root was queried again") { depsStatusCallCountByRootUrl.isNotEmpty() }
        // Cached only, so this queues behind that check without querying anything itself.
        service.cachedOnlyMode = true
        runSuspendOnPooledThread { service.checkDepsStatus("settle") }
        assertEquals(listOf(1, 1), listOf(depsStatusCallCount(rootA), depsStatusCallCount(rootB)))
    }

    fun testTurningItOffExpiresItsNotification() {
        val root = MixTestFixtures.createMixRoot(myFixture, "project_a")
        statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)
        val service = project.service<DepsCheckerService>()

        for (through in Through.entries) {
            ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
            runSuspendOnPooledThread { service.runCheck("seed") }
            assertTrue("posted, $through", outdatedPosted())

            mixDepsCheck.toggle(false, through)

            assertFalse("expired, $through", outdatedPosted())
        }
    }

    fun testACheckRunningWhenTurnedOffPostsNothing() {
        val root = MixTestFixtures.createMixRoot(myFixture, "project_a")
        statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        beforeDepsStatus = {
            entered.countDown()
            check(release.await(30, TimeUnit.SECONDS)) { "never released" }
        }
        val service = project.service<DepsCheckerService>()
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        val running = service.checkAllRoots("test")

        try {
            waitUntil("the check never reached the root") { entered.count == 0L }
            mixDepsCheck.toggle(false, Through.PAGE)
        } finally {
            release.countDown()
        }
        runSuspendOnPooledThread { running.join() }

        assertFalse(outdatedPosted())
    }

    fun testApplyingUnderADialogExpiresItsNotification() {
        val root = MixTestFixtures.createMixRoot(myFixture, "project_a")
        statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("seed") }
        assertTrue("posted", outdatedPosted())

        inADialog {
            mixDepsCheck.toggle(false, Through.PAGE)

            assertFalse("expired", outdatedPosted())
        }
    }

    private fun outdatedPosted(): Boolean = Notifier.hasActiveMixDepsOutdatedNotification(project)
}
