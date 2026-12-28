package org.elixir_lang.file

import com.intellij.psi.templateLanguages.DefaultOuterLanguagePatcher
import com.intellij.psi.templateLanguages.TemplateDataElementType
import com.intellij.psi.tree.IElementType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.junit.UnitTestCase

/**
 * [HtmlOuterLanguageRangePatcher] is registered for `language="HTML"`, so it runs for every HTML-data template
 * language in the IDE. It must check which [TemplateDataElementType] the range belongs to, not just which language,
 * and return `null` - "insert nothing" - for anyone else's, leaving other HTML template languages' own
 * (patcher-less) behaviour untouched.
 */
class HtmlOuterLanguageRangePatcherTest : UnitTestCase() {
    private val patcher = HtmlOuterLanguageRangePatcher()

    /** A `{...}` is the whole value, so the stand-in ends it: what follows is a new attribute or the tag's end. */
    fun testAHeexValueIsWhole() {
        assertEquals(
            DefaultOuterLanguagePatcher.OUTER_EXPRESSION_PLACEHOLDER + " ",
            patcher.getTextForOuterLanguageInsertionRange(org.elixir_lang.heex.file.psi.TemplateData(ElixirLanguage), "@x")
        )
    }

    fun testReturnsThePlatformPlaceholderForEex() {
        assertPlaceholder(org.elixir_lang.eex.element_type.TemplateData(ElixirLanguage))
    }

    fun testReturnsNullForAnotherHtmlDataTemplateLanguage() {
        val other = TemplateDataElementType(
            "OTHER_TEMPLATE_DATA",
            ElixirLanguage,
            IElementType("OTHER_DATA", ElixirLanguage),
            IElementType("OTHER_OUTER", ElixirLanguage),
        )

        assertNull(patcher.getTextForOuterLanguageInsertionRange(other, "@x"))
    }

    private fun assertPlaceholder(templateData: TemplateDataElementType) {
        assertEquals(
            DefaultOuterLanguagePatcher.OUTER_EXPRESSION_PLACEHOLDER,
            patcher.getTextForOuterLanguageInsertionRange(templateData, "@x")
        )
    }
}
