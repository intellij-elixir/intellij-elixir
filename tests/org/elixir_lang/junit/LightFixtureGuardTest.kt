package org.elixir_lang.junit

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.impl.ProjectImpl
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ThrowableRunnable
import com.intellij.workspaceModel.ide.impl.legacyBridge.module.roots.ModuleRootComponentBridge
import org.elixir_lang.mix.project.found.CreatedMixProjects
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import kotlin.time.Duration.Companion.seconds

/** Runs a guard of its own in a light project no other test shares. */
class LightFixtureGuardTest : BasePlatformTestCase() {
    private val ownProject = LightProjectDescriptor()

    override fun getProjectDescriptor() = ownProject

    @Throws(Throwable::class)
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        LightFixtureGuard().runBare(projectDescriptor) { super.runBare(testRunnable) }
    }

    /** What reads the project's modules between two tests, while it is closed, leaves the next test's set-up nothing to wait for. */
    fun testATestSetsUpAfterTheProjectsRootsWereReadWhileItWasClosed() {
        // The one that can read: the one the guard puts in its place never becomes idle.
        val real = project.service<CreatedMixProjects>()
        aGuardedTest {
            readWhileClosed(real) { ModuleRootModificationUtil.updateModel(module) { it.addContentEntry("temp:///added") } }
        }

        aGuardedTest {}
    }

    private fun aGuardedTest(fixtureTearDown: () -> Unit) {
        val guard = LightFixtureGuard()
        guard.setUp(project, module, testRootDisposable)
        guard.tearDown(project, module, name, fixtureTearDown)
    }

    /** Has [real], if it hears of [changeRoots], read the project only once the fixture's tear-down has closed it, then reopens it. */
    private fun readWhileClosed(real: CreatedMixProjects, changeRoots: () -> Unit) {
        val light = project as ProjectImpl
        // In one write action, so that nothing reads the project before it is closed.
        WriteAction.run<Throwable> {
            changeRoots()
            // As the tear-down does, or the read gets the roots the change's listeners cached.
            ModuleRootComponentBridge.getInstance(module).dropCaches()
            light.disposeEarlyDisposable()
            light.setTemporarilyDisposed(true)
        }
        // Not asserted, as a read that failed is never dealt with.
        endsWithin(2.seconds) { real.awaitIdle() }
        light.setTemporarilyDisposed(false)
    }
}
