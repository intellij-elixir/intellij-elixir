package org.elixir_lang.credo

import org.elixir_lang.PlatformTestCase

class ActionTest : PlatformTestCase() {
    fun testTheActionThatOpensTheCredoSettingsEndsInDots() {
        assertEquals("Configure Credo...", Action(project).templateText)
    }
}
