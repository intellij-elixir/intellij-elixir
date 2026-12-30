package org.elixir_lang.mix.project._import

import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase

/** What the import takes from the file chooser. */
class ProviderTest : HeavyTestCase() {
    private val provider = Provider()

    fun testMixExsImportsItsFolder() {
        val app = tempDir.createVirtualDir("app")
        val file = mixExs(app, "app")

        for (project in listOf(null, project)) assertTrue("in $project", provider.canImport(file, project))
        assertEquals(app.path, provider.getPathToBeImported(file))
        assertEquals("a folder is itself", app.path, provider.getPathToBeImported(app))
    }

    fun testAnotherExsFileIsNotImported() {
        val app = tempDir.createVirtualDir("app").also { mixExs(it, "app") }

        for (name in listOf("other.exs", "mix.ex")) {
            assertFalse(name, provider.canImport(VfsTestUtil.createFile(app, name), project))
        }
    }
}
