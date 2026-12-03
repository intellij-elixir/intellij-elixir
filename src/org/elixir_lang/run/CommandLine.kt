package org.elixir_lang.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.util.system.OS
import com.intellij.execution.ExecutionException
import com.intellij.openapi.project.Project
import org.elixir_lang.jps.shared.tool_manager.SdkEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.toolManagerEnvironment
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.ProjectProcesses
import java.io.IOException

/** Throws the refusal, as a process that could not be created, when [start] may not start a process. */
@Throws(IOException::class)
internal fun refuseUnlessAllowed(start: ProcessStart) {
    if (!ProjectProcesses.mayStart(start)) throw IOException(ProjectProcesses.REFUSAL)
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
): GeneralCommandLine =
        if (pty) {
            WslAwarePtyCommandLine(start).apply {
                this.toolManagerEnvironment = toolManagerEnvironment
                this.sdkEnvironment = sdkEnvironment
                if (OS.CURRENT != OS.Windows) {
                    /* `tty_sl -c -e`'s `start_termcap` will fail if `TERM` is not set
                       (https://github.com/erlang/otp/blob/360b68d76d8c297d950616f088458b7c239be7ee/erts/emulator/drivers/unix/ttsl_drv.c#L1327-L1332) */
                    environment.putIfAbsent("TERM", "xterm-256color")
                }
            }
        } else {
            WslAwareCommandLine(start).apply {
                this.toolManagerEnvironment = toolManagerEnvironment
                this.sdkEnvironment = sdkEnvironment
            }
        }
