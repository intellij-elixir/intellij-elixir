package org.elixir_lang.distillery

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.terminal.TerminalExecutionConsoleBuilder
import org.elixir_lang.run.ElixirProcessHandler
import org.elixir_lang.run.WslSafeCommandLineState

class State(environment: ExecutionEnvironment, configuration: Configuration) :
    WslSafeCommandLineState<Configuration>(environment, configuration) {

    @Throws(ExecutionException::class)
    override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
        val project = configuration.project

        return if (configuration.pty) {
            val processHandler = startProcess()
            val console = TerminalExecutionConsoleBuilder(project).build()
            console.attachToProcess(processHandler)
            processHandler.startNotify()

            DefaultExecutionResult(console, processHandler)
        } else {
            super.execute(executor, runner)
        }
    }

    override fun createProcessHandler(process: Process, commandLine: GeneralCommandLine): ProcessHandler {
        return if (configuration.pty) {
            // PTY mode uses IEX-specific handler with terminal formatting
            org.elixir_lang.iex.ProcessHandler(process, commandLine.commandLineString, commandLine)
        } else {
            // Non-PTY mode uses standard Elixir handler with double-SIGINT logic
            ElixirProcessHandler(process, commandLine.commandLineString)
        }
    }
}
