package org.elixir_lang.run.script

import com.intellij.execution.PsiLocation
import com.intellij.execution.Location
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.psi.PsiFile
import com.intellij.testFramework.TestActionEvent
import org.elixir_lang.run.RunConfigurationTestCase

/**
 * With nothing saved, the context menu's Run and Debug, and Ctrl-Shift-F10, offer a submenu of one child per entry. The
 * names are all under 23 characters, so the platform cuts none on any IDE version.
 */
class ContextMenuTest : RunConfigurationTestCase() {
    fun testRunOffersEachEntryByItsName() {
        assertChildren("RunClass")
    }

    fun testDebugOffersEachEntryByItsName() {
        assertChildren("DebugClass")
    }

    @Suppress("OverrideOnly")
    private fun assertChildren(actionId: String) {
        myFixture.addFileToProject("mix.exs", "")
        val file = addScript("a.exs")
        val action = ActionManager.getInstance().getAction(actionId) as ActionGroup

        val labels = action.getChildren(TestActionEvent.createTestEvent(action, dataContext(file)))
            .map { it.templatePresentation.text }

        assertEquals(setOf("Mix run a.exs", "Elixir a.exs", "IEx Mix run a.exs"), labels.toSet())
        assertTrue("a name is whole on every platform", labels.all { it.length < 23 })
    }

    private fun dataContext(file: PsiFile) =
        SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(Location.DATA_KEY, PsiLocation(file.findElementAt(0)!!))
            .build()
}
