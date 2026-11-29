package org.elixir_lang.injection.markdown

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.DebugUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase

/**
 * Editing inside an indented documentation heredoc reparses its injected fragment: nothing is logged, the file is kept,
 * and its tree is the one a fresh injection of the edited text gives.
 */
class DocumentationMarkdownEditTest : PlatformTestCase() {
    fun testEnterAtTheEndOfATextLine() = assertEditsAreClean("\n") { i -> listOf("${i}First paragraph.<caret>", "", "${i}Second.") }

    fun testEnterOnABlankLine() = assertEditsAreClean("\n") { i -> listOf("${i}First paragraph.", "<caret>", "${i}Second.") }

    fun testEnterAtTheEndOfAListItem() = assertEditsAreClean("\n") { i -> listOf("${i}* item<caret>", "", "${i}Second.") }

    fun testTypingOnABlankLine() = assertEditsAreClean("x") { i -> listOf("${i}First paragraph.", "<caret>", "${i}Second.") }

    fun testTypingAtTheEndOfATextLine() =
        assertEditsAreClean("x") { i -> listOf("${i}First paragraph.<caret>", "", "${i}Second.") }

    fun testTypingAtTheEndOfTheLastTextLine() =
        assertEditsAreClean("x") { i -> listOf("${i}First paragraph.", "", "${i}Second.<caret>") }

    fun testEnterAtTheEndOfTheLastTextLine() =
        assertEditsAreClean("\n") { i -> listOf("${i}First paragraph.", "", "${i}Second.<caret>") }

    // ---- Typing at a line's start, which the platform widens a place over ----

    fun testTypingAtTheStartOfTheFirstLine() = assertEditsAreClean("x") { i -> listOf("$i<caret>First paragraph.", "", "${i}Second.") }

    fun testTypingASpaceAtTheStartOfTheFirstLine() =
        assertEditsAreClean(" ") { i -> listOf("$i<caret>First paragraph.", "", "${i}Second.") }

    // The character lands before the fragment's first shred starts, so the platform builds the file anew
    fun testTypingInTheIndentationOfTheFirstLine() =
        assertEditsAreClean("x", keepsFile = false) { i -> listOf("${caretInIndent(i)}First paragraph.", "", "${i}Second.") }

    fun testTypingAtTheStartOfALaterLine() = assertEditsAreClean("x") { i -> listOf("${i}First paragraph.", "", "$i<caret>Second.") }

    fun testTypingASpaceAtTheStartOfALaterLine() =
        assertEditsAreClean(" ") { i -> listOf("${i}First paragraph.", "", "$i<caret>Second.") }

    fun testTypingInTheIndentationOfALaterLine() =
        assertEditsAreClean("x") { i -> listOf("${i}First paragraph.", "", "${caretInIndent(i)}Second.") }

    private fun caretInIndent(indent: String): String = indent.substring(1) + "<caret>" + indent.substring(0, 1)

    /** [lines] of the heredoc, given its closing indent, with [typed] typed at the caret, for every opener. */
    private fun assertEditsAreClean(typed: String, keepsFile: Boolean = true, lines: (indent: String) -> List<String>) {
        val problems = mutableListOf<String>()
        var run = 0

        for (indent in listOf(2, 4)) {
            for (open in DOCUMENTATION_OPENS) {
                run++
                problems += editProblems(documentationSource(lines(" ".repeat(indent)), indent, open), typed, keepsFile, run)
                    .map { "closing indent $indent, $open: $it" }
            }
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    private fun editProblems(source: String, typed: String, keepsFile: Boolean, run: Int): List<String> {
        myFixture.configureByText("edit$run.ex", source)
        val before = fragments(enumeratedInjections())
        if (before.isEmpty()) return listOf("there is no injected fragment before the edit")

        val (after, commitErrors) = captureLoggedErrors {
            myFixture.type(typed)
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            // Enumeration alone, so a failed reparse is not repaired by highlighting
            fragments(injectedByEnumeration(topLevelFile()))
        }
        val kept = !keepsFile || after.size == before.size && after.all { file -> before.any { it === file } }
        val tree = trees(after)
        val (_, highlightErrors) = captureLoggedErrors { myFixture.doHighlighting() }
        val hostText = topLevelFile().text

        myFixture.configureByText("fresh$run.ex", hostText)
        val fresh = trees(fragments(enumeratedInjections()))

        return listOfNotNull(
            (commitErrors + highlightErrors).firstOrNull()?.let { "logged ${it.message.lineSequence().first()}" },
            "the injected file was not kept".takeUnless { kept },
            "the tree differs from a fresh injection's:\n$tree\nfresh:\n$fresh".takeUnless { tree == fresh }
        )
    }

    /** The documentation's own fragments: not the Elixir of a code block. */
    private fun fragments(injected: List<PsiFile>): List<PsiFile> = injected.filterNot { it.language.isKindOf(ElixirLanguage) }

    private fun trees(files: List<PsiFile>): String =
        files.flatMap { it.viewProvider.allFiles }.map { "${it.language.id}\n" + DebugUtil.psiToString(it, true) }
            // The two hosts differ only by name, which an HTML or EEx root prints
            .map { it.replace(Regex("(edit|fresh)\\d+\\.ex"), "host.ex") }
            .sorted()
            .joinToString("----\n")
}
