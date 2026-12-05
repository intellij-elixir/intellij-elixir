package org.elixir_lang.psi.impl.call

import com.intellij.openapi.project.ProjectManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.util.indexing.FileBasedIndexImpl
import org.elixir_lang.ElixirScriptFileType
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.Project
import org.elixir_lang.psi.call.Call

class NameOnlyTest : PlatformTestCase() {
    fun testDumbModeIsNameOnly() {
        val call = def(mixExs())

        DumbModeTestUtils.runInDumbModeSynchronously(project) { assertTrue(nameOnly(call)) }
    }

    @Suppress("JetBrainsInternalApiUsage")
    fun testIndexTimeIsNameOnly() {
        val file = mixExs()
        val call = def(file)

        FileBasedIndexImpl.markFileBeingIndexed(file.virtualFile, null)
        try {
            assertTrue(nameOnly(call))
        } finally {
            FileBasedIndexImpl.unmarkBeingIndexed()
        }
    }

    /** As the app name is read from a `mix.exs` outside any open project. */
    fun testDefaultProjectIsNameOnly() {
        val file = PsiFileFactory
            .getInstance(ProjectManager.getInstance().defaultProject)
            .createFileFromText(Project.MIX_EXS, ElixirScriptFileType.INSTANCE, MIX_PROJECT)

        assertTrue(nameOnly(def(file)))
    }

    fun testSmartProjectSourceIsNotNameOnly() {
        assertFalse(nameOnly(def(mixExs())))
    }

    private fun mixExs(): PsiFile = myFixture.addFileToProject(Project.MIX_EXS, MIX_PROJECT)

    private fun def(file: PsiFile): Call =
        PsiTreeUtil.findChildrenOfType(file, Call::class.java).single { it.functionName() == "def" }

    private companion object {
        const val MIX_PROJECT = "defmodule Foo.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :foo]\nend\n"
    }
}
