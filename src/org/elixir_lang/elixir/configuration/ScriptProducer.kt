package org.elixir_lang.elixir.configuration

import com.intellij.execution.configurations.ConfigurationFactory
import org.elixir_lang.elixir.Configuration
import org.elixir_lang.run.script.Entry
import org.elixir_lang.run.script.ScriptProducer

/** `elixir FILE`: the script runs on its own. */
internal class ElixirScriptProducer : ScriptProducer<Configuration>(setOf(Entry.Kind.ELIXIR)) {
    override fun getConfigurationFactory(): ConfigurationFactory = Factory

    override fun setUp(configuration: Configuration, entry: Entry) {
        configuration.elixirArgumentList = mutableListOf(entry.path)
    }

    /** Only the first argument, which is the script `elixir` runs unless an option comes first. Later ones are not. */
    override fun scriptOperands(configuration: Configuration, entry: Entry): List<String> =
        configuration.elixirArgumentList.take(1)
}
