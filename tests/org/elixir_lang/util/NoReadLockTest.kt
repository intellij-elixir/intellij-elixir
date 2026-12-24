package org.elixir_lang.util

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.tool_manager.mise.MiseEnvironment
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.run.ElixirDoubleSignalTerminator
import org.elixir_lang.run.WslAwareCommandLine
import org.elixir_lang.run.WslAwarePtyCommandLine
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.tool_manager.ToolManagerEnvironments
import org.elixir_lang.trust.ProcessStart
import org.mockito.Mockito
import java.nio.file.Path

/** Each start of a process refuses to run under a read lock. */
class NoReadLockTest : PlatformTestCase() {
    private lateinit var home: String

    override fun setUp() {
        super.setUp()
        home = SdkFixtures.elixirHome("1.18.4")
        assertNotNull(LocalFileSystem.getInstance().refreshAndFindFileByPath(home))
    }

    fun testCommandLineStart() = assertRefusesAReadLock(::startCommandLine)

    fun testPtyCommandLineStart() = assertRefusesAReadLock(::startPtyCommandLine)

    fun testToolManagerEnvironment() = assertRefusesAReadLock(::resolveToolManagerEnvironment)

    fun testPidKill() = assertRefusesAReadLock(::terminateProcess)

    fun testEachRunsWithNoLock() {
        for (entryPoint in listOf(
            ::startCommandLine,
            ::startPtyCommandLine,
            ::resolveToolManagerEnvironment,
            ::terminateProcess,
        )) {
            onPooledThread { entryPoint() }
        }
    }

    private fun assertRefusesAReadLock(entryPoint: () -> Unit) {
        val failure = onPooledThread {
            ReadAction.computeBlocking<Throwable?, RuntimeException> { runCatching(entryPoint).exceptionOrNull() }
        }

        assertInstanceOf(failure, IllegalStateException::class.java)
        assertTrue("\"${failure!!.message}\" names the read lock", failure.message.orEmpty().contains("read lock"))
    }

    private fun startCommandLine() = start(WslAwareCommandLine(ProcessStart.InProject(project)))

    private fun startPtyCommandLine() = start(WslAwarePtyCommandLine(ProcessStart.InProject(project)))

    /** Starts the JVM's own `java`, which every OS the tests run on has. */
    private fun start(commandLine: GeneralCommandLine) {
        val java = Path.of(System.getProperty("java.home"), "bin", if (SystemInfo.isWindows) "java.exe" else "java")
        commandLine
            .withExePath(java.toString())
            .withParameters("-version")
            .withWorkDirectory(home)
            .createProcess()
            .destroyForcibly()
    }

    private fun resolveToolManagerEnvironment() {
        ToolManagerEnvironments().resolvers.getValue(MiseEnvironment.NAME).resolveEnvironment(Path.of(home), emptyMap())
    }

    private fun terminateProcess() {
        val ended = Mockito.mock(Process::class.java)
        ElixirDoubleSignalTerminator().performDoubleSignalTermination(ended) {}
    }
}
