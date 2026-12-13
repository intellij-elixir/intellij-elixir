package org.elixir_lang.intellij_elixir.refactoring

import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import org.junit.Assert
import java.util.concurrent.TimeUnit

/** The in-place rename harness while the rename's search is held back by dumb mode, which uses no CPU. */
class InPlaceRenameWaitTest : InPlaceSymbolRenameTestCase() {
    fun testRenameHeldBackLandsBeforeTheCheck() {
        myFixture.configureByText("held_back.ex", "def f(<caret>a), do: a\n")
        var dumbMode: DumbModeTestUtils.EternalTaskShutdownToken? = null

        try {
            inPlaceRenameAtCaret("renamed") {
                val token = DumbModeTestUtils.startEternalDumbModeTask(project)
                dumbMode = token
                // Longer than a wait for CPU calm can last.
                AppExecutorUtil.getAppScheduledExecutorService()
                    .schedule({ DumbModeTestUtils.endEternalDumbModeTask(token) }, 10, TimeUnit.SECONDS)
            }

            assertEquals("def f(renamed), do: renamed\n", myFixture.editor.document.text)
        } finally {
            dumbMode?.let(DumbModeTestUtils::endEternalDumbModeTask)
        }
    }

    fun testTimeoutNamesTheMissingCommand() {
        myFixture.configureByText("held_back.ex", "def f(<caret>a), do: a\n")
        var dumbMode: DumbModeTestUtils.EternalTaskShutdownToken? = null

        try {
            val failure = Assert.assertThrows(AssertionError::class.java) {
                inPlaceRenameAtCaret("renamed", timeoutSeconds = 1) {
                    dumbMode = DumbModeTestUtils.startEternalDumbModeTask(project)
                }
            }

            val message = failure.message.orEmpty()
            assertTrue(message, "Rename: " in message && "\u2192 'renamed'" in message)

            // Let the held rename land here, not during a later test.
            DumbModeTestUtils.endEternalDumbModeTask(dumbMode!!)
            PlatformTestUtil.waitWithEventsDispatching(
                "the held back rename never landed",
                { myFixture.editor.document.text == "def f(renamed), do: renamed\n" },
                60
            )
        } finally {
            dumbMode?.let(DumbModeTestUtils::endEternalDumbModeTask)
        }
    }
}
