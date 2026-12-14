package org.elixir_lang

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.espec.Modules

object ESpec {
    fun commandLine(environment: Map<String, String>,
                    workingDirectory: String?,
                    elixirSdk: Sdk,
                    erlArgumentList: List<String> = emptyList(),
                    elixirArgumentList: List<String> = emptyList(),
                    mixArgumentList: List<String> = emptyList(),
                    project: Project
    ): GeneralCommandLine {
        val commandLine = Mix.commandLine(
                environment,
                workingDirectory,
                elixirSdk,
                Modules.erlParametersList() + erlArgumentList,
                Modules.elixirParametersList() + elixirArgumentList,
                project = project
        )
        commandLine.addParameters(mixArgumentList)
        addESpec(commandLine)

        return commandLine
    }

    private fun addESpec(commandLine: GeneralCommandLine) {
        commandLine.addParameter("espec")
    }
}
