package org.elixir_lang.junit

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.StartupActivityTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.ThrowableRunnable
import com.intellij.util.messages.MessageBusConnection
import org.elixir_lang.junit.logs.UnexpectedLogs
import org.elixir_lang.mix.project.found.stopMakingModulesForGood
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import java.util.concurrent.ForkJoinPool

/**
 * What a light test runs around its fixture, whichever platform base it extends: it fails for any warning, error or
 * uncaught exception it does not expect.
 *
 * Its module and project are shared with every later light test in the fork, so what a test adds to the part
 * [SharedModuleState] covers is removed after the subclass's tear-down, before the fixture and its
 * `testRootDisposable` are disposed, and the test fails for anything that still differs.
 *
 * Mix deps syncs queued by the time the state is recorded or restored, by the test or the previous test's fixture
 * tear-down, are let finish first. Before the restore removes a library or SDK, the project's editors are closed and
 * highlighting the daemon queued is let finish.
 */
internal class LightFixtureGuard {
    private var sharedStateBefore: SharedModuleState? = null
    private var daemonConnection: MessageBusConnection? = null
    private var daemonStarted = false

    /** Runs [runBare], the platform base's own, for a test whose project [descriptor] describes. */
    fun runBare(descriptor: LightProjectDescriptor?, runBare: ThrowableRunnable<Throwable>) =
        UnexpectedLogs.failOnUnexpectedLogs {
            closeAnotherDescriptorsProject(descriptor)
            runBare.run()
        }

    // The platform would close it on the EDT and hold the EDT until the next is open, for over 10 s when it checks for
    // leaked projects there, by when it logs an error for any coroutine of the old one still waiting for the EDT.
    private fun closeAnotherDescriptorsProject(descriptor: LightProjectDescriptor?) {
        // As the platform's fixture factory reads a test's null.
        val next = descriptor ?: LightProjectDescriptor.EMPTY_PROJECT_DESCRIPTOR
        val last = lastDescriptor
        lastDescriptor = next
        if (last != null && last != next) ApplicationManager.getApplication()?.let(::closeLightProject)
    }

    /** Runs after the fixture's set-up; [resetSharedState] runs before the shared state is recorded. */
    fun setUp(project: Project, module: Module, testRootDisposable: Disposable, resetSharedState: () -> Unit = {}) {
        UnsavedTextOverwrites.failUntil(testRootDisposable)
        // A light project's startup activities outlive the test that opens it, and one that reaches the project after
        // that test closes it caches its service's failure for the rest of the fork.
        @Suppress("DEPRECATION")
        StartupActivityTestUtil.waitForProjectActivitiesToComplete(project)
        stopMakingModulesForGood(project)
        // The fixture's tear-down deletes the previous test's files, which queues syncs after the restore.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        resetSharedState()
        sharedStateBefore = SharedModuleState.of(module)
        daemonConnection = project.messageBus.connect().apply {
            subscribe(
                DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC,
                object : DaemonCodeAnalyzer.DaemonListener {
                    override fun daemonStarting(fileEditors: Collection<FileEditor>) {
                        daemonStarted = true
                    }
                },
            )
        }
    }

    /** Runs in place of the fixture's tear-down, [fixtureTearDown]. */
    fun tearDown(project: Project, module: Module, testName: String, fixtureTearDown: () -> Unit) {
        runAll(
            { MixSyncTestHelpers.awaitMixDepsSyncs(project) },
            { finishQueuedHighlighting(project, module) },
            { restoreSharedState(module, testName) },
            { fixtureTearDown() },
        )
    }

    // The daemon keeps no handle on a queued highlighting job, and closing the job's editor does not unqueue it.
    private fun finishQueuedHighlighting(project: Project, module: Module) {
        daemonConnection?.disconnect()
        daemonConnection = null
        val before = sharedStateBefore ?: return
        if (!SharedModuleState.of(module).removesLibraryOrSdk(before)) return

        runInEdtAndWait {
            // With no editor open, the daemon queues no more jobs.
            FileEditorManagerEx.getInstanceEx(project).closeAllFiles()
            if (daemonStarted) awaitQuietCommonPool()
        }
    }

    private fun restoreSharedState(module: Module, testName: String) {
        val before = sharedStateBefore ?: return
        sharedStateBefore = null
        val differences = before.differences(SharedModuleState.restore(module, before))
        if (differences.isNotEmpty()) {
            throw AssertionError("$testName left the shared light module changed:\n" + differences.joinToString("\n"))
        }
    }

    private companion object {
        /** The platform keeps its own private. */
        var lastDescriptor: LightProjectDescriptor? = null
    }
}

/** Waits, dispatching EDT events, for the common pool, where the daemon queues highlighting jobs, to go quiet. */
internal fun awaitQuietCommonPool() {
    PlatformTestUtil.waitWithEventsDispatching(
        { "The common pool did not go quiet.\n${hangDump()}" },
        { ForkJoinPool.commonPool().isQuiescent },
        HANG_LIMIT.inWholeSeconds.toInt(),
    )
}
