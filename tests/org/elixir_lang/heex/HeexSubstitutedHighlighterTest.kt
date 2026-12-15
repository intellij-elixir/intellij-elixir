package org.elixir_lang.heex

import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.LanguageSubstitutor
import com.intellij.psi.LanguageSubstitutors
import com.intellij.testFramework.LexerTestCase
import org.elixir_lang.PlatformTestCase
import org.intellij.plugins.markdown.lang.MarkdownLanguage

class HeexSubstitutedHighlighterTest : PlatformTestCase() {
    fun testSubstitutedDataLanguage() {
        LanguageSubstitutors.getInstance().addExplicitExtension(
            HTMLLanguage.INSTANCE,
            object : LanguageSubstitutor() {
                override fun getLanguage(file: VirtualFile, project: Project) = MarkdownLanguage.INSTANCE
            },
            testRootDisposable
        )
        myFixture.configureByText("test.heex", "# Title\n")
        val tokens = LexerTestCase.printTokens(myFixture.editor.highlighter.createIterator(0))

        assertTrue(tokens, tokens.contains("Markdown:"))
    }
}
