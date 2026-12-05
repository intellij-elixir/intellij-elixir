package org.elixir_lang.help

import com.intellij.help.impl.HelpManagerImpl
import com.intellij.openapi.actionSystem.ActionManager
import org.elixir_lang.junit.LightTestCase

internal const val README_URL = "https://github.com/intellij-elixir/intellij-elixir/blob/main/README.md"

class HelpTopicTest : LightTestCase() {
    fun testEveryTopicOpensItsUrlThroughHelpManager() {
        val ids = HelpTopic.entries.map { it.id }
        assertEquals("every topic has an id of its own", ids.distinct(), ids)

        assertEquals(
            HelpTopic.entries.associate { it.id to it.url },
            HelpTopic.entries.associate { it.id to HelpManagerImpl.getHelpUrl(it.id) },
        )
    }

    fun testTheReadmeRefIsTheVersionTagOnlyForATaggedBuild() {
        val versions = listOf("25.0.0", "25.0.0-pre-6", "25.0.0-dev+abc1234", "25.0.0-pre+abc1234", null)

        assertEquals(
            listOf("v25.0.0", "v25.0.0-pre-6", "main", "main", "main"),
            versions.map(HelpTopic::readmeRef),
        )
    }

    fun testTheHelpMenuOpensTheReadme() {
        val browser = RecordingBrowserLauncher.install(testRootDisposable)

        myFixture.testAction(ActionManager.getInstance().getAction("Elixir.Help"))

        assertEquals(listOf(README_URL), browser.urls)
    }
}
