package org.elixir_lang.module

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.testFramework.LeakHunter
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.dispatchForAWhile

/** What waits until modules are in the project: over a module model not yet committed, as Project Structure hands an import. */
class OnceInProjectTest : HeavyTestCase() {
    private var runs = 0

    fun testAtOnceWhenTheModulesAreInTheProject() {
        val modules = listOf(createModule("first"), createModule("second"))

        onceInProject(project, modules) { runs++ }
        assertEquals("on the EDT", 1, runs)

        runSuspendOnPooledThread {
            onceInProject(project, modules) { runs++ }
            assertEquals("off the EDT", 2, runs)
        }
    }

    fun testAtOnceWithNoModule() {
        onceInProject(project, emptyList()) { runs++ }

        assertEquals(1, runs)
    }

    fun testOnceAfterTheModelCommits() {
        val model = model()
        onceInProject(project, listOf(model.add("first"), model.add("second"))) { runs++ }
        dispatchForAWhile()
        assertEquals("before the commit", 0, runs)

        model.commitNow()
        waitForTheRun()
        dispatchForAWhile()

        assertEquals(1, runs)
    }

    fun testOnceThoughTheModulesAreAddedSeparately() {
        val first = model()
        val firstModule = first.add("first")
        val second = model()
        val secondModule = second.add("second")
        onceInProject(project, listOf(firstModule, secondModule)) { runs++ }

        first.commitNow()
        waitForTheRun()
        second.commitNow()
        dispatchForAWhile()

        assertEquals(1, runs)
    }

    fun testOutsideAnyWriteAction() {
        val model = model()
        val inWriteAction = mutableListOf<Boolean>()
        onceInProject(project, listOf(model.add("added"))) { inWriteAction += ApplicationManager.getApplication().isWriteAccessAllowed }

        model.commitNow()
        SdkFixtures.waitUntil("the action runs") { inWriteAction.isNotEmpty() }

        assertEquals(listOf(false), inWriteAction)
    }

    fun testNeverOnceTheModelIsDisposed() {
        val model = model()
        onceInProject(project, listOf(model.add("cancelled"))) { runs++ }

        WriteAction.run<Throwable> { model.dispose() }
        createModule("unrelated")
        dispatchForAWhile()

        assertEquals(0, runs)
    }

    fun testAModuleAlreadyThereDoesNotKeepACancelledWait() {
        waitThatIsCancelled(createModule("reused"))

        createModule("unrelated")
        dispatchForAWhile()

        LeakHunter.checkLeak(project, Captured::class.java)
    }

    /** What only a waiting action holds. */
    private class Captured

    /** A wait for [reused] and a module whose model is then disposed. In its own frame, so this test keeps no [Captured]. */
    private fun waitThatIsCancelled(reused: Module) {
        val captured = Captured()
        val model = model()
        onceInProject(project, listOf(reused, model.add("cancelled"))) { captured.hashCode() }
        WriteAction.run<Throwable> { model.dispose() }
    }

    private fun model(): ModifiableModuleModel = ModuleManager.getInstance(project).getModifiableModel()

    @Suppress("UnstableApiUsage") // ModifiableModuleModel.newNonPersistentModule is experimental.
    private fun ModifiableModuleModel.add(name: String): Module = newNonPersistentModule(name, ELIXIR_MODULE_TYPE_ID)

    private fun ModifiableModuleModel.commitNow() = WriteAction.run<Throwable> { commit() }

    private fun waitForTheRun() = SdkFixtures.waitUntil("the action runs") { runs > 0 }
}
