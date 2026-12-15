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

    private fun tokens(): String = LexerTestCase.printTokens(myFixture.editor.highlighter.createIterator(0))
}
