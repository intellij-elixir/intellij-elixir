package org.elixir_lang

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.exunit.ElixirModules

object ExUnit {
    fun commandLine(
        environment: Map<String, String>,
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
            erlArgumentList,
            ElixirModules.parametersList() + elixirArgumentList,
            project = project
        )
        commandLine.addParameters(mixArgumentList)
        addExUnit(commandLine)

        return commandLine
    }

    private fun addExUnit(commandLine: GeneralCommandLine) {
        commandLine.addParameters("test", "--formatter", "TeamCityExUnitFormatter")
    }
}
