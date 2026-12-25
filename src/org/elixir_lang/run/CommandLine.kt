package org.elixir_lang.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.util.system.OS
import com.intellij.execution.ExecutionException
import com.intellij.openapi.project.Project
import org.elixir_lang.jps.shared.tool_manager.SdkEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.jps.shared.tool_manager.putToolManagerEnvironment
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.ignoresVariableCase
import org.elixir_lang.tool_manager.toolManagerEnvironment
import org.elixir_lang.tool_manager.toolManagerVariables
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.ProjectProcesses
import org.elixir_lang.util.checkNoReadLock
import java.io.IOException

/** The environments the plugin's command lines add to the process they start. */
interface ProcessEnvironments {
    /** Resolves the tool manager environment added when the process starts. */
    var toolManagerEnvironment: ToolManagerEnvironmentResolver?

    /** The variables derived from the SDK, added after the tool manager's. */
    var sdkEnvironment: SdkEnvironment?
}

/** What the plugin's command lines do as their process starts at [start], which decides whether it may. */
internal class ProcessPreparation(private val start: ProcessStart) : ProcessEnvironments {
    override var toolManagerEnvironment: ToolManagerEnvironmentResolver? = null
    override var sdkEnvironment: SdkEnvironment? = null
    private var resolvedToolManagerVariables: Map<String, String> = emptyMap()

    /** Adds the tool manager's resolved variables and the SDK's to [environment], under [commandLine]'s own. */
    fun putEnvironment(environment: MutableMap<String, String>, commandLine: GeneralCommandLine) =
        putToolManagerEnvironment(
            environment, resolvedToolManagerVariables, commandLine.environment, sdkEnvironment, commandLine.ignoresVariableCase()
        )

    /**
     * Refuses when [start] may not start a process, both before the tool manager's environment is resolved and again
     * once [processBuilder] is ready, since resolving blocks and trust can be withdrawn meanwhile; `createProcess()`
     * throws the refusal as the process not created. In between, adds the resolved variables to [processBuilder]'s
     * environment, which [setupEnvironment] set up before they were resolved, and converts [processBuilder] for WSL.
     */
    @Throws(IOException::class)
    fun prepare(
        commandLine: GeneralCommandLine,
        processBuilder: ProcessBuilder,
        setupEnvironment: (MutableMap<String, String>) -> Unit,
    ) {
        checkNoReadLock("Starting a process")
        refuseUnlessAllowed()
        val resolved = toolManagerVariables(toolManagerEnvironment, commandLine.workingDirectory, commandLine.environment)
        if (resolved != resolvedToolManagerVariables) {
            resolvedToolManagerVariables = resolved
            setupEnvironment(processBuilder.environment())
        }
        wslCompat.convertProcessBuilderArgumentsForWsl(processBuilder, commandLine)
        refuseUnlessAllowed()
    }

    private fun refuseUnlessAllowed() {
        if (!ProjectProcesses.mayStart(start)) throw IOException(ProjectProcesses.REFUSAL)
    }
}

/** The start of a command line in [project]; a caller with no project names its own. */
internal fun startIn(project: Project?): ProcessStart =
    ProcessStart.InProject(requireNotNull(project) { "a command line with no project names its start" })

/** The plugin's command line for a process at [start], in [project] unless a caller with no project names another. */
@Throws(ExecutionException::class)
fun baseCommandLine(
    pty: Boolean,
    environment: Map<String, String>,
    workingDirectory: String?,
    project: Project?,
    sdkEnvironment: SdkEnvironment? = null,
    toolManagerEnvironment: ToolManagerEnvironmentResolver? = toolManagerEnvironment(project),
    start: ProcessStart = startIn(project),
): GeneralCommandLine {
    workingDirectory?.let { wslCompat.requireReachable(it, "Working directory") }

    return baseCommandLine(pty, start, toolManagerEnvironment, sdkEnvironment)
            .withCharset(Charsets.UTF_8)
            .withEnvironment(environment)
            .withWorkDirectory(workingDirectory)
}

private fun baseCommandLine(
    pty: Boolean,
    start: ProcessStart,
    toolManagerEnvironment: ToolManagerEnvironmentResolver?,
    sdkEnvironment: SdkEnvironment?,
): GeneralCommandLine {
    fun <T : ProcessEnvironments> T.withEnvironments(): T = apply {
        this.toolManagerEnvironment = toolManagerEnvironment
        this.sdkEnvironment = sdkEnvironment
    }

    return if (pty) {
        WslAwarePtyCommandLine(start).withEnvironments().apply {
            if (OS.CURRENT != OS.Windows) {
                /* `tty_sl -c -e`'s `start_termcap` will fail if `TERM` is not set
                   (https://github.com/erlang/otp/blob/360b68d76d8c297d950616f088458b7c239be7ee/erts/emulator/drivers/unix/ttsl_drv.c#L1327-L1332) */
                environment.putIfAbsent("TERM", "xterm-256color")
            }
        }
    } else {
        WslAwareCommandLine(start).withEnvironments()
    }
}
