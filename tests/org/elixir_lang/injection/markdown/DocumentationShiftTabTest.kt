package org.elixir_lang.injection.markdown

import com.intellij.openapi.actionSystem.IdeActions
import org.elixir_lang.PlatformTestCase

/**
 * Shift+Tab in documentation, performed on the fixture's editor and on the host. A row is what a `.md` file gives, shifted
 * by the closing indent, or, where the press can't give that without taking a line left of the closing indent, the text
 * unchanged.
 */
class DocumentationShiftTabTest : PlatformTestCase() {
    private var files = 0

    // ---- At the closing indent, as `lib/iex/lib/iex.ex:7` ----

    fun testBeforeALinesText() = assertShiftTab(listOf("<caret>Elixir's interactive shell."))

    fun testAfterALinesText() = assertShiftTab(listOf("Elixir's interactive shell.<caret>"))

    fun testOnATopLevelItem() = assertShiftTab(listOf("* item", "* <caret>second"))

    // As `lib/elixir/lib/kernel.ex:253-254`
    fun testOverTopLevelItems() =
        assertShiftTab(listOf("<selection>* Tuples", "* Maps<caret></selection>"))

    // Prose, a code block and prose, as `lib/iex/lib/iex.ex:22-26`, where the selection leaves the Markdown's place
    fun testAcrossACodeBlock() = assertShiftTab(
        listOf("<selection>Prose.", "", "    Enum.", "", "More prose.<caret></selection>"),
        orUnchanged = true
    )

    // ---- Deeper than the closing indent ----

    // As `lib/iex/lib/iex.ex:162-164`
    fun testOnAnIndentedItem() = assertShiftTab(listOf("  * one", "  <caret>* two"), orUnchanged = true)

    fun testOnTheFirstIndentedItem() = assertShiftTab(listOf("  <caret>* one", "  * two"), orUnchanged = true)

    // As `lib/logger/lib/logger.ex:26-27`
    fun testOnANestedItem() = assertShiftTab(listOf("* one", "  <caret>* two"))

    // As `lib/logger/lib/logger.ex:27-29`
    fun testOverNestedItems() = assertShiftTab(listOf("* one", "  <selection>* two", "  * three<caret></selection>"))

    // ---- With Markdown's "Renumber list when typing" on ----

    // An item's second paragraph, as `lib/elixir/lib/code.ex:106-112`
    fun testBeforeAnItemsSecondParagraph() = withMarkdownSettings(renumberLists = true) {
        assertShiftTab(listOf("* one", "", "  <caret>Second paragraph."), orUnchanged = true, afterText = true)
    }

    fun testAfterAnItemsSecondParagraph() = withMarkdownSettings(renumberLists = true) {
        assertShiftTab(listOf("* one", "", "  Second paragraph.<caret>"), orUnchanged = true, afterText = true)
    }

    // A fence in an item, as `phoenix_live_view/lib/phoenix_live_view/html_formatter.ex:42-49`
    fun testAfterAnItemsFence() = withMarkdownSettings(renumberLists = true) {
        assertShiftTab(listOf("* item", "", "  ```", "  x = 1", "  ```<caret>"), orUnchanged = true, afterText = true)
    }

    // ---- Off documentation ----

    fun testInACodeHeredoc() = assertShiftTabOnHost(
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n      <caret>more\n    \"\"\"\n    x\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = \"\"\"\n    text\n    <caret>more\n    \"\"\"\n    x\n  end\nend\n"
    )

    fun testInPlainCode() = assertShiftTabOnHost(
        "defmodule T do\n  def f do\n    x = 1\n      <caret>y = 2\n  end\nend\n",
        "defmodule T do\n  def f do\n    x = 1\n    <caret>y = 2\n  end\nend\n"
    )

    private enum class Path { INJECTED, HOST }

    /**
     * Asserts that Shift+Tab on [lines], at each closing indent, gives what a `.md` file does, or, with [orUnchanged], the
     * text unchanged. With [afterText], [lines] also follow a paragraph.
     */
    private fun assertShiftTab(lines: List<String>, orUnchanged: Boolean = false, afterText: Boolean = false) =
        assertNoProblems {
            for (shown in if (afterText) listOf(lines, listOf("Text.", "") + lines) else listOf(lines)) {
                val markdown = myFixture.textAfterInMarkdown(SHIFT_TAB, shown).split("\n")

                for (path in Path.entries) {
                    for (closing in CLOSINGS) {
                        val name = "$path, closing indent $closing, ${shown.size} lines"
                        val source = documentationSource(indented(shown, closing), closing)
                        val asMarkdown = documentationSource(indentedInEditor(markdown, closing), closing)
                        val actual = afterShiftTab(path, source)
                        val unchanged = withoutSelection(source)

                        if (!orUnchanged || actual != unchanged) compare(name, asMarkdown, actual)
                        addLinesLeftOfClosing(name, actual, closing)
                    }
                }
            }
        }

    private fun assertShiftTabOnHost(source: String, wanted: String) = assertNoProblems {
        for (path in Path.entries) compare("$path", wanted, afterShiftTab(path, source))
    }

    /** The host's text and caret after Shift+Tab in [source], with what it threw, if anything. */
    private fun afterShiftTab(path: Path, source: String): String {
        myFixture.configureByText("shift_tab${++files}.ex", source)

        val thrown = try {
            when (path) {
                Path.INJECTED -> myFixture.performEditorAction(IdeActions.ACTION_EDITOR_UNINDENT_SELECTION)
                Path.HOST -> myFixture.performOnHost(IdeActions.ACTION_EDITOR_UNINDENT_SELECTION)
            }
            ""
        } catch (e: RuntimeException) {
            " [threw $e]"
        }

        return myFixture.topLevelEditorText() + thrown
    }

    private fun withoutSelection(text: String): String = text.replace("<selection>", "").replace("</selection>", "")
}
