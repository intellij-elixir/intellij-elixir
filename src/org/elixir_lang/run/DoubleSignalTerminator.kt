package org.elixir_lang.run

import com.intellij.execution.process.SelfKiller
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.trace
import com.intellij.openapi.diagnostic.traceThrowable
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.util.checkNoReadLock
import java.util.concurrent.TimeUnit

/**
 * Handles graceful termination of Elixir/Erlang processes using double SIGINT.
 *
 * The Erlang VM (BEAM) treats the first SIGINT (Ctrl-C) as entering BREAK mode, displaying
 * a menu with options to halt the VM, and requires a second SIGINT to actually exit.
 *
 * ## Why Double SIGINT?
 *
 * Elixir/Erlang processes need graceful termination to:
 * - Flush buffered log output
 * - Complete in-flight operations
 * - Clean up resources (file handles, network connections)
 * - Trigger supervision tree shutdowns
 *
 * A single SIGKILL or hard kill can leave resources in inconsistent states.
 *
 * @see ElixirDoubleSignalTerminator
 */
interface DoubleSignalTerminator {
    /**
     * Performs double-SIGINT termination on the given process.
     *
     * Sends two SIGINT signals with a brief delay (typically 200ms) between them to allow
     * the BEAM BREAK menu to appear before the final exit.
     *
     * @param process The process to terminate gracefully
     * @param fallback Called if double-SIGINT fails or is unavailable. Typically delegates
     *                 to the parent class's destroyProcessImpl() for platform-specific
     *                 termination (e.g., Process.destroy() or SIGKILL)
     */
    fun performDoubleSignalTermination(process: Process, fallback: () -> Unit)
}

class ElixirDoubleSignalTerminator(
    private val pidProvider: () -> Long? = { null }
) : DoubleSignalTerminator {
    private val logger = Logger.getInstance(ElixirDoubleSignalTerminator::class.java)
    private var doubleSigintInProgress = false

    override fun performDoubleSignalTermination(process: Process, fallback: () -> Unit) {
        checkNoReadLock("Stopping a process")
        logger.trace { "performDoubleSignalTermination called, doubleSigintInProgress=$doubleSigintInProgress" }

        // Prevent infinite recursion
        if (doubleSigintInProgress) {
            logger.warn("Already in double-SIGINT mode, calling fallback")
            fallback()
            return
        }

        try {
            doubleSigintInProgress = true

            if (!process.isAlive) {
                logger.trace { "Process already terminated" }
                return
            }

            logger.trace { "Attempting first SIGINT" }

            val firstSentNs = System.nanoTime()
            sendSignal(process, fallback)

            // Gives the BREAK menu time to appear; returns early if the process exits.
            logger.info("Waiting up to 200ms for process to respond to first SIGINT...")
            val terminatedEarly = process.waitFor(200, TimeUnit.MILLISECONDS)

            if (terminatedEarly || !process.isAlive) {
                logger.trace { "Process terminated after first SIGINT" }
                return
            }

            logger.trace { "Process still alive after first SIGINT, sending second SIGINT" }
            sendSignal(process, fallback)
            logExit(process, firstSentNs)

        } catch (e: Exception) {
            logger.error("Exception during double-SIGINT termination: ${e.message}", e)
            fallback()
        } finally {
            doubleSigintInProgress = false
        }
    }

    // Only while debugging: a process that never exits holds the thread `onExit` waits on.
    private fun logExit(process: Process, firstSentNs: Long) {
        if (!logger.isTraceEnabled) return
        val exited = process.onExit()
        exited.thenAccept {
            logger.trace { "Process exited with code ${it.exitValue()} ${elapsedMs(firstSentNs)}ms after the first SIGINT" }
        }
        AppExecutorUtil.getAppScheduledExecutorService().schedule(
            { if (!exited.isDone) logger.trace("Process still running ${elapsedMs(firstSentNs)}ms after the first SIGINT") },
            STILL_RUNNING_AFTER_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun elapsedMs(sinceNs: Long): Long = (System.nanoTime() - sinceNs) / 1_000_000

    /**
     * Sends a single SIGINT, trying in order:
     * 1. **SelfKiller**: For a process that stops itself, such as one running through IJent (WSL with Eel).
     * 2. **PID-based kill**: Sends SIGINT (signal 2) with the `kill` command to the PID from the
     *    caller, or else [Process.pid].
     * 3. **Fallback**: the caller's [fallback].
     */
    private fun sendSignal(process: Process, fallback: () -> Unit) {
        @Suppress("UnstableApiUsage")
        if ((process as? SelfKiller)?.tryDestroyGracefully() == true || tryPidKill(process)) return

        try {
            logger.trace { "Using provided fallback termination strategy" }
            fallback()
        } catch (e: Exception) {
            logger.error("Fallback termination failed: ${e.message}", e)
        }
    }

    private fun tryPidKill(process: Process): Boolean {
        // Windows has no `kill`: Git's cannot signal a native process, and without it on the PATH `exec` throws. A
        // `KillableProcessHandler`'s fallback stops a Windows BEAM gracefully; any other handler's kills it.
        if (SystemInfo.isWindows) return false
        try {
            return sendSigint(pidProvider() ?: process.pid())
        } catch (e: UnsupportedOperationException) {
            logger.traceThrowable { Throwable("No PID for ${process.javaClass.name}", e) }
            return false
        } catch (e: Exception) {
            logger.error("Exception in tryPidKill: ${e.message}", e)
            return false
        }
    }

    private fun sendSigint(pid: Long): Boolean {
        logger.trace { "Sending SIGINT (signal 2) to PID $pid" }

        val killProcess = Runtime.getRuntime().exec(arrayOf("kill", "-2", pid.toString()))
        val exitCode = killProcess.waitFor()

        logger.trace { "kill command exit code: $exitCode" }
        return exitCode == 0
    }

    private companion object {
        const val STILL_RUNNING_AFTER_MS = 5_000L
    }
}
