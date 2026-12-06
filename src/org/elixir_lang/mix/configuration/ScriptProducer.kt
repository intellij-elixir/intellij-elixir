package org.elixir_lang.mix.configuration

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ParametersList
import org.elixir_lang.mix.Configuration
import org.elixir_lang.run.script.Entry
import org.elixir_lang.run.script.ScriptProducer
import org.elixir_lang.run.script.taskOperand

/** `mix run FILE`: the project is compiled and started, then the script runs. */
internal class MixScriptProducer : ScriptProducer<Configuration>(setOf(Entry.Kind.MIX_RUN)) {
    override fun getConfigurationFactory(): ConfigurationFactory = Factory

    override fun setUp(configuration: Configuration, entry: Entry) {
        configuration.programParameters = ParametersList.join("run", entry.path)
    }

    override fun scriptOperands(configuration: Configuration, entry: Entry): List<String> =
        taskOperand("run", ParametersList.parse(configuration.programParameters.orEmpty()).toList())
}
