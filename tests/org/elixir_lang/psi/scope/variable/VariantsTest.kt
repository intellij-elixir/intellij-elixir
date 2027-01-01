package org.elixir_lang.psi.scope.variable

import com.intellij.codeInsight.completion.CompletionType
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.declaration.eachExpander

/**
 * Behavioural characterisation of *variable* completion: drives the real completion popup at the
 * caret (as a user would) and asserts the exact lookup set, rather than reaching through
 * `element.reference.variants`.
 *
 * The key guarantee pinned here is **dedup of rebound / shadowed bindings**: a variable that is
 * bound more than once (rebinding in the same scope, or shadowing across nested scopes) must appear
 * exactly once in completion. This locks the multi-binding collapse behaviour (`Callable.getVariants`
 * feeding `psi/scope/variable`) that a resolver refactor could silently regress into duplicate
 * lookup entries.
 */
class VariantsTest : PlatformTestCase() {
    fun testReboundVariableInSameScopeIsOfferedOnce() {
        myFixture.configureByFile("same_scope_rebinding.ex")
        myFixture.complete(CompletionType.BASIC)
        val strings = myFixture.lookupElementStrings
        assertNotNull("Completion not shown", strings)

        assertEquals(
            "A variable rebound in the same scope must be offered exactly once, got: $strings",
            1,
            strings!!.count { it == "total" }
        )
        assertEquals(
            "The other in-scope variable must be offered exactly once, got: $strings",
            1,
            strings.count { it == "tally" }
        )
    }

    fun testShadowedVariableAcrossNestedScopesIsOfferedOnce() {
        myFixture.configureByFile("nested_scope_shadowing.ex")
        myFixture.complete(CompletionType.BASIC)
        val strings = myFixture.lookupElementStrings
        assertNotNull("Completion not shown", strings)

        assertEquals(
            "A variable shadowed across nested scopes must be offered exactly once, got: $strings",
            1,
            strings!!.count { it == "total" }
        )
        assertEquals(
            "The other in-scope variable must be offered exactly once, got: $strings",
            1,
            strings.count { it == "tally" }
        )
    }

    fun testUnderscoreIsNotOfferedInTheBodyOfAClauseMatchingIt() {
        myFixture.configureByText(
            "underscore.ex",
            "defmodule Underscore do\n  def f(x) do\n    case x do\n      _ ->\n        <caret>\n    end\n  end\nend\n"
        )
        myFixture.complete(CompletionType.BASIC)
        val strings = myFixture.lookupElementStrings
        assertNotNull("Completion not shown", strings)

        assertContainsElements(strings!!, "x")
        assertDoesntContain(strings, "_")
    }

    fun testAParameterIsOfferedAfterAnotherVariableIsBoundAndOnceAfterItIsBoundAgain() {
        val strings = myFixture.shownLookupStrings(
            "parameters.ex",
            "defmodule Parameters do\n  def run(total, tally) do\n    total = total + 1\n    tax = 1\n    t<caret>\n  end\nend\n"
        )
        val names = listOf("tally", "tax", "total")

        assertEquals(names, strings.filter { it in names }.sorted())
    }

    fun testANameItsOwnPatternBindsIsNotOfferedUnderAPin() {
        val strings = myFixture.shownLookupStrings(
            "pin.ex",
            "defmodule Pin do\n  def run(total, tally) do\n    fn {tax, ^t<caret>} -> tax end\n  end\nend\n"
        )

        assertEquals(listOf("tally", "total"), strings.filter { it in listOf("tally", "tax", "total") }.sorted())
    }

    fun testAQuerysNameIsOfferedInTheQueryButNotUnderAPinNorAfterIt() = assertOffers(
        inFunction("run(vaparam)", "from vaone in \"t\", where: va<caret>") to listOf("vaone", "vaparam"),
        inFunction("run(vaparam)", "from vaone in \"t\", where: vaone.id == ^va<caret>") to listOf("vaparam"),
        inFunction("run(vaparam)", "from vaone in \"t\", where: vaone.id == 1\nva<caret>") to listOf("vaparam"),
    )

