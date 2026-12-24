package org.elixir_lang.model.psi.module_attribute

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.documentation.quickDocumentationAtCaret

/**
 * Elixir evaluates an attribute's new value before it sets the attribute, so `@args` in `@args [:q | @args]` reads what
 * was set before. Where the plugin sees no earlier write, the line holding the read is all it can answer.
 */
class ModuleAttributeRebuiltTest : PlatformTestCase() {
    fun testGotoDeclarationReachesTheEarlierWrite() = eachExpander(module, testRootDisposable) {
        assertEquals(listOf("@args [:x]"), declarationLines(rebuilt(read = "@ar<caret>gs")))
    }

    fun testGotoDeclarationWithNoEarlierWriteStaysOnItsLine() = eachExpander(module, testRootDisposable) {
        assertEquals(listOf("@args [:q | @args]"), declarationLines(only(read = "@ar<caret>gs")))
    }

    fun testGotoDeclarationFromTheRebuildingWritesNameStaysOnIt() = eachExpander(module, testRootDisposable) {
        assertEquals(listOf("@args [:q | @args]"), declarationLines(rebuilt(second = "@ar<caret>gs")))
        assertEquals(listOf("@args [:q | @args]"), declarationLines(only(write = "@ar<caret>gs")))
    }

    fun testQuickDocumentationShowsNothingAsAtAnyAttributeRead() = eachExpander(module, testRootDisposable) {
        for (body in listOf(rebuilt(read = "@ar<caret>gs"), only(read = "@ar<caret>gs"))) {
            configure(body)

            assertNull(body, myFixture.quickDocumentationAtCaret(project))
        }
    }

    fun testFindUsagesAnswersFromTheReadAsFromTheFirstWrite() = eachExpander(module, testRootDisposable) {
        val usages = listOf("@args [:q | @args]", "@args [:q | @args]", "def f, do: @args")

        assertEquals(usages, usageLines(rebuilt(first = "@ar<caret>gs")))
        assertEquals(usages, usageLines(rebuilt(read = "@ar<caret>gs")))
    }

    fun testFindUsagesAnswersWithNoEarlierWrite() = eachExpander(module, testRootDisposable) {
        assertEquals(listOf("@args [:q | @args]", "def f, do: @args"), usageLines(only(write = "@ar<caret>gs")))
        assertEquals(listOf("@args [:q | @args]", "def f, do: @args"), usageLines(only(read = "@ar<caret>gs")))
    }

    fun testRenameRenamesEveryUseFromTheFirstWrite() = eachExpander(module, testRootDisposable) {
        assertEquals(rebuilt(name = "renamed"), renamed(rebuilt(first = "@ar<caret>gs")))
        assertEquals(only(name = "renamed"), renamed(only(write = "@ar<caret>gs")))
    }

    fun testRenameRenamesEveryUseFromTheRead() = eachExpander(module, testRootDisposable) {
        assertEquals(rebuilt(name = "renamed"), renamed(rebuilt(read = "@ar<caret>gs")))
        assertEquals(only(name = "renamed"), renamed(only(read = "@ar<caret>gs")))
    }

    /** An `@args [:x]`, the write that rebuilds it, with [first], [second] and [read] in place of those names, and a later read. */
    private fun rebuilt(name: String = "args", first: String = "@$name", second: String = "@$name", read: String = "@$name"): String =
        "$first [:x]\n  $second [:q | $read]\n\n  def f, do: @$name"

    /** The write that rebuilds `@args` with no write before it, with [write] and [read] in place of those names. */
    private fun only(name: String = "args", write: String = "@$name", read: String = "@$name"): String =
        "$write [:q | $read]\n\n  def f, do: @$name"

    private fun configure(body: String) {
        myFixture.configureByText("m.ex", "defmodule M do\n  $body\nend\n")
    }

    private fun declarationLines(body: String): List<String> {
        configure(body)

        return myFixture.gotoDeclarationLinesAtCaret()
    }

    private fun usageLines(body: String): List<String> {
        configure(body)

        return myFixture.psiUsagesAtCaret(project).filterNot { it.declaration }.map { lineAt(it.file, it.range.startOffset).text }.sorted()
    }

    private fun renamed(body: String): String {
        configure(body)
        myFixture.renameTargetAtCaret("renamed")

        return myFixture.editor.document.text.removePrefix("defmodule M do\n  ").removeSuffix("\nend\n")
    }
}
