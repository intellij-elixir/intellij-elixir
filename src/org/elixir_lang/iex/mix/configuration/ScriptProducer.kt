package org.elixir_lang.iex.mix.configuration

import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ParametersList
import org.elixir_lang.iex.mix.Configuration
import org.elixir_lang.run.script.Entry
import org.elixir_lang.run.script.ScriptProducer
import org.elixir_lang.run.script.optionOperand
import org.elixir_lang.run.script.taskOperand

/**
 * `iex -S mix run FILE`: the project is started and the script run, then a prompt. For a `.iex.exs`,
 * `iex --dot-iex FILE -S mix`: the prompt loads it.
 */
internal class IExMixScriptProducer :
    ScriptProducer<Configuration>(setOf(Entry.Kind.IEX_MIX_RUN, Entry.Kind.IEX_MIX_DOT_IEX)) {
    override fun getConfigurationFactory(): ConfigurationFactory = Factory

    override fun setUp(configuration: Configuration, entry: Entry) {
        when (entry.kind) {
            Entry.Kind.IEX_MIX_DOT_IEX -> {
                configuration.iexArgumentList = mutableListOf("--dot-iex", entry.path)
                // The template's Mix task would run after `-S mix`.
                configuration.programParameters = null
            }

            else -> configuration.programParameters = ParametersList.join("run", entry.path)
        }
    }

    override fun scriptOperands(configuration: Configuration, entry: Entry): List<String> =
        when (entry.kind) {
            Entry.Kind.IEX_MIX_DOT_IEX -> optionOperand("--dot-iex", configuration.iexArgumentList)
            else -> taskOperand("run", ParametersList.parse(configuration.programParameters.orEmpty()).toList())
        }
}
