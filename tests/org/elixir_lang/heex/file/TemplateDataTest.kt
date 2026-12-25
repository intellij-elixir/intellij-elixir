package org.elixir_lang.heex.file

import com.intellij.lang.Language
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.templateLanguages.TemplateDataLanguageMappings
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase

/** A `.heex` whose data language the user mapped to one other than HTML. */
class TemplateDataTest : PlatformTestCase() {
    fun testNothingStandsForAValueInOtherData() {
        val file = myFixture.addFileToProject("page.heex", "[\"x\"<%= @y %>]\n").virtualFile
        val mappings = TemplateDataLanguageMappings.getInstance(project)
        mappings.setMapping(file, checkNotNull(Language.findLanguageByID("JSON")))

        try {
            myFixture.configureFromExistingVirtualFile(file)
            val language = (myFixture.file.viewProvider as TemplateLanguageFileViewProvider).templateDataLanguage
            assertEquals("JSON", language.id)
            val json = checkNotNull(myFixture.file.viewProvider.getPsi(language))
            val errors = PsiTreeUtil.findChildrenOfType(json, PsiErrorElement::class.java)

            assertEquals(emptyList<String>(), errors.map { it.errorDescription })
        } finally {
            mappings.setMapping(file, null)
        }
    }
}
