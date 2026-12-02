package org.elixir_lang.parser

import org.elixir_lang.annotator.highlightedErrors
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.elixir
import org.elixir_lang.model.psi.config.withSigilInjection

/** The Elixir in a template, or in a template sigil, is parsed at the language level of the file it is in. */
class TemplateLanguageLevelTest : LightTestCase() {
    override fun tearDown() {
        try {
            ElixirLanguageLevelResolver.overrideLanguageLevel(project, null)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testTheStepOperatorIsAnErrorInAnExFileBefore1_12() = assertStepIsAnErrorBefore1_12("ex") { it }

    fun testTheStepOperatorIsAnErrorInAnEexTemplateBefore1_12() = assertStepIsAnErrorBefore1_12("eex", ::template)

    fun testTheStepOperatorIsAnErrorInALeexTemplateBefore1_12() = assertStepIsAnErrorBefore1_12("html.leex", ::template)

    fun testTheStepOperatorIsAnErrorInAHeexTemplateBefore1_12() = assertStepIsAnErrorBefore1_12("html.heex", ::template)

    fun testTheStepOperatorIsAnErrorInAHSigilBefore1_12() =
        assertStepIsAnErrorBefore1_12("ex") { templateSigil("H", it) }

    fun testTheStepOperatorIsAnErrorInAnESigilBefore1_12() =
        assertStepIsAnErrorBefore1_12("ex") { templateSigil("E", it) }

    fun testTheStepOperatorIsAnErrorInALSigilBefore1_12() =
        assertStepIsAnErrorBefore1_12("ex") { templateSigil("L", it) }

    fun testAKeywordAfterABinaryNumberIsNoErrorInAnEexTemplate() = assertKeywordAfterNumberIsNoError("eex", ::template)

    fun testAKeywordAfterABinaryNumberIsNoErrorInALeexTemplate() =
        assertKeywordAfterNumberIsNoError("html.leex", ::template)

    fun testAKeywordAfterABinaryNumberIsNoErrorInAHeexTemplate() =
        assertKeywordAfterNumberIsNoError("html.heex", ::template)

    fun testAKeywordAfterABinaryNumberIsNoErrorInAHSigil() =
        assertKeywordAfterNumberIsNoError("ex") { templateSigil("H", it) }

    fun testAKeywordAfterABinaryNumberIsNoErrorInAnESigil() =
        assertKeywordAfterNumberIsNoError("ex") { templateSigil("E", it) }

    fun testAKeywordAfterABinaryNumberIsNoErrorInALSigil() =
        assertKeywordAfterNumberIsNoError("ex") { templateSigil("L", it) }

    private fun assertStepIsAnErrorBefore1_12(extension: String, wrap: (String) -> String) =
        myFixture.withSigilInjection {
            assertFalse(
                "no error in a .$extension on $BEFORE_STEP",
                myFixture.highlightedErrors(BEFORE_STEP, wrap(STEP), extension).isEmpty()
            )
            assertEquals(
                "errors in a .$extension on $STEP_LEVEL",
                emptyList<Pair<String, String?>>(),
                myFixture.highlightedErrors(STEP_LEVEL, wrap(STEP), extension)
            )
        }

    private fun assertKeywordAfterNumberIsNoError(extension: String, wrap: (String) -> String) =
        myFixture.withSigilInjection {
            for (languageLevel in listOf(BEFORE_STEP, NEWEST)) {
                assertEquals(
                    "errors in a .$extension on $languageLevel",
                    emptyList<Pair<String, String?>>(),
                    myFixture.highlightedErrors(languageLevel, wrap(KEYWORD_AFTER_NUMBER), extension)
                )
            }
        }

    private companion object {
        val STEP_LEVEL = elixir("1.12.0")
    }
}
