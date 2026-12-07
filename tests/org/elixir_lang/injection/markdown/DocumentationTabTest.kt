package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.actionSystem.IdeActions
import org.elixir_lang.PlatformTestCase
import org.intellij.plugins.markdown.lang.MarkdownFileType

/**
 * Tab at the start of a documentation line, performed on the fixture's editor and on the host. A row is what a `.md` file
 * gives, shifted by the closing indent.
 */
class DocumentationTabTest : PlatformTestCase() {
    private var files = 0

    // ---- A line a `.md` file makes a code block ----

    fun testBeforeAHeading() = assertTab(listOf("<caret># Head", "", "Some text."))

    // As `lib/iex/lib/iex.ex:24-26`
    fun testOnTheLineAfterACodeLine() = assertTab(listOf("Code:", "", "    Enum.", "<caret>after"))

    fun testOnABlankLineBetweenCodeLines() = assertTab(listOf("Code:", "", "    x = 1", "<caret>", "    y = 2"))

    // ---- A list item's code ----

    // As `phoenix_live_view/lib/phoenix_component.ex:1050-1052`
    fun testOnTheBlankLineAfterAnItemsCode() = assertTab(listOf("* item", "", "      x = 1", "<caret>", "Second."))

    // ---- A fence ----

    // As `lib/elixir/lib/gen_server.ex:159-166`
    fun testBeforeTheClosingFenceAfterABlankLine() = assertTab(listOf("```", "x", "", "    y", "<caret>```"))

    // ---- A fence that names its language, which a `.md` file indents as that language ----

    // As `phoenix_live_view/lib/phoenix_live_component.ex:424-429`
    fun testOnACodeLineOfAnElixirFence() =
        assertTab(listOf("Text:", "", "```elixir", "def f(x) do", "<caret>x", "end", "```"))

    fun testOnABlankLineOfAnElixirFence() = assertTab(listOf("Text:", "", "```elixir", "x = 1", "<caret>", "```"))

    // As `phoenix_live_view/lib/phoenix_live_view/js.ex:130-137`, a fence at Markdown column 1
    fun testOnACodeLineOfAnIndentedFence() = assertTab(
        listOf(
            "For example:", "", " ```heex", " <div phx-click={JS.show(to: {:inner, \".menu\"})}>",
            "   <caret><div>Open me</div>", " </div>", " ```"
        )
    )

    // As starting any `elixir/lib` fence: no code yet, so a `.md` file injects nothing
    fun testInAnElixirFenceWithNoCode() = assertTab(listOf("Text:", "", "```elixir", "<caret>", "```"))

    // As writing any `elixir/lib` fence's code before its closing fence, which a `.md` file doesn't inject either
    fun testOnACodeLineOfAnUnclosedElixirFence() = assertTab(listOf("Text:", "", "```elixir", "def f(x) do", "<caret>x"))

    fun testOnACodeLineOfAFenceWithoutALanguage() = assertTab(listOf("Text:", "", "```", "x = 1", "<caret>y = 2", "```"))

    // ---- Undo ----

    // As `lib/iex/lib/iex.ex:24`: two presses to a code block's column, which one Undo takes back
    fun testUndoAfterTwoTabs() = assertNoProblems {
        val source = documentationSource(indented(listOf("Code:", "", "<caret>Enum."), 2), 2)

        for (path in Path.entries) {
            myFixture.configureByText("tab${++files}.ex", source)
            repeat(2) { myFixture.perform(path, IdeActions.ACTION_EDITOR_TAB) }
            myFixture.perform(path, IdeActions.ACTION_UNDO)

            compare("$path", source, myFixture.topLevelEditorText())
        }
    }

    // ---- With After the end of line virtual space ----

    // As `lib/iex/lib/iex.ex:24-26`'s blank line before its code, with the caret placed 6 columns past its end
    fun testPastTheEndOfABlankLine() = myFixture.assertAtColumn(
        listOf("Code:", "", "<caret>", "    Enum."),
        6,
        IdeActions.ACTION_EDITOR_TAB
    )

