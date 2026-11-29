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
    /** [typed] typed at the caret of the heredoc's [lines], given its closing indent. */
    private class Edit(val typed: String, val lines: (indent: String) -> List<String>) {
        /** [typed] typed at the caret of [lines], each written at the closing indent. */
        constructor(typed: String, vararg lines: String) : this(typed, { i -> indented(lines.toList(), i.length) })
    }

    private val enterAtTheEndOfATextLine = Edit("\n", "First paragraph.<caret>", "", "Second.")
    private val enterOnABlankLine = Edit("\n", "First paragraph.", "<caret>", "Second.")
    private val enterAtTheEndOfAListItem = Edit("\n", "* item<caret>", "", "Second.")
    private val typingOnABlankLine = Edit("x", "First paragraph.", "<caret>", "Second.")
    private val typingAtTheEndOfATextLine = Edit("x", "First paragraph.<caret>", "", "Second.")
    private val typingAtTheEndOfTheLastTextLine = Edit("x", "First paragraph.", "", "Second.<caret>")
    private val enterAtTheEndOfTheLastTextLine = Edit("\n", "First paragraph.", "", "Second.<caret>")

    // Typing at a line's start, which the platform widens a place over
    private val typingAtTheStartOfTheFirstLine = Edit("x", "<caret>First paragraph.", "", "Second.")
    private val typingASpaceAtTheStartOfTheFirstLine = Edit(" ", "<caret>First paragraph.", "", "Second.")
    private val typingInTheIndentationOfTheFirstLine =
        Edit("x") { i -> listOf("${caretInIndent(i)}First paragraph.", "", "${i}Second.") }
    private val typingAtTheStartOfALaterLine = Edit("x", "First paragraph.", "", "<caret>Second.")
    private val typingASpaceAtTheStartOfALaterLine = Edit(" ", "First paragraph.", "", "<caret>Second.")
    private val typingInTheIndentationOfALaterLine =
        Edit("x") { i -> listOf("${i}First paragraph.", "", "${caretInIndent(i)}Second.") }

    private val edits = listOf(
        enterAtTheEndOfATextLine, enterOnABlankLine, enterAtTheEndOfAListItem, typingOnABlankLine,
        typingAtTheEndOfATextLine, typingAtTheEndOfTheLastTextLine, enterAtTheEndOfTheLastTextLine,
        typingAtTheStartOfTheFirstLine, typingASpaceAtTheStartOfTheFirstLine, typingInTheIndentationOfTheFirstLine,
        typingAtTheStartOfALaterLine, typingASpaceAtTheStartOfALaterLine, typingInTheIndentationOfALaterLine
    )

    fun testEnterAtTheEndOfATextLine() = assertEditsAreClean(enterAtTheEndOfATextLine)

    fun testEnterOnABlankLine() = assertEditsAreClean(enterOnABlankLine)

    fun testEnterAtTheEndOfAListItem() = assertEditsAreClean(enterAtTheEndOfAListItem)

    fun testTypingOnABlankLine() = assertEditsAreClean(typingOnABlankLine)

    fun testTypingAtTheEndOfATextLine() = assertEditsAreClean(typingAtTheEndOfATextLine)

    fun testTypingAtTheEndOfTheLastTextLine() = assertEditsAreClean(typingAtTheEndOfTheLastTextLine)

    fun testEnterAtTheEndOfTheLastTextLine() = assertEditsAreClean(enterAtTheEndOfTheLastTextLine)

    fun testTypingAtTheStartOfTheFirstLine() = assertEditsAreClean(typingAtTheStartOfTheFirstLine)

    fun testTypingASpaceAtTheStartOfTheFirstLine() = assertEditsAreClean(typingASpaceAtTheStartOfTheFirstLine)

    // The character lands before the fragment's first shred starts, so the platform builds the file anew
    fun testTypingInTheIndentationOfTheFirstLine() =
        assertEditsAreClean(typingInTheIndentationOfTheFirstLine, keepsFile = false)

    fun testTypingAtTheStartOfALaterLine() = assertEditsAreClean(typingAtTheStartOfALaterLine)

    fun testTypingASpaceAtTheStartOfALaterLine() = assertEditsAreClean(typingASpaceAtTheStartOfALaterLine)

    fun testTypingInTheIndentationOfALaterLine() = assertEditsAreClean(typingInTheIndentationOfALaterLine)

    // A documentation sigil mapped to a template language is that language's fragment. The platform reparses its
    // several roots as for any such sigil, which can give another tree than a fresh injection's, or another file, so
    // only the log is held

    fun testEditingAHeexDocumentationSigil() = assertSigilEditsLogNothing("~H")

    fun testEditingAnEexDocumentationSigil() = assertSigilEditsLogNothing("~E")

    fun testEditingALiveEexDocumentationSigil() = assertSigilEditsLogNothing("~L")

    private fun caretInIndent(indent: String): String = indent.substring(1) + "<caret>" + indent.substring(0, 1)

    /** [edit] in documentation, for every closing indent and opener. */
    private fun assertEditsAreClean(edit: Edit, keepsFile: Boolean = true) {
        assertNoProblemsInEveryDocumentationHost { indent, open, run ->
            editProblems(documentationSource(edit.lines(" ".repeat(indent)), indent, open), edit.typed, keepsFile, run)
        }
    }

    /** Every edit in `@doc` [sigil] at closing indent 2. */
    private fun assertSigilEditsLogNothing(sigil: String) {
        val problems = edits.flatMapIndexed { index, edit ->
            val source = documentationSource(edit.lines("  "), 2, "$sigil\"\"\"", "@doc")

            editProblems(source, edit.typed, true, index, loggedOnly = true).map { "edit $index: $it" }
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    private fun editProblems(
        source: String,
        typed: String,
        keepsFile: Boolean,
        run: Int,
        loggedOnly: Boolean = false
    ): List<String> {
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

        val logged = (commitErrors + highlightErrors).firstOrNull()
            ?.let { "logged ${it.message.lineSequence().first()}" }
        if (loggedOnly) return listOfNotNull(logged)

        return listOfNotNull(
            logged,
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
