package org.elixir_lang.injection

import com.intellij.codeHighlighting.Pass
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerImpl
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.sdk.SdkFixtures.inADialog
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.Through
import org.elixir_lang.settings.ToggledSetting
import java.io.File

/** What turning HTML injection on or off does in the open projects. */
class HtmlInjectionToggleHeavyTest : HeavyTestCase() {
    private lateinit var htmlInjection: ToggledSetting

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        htmlInjection = ToggledSetting(ElixirExperimentalSettings.State::enableHtmlInjection)
        ElixirExperimentalSettings.instance.state.enableHtmlInjection = false
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    override fun tearDown() {
        runAll(
            { htmlInjection.restore() },
            { super.tearDown() },
        )
    }

    fun testAToggleMovesAnInjectionBothWays() {
        val file = psi(view())
        val host = PsiTreeUtil.findChildOfType(file, SigilHeredocLiteral::class.java)!!

        fun fragments(): Int = ReadAction.computeBlocking<Int, Throwable> {
            var visited = 0
            InjectedLanguageManager.getInstance(project).enumerateEx(host, file, false) { _, _ -> visited++ }
            visited
        }

        assertEquals("off at the start", 0, fragments())

        for (through in Through.entries) {
            htmlInjection.toggle(true, through)
            // The index rebuild a toggle starts: the sigil injector is skipped in dumb mode.
            IndexingTestUtil.waitUntilIndexesAreReady(project)

            assertEquals("on, $through", 1, fragments())

            // Asked before the rebuild's dumb mode, which would drop the cached injection by itself.
            htmlInjection.toggle(false, through)

            assertEquals("off, $through", 0, fragments())
            IndexingTestUtil.waitUntilIndexesAreReady(project)
        }
    }

    fun testAToggleMovesTheDaemon() {
        val virtualFile = view()
        val file = psi(virtualFile)
        val editor = FileEditorManager.getInstance(project).openTextEditor(OpenFileDescriptor(project, virtualFile), true)!!

        fun dirtyScope() = (DaemonCodeAnalyzer.getInstance(project) as DaemonCodeAnalyzerImpl)
            .fileStatusMap.getFileDirtyScope(editor.document, file, Pass.UPDATE_ALL)

        try {
            for (through in Through.entries) {
                for (on in listOf(true, false)) {
                    CodeInsightTestFixtureImpl.instantiateAndRun(file, editor, intArrayOf(), false)
                    assertNull("analysed, $on through $through", dirtyScope())

                    htmlInjection.toggle(on, through)

                    assertNotNull("analysed again, $on through $through", dirtyScope())
                    IndexingTestUtil.waitUntilIndexesAreReady(project)
                }
            }
        } finally {
            FileEditorManager.getInstance(project).closeFile(virtualFile)
        }
    }

    fun testAToggleReachesASecondOpenProject() {
        val second = secondProject()
        val counts = listOf(project, second).map { PsiModificationTracker.getInstance(it).modificationCount }

        htmlInjection.toggle(true, Through.PAGE)

        assertEquals(
            listOf(true, true),
            listOf(project, second).zip(counts).map { (open, before) -> PsiModificationTracker.getInstance(open).modificationCount != before },
        )
    }

    fun testApplyingUnderADialogDropsPsiCaches() {
        val count = PsiModificationTracker.getInstance(project).modificationCount

        inADialog {
            htmlInjection.toggle(true, Through.PAGE)

            assertTrue("dropped", PsiModificationTracker.getInstance(project).modificationCount != count)
        }
    }

    private fun view(): VirtualFile {
        val directory = createTempDir("view")
        FileUtil.writeToFile(
            File(directory, "lib/view.ex"),
            "defmodule View do\n  def render(assigns) do\n    ~H'''\n    <div><%= @x %></div>\n    '''\n  end\nend\n",
        )
        val root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(directory)!!
        VfsUtil.markDirtyAndRefresh(false, true, true, root)
        PsiTestUtil.addContentRoot(module, root)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return root.findFileByRelativePath("lib/view.ex")!!
    }

    private fun psi(file: VirtualFile): PsiFile =
        ReadAction.computeBlocking<PsiFile, Throwable> { PsiManager.getInstance(project).findFile(file)!! }

    private fun secondProject(): Project {
        val directory = FileUtil.createTempDirectory("second", null).toPath()
        val second = PlatformTestUtil.loadAndOpenProject(directory, testRootDisposable)
        assertTrue(ProjectManager.getInstance().openProjects.contains(second))
        IndexingTestUtil.waitUntilIndexesAreReady(second)

        return second
    }
}