    fun testANameAMacrosArgumentBindsIsOfferedWhereItReaches() = assertOffers(
        inTest("test \"a\", %{user: vaone} do\n  va<caret>\nend") to listOf("vaone"),
        inTest("test \"a\", %{user: vaone} do\n  vaone\nend\n\ntest \"b\" do\n  va<caret>\nend") to emptyList(),
        inTest("test \"a\", %{user: vaone} do\n  vaone\nend\n\nva<caret>") to emptyList(),
        inFunction("run", "destructure [vaone], [1]\nva<caret>") to listOf("vaone"),
        inFunction("run", "assert_receive {:m, vaone}\nva<caret>") to listOf("vaone"),
        inFunction("run", "match?({:m, vaone} when va<caret>, 5)") to listOf("vaone"),
        inFunction("run", "match?({:m, vaone} when vaone > 1, 5)\nva<caret>") to emptyList(),
        inFunction("run", "given {:ok, vaone} do\n  va<caret>\nend") to listOf("vaone"),
        inFunction("run", "given {:ok, vaone} do\n  vaone\nend\nva<caret>") to emptyList(),
        inFunction("run(vaone)", "my_if vaone do\n  va<caret>\nend") to listOf("vaone"),
        inFunction("run(vaone)", "with_mock HTTP, [get: &vatwo/1] do\n  va<caret>\nend\nend\n\ndefp vatwo(url) do\n  url") to
            listOf("vaone", "vatwo"),
    )

    /** With no SDK, only a variable of the name would offer it. */
    fun testASpecialFormsNameIsNotOfferedAsAVariable() {
        myFixture.addFileToProject("macros.ex", "defmodule Macros do\n  defmacro given(pattern, do: block), do: {pattern, block}\nend\n")

        for ((name, body) in listOf(
            "__CALLER__" to "def run do\n    given {__CALLER__, _} do\n      __CA<caret>\n    end\n  end",
            "__MODULE__" to "def run do\n    given %__MODULE__{} do\n      __MOD<caret>\n    end\n  end",
            "__MODULE__" to "def run(%__MODULE__{} = _) do\n    __MOD<caret>\n  end",
        )) {
            val offered = myFixture.shownLookupStrings("demo.ex", "defmodule Demo do\n  import Macros\n\n  $body\nend\n")

            assertDoesntContain(offered, name)
        }
    }

    /** Checks, with the expander off and on, that each source offers exactly its names that start with `va`, once each. */
    private fun assertOffers(vararg offers: Pair<String, List<String>>) {
        myFixture.addFileToProject(
            "macros.ex",
            "defmodule Macros do\n  defmacro my_if(condition, do: block), do: {condition, block}\n" +
                "  defmacro given(pattern, do: block), do: {pattern, block}\n" +
                "  defmacro with_mock(mocked, mocks, do: block), do: [mocked, mocks, block]\nend\n"
        )
        myFixture.addFileToProject("ecto_query.ex", "defmodule Ecto.Query do\n  defmacro from(expr, kw \\\\ []), do: (_ = {expr, kw}; nil)\nend\n")

        eachExpander(module, testRootDisposable) {
            val offered = offers.map { (source, _) ->
                source to myFixture.shownLookupStrings("demo_test.exs", source).filter { it.startsWith("va") && it != "var!" }.sorted()
            }

            assertEquals(offers.joinToString("\n"), offered.joinToString("\n"))
        }
    }

    private fun inTest(body: String): String =
        "defmodule DemoTest do\n  use ExUnit.Case\n\n${body.prependIndent("  ")}\nend\n"

    private fun inFunction(head: String, body: String): String =
        "defmodule Demo do\n  import Macros\n  import Ecto.Query\n  import ExUnit.Assertions\n\n" +
            "  def $head do\n${body.prependIndent("    ")}\n  end\nend\n"

    override fun getTestDataPath(): String = "testData/org/elixir_lang/psi/scope/variable/variants"
}
