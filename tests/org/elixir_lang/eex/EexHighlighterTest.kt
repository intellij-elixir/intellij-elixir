package org.elixir_lang.eex

import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.LanguageSubstitutor
import com.intellij.psi.LanguageSubstitutors
import com.intellij.testFramework.LexerTestCase
import org.elixir_lang.PlatformTestCase
import org.intellij.plugins.markdown.lang.MarkdownLanguage

class EexHighlighterTest : PlatformTestCase() {
    fun testMarkdownDataLayer() {
        myFixture.configureByText("test.md.eex", "# Title\n")

        assertTrue(tokens(), tokens().contains("Markdown:"))
    }

    fun testSubstitutedDataLanguage() {
        LanguageSubstitutors.getInstance().addExplicitExtension(
            PlainTextLanguage.INSTANCE,
            object : LanguageSubstitutor() {
                override fun getLanguage(file: VirtualFile, project: Project) = MarkdownLanguage.INSTANCE
            },
            testRootDisposable
        )
        myFixture.configureByText("test.txt.eex", "# Title\n")

        assertTrue(tokens(), tokens().contains("Markdown:"))
    }

    fun testAttributeAfterTag() {
        val failures = listOf("\"flex gap-2\"" to "flex gap-2", "'a b'" to "a b").mapIndexedNotNull { index, (quoted, value) ->
            val row = "<div id=<%= @id %> class=$quoted>a</div>"
            myFixture.configureByText("attribute$index.html.eex", row)
            val tokens = tokens()
            val expected = listOf("XML_NAME ('class')", "XML_ATTRIBUTE_VALUE_TOKEN ('$value')", "XML_TAG_END ('>')")

            if (expected.all { it in tokens }) null else "$row:\n$tokens"
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testValueGoesOnAfterTag() {
        myFixture.configureByText("value.html.eex", "<a href=<%= @base %>/edit class=\"a b\">a</a>")
        val tokens = tokens()

        listOf("XML_ATTRIBUTE_VALUE_TOKEN ('/edit')", "XML_NAME ('class')", "XML_TAG_END ('>')")
            .forEach { assertTrue(tokens, it in tokens) }
    }

    fun testMarkdownHeading() {
        myFixture.configureByText("heading.md.eex", "# Title\n")

        assertTrue(tokens(), tokens().contains("ATX_HEADER ('#')"))
    }

    private fun tokens(): String = LexerTestCase.printTokens(myFixture.editor.highlighter.createIterator(0))
}
