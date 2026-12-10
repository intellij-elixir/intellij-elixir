package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.enableExpander

/**
 * Where the expander has no inputs, in a file with no SDK and in a template's Elixir view, completion at an unqualified
 * name offers what the name index defines under the prefix typed, a private function only in the module the call is
 * in, as resolve finds a call's name there; after a qualifier it offers nothing, as no env says what the module
 * defines. With Run the expander off, the walk's offer stands.
 */
class NoInputsCompletionTest : ExpanderSettingTestCase() {
    fun testWithoutAnSdkTheWalkOffersTheModulesFunctions() =
        assertContainsElements(myFixture.shownLookupStrings("no_sdk.ex", UNQUALIFIED), "foo_bar", "foo_baz")

    fun testWithoutAnSdkAnUnqualifiedPrefixOffersTheIndexsNamesWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        val offered = myFixture.shownLookupStrings("no_sdk.ex", UNQUALIFIED)

        assertContainsElements(offered, "foo_bar", "foo_baz")
        assertDoesntContain(offered, "foo_other")
    }

    fun testWithoutAnSdkAQualifiedPrefixOffersNothingWithTheExpanderOn() {
        enableExpander(testRootDisposable)

        assertEmpty(myFixture.shownLookupStrings("no_sdk.ex", QUALIFIED))
    }

    /** A prefix typed decomposed reads the index as Elixir reads it, composed, so `été_x` is offered at `e\u0301`. */
    fun testWithoutAnSdkADecomposedPrefixOffersTheIndexsComposedNameWithTheExpanderOn() {
        enableExpander(testRootDisposable)

        assertContainsElements(
            myFixture.shownLookupStrings(
                "no_sdk.ex",
                "defmodule M do\n  def \u00e9t\u00e9_x, do: 1\n  def go, do: e\u0301<caret>\nend\n",
            ),
            "\u00e9t\u00e9_x",
        )
    }

    fun testInATemplateTheWalkOffersKernel() = onTheWalk {
        assertContainsElements(
            myFixture.shownLookupStrings("view.html.eex", "<p><%= to_st<caret> %></p>\n"),
            "to_string",
        )
    }

    fun testInATemplateAnUnqualifiedPrefixOffersTheIndexsNamesWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("helpers.ex", HELPERS)

        assertContainsElements(
            myFixture.shownLookupStrings("view.html.eex", "<p><%= format_<caret> %></p>\n"),
            "format_price",
        )
    }

    fun testInATemplateAQualifiedPrefixOffersNothingWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("helpers.ex", HELPERS)

        assertEmpty(myFixture.shownLookupStrings("view.html.eex", "<p><%= Helpers.format_<caret> %></p>\n"))
    }

    private companion object {
        const val MODULES = "defmodule M do\n  def foo_bar, do: 1\n  defp foo_baz, do: 2\n  def go, do: %s\nend\n\n" +
            "defmodule N do\n  def foo_n, do: 3\n  defp foo_other, do: 4\nend\n"
        val UNQUALIFIED = MODULES.format("foo_<caret>")
        val QUALIFIED = MODULES.format("N.foo_<caret>")
        const val HELPERS = "defmodule Helpers do\n  def format_price(x), do: x\nend\n"
    }
}
