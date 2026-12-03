package org.elixir_lang.trust

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.system.OS
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.run.WslAwareCommandLine
import org.elixir_lang.run.WslAwarePtyCommandLine
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The plugin's command lines start their process only where the gate allows it, refusing before the tool manager runs
 * and again after it, when trust was withdrawn while it ran.
 */
class ProcessStartRefusalTest : HeavyTestCase() {
    private lateinit var folder: Path
    private val marker get() = folder.resolve("started")

    override fun setUp() {
        super.setUp()
        folder = FileUtil.createTempDirectory("processStart", null).toPath().toRealPath()
    }

    fun testATrustedProjectsProcessStarts() {
        assertNull(start(WslAwareCommandLine(ProcessStart.InProject(project))))
        assertTrue(Files.exists(marker))
    }

    fun testAnUntrustedProjectsProcessIsRefused() =
        untrusted(project) { assertRefused(WslAwareCommandLine(ProcessStart.InProject(project))) }

    fun testAnUntrustedProjectsPtyProcessIsRefused() =
        untrusted(project) { assertRefused(WslAwarePtyCommandLine(ProcessStart.InProject(project))) }

    fun testAnUntrustedFoldersProcessIsRefused() =
        untrusted(folder) { assertRefused(WslAwareCommandLine(ProcessStart.InFolder(folder))) }

    fun testTrustWithdrawnWhileTheToolManagerResolvesStartsNothing() {
        val commandLine = WslAwareCommandLine(ProcessStart.InProject(project))
        commandLine.toolManagerEnvironment = ToolManagerEnvironmentResolver { _, _ -> untrustUntil(project, testRootDisposable); null }

        assertRefusal(start(commandLine))
    }

    private fun assertRefused(commandLine: GeneralCommandLine) {
        var toolManagerAsked = false
        val asked = ToolManagerEnvironmentResolver { _, _ -> toolManagerAsked = true; null }
        (commandLine as? WslAwareCommandLine)?.toolManagerEnvironment = asked
        (commandLine as? WslAwarePtyCommandLine)?.toolManagerEnvironment = asked

        assertRefusal(start(commandLine))
        assertFalse("the tool manager was asked", toolManagerAsked)
    }

    /** [failure] is the refusal, and the process started nothing. */
    private fun assertRefusal(failure: Throwable?) {
        assertTrue(failure.toString(), failure is ExecutionException)
        assertEquals(ProjectProcesses.REFUSAL, failure!!.message)
        assertFalse("the process started", Files.exists(marker))
    }

    /**
     * Starts [commandLine] as a process that creates [marker], off the EDT as the plugin starts its processes; answers
     * what it threw.
     */
    private fun start(commandLine: GeneralCommandLine): Throwable? {
        commandLine.apply {
            if (OS.CURRENT == OS.Windows) {
                exePath = "cmd.exe"
                addParameters("/c", "type nul > started")
            } else {
                exePath = "touch"
                addParameter("started")
            }
            withWorkingDirectory(folder)
        }
        return onPooledThread(60_000) { runCatching { commandLine.createProcess().waitFor(30, TimeUnit.SECONDS) }.exceptionOrNull() }
    }
}
