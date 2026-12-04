package org.elixir_lang.run

import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.trace
import org.elixir_lang.trust.ProcessStart
import java.io.IOException

private val LOG = Logger.getInstance(WslAwarePtyCommandLine::class.java)

/**
 * A PtyCommandLine subclass that automatically applies WSL path conversion
 * right before process creation.
 *
 * This is the PTY equivalent of WslAwareCommandLine, ensuring interactive
 * sessions (IEx, Distillery consoles) also get WSL path conversion.
 *
 * @see PtyCommandLine
 * @see WslAwareCommandLine
 * @see org.elixir_lang.sdk.wsl.WslCompatService.convertProcessBuilderArgumentsForWsl
 */
open class WslAwarePtyCommandLine private constructor(private val preparation: ProcessPreparation) :
    PtyCommandLine(), ProcessEnvironments by preparation {
    constructor(start: ProcessStart) : this(ProcessPreparation(start))

    /** Also builds the environment a PTY process starts with, which ignores the [ProcessBuilder]'s. */
    override fun setupEnvironment(environment: MutableMap<String, String>) {
        super.setupEnvironment(environment)
        preparation.putEnvironment(environment, this)
    }

    @Throws(IOException::class)
    override fun createProcess(processBuilder: ProcessBuilder): Process {
        preparation.prepare(this, processBuilder, ::setupEnvironment)
        LOG.trace { formatCommandLineForLogging(processBuilder, "PTY Command line") }
        return super.createProcess(processBuilder)
    }
}
