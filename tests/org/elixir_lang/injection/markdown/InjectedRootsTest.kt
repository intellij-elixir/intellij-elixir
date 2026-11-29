package org.elixir_lang.injection.markdown

import com.intellij.lang.Language
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileTypes.PlainTextLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.injection.injectsSingleRoot
import org.intellij.lang.regexp.RegExpLanguage
import org.intellij.plugins.markdown.lang.MarkdownLanguage
import org.elixir_lang.eex.Language as EexLanguage

/** A fragment's text may differ from the host's only where its injected file has a single root. */
class InjectedRootsTest : PlatformTestCase() {
    fun testATemplateLanguageHasSeveralRoots() =
        assertSingleRoot(false, HeexLanguage.INSTANCE, EexLanguage.INSTANCE)

    fun testMarkdownHasSeveralRoots() = assertSingleRoot(false, MarkdownLanguage.INSTANCE)

    fun testARegexHasOneRoot() = assertSingleRoot(true, RegExpLanguage.INSTANCE)

    fun testDocumentationsMarkdownHasOneRoot() = assertSingleRoot(true, ElixirDocumentationMarkdownLanguage)

    fun testALanguageWithNoViewProviderFactoryHasOneRoot() = assertSingleRoot(true, PlainTextLanguage.INSTANCE)

    private fun assertSingleRoot(expected: Boolean, vararg languages: Language) {
        for (language in languages) assertEquals(language.id, expected, injectsSingleRoot(project, language))
    }

    fun testARegexSigilInDocumentationDropsItsIndentation() {
        myFixture.configureByText("regex.ex", documentationSource(listOf("  a+", "  b"), 2, "~r\"\"\"", "@doc"))
        val manager = InjectedLanguageManager.getInstance(project)

        assertEquals(listOf("a+\nb\n"), enumeratedInjections().map { manager.getUnescapedText(it) }.distinct())
    }
}
