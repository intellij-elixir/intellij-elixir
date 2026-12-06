package org.elixir_lang.run

import com.intellij.execution.configurations.ConfigurationType
import org.elixir_lang.PlatformTestCase

class ConfigurationTypeNamesTest : PlatformTestCase() {
    fun testTheTypesAreNamedAsOneBlock() {
        val names = ConfigurationType.CONFIGURATION_TYPE_EP.extensionList
            .filter { it.javaClass.name.startsWith("org.elixir_lang.") }
            .map { it.displayName }

        assertEquals(
            listOf(
                "Elixir",
                "Elixir Distillery Release CLI",
                "Elixir IEx",
                "Elixir IEx Mix",
                "Elixir Mix",
                "Elixir Mix ESpec",
                "Elixir Mix ExUnit",
            ),
            names.sorted()
        )
    }
}
