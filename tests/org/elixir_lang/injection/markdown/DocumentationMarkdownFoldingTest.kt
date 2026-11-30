package org.elixir_lang.injection.markdown

import com.intellij.codeInsight.folding.CodeFoldingManager
import com.intellij.openapi.util.TextRange
import org.elixir_lang.PlatformTestCase

/** Documentation folds as a `.md` file holding the documentation's text does. */
class DocumentationMarkdownFoldingTest : PlatformTestCase() {
    private val sectionLines = listOf(
        "## One", "", "text one", "",
        "## Two", "", "text two", "",
        "### Two sub", "", "text sub", "",
        "## Three", "", "text three"
    )

    fun testSectionHeadersFoldAtClosingIndentTwo() = assertSectionsFoldAsMarkdown(2)

    fun testSectionHeadersFoldAtClosingIndentFour() = assertSectionsFoldAsMarkdown(4)

    fun testAListThatStartsTheDocumentationFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("* item one", "* item two"))

    fun testAParagraphThatStartsTheDocumentationFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("Some text", "more."))

    fun testAFenceThatStartsTheDocumentationFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("```", "text", "```"))

    fun testAQuoteThatStartsTheDocumentationFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("> one", "> two"))

    fun testATableThatStartsTheDocumentationFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("|a|", "|-|", "|1|"))

    // The line after a code line starts a run of its own
    fun testAParagraphThatFollowsACodeLineFoldsAsInMarkdown() =
        assertFoldsAsMarkdown(listOf("Code:", "", "    x = 1", "Some text", "more."))

    private fun assertSectionsFoldAsMarkdown(indent: Int) {
        assertFoldsAsMarkdown(sectionLines, indent) { expected ->
            assertEquals("one fold for each of the four headers", 4, expected.count { it.contains("## ") })
        }
    }

    private fun assertFoldsAsMarkdown(lines: List<String>) {
        // At 1 the indent is as long as the space inside a placeholder's name, such as `unordered list`
        for (indent in listOf(1, 2, 4)) {
            assertFoldsAsMarkdown(lines, indent) { assertFalse("the `.md` file folds nothing", it.isEmpty()) }
        }
    }

    private fun assertFoldsAsMarkdown(lines: List<String>, indent: Int, checkExpected: (List<String>) -> Unit) {
        myFixture.configureMarkdownOracle(lines)
        val expected = folds(lines, firstLine = 0, indent = 0)
        checkExpected(expected)

        for ((run, open) in DOCUMENTATION_OPENS.withIndex()) {
            myFixture.configureByText(
                "folded${indent}_$run.ex",
                documentationSource(indented(lines, indent), indent, open)
            )

            assertEquals(
                "closing indent $indent, $open",
                expected.joinToString("\n"),
                folds(lines, firstLine = 2, indent = indent).joinToString("\n")
            )
        }
    }

    /**
     * The fold regions inside the [lines] that start at [firstLine], each by the line of [lines] it starts on and the
     * column in it, its placeholder and its text without the [indent] its lines are written at.
     */
    private fun folds(lines: List<String>, firstLine: Int, indent: Int): List<String> {
        myFixture.doHighlighting()
        CodeFoldingManager.getInstance(project).updateFoldRegions(myFixture.editor)

        val document = myFixture.editor.document
        val body = TextRange(
            document.getLineStartOffset(firstLine),
            document.getLineEndOffset(firstLine + lines.size - 1)
        )

        return myFixture.editor.foldingModel.allFoldRegions
            .filter { body.containsOffset(it.startOffset) && it.endOffset <= body.endOffset + 1 }
            .sortedBy { it.startOffset }
            .map {
                // Later lines keep their indent: the injected file holds the host's text
                fun unindented(text: String) = text.replace("\n" + " ".repeat(indent), "\n")

                val text = unindented(document.getText(TextRange(it.startOffset, it.endOffset))).trimEnd()

                val line = document.getLineNumber(it.startOffset)
                val column = it.startOffset - document.getLineStartOffset(line) - indent

                "line ${line - firstLine} column $column <${unindented(it.placeholderText)}> <$text>"
            }
    }
}
