package org.elixir_lang.mix.project

import org.elixir_lang.PlatformTestCase

class OpenProcessorTest : PlatformTestCase() {

    fun testCanOpenProjectWithMixExsFile() {
        val projectDir = myFixture.tempDirFixture.findOrCreateDir("test_project")
        myFixture.tempDirFixture.createFile("test_project/mix.exs", MIX_EXS)
        val mixExsFile = projectDir.findChild("mix.exs")!!

        val openProcessor = OpenProcessor()

        // Test canOpenProject with the mix.exs file directly
        assertTrue("Should be able to open project with mix.exs file", openProcessor.canOpenProject(mixExsFile))
    }

    fun testCanOpenProjectWithDirectoryContainingMixExs() {
        val projectDir = myFixture.tempDirFixture.findOrCreateDir("test_project_dir")
        myFixture.tempDirFixture.createFile("test_project_dir/mix.exs", MIX_EXS)

        val openProcessor = OpenProcessor()

        // Test canOpenProject with the directory containing mix.exs
        assertTrue("Should be able to open project from directory containing mix.exs", openProcessor.canOpenProject(projectDir))
    }

    fun testCannotOpenProjectWithoutMixExs() {
        val projectDir = myFixture.tempDirFixture.findOrCreateDir("empty_project")
        myFixture.tempDirFixture.createFile("empty_project/some_file.txt", "hello")

        val openProcessor = OpenProcessor()

        // Should not be able to open a directory without mix.exs
        assertFalse("Should not be able to open project without mix.exs", openProcessor.canOpenProject(projectDir))
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/mix/project"
}
