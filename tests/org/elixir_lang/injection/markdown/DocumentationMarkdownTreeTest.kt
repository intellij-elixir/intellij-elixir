package org.elixir_lang.injection.markdown

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.DebugUtil
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.HeredocLiteral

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

    private fun assertParsesAsMarkdown(indent: Int) {
        val expected = tree(myFixture.configureByText("oracle.md", lines.joinToString("") { "$it\n" }))
        val i = " ".repeat(indent)

        myFixture.configureByText(
            "tree.ex",
            documentationSource(indented(lines, indent), indent)
        )
        val heredoc = PsiTreeUtil.findChildOfType(myFixture.file, HeredocLiteral::class.java)!!
        val injected = InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(heredoc)!!
            .map { it.first.containingFile }
            .distinct()
            .single()

        // An injected leaf prints the host's text, which has each line's indent: the first line's in the first leaf
        assertEquals(expected, tree(injected).replaceFirst("('$i", "('").replace("\\n$i", "\\n"))
    }

    /** [file]'s tree below its root, which is named for the file's language. */
    private fun tree(file: PsiFile): String = DebugUtil.psiToString(file, true).substringAfter('\n')
}
