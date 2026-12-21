package org.elixir_lang.debugger

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase

/**
 * A template named from the folder that compiles it, read from files on disk: on Windows their paths have a drive, where
 * a light fixture's `/src/...` has none and so isn't absolute.
 */
class BreakpointModuleTemplateHeavyTest : HeavyTestCase() {
    private lateinit var root: VirtualFile

    override fun setUp() {
        super.setUp()
        root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(createTempDir("app"))!!
        PsiTestUtil.addContentRoot(elixirModule("app"), root)
    }

    /** The line chunk names a template with `/`, on Windows too. */
    fun testTemplateInASubfolder() {
        assertTemplateModule(VfsTestUtil.createFile(root, "lib/page.html.eex", "<%= 1 %>\n"))
    }

    /** Mix compiles a dependency in its own folder. */
    fun testTemplateInADependency() {
        VfsTestUtil.createFile(root, "mix.exs", "defmodule App.MixProject do\nend\n")
        VfsTestUtil.createFile(root, "deps/dep/mix.exs", "defmodule Dep.MixProject do\nend\n")

        assertTemplateModule(VfsTestUtil.createFile(root, "deps/dep/lib/page.html.eex", "<%= 1 %>\n"))
    }

    /** A `.beam` whose line chunk names `lib/page.html.eex` gives its module to a breakpoint in [template]. */
    private fun assertTemplateModule(template: VirtualFile) {
        VfsTestUtil.createFile(root, "ebin/Elixir.PageView.beam", beamNamingTemplate("lib/page.html.eex"))
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals(setOf("Elixir.PageView"), moduleAtoms(breakpointModuleNames(project, template, 0)))
    }
}
