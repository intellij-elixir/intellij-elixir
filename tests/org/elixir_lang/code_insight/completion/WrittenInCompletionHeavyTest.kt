package org.elixir_lang.code_insight.completion

import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.elixirString
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret

/**
 * What completion offers in a module whose body defines functions from what it reads where its file is: its own
 * directory, a file, its config. Completion expands a copy of the file being edited, and the copy reads them where the
 * file is, as the module's expansion does when asked from another file. The walk evaluates no body, so it offers none.
 */
class WrittenInCompletionHeavyTest : LegSdkFixtureTestCase() {
    fun testAFileReadFromTheModulesDirectoryTheWalkOffersNone() {
        disableExpander(testRootDisposable)
        names()
        module("String.split(File.read!(Path.join(__DIR__, \"names.txt\")))")

        assertDoesntContain(offered(), "alpha_one")
    }

    fun testAFileReadFromTheModulesDirectoryIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        names()
        module("String.split(File.read!(Path.join(__DIR__, \"names.txt\")))")

        assertContainsElements(offered(), "alpha_one")
    }

    fun testAFileReadFromAnotherModuleIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        names()
        module("String.split(File.read!(Path.join(__DIR__, \"names.txt\")))")
        caller("defmodule Caller do\n  def go, do: Gen.alp\nend\n")
        myFixture.caret(CALLER, "Gen.alp<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "alpha_one")
    }

    fun testAFileReadByItsPathIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        names()
        module("String.split(File.read!(${elixirString(myFixture.tempDirPath.replace('\\', '/') + "/lib/names.txt")}))")

        assertContainsElements(offered(), "alpha_one")
    }

    fun testTheModulesFileIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        module("[Path.basename(__ENV__.file, \".ex\") <> \"_one\"]", "gen_")

        assertContainsElements(offered("gen_"), "gen_one")
    }

    fun testAFileReadFromTheProjectIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        mix()
        names()
        module("String.split(File.read!(\"lib/names.txt\"))")

        assertContainsElements(offered(), "alpha_one")
    }

    fun testTheConfigIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("config/config.exs", "import Config\n\nconfig :app, names: [\"alpha_one\"]\n")
        mix()
        module("Application.compile_env(:app, :names, [])")

        assertContainsElements(offered(), "alpha_one")
    }

    /** `lib/names.txt`, naming two functions. */
    private fun names() {
        myFixture.addFileToProject("lib/names.txt", "alpha_one beta_two\n")
    }

    /** A `mix.exs`, whose project compiles where it is, its dependencies' sync awaited. */
    private fun mix() {
        (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
        myFixture.addFileToProject(MIX_EXS, mixExs("app"))
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    /** `Gen` in `lib/gen.ex`, defining a function for each name [names] evaluates to, then [typed] in a function. */
    private fun module(names: String, typed: String = "alp") {
        caller(
            """
            defmodule Gen do
              for name <- $names do
                def unquote(String.to_atom(name))(), do: :ok
              end

              def go, do: $typed
            end
            """,
            GEN,
        )
    }

    /** What completion offers at [typed], written in `Gen.go`. */
    private fun offered(typed: String = "alp"): List<String> {
        myFixture.caret(GEN, "do: $typed<caret>")

        return myFixture.shownLookupStrings()
    }

    private companion object {
        const val GEN = "lib/gen.ex"
    }
}
