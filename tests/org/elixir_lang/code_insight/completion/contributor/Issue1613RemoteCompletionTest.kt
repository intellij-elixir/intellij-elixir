package org.elixir_lang.code_insight.completion.contributor

import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementPresentation
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.code_insight.completion.shownPresentation
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * Remote (qualified) completion must offer a function declared only by `defdelegate`.
 *
 * `Delegation.is` and `CallDefinitionClause.is` are disjoint, so the clause filter in
 * `ModuleFunctionLookupElements` drops every delegate. The fixture reproduces the reported contrast:
 * `merge` clears the filter via a sibling `def merge/3`, `values` is only ever a delegate.
 */
class Issue1613RemoteCompletionTest : ExpanderSettingTestCase() {
    fun testDelegatedFunctionOfferedInRemoteCompletion() {
        myFixture.configureByFiles("defdelegate_usage.ex", "defdelegate_declaration.ex")
        myFixture.complete(CompletionType.BASIC, 1)

        val lookupElementStrings = myFixture.lookupElementStrings

        assertNotNull("Completion lookup not shown", lookupElementStrings)
        assertTrue(
            "Remote completion should offer values/1, declared only by defdelegate, got: $lookupElementStrings",
            lookupElementStrings!!.contains("values")
        )
        assertTrue(
            "Remote completion should offer merge, got: $lookupElementStrings",
            lookupElementStrings.contains("merge")
        )
    }

    /**
     * The same gap with a `to:` target that does resolve, to source, in the same project.
     *
     * Without this the suite cannot tell the declaration-site filter from a target that simply does
     * not resolve - `to: :maps` above resolves to nothing in the fixture, so on its own it is
     * consistent with either cause. The filter never consults `to:`, so this must fail too.
     */
    fun testDelegatedFunctionWithResolvableSourceTargetOfferedInRemoteCompletion() {
        myFixture.configureByFiles(
            "defdelegate_source_target_usage.ex",
            "defdelegate_source_target_declaration.ex"
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val lookupElementStrings = myFixture.lookupElementStrings

        assertNotNull("Completion lookup not shown", lookupElementStrings)
        assertTrue(
            "Remote completion should offer values/1 delegated to a resolvable source module, got: " +
                "$lookupElementStrings",
            lookupElementStrings!!.contains("values")
        )
    }

    /**
     * The caret with another statement after it, which the suite already treats as a separate case for
     * ordinary clauses (`testQualifiedFunctionOfferedWhenAnotherStatementFollowsInBlock`) because the
     * trailing dot parses differently there.
     */
    fun testDelegatedFunctionOfferedWhenAnotherStatementFollowsInBlock() {
        myFixture.configureByFiles(
            "defdelegate_following_statement_usage.ex",
            "defdelegate_declaration.ex"
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val lookupElementStrings = myFixture.lookupElementStrings

        assertNotNull("Completion lookup not shown", lookupElementStrings)
        assertTrue(
            "Remote completion should offer values/1 with a following statement, got: $lookupElementStrings",
            lookupElementStrings!!.contains("values")
        )
    }

    /**
     * A delegated function must show its signature like any other, or it reads as broken sitting next
     * to entries that have one. The shared delegation renderer now appends the head's parameters;
     * `testIssue2122` pins the same shape for local completion.
     */
    fun testDelegatedFunctionRendersItsHeadSignature() {
        myFixture.configureByFiles("defdelegate_usage.ex", "defdelegate_declaration.ex")
        myFixture.complete(CompletionType.BASIC, 1)

        val values = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "values"
        }
        assertEquals("values", shownPresentation(values).itemText)
        assertEquals("(map)", parameterTail(values))
    }

    /** A head written over several lines is rendered on one, without its comments. */
    fun testDelegatedFunctionWithAMultiLineHeadRendersItOnOneLine() {
        myFixture.configureByText(
            "wide.ex",
            """
            defmodule Wide do
              defdelegate snoc(q, # the query
                               x), to: Target

              def snoc_all(a), do: a

              def run, do: sno<caret>
            end
            """.trimIndent()
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val snoc = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "snoc"
        }

        assertEquals("(q, x)", parameterTail(snoc))
    }

    /** A delegation named by `unquote(:ab)` is the function `ab`, so it is rendered as one. */
    fun testDelegatedFunctionNamedByAnUnquotedAtomRendersItsParameters() {
        myFixture.configureByText(
            "unquoted.ex",
            """
            defmodule Unquoted do
              defdelegate unquote(:ab)(x), to: Target

              def abc(a), do: a

              def run, do: a<caret>
            end
            """.trimIndent()
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val ab = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "ab"
        }

        assertEquals("(x)", parameterTail(ab))
    }

    /** `unquote(:ab)` alone names the function and takes no parameters, so the name atom is not one. */
    fun testDelegatedFunctionNamedByABareUnquotedAtomHasNoParameters() {
        myFixture.configureByText(
            "bare.ex",
            """
            defmodule Bare do
              defdelegate unquote(:ab), to: Target

              def abc(a), do: a

              def run, do: a<caret>
            end
            """.trimIndent()
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val ab = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "ab"
        }
        val tail = shownPresentation(ab).tailText.orEmpty()

        assertFalse("Expected no `:ab` parameter in the tail, got: $tail", tail.contains(":ab"))
    }

    /** `defdelegate left <> right, to: T` compiles and defines `<>/2`, so it is rendered as one. */
    fun testDelegatedOperatorRendersItsParameters() {
        myFixture.configureByText(
            "operator.ex",
            """
            defmodule Operators do
              defdelegate left <> right, to: Target
              def other(a), do: a
            end

            defmodule Caller do
              def run, do: Operators.<caret>
            end
            """.trimIndent()
        )
        myFixture.complete(CompletionType.BASIC, 1)

        val operator = myFixture.lookupElements.orEmpty().first { lookupElement ->
            LookupElementPresentation().also(lookupElement::renderElement).itemText == "<>"
        }

        assertEquals("(left, right)", parameterTail(operator))
    }

    override fun getTestDataPath(): String =
        "testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause"
}