    // ---- With caret placement inside tabs ----

    // A tab Tab writes at `lib/iex/lib/iex.ex:24` with Use tab character on, with the caret placed one column into it. At
    // closing indent 1 the host draws the tab to its own tab stops, one column wide, so no caret stands inside it
    fun testInsideATab() = myFixture.assertAtColumn(
        listOf("Code:", "", "\t<caret>Enum."),
        1,
        IdeActions.ACTION_EDITOR_TAB,
        closings = CLOSING_INDENTS
    )

    // ---- With Use tab character on for Markdown ----

    // As `lib/iex/lib/iex.ex:24-26`'s blank line before its code
    fun testOnABlankLineWithTabs() = withMarkdownTabs(smart = false) {
        assertTab(listOf("Code:", "", "<caret>", "    Enum."))
    }

    // As `lib/iex/lib/iex.ex:24`, partway to its code's column, where Smart tabs keeps to spaces
    fun testAfterSpacesWithSmartTabs() = withMarkdownTabs(smart = true) {
        assertTab(listOf("Code:", "", "  <caret>Enum."))
    }

    // As `phoenix_live_view/lib/phoenix_live_component.ex:424-429`
    fun testOnACodeLineOfAnElixirFenceWithTabs() = withMarkdownTabs(smart = false) {
        assertTab(listOf("Text:", "", "```elixir", "def f(x) do", "<caret>x", "end", "```"))
    }

    // ---- Unchanged ----

    // As `lib/iex/lib/iex.ex:7`, where the platform's tab stop stands
    fun testAfterALinesText() = assertTabOnHost(
        documentationSource(listOf("  Elixir's interactive shell.<caret>"), 2),
        documentationSource(listOf("  Elixir's interactive shell.   <caret>"), 2)
    )

    // As `lib/elixir/lib/gen_server.ex:1004`
    fun testInACodeHeredoc() = assertTabOnHost(
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n    <caret>more\n    \"\"\"\n    x\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n      <caret>more\n    \"\"\"\n    x\n  end\nend\n"
    )

    fun testInPlainCode() = assertTabOnHost(
        "defmodule T do\n  def f do\n    x = 1\n    <caret>y = 2\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = 1\n      <caret>y = 2\n  end\nend\n"
    )

    /** Runs [body] with Use tab character on for Markdown, and Smart tabs as [smart] says. */
    private fun withMarkdownTabs(smart: Boolean, body: () -> Unit) =
        CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
            settings.getIndentOptions(MarkdownFileType.INSTANCE).apply {
                USE_TAB_CHARACTER = true
                SMART_TABS = smart
            }
            body()
        }

    /** Asserts that Tab on [lines], at each closing indent, gives what a `.md` file does. */
    private fun assertTab(lines: List<String>) = assertNoProblems {
        val markdown = myFixture.textAfterInMarkdown("\t", lines).split("\n")

        for (path in Path.entries) {
            for (closing in CLOSING_INDENTS_AND_1) {
                val name = "$path, closing indent $closing"
                val actual = afterTab(path, documentationSource(indented(lines, closing), closing))

                compare(name, documentationSource(indentedInEditor(markdown, closing), closing), actual)
                addLinesLeftOfClosing(name, actual, closing)
            }
        }
    }

    private fun assertTabOnHost(source: String, wanted: String) = assertNoProblems {
        for (path in Path.entries) compare("$path", wanted, afterTab(path, source))
    }

    /** The host's text and caret after Tab in [source]. */
    private fun afterTab(path: Path, source: String): String {
        myFixture.configureByText("tab${++files}.ex", source)
        myFixture.perform(path, IdeActions.ACTION_EDITOR_TAB)

        return myFixture.topLevelEditorText()
    }
}
