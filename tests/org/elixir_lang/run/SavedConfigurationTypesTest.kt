package org.elixir_lang.run

import com.intellij.execution.configurations.UnknownRunConfiguration
import com.intellij.execution.impl.RunManagerImpl
import org.jdom.Element

/** A configuration saved before the types were renamed names its factory as it did then. */
class SavedConfigurationTypesTest : RunConfigurationTestCase() {
    fun testAnIExConfigurationSavedTodayLoadsAsOne() {
        assertLoads(
            "org.elixir_lang.iex.configuration.ConfigurationType",
            "IEx",
            org.elixir_lang.iex.Configuration::class.java
        )
    }

    fun testAnIExMixConfigurationSavedTodayLoadsAsOne() {
        assertLoads(
            "org.elixir_lang.iex.mix.configuration.Type",
            "IEx Mix",
            org.elixir_lang.iex.mix.Configuration::class.java
        )
    }

    fun testADistilleryConfigurationSavedTodayLoadsAsOne() {
        assertLoads(
            "org.elixir_lang.distillery.configuration.Type",
            "Distillery Release CLI",
            org.elixir_lang.distillery.Configuration::class.java
        )
    }

    fun testAnElixirConfigurationSavedTodayLoadsAsOne() {
        assertLoads(
            "org.elixir_lang.elixir.configuration.ConfigurationType",
            "Elixir",
            org.elixir_lang.elixir.Configuration::class.java
        )
    }

    private fun assertLoads(typeId: String, factoryName: String, expected: Class<*>) {
        val element = Element("configuration")
            .setAttribute("name", "saved")
            .setAttribute("type", typeId)
            .setAttribute("factoryName", factoryName)

        val configuration = removeAfterTest(RunManagerImpl.getInstanceImpl(project).loadConfiguration(element, false)).configuration

        assertFalse("$factoryName loaded as an unknown configuration", configuration is UnknownRunConfiguration)
        assertInstanceOf(configuration, expected)
    }
}
