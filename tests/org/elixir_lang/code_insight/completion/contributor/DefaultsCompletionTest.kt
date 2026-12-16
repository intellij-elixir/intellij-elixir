package org.elixir_lang.code_insight.completion.contributor

import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementPresentation
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.declaration.ExpanderSettingTestCase

class DefaultsCompletionTest : ExpanderSettingTestCase() {
    /**
     * With no bodiless head, the tail text is the signature Elixir records, `walk(list, acc)` as `Code.fetch_docs` gives
     * it on 1.20.4, not the text of the clause that declares the defaults.
     */
    fun testTheTailTextIsTheRecordedSignature() {
        myFixture.configureByText(
            "defaults.ex",
            """
            defmodule Defaults do
              def walk([x | xs], acc), do: walk(xs, [x | acc])
              def walk([], acc \\ []), do: acc
              def walker(a), do: a
            end

            defmodule User do
              def run, do: Defaults.wal<caret>
            end
            """.trimIndent()
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val walk = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "walk"
        }

        assertEquals("(list, acc)", parameterTail(walk))
    }
}
