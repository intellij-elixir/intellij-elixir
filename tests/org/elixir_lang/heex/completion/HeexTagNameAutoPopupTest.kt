package org.elixir_lang.heex.completion

import com.intellij.testFramework.fixtures.CompletionAutoPopupTester
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.enableExpander

/** The components offered as a tag's name is typed, whose list opens at the `.` and is read again for its first letter. */
class HeexTagNameAutoPopupTest : ExpanderSettingTestCase() {
    private lateinit var tester: CompletionAutoPopupTester

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        tester = CompletionAutoPopupTester(myFixture)
        myFixture.addFileToProject("lib/links.ex", "defmodule Links do\n  def link(assigns), do: assigns\nend\n")
    }

    fun testAStopOpensTheListOfComponents() {
        assertEquals(listOf("lone", "render"), typed("."))
    }

    fun testAStopAfterTheListOfTagsOpensTheListOfComponents() {
        assertEquals(listOf("lone", "render"), typed("<.", before = ""))
    }

    /** With no SDK set the name index answers, which is read for the letter typed. */
    fun testTheFirstLetterReadsTheListAgain() {
        runInEdtAndWait { enableExpander(testRootDisposable) }

        assertEquals(listOf("link", "lone"), typed(".l"))
        assertEquals(listOf("link"), typed(".li"))
    }

    /** What is offered once [text] is typed after [before] in a template of `Page`, which defines `lone/1`. */
    private fun typed(text: String, before: String = "<"): List<String> {
        var offered = emptyList<String>()
        tester.runWithAutoPopupEnabled {
            runInEdtAndWait {
                myFixture.configureByText("page.ex", "defmodule Page do\n  def lone(assigns), do: assigns\n\n  def render(socket) do\n    ~H\"\"\"\n    $before<caret>\n    \"\"\"\n  end\nend\n")
            }
            tester.typeWithPauses(text)
            offered = runInEdtAndGet { myFixture.lookupElementStrings.orEmpty().sorted() }
        }

        return offered
    }
}
