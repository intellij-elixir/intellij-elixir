package org.elixir_lang.iex.configuration

import com.intellij.execution.configurations.ConfigurationFactory
import org.elixir_lang.iex.Configuration
import org.elixir_lang.run.script.Entry
import org.elixir_lang.run.script.ScriptProducer
import org.elixir_lang.run.script.optionOperand

/** `iex --dot-iex FILE`: the prompt loads the `.iex.exs`, outside a Mix project. */
internal class IExScriptProducer : ScriptProducer<Configuration>(setOf(Entry.Kind.IEX_DOT_IEX)) {
    override fun getConfigurationFactory(): ConfigurationFactory = Factory

    override fun setUp(configuration: Configuration, entry: Entry) {
        configuration.iexArgumentList = mutableListOf("--dot-iex", entry.path)
    }

    override fun scriptOperands(configuration: Configuration, entry: Entry): List<String> =
        optionOperand("--dot-iex", configuration.iexArgumentList)
}
