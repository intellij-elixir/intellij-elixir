package org.elixir_lang.action

import com.intellij.openapi.actionSystem.ActionManager
import org.elixir_lang.PlatformTestCase

class DialogActionTextTest : PlatformTestCase() {
    fun testAnActionThatOpensADialogEndsInDots() {
        assertEquals(
            mapOf(
                "Elixir.OpenElixirSdkSettings" to "Configure Elixir SDKs...",
                "Elixir.OpenElixirProjectStructureSdks" to "Configure Elixir SDKs...",
                "Elixir.DeleteAllSdks" to "Delete All Elixir/Erlang SDKs...",
            ),
            listOf("Elixir.OpenElixirSdkSettings", "Elixir.OpenElixirProjectStructureSdks", "Elixir.DeleteAllSdks")
                .associateWith { ActionManager.getInstance().getAction(it).templateText },
        )
    }
}
