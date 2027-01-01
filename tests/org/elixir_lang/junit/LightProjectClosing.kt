@file:Suppress("UnstableApiUsage") // Nothing public reaches the application's coroutines.

package org.elixir_lang.junit

import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.ComponentManagerEx
import com.intellij.openapi.diagnostic.Logger
import com.intellij.testFramework.LightPlatformTestCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin

/**
 * Closes the shared light project, if there is one, and waits for [application]'s cancelled coroutines. Call it off
 * the EDT, which some of them need to finish.
 */
internal fun closeLightProject(application: Application) {
    @Suppress("DEPRECATION") // The class is; its static close, which `ParsingTestCase` calls too, has no replacement.
    application.invokeAndWait(LightPlatformTestCase::closeAndDeleteProject, ModalityState.any())
    awaitCancelledCoroutines(application)
}

// Disposal only cancels a scope; what it runs on cancellation finishes afterwards.
private fun awaitCancelledCoroutines(application: Application) {
    val finishing = (application as ComponentManagerEx).getCoroutineScope().coroutineContext.job.cancelledDescendants()
    if (finishing.isEmpty() || endsWithin(HANG_LIMIT) { finishing.joinAll() }) return
    // Logged rather than thrown: the launcher only warns about a listener that throws, which no report shows.
    // The logger is created on use: one created before the test environment is set up is the platform's default one,
    // whose `error` throws.
    Logger.getInstance("#org.elixir_lang.junit.LightProjectClosing")
        .error("${finishing.size} cancelled coroutine(s) still running $HANG_LIMIT after the light project closed\n\n${hangDump()}")
}

private fun Job.cancelledDescendants(): List<Job> =
    children.flatMap { child ->
        if (child.isCancelled && !child.isCompleted) listOf(child) else child.cancelledDescendants()
    }.toList()
