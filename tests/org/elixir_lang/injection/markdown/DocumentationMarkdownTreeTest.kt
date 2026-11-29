package org.elixir_lang.injection.markdown

import com.intellij.psi.PsiFile
import com.intellij.psi.impl.DebugUtil
import org.elixir_lang.PlatformTestCase
import org.intellij.plugins.markdown.lang.MarkdownLanguage

class DocumentationMarkdownTreeTest : PlatformTestCase() {
    private val lines = listOf(
        "# One", "",
        "First paragraph", "continues here.", "",
        "* item", "  continued", "", "  second paragraph of the item", "* other", "",
        "1. first", "2. second", "",
        "> quoted", "> more", "",
        "## Two", "",
        "| a | b |", "|---|---|", "| 1 | 2 |", "",
        "[link](https://example.com) *emphasis* `code`"
    )

    fun testTheTreeAtClosingIndentZero() = assertParsesAsMarkdown(0)

    fun testTheTreeAtClosingIndentTwo() = assertParsesAsMarkdown(2)

    fun testIndentedLinesThatContinueAParagraph() = assertParsesAsMarkdown(
        2, listOf("Text.", "    x = 1", "More.", "", "* item", "text", "    y")
    )

    // ---- The line directly after a code line ----

    fun testAParagraphAfterACodeLine() = assertReadAsMarkdown(listOf("    x = 1"), "plain")

    fun testAHeadingAfterTwoCodeLines() = assertReadAsMarkdown(listOf("    x = 1", "    y = 2"), "## Head")

    fun testAListItemAfterACodeLine() = assertReadAsMarkdown(listOf("    x = 1"), "* next")

    fun testAParagraphAfterAPromptLine() = assertReadAsMarkdown(listOf("    iex> 1 + 1"), "plain")

    /** Markdown reads [next], on the line after [code], as it does in a `.md` file. */
    private fun assertReadAsMarkdown(code: List<String>, next: String) {
        val documentation = buildList {
            add("Text.")
            add("")
            addAll(code)
            add(next)
        }
        val expected = elementTypesAt(myFixture.configureMarkdownOracle(documentation), next)

        myFixture.configureByText("after.ex", documentationSource(indented(documentation, 2), 2))

        assertEquals(expected, elementTypesAt(injectedMarkdown(), next))
    }

    /** The types of the elements that hold the start of [text] in [file], innermost first. */
    private fun elementTypesAt(file: PsiFile, text: String): List<String> =
        ancestorsAt(file, text).map { it.node.elementType.toString() }.toList()

    private fun injectedMarkdown(): PsiFile =
        enumeratedInjections().single { it.language.isKindOf(MarkdownLanguage.INSTANCE) }

    private fun assertParsesAsMarkdown(indent: Int, documentation: List<String> = lines) {
        val expected = tree(myFixture.configureMarkdownOracle(documentation))
        val i = " ".repeat(indent)

        myFixture.configureByText(
            "tree.ex",
            documentationSource(indented(documentation, indent), indent)
        )
        val injected = injectedMarkdown()

        // An injected leaf prints the host's text, which has each line's indent: the first line's in the first leaf
        assertEquals(expected, tree(injected).replaceFirst("('$i", "('").replace("\\n$i", "\\n"))
    }

    /** [file]'s tree below its root, which is named for the file's language. */
    private fun tree(file: PsiFile): String = DebugUtil.psiToString(file, true).substringAfter('\n')
}
