package org.elixir_lang.mix.sync

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.watcher.TransitiveResolution
import java.io.File

/**
 * A content root read in one read action and used in a later one can have been deleted in between, and reading a
 * deleted folder's children under a read lock throws `InvalidVirtualFileAccessException`.
 */
class MixDepsSyncServiceInvalidatedContentRootHeavyTest : HeavyTestCase() {
    private lateinit var root: VirtualFile

    override fun setUp() {
        super.setUp()

        val rootDirectory = createTempDir("mix_root")
        FileUtil.writeToFile(
            File(rootDirectory, "mix.exs"),
            "defmodule MixRoot.MixProject do\n" +
                "  use Mix.Project\n\n" +
                "  def project do\n" +
                "    [app: :mix_root, version: \"0.1.0\", deps: deps()]\n" +
                "  end\n\n" +
                "  def deps do\n" +
                "    [{:phoenix, \">= 0.0.0\"}]\n" +
                "  end\n" +
                "end\n"
        )
        File(rootDirectory, "deps/phoenix/lib").mkdirs()
        FileUtil.writeToFile(File(rootDirectory, "deps/phoenix/mix.exs"), "")

        root = writtenFolder(rootDirectory)
        PsiTestUtil.addContentRoot(createModule("mix_root"), root)
    }

    fun testADeletedRootResolvesNoDeps() {
        deleteRoot()

        val resolved = MixSyncTestHelpers.runSuspendOnPooledThread { resolvedDeps(project, arrayOf(root)) }

        assertEmpty(resolved.depRoots.keys)
    }

    fun testAValidRootResolvesItsDep() {
        val resolved = MixSyncTestHelpers.runSuspendOnPooledThread { resolvedDeps(project, arrayOf(root)) }

        assertEquals(listOf(root.findFileByRelativePath("deps/phoenix")), resolved.depRoots.values.toList())
    }

    fun testTransitiveResolutionPassesOverADeletedRoot() {
        deleteRoot()

        val depRoots = MixSyncTestHelpers.runSuspendOnPooledThread {
            TransitiveResolution.transitiveDepRoots(PsiManager.getInstance(project), EmptyProgressIndicator(), root)
        }

        assertEmpty(depRoots.keys)
    }

    private fun deleteRoot() {
        WriteAction.run<Throwable> { root.delete(this) }
        assertFalse(root.isValid)
    }
}
