package org.elixir_lang.mix

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import java.io.File

/**
 * [Project.refreshUmbrellaApps] is given roots its caller read earlier, which a `mix` command or a branch switch can
 * have deleted since.
 */
class RefreshUmbrellaAppsInvalidRootHeavyTest : HeavyTestCase() {
    fun testADeletedRootIsSkipped() {
        val root = writtenFolder(umbrellaDirectory())
        WriteAction.run<Throwable> { root.delete(this) }
        assertFalse(root.isValid)

        onPooledThread { Project.refreshUmbrellaApps(project, listOf(root)) }
    }

    fun testAValidRootHasItsAppWrittenOutsideVfsFound() {
        val directory = umbrellaDirectory()
        val root = writtenFolder(directory)
        val app = root.findFileByRelativePath("apps/c1") ?: error("no apps/c1")
        // Listed before the write, so the VFS answers for `mix.exs` from what it holds, not from disk.
        app.children
        FileUtil.writeToFile(File(directory, "apps/c1/mix.exs"), "")
        assertNull(app.findChild("mix.exs"))

        onPooledThread { Project.refreshUmbrellaApps(project, listOf(root)) }

        assertNotNull(app.findChild("mix.exs"))
    }

    private fun umbrellaDirectory(): File {
        val directory = createTempDir("umbrella")
        FileUtil.writeToFile(File(directory, "mix.exs"), UMBRELLA_MIX_EXS)
        File(directory, "apps/c1/lib").mkdirs()

        return directory
    }
}
