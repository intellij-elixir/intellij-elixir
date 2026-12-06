package org.elixir_lang.run.script

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.LineMarkerActionWrapper
import com.intellij.execution.lineMarker.RunLineMarkerProvider
import com.intellij.openapi.actionSystem.ActionWithDelegate
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.actionSystem.impl.Utils
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.testFramework.TestActionEvent
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.elixir.configuration.ElixirScriptProducer
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.run.RunConfigurationTestCase

/**
 * The ▶ on a script's first line offers each entry's own Run and Debug, whether or not it is saved, through the
 * platform's ordered items, so the platform decides which configuration an item runs.
 */
class LineMarkerTest : RunConfigurationTestCase() {
    fun testTheFirstLeafOffersARunItemForEachEntry() {
        mixExs()
        val leaf = leaf("a.exs", 0)

        assertEquals(3, runItems(leaf).size)
    }

    fun testTheRunItemsReadAsTheEntriesNothingSaved() {
        mixExs()

        assertEquals(RUN_LABELS, runLabels(leaf("a.exs", 0)))
    }

    fun testTheRunItemsReadAsTheEntriesOneSaved() {
        mixExs()
        val leaf = leaf("a.exs", 0)
        save(ElixirScriptProducer::class.java, leaf)

        assertEquals(RUN_LABELS, runLabels(leaf))
    }

    fun testADotIExHasOne() {
        mixExs()
        val labels = runLabels(leaf(".iex.exs", 0))

        // The platform cuts a long label, as at 20 characters on 2026.1.
        assertEquals(1, labels.size)
        assertTrue(labels.toString(), labels.single().startsWith("Run 'IEx Mix --dot-iex"))
    }

    fun testALaterLeafHasNoMarker() {
        mixExs()

        assertNull(RunLineMarkerProvider().getLineMarkerInfo(leaf("a.exs", 3)))
    }

    fun testAFileWithoutAVirtualFileHasNoMarker() {
        val file = PsiFileFactory.getInstance(project)
            .createFileFromText("a.exs", ElixirLanguage, "IO.puts(1)\n", false, false)
        assertNull(file.virtualFile)

        assertNull(RunLineMarkerProvider().getLineMarkerInfo(file.findElementAt(0)!!))
    }

    fun testAFileWithNoEntriesHasNoMarker() {
        val mixExs = mixExs()

        assertNull("mix.exs", RunLineMarkerProvider().getLineMarkerInfo(mixExs.findElementAt(0)!!))

        for (path in listOf(
            "config/config.exs", ".formatter.exs", "test/a_test.exs", "spec/a_spec.exs", "test/test_helper.exs", "lib/a.ex"
        )) {
            assertNull(path, RunLineMarkerProvider().getLineMarkerInfo(leaf(path, 0)))
        }
    }

    private fun mixExs(): PsiFile = myFixture.addFileToProject("mix.exs", mixExs("my_app"))

    private fun leaf(path: String, offset: Int): PsiElement =
        myFixture.addFileToProject(path, "IO.puts(1)\n").findElementAt(offset)!!

    /** The marker's items that Run, one per entry. */
    private fun runItems(leaf: PsiElement): List<AnAction> {
        val info = RunLineMarkerProvider().getLineMarkerInfo(leaf) ?: return emptyList()
        val group = info.createGutterRenderer()!!.popupMenuActions!!

        return group.getChildren(TestActionEvent.createTestEvent()).filter {
            val delegate = (it as? ActionWithDelegate<*>)?.delegate as? ExecutorAction

            it is LineMarkerActionWrapper && delegate?.executor?.id == DefaultRunExecutor.EXECUTOR_ID
        }
    }

    /** What each Run item says, updated in the data context of [leaf]. */
    private fun runLabels(leaf: PsiElement): Set<String> =
        runItems(leaf).map {
            val event = TestActionEvent.createTestEvent(it, SimpleDataContext.getProjectContext(project))

            Utils.initUpdateSession(event)
            it.update(event)

            event.presentation.text
        }.toSet()

    private companion object {
        val RUN_LABELS = setOf("Run 'Mix run a.exs'", "Run 'Elixir a.exs'", "Run 'IEx Mix run a.exs'")
    }
}
