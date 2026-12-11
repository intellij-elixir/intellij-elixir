package org.elixir_lang.action

import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.TestActionEvent
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.condition.erlang

class DeleteAllSdksActionTest : PlatformTestCase() {
    fun testTheConfirmationNamesTheErlangSdksThenTheElixirSdksEachByName() {
        for (name in listOf("Delete Erlang C", "delete erlang b")) {
            erlang(name, fakeHome("erlang/$name"))
        }
        for (name in listOf("Delete Elixir C", "delete elixir b")) {
            SdkFixtures.register(SdkFixtures.elixirSdk(name, fakeHome("elixir/$name")), testRootDisposable)
        }
        var asked: String? = null
        TestDialogManager.setTestDialog({ message -> asked = message; Messages.NO }, testRootDisposable)

        DeleteAllSdksAction().actionPerformed(TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project)))

        assertEquals(
            listOf("delete erlang b", "Delete Erlang C", "delete elixir b", "Delete Elixir C"),
            // Only these four: the table may hold other SDKs.
            asked.orEmpty().lines().map { it.removePrefix("• ") }.filter { it.startsWith("Delete ", ignoreCase = true) },
        )
    }
}
