package org.elixir_lang.injection.markdown

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.declaration.disableExpander

/** Elixir's own features on a documentation code line whose call is still being typed, the line after it prose. */
class DocumentationCodeBlockElixirTest : PlatformTestCase() {
    // A code block is a frankenstein injection, so highlighting reports none of its syntax errors
    fun testAnIncompleteCallsErrorIsOnItsCodeLine() = assertNoProblems {
        for (closing in CLOSING_INDENTS) {
            val source = source(closing, "    Enum.")

            myFixture.configureByText("error$closing.ex", source)

            val highlighted = myFixture.doHighlighting(HighlightSeverity.ERROR)

            if (highlighted.isNotEmpty()) add("closing $closing: highlighted ${highlighted.map { it.description }}")

            val injectedLanguageManager = InjectedLanguageManager.getInstance(project)
            val marked = StringBuilder(source)

            enumeratedInjections()
                .filter { it.language == ElixirLanguage }
                .flatMap { file ->
                    PsiTreeUtil.collectElementsOfType(file, PsiErrorElement::class.java).map {
                        injectedLanguageManager.injectedToHost(file, it.textRange)
                    }
                }
                .sortedByDescending { it.startOffset }
                .forEach { marked.insert(it.endOffset, "</error>").insert(it.startOffset, "<error>") }

            compare("closing $closing", dots(source(closing, "    Enum.<error></error>")), dots(marked.toString()))
        }
    }

    // With no SDK, Run the expander offers nothing after a qualifier
    fun testCompletionAfterAnIncompleteCallsDot() = assertNoProblems {
        disableExpander(myFixture.testRootDisposable)
        myFixture.addFileToProject("enum.ex", "defmodule Enum do\n  def map(enumerable, fun), do: fun\n  def max(enumerable), do: enumerable\nend\n")

        for (closing in CLOSING_INDENTS) {
            myFixture.configureByText("completion$closing.ex", source(closing, "    Enum.<caret>"))

            val offered = myFixture.shownLookupStrings()

            if (!offered.containsAll(listOf("map", "max"))) add("closing $closing: offered $offered")

            myFixture.chooseItem(null, "map")

            compare(
                "closing $closing",
                dots(source(closing, "    Enum.map(enumerable, fun)<caret>")),
                dots(myFixture.topLevelEditorText())
            )
        }
    }

    fun testReformatIndentsTheDocumentationAsItsAttribute() = assertNoProblems {
        for (closing in CLOSING_INDENTS) {
            compare(
                "closing $closing",
                dots(source(2, "    Enum.")),
                dots(reformattedWithoutMixFormat("reformat$closing.ex", source(closing, "    Enum.")))
            )
        }
    }

    /** `iex.ex`'s shape: prose, a code line holding [code], a blank line and prose, closed at [closing]. */
    private fun source(closing: Int, code: String) =
        documentationSource(indented(listOf("Text.", "", code, "", "More."), closing), closing)
}
