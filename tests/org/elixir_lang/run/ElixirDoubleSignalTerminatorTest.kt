package org.elixir_lang.run

import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.execution.process.SelfKiller
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.ApplicationRule
import org.elixir_lang.junit.logs.UnexpectedLogsRule
import org.junit.Assert
import org.junit.Assume
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class ElixirDoubleSignalTerminatorTest {
    @get:Rule
    val unexpectedLogs = UnexpectedLogsRule()

    @Test
    fun `a process that destroys itself gracefully is interrupted twice through it`() {
        val process = SelfKillingProcess(destroysItself = true)
        var fallbacks = 0

        ElixirDoubleSignalTerminator().performDoubleSignalTermination(process) { fallbacks++ }

        Assert.assertEquals(2, process.gracefulDestroys)
        Assert.assertEquals(0, fallbacks)
    }

    @Test
    fun `a process that refuses to destroy itself gracefully falls through to the fallback`() {
        val process = SelfKillingProcess(destroysItself = false)
        var fallbacks = 0

        ElixirDoubleSignalTerminator().performDoubleSignalTermination(process) { fallbacks++ }

        Assert.assertEquals(2, fallbacks)
    }

    @Test
    fun `a pty process is interrupted through its pid`() {
        Assume.assumeFalse(SystemInfo.isWindows)

        assertInterrupted("com.pty4j.unix.UnixPtyProcess", PtyCommandLine(SLEEP).createProcess())
    }

    @Test
    fun `a plain process is interrupted through its pid`() {
        Assume.assumeFalse(SystemInfo.isWindows)

        assertInterrupted("java.lang.ProcessImpl", ProcessBuilder(SLEEP).start())
    }

    private fun assertInterrupted(className: String, process: Process) {
        try {
            Assert.assertEquals(className, process.javaClass.name)
            var fallbacks = 0

            ElixirDoubleSignalTerminator().performDoubleSignalTermination(process) { fallbacks++ }

            Assert.assertTrue("the process is still running", process.waitFor(5, TimeUnit.SECONDS))
            Assert.assertEquals(0, fallbacks)
        } finally {
            process.destroyForcibly()
        }
    }

    /** Never exits, and has no pid, so nothing can signal a real process. */
    private class SelfKillingProcess(private val destroysItself: Boolean) : Process(), SelfKiller {
        var gracefulDestroys = 0

        @Suppress("UnstableApiUsage")
        override fun tryDestroyGracefully(): Boolean {
            gracefulDestroys++
            return destroysItself
        }

        override fun isAlive(): Boolean = true
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = false
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() = Unit
        override fun pid(): Long = throw UnsupportedOperationException()
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = InputStream.nullInputStream()
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
    }

    companion object {
        // `PtyCommandLine` starts its process through an application service.
        @ClassRule
        @JvmField
        val application = ApplicationRule()

        private val SLEEP = listOf("sleep", "30")
    }
}
