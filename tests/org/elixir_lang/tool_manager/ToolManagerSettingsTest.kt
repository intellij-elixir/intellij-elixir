package org.elixir_lang.tool_manager

import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.toolManagerState

/** What the opt-ins a chooser or the settings page hands over make of the project's tool manager choice. */
class ToolManagerSettingsTest : HeavyTestCase() {
    fun testChoosingAnotherToolManagerReplacesTheFirstAndLeavesItsEnvironmentOff() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns("a", environment = true))

        ToolManagerSettings.adopt(project, ToolManagerOptIns("b", environment = false))

        assertEquals(listOf(true, "b", false), toolManagerState(project).choice())
        assertFalse(toolManagerState(project).appliesEnvironment("a"))
    }

    fun testUntickingTheChosenOneChoosesNoneNotUndecided() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns("a", environment = true))

        ToolManagerSettings.adopt(project, ToolManagerOptIns("a", environment = true, enabled = false))

        assertEquals(listOf(true, null, false), toolManagerState(project).choice())
    }

    fun testUntickingAnotherToolManagerKeepsTheChoice() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns("a", environment = true))

        ToolManagerSettings.adopt(project, ToolManagerOptIns("b", environment = false, enabled = false))

        assertEquals(listOf(true, "a", true), toolManagerState(project).choice())
    }
}
