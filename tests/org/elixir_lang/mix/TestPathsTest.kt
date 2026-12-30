package org.elixir_lang.mix

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.psi.ElixirFile

class TestPathsTest : PlatformTestCase() {
    fun testNotWrittenIsMixsDefault() {
        assertEquals(Reading.Written(listOf("test")), ProjectKeywords.testPaths(project("[app: :my_app]")))
    }

    fun testNilIsMixsDefault() {
        assertEquals(Reading.Written(listOf("test")), ProjectKeywords.testPaths(project("[test_paths: nil]")))
    }

    fun testWrittenFoldersAreRead() {
        assertEquals(
            Reading.Written(listOf("test", "integration")),
            ProjectKeywords.testPaths(project("[test_paths: [\"test\", \"integration\"]]"))
        )
    }

    fun testACallIsUnknown() {
        assertEquals(Reading.Unknown, ProjectKeywords.testPaths(project("[test_paths: paths()]")))
    }

    fun testAFolderThatIsNoStringMakesTheListUnknown() {
        assertEquals(Reading.Unknown, ProjectKeywords.testPaths(project("[test_paths: [\"test\", folder()]]")))
    }

    /** Elixir reads `[a | rest]` as `[a] ++ rest`. */
    fun testAListWrittenWithATailIsBothLists() {
        assertEquals(
            Reading.Written(listOf("test", "integration")),
            ProjectKeywords.testPaths(project("[test_paths: [\"test\" | [\"integration\"]]]"))
        )
    }

    fun testATailThatIsACallIsUnknown() {
        assertEquals(Reading.Unknown, ProjectKeywords.testPaths(project("[test_paths: [\"test\" | paths()]]")))
    }

    fun testAListJoinedToACallIsUnknown() {
        assertEquals(Reading.Unknown, ProjectKeywords.testPaths(project("[test_paths: [\"test\"] ++ paths()]")))
        assertEquals(Reading.Unknown, ProjectKeywords.testPaths(project("[test_paths: paths() ++ [\"test\"]]")))
    }

    private fun project(keywords: String): ElixirFile =
        myFixture.configureByText(
            Project.MIX_EXS,
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: $keywords\nend\n"
        ) as ElixirFile
}
