package org.elixir_lang.util

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.wsl.WSLDistribution
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.tool_manager.mise.MiseEnvironment
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.run.ElixirDoubleSignalTerminator
import org.elixir_lang.run.WslAwareCommandLine
import org.elixir_lang.run.WslAwarePtyCommandLine
import org.elixir_lang.sdk.SdkEbinPaths
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkHomePaths
import org.elixir_lang.sdk.SdkHomeScan
import org.elixir_lang.sdk.wsl.WslCompatServiceImpl
import org.elixir_lang.tool_manager.ToolManagerEnvironments
import org.elixir_lang.trust.ProcessStart
import org.mockito.Mockito
import java.io.File
import java.nio.file.Path

/** Each start of a process, and each read of a file or of a WSL distribution, refuses to run under a read lock. */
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

    fun testWslUserHome() = assertRefusesAReadLock(::readWslUserHome)

    fun testExists() = assertRefusesAReadLock(::checkExists)

    fun testHasEbinPath() = assertRefusesAReadLock(::findAnEbinPath)

    fun testEachEbinPath() = assertRefusesAReadLock(::walkEbinPaths)

    fun testHomeScan() = assertRefusesAReadLock(::scanHomes)

    fun testRefreshingFind() = assertRefusesAReadLock(::findRefreshing)

    fun testEachRunsWithNoLock() {
        for (entryPoint in listOf(
            ::startCommandLine,
            ::startPtyCommandLine,
            ::resolveToolManagerEnvironment,
            ::terminateProcess,
            ::readWslUserHome,
            ::checkExists,
            ::findAnEbinPath,
            ::walkEbinPaths,
            ::scanHomes,
            ::findRefreshing,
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
            .waitFor()
    }

    private fun resolveToolManagerEnvironment() {
        ToolManagerEnvironments().resolvers.getValue(MiseEnvironment.NAME).resolveEnvironment(Path.of(home), emptyMap())
    }

    private fun terminateProcess() {
        val ended = Mockito.mock(Process::class.java)
        ElixirDoubleSignalTerminator().performDoubleSignalTermination(ended) {}
    }

    private fun readWslUserHome() {
        WslCompatServiceImpl().getWslUserHome(Mockito.mock(WSLDistribution::class.java))
    }

    private fun checkExists() {
        WslCompatServiceImpl().exists(File(home))
    }

    private fun findAnEbinPath() {
        SdkEbinPaths.hasEbinPath(home)
    }

    private fun walkEbinPaths() = SdkEbinPaths.eachEbinPath(home) {}

    /** For a tool that nothing installs: an install the scan finds is canonicalized, which refuses a read lock itself. */
    private fun scanHomes() {
        val config = SdkHomeScan.Config(
            toolName = "no-such-tool",
            nixPattern = SdkHomePaths.nixPattern("no-such-tool"),
            windowsDefaultPath = null,
            elixirInstallScriptDirName = "no-such-tool",
        )
        SdkHomeScan.homePathByVersion(null, config)
    }

    private fun findRefreshing() {
        WslCompatServiceImpl().findFileByPath(home, refresh = true)
    }
}
