package org.elixir_lang.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.trust.ProjectProcesses

abstract class WslSafeCommandLineState<T>(
    environment: ExecutionEnvironment,
    protected val configuration: T
) : CommandLineState(environment) where T : Configuration {

    protected open val modalProgressMessage: String = "Starting ${configuration.name}"

    @Throws(ExecutionException::class)
    override fun startProcess(): ProcessHandler {
        ProjectProcesses.askOrThrow(configuration.project)

        val commandLine =
            try {
                configuration.commandLine()
            } catch (e: SdkRefused) {
                SdkRefusals.report(configuration.project, configuration.name, listOf(e.refusal))
                throw e
            }

        // Create process in background thread to avoid EDT violations with WSL command line patching
        val process = runWithModalProgressBlocking(configuration.project, modalProgressMessage) {
            commandLine.createProcess()
        }

        return createProcessHandler(process, commandLine)
    }

    /**
     * Create the appropriate ProcessHandler for the started process.
     * Subclasses override this to return different ProcessHandler types.
     */
    protected abstract fun createProcessHandler(
        process: Process,
        commandLine: GeneralCommandLine
    ): ProcessHandler
}
