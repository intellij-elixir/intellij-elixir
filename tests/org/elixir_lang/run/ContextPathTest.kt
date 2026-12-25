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

    /** A written path is the user's, who may be on Windows, so it is absolute by either system's rule. */
    fun testAPathAbsoluteOnWindowsOnlyIsNotJoinedToTheWorkingDirectory() {
        assertEquals("C:/p/x.exs", ContextPath.resolve("C:\\p\\x.exs", "/work"))
    }

    fun testAUncPathIsNotJoinedToTheWorkingDirectory() {
        val unc = "\\\\server\\share\\x.exs"

        assertEquals(ContextPath.resolve(unc, null), ContextPath.resolve(unc, "/work"))
    }

    fun testARelativePathIsJoinedToTheWorkingDirectoryAndFolded() {
        assertEquals("/work/a/x.exs", ContextPath.resolve(".\\b\\..\\a/x.exs", "/work"))
    }

    /** The folder a Windows user wrote is the folder a producer gives, on any system. */
    fun testAFolderWrittenWithBackslashesAndADotDotIsTheSameFolder() {
        assertTrue(ContextPath.sameFolder("\\p\\x\\..\\app", "/p/app"))
        assertTrue(ContextPath.sameFolder(null, null))
        assertFalse(ContextPath.sameFolder(null, "/p/app"))
    }

    fun testAnUmbrellaChildsNameStartsWithItsFolder() {
        val file = myFixture.addFileToProject("apps/a/test/a_test.exs", "").virtualFile
        val app = file.parent.parent

        assertEquals("a test/a_test.exs", ContextPath.nameSuffix(file, app.path, app.parent.parent.path))
    }
}
