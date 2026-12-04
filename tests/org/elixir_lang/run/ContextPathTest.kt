package org.elixir_lang.run

import org.elixir_lang.PlatformTestCase

class ContextPathTest : PlatformTestCase() {
    fun testAWindowsWorkingDirectoryIsStrippedFromAPathWithForwardSlashes() {
        assertEquals("test/a_test.exs", ContextPath.relative("C:/app/test/a_test.exs", "C:\\app"))
    }

    fun testAWorkingDirectoryWithForwardSlashesIsStrippedFromAWindowsPath() {
        assertEquals("test/a_test.exs", ContextPath.relative("C:\\app\\test\\a_test.exs", "C:/app"))
    }

    fun testAPathOutsideTheWorkingDirectoryIsKept() {
        assertEquals("/application/test/a_test.exs", ContextPath.relative("/application/test/a_test.exs", "/app"))
    }

    fun testAPathWithoutAWorkingDirectoryIsKept() {
        assertEquals("/app/test/a_test.exs", ContextPath.relative("/app/test/a_test.exs", null))
    }

    fun testAnUmbrellaChildsNameStartsWithItsFolder() {
        val file = myFixture.addFileToProject("apps/a/test/a_test.exs", "").virtualFile
        val app = file.parent.parent

        assertEquals("a test/a_test.exs", ContextPath.nameSuffix(file, app.path, app.parent.parent.path))
    }
}
