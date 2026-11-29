package org.elixir_lang.injection.markdown

import com.intellij.codeInsight.folding.CodeFoldingManager
import com.intellij.openapi.util.TextRange
import org.elixir_lang.PlatformTestCase

/** Documentation folds as a `.md` file holding the documentation's text does. */
class DocumentationMarkdownFoldingTest : PlatformTestCase() {
    private val lines = listOf(
        "## One", "", "text one", "",
        "## Two", "", "text two", "",
        "### Two sub", "", "text sub", "",
        "## Three", "", "text three"
    )

    fun testSectionHeadersFoldAtClosingIndentTwo() = assertFoldsAsMarkdown(2)

    fun testSectionHeadersFoldAtClosingIndentFour() = assertFoldsAsMarkdown(4)

    private fun assertFoldsAsMarkdown(indent: Int) {
        myFixture.configureMarkdownOracle(lines)
        val expected = folds(firstLine = 0, indent = 0)
        assertEquals("one fold for each of the four headers", 4, expected.count { it.contains("## ") })

        for ((run, open) in DOCUMENTATION_OPENS.withIndex()) {
            myFixture.configureByText(
                "folded$run.ex",
                documentationSource(indented(lines, indent), indent, open)
            )

            assertEquals(open, expected.joinToString("\n"), folds(firstLine = 2, indent = indent).joinToString("\n"))
        }
    }

    /**
     * The fold regions inside the [lines] that start at [firstLine], each by the line of [lines] it starts on, its
     * placeholder and its text without the [indent] its lines are written at.
     */
    private fun folds(firstLine: Int, indent: Int): List<String> {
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
                val text = document.getText(TextRange(it.startOffset, it.endOffset))
                    .replace("\n" + " ".repeat(indent), "\n")
                    .trimEnd()

                "line ${document.getLineNumber(it.startOffset) - firstLine} <${it.placeholderText}> <$text>"
            }
    }
}
