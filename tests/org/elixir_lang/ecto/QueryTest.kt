package org.elixir_lang.ecto

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.declaration.Reach
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource

/**
 * Resolution walks into an `Ecto.Query` macro call: a variable to the bindings the query DSL declares,
 * and a call inside an option, bare or in brackets, to the `Ecto.Query.API` function it names. The
 * walker names the binding shapes it declares from; a shape it does not name declares
 * nothing, which is the ordinary case for a pinned option list or a query part-way through being
 * typed, and is not an error. The `from/2` keyword keys are different: Ecto's set is finite and
 * documented, and a new key may declare bindings, so an unlisted key is the one thing reported.
 *
 * The walker only runs when the call resolves to a macro in a module named `Ecto.Query`, so a stub
 * of that module is added to the project first.
 */
class QueryTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject(
            "lib/ecto/query.ex",
            """
            defmodule Ecto.Query do
              defmacro from(expr, kw \\ []), do: nil
              defmacro where(query, binding \\ [], expr), do: nil
              defmacro select(query, binding \\ [], expr), do: nil
              defmacro join(query, qual, binding, expr, opts), do: nil
              defmacro with_cte(query, name, list), do: nil
            end
            """.trimIndent()
        )
    }

    fun testBindingDeclaredByInResolvesFromSelect() {
        val results = resolveSilently("from(p in Post, select: <caret>p)")

        assertTrue(
            "`p` in `select:` should resolve to the `p` bound by `in`",
            results.any { it.isValidResult && it.element?.text == "p" }
        )
    }

    fun testUnlistedKeywordKeyIsReported() {
        val (_, errors) = resolve("from(p in Post, foo: <caret>q)")

        assertEquals(
            listOf("Don't know how to find reference variables for keyword key foo"),
            errors.map { it.title }.distinct()
        )
    }

    /** A quoted key is the atom it spells, so `"select":` is a listed key. */
    fun testQuotedListedKeywordKeyIsNotReported() {
        val results = resolveSilently("from(p in Post, \"select\": <caret>p)")

        assertTrue(results.any { it.isValidResult && it.element?.text == "p" })
    }

    /** And `"join":` declares the binding of its `in`, as `join:` does. */
    fun testBindingDeclaredByQuotedJoinResolvesFromSelect() {
        val results = resolveSilently("from(p in Post, \"join\": c in Comment, select: <caret>c)")

        assertTrue(
            "`c` in `select:` should resolve to the `c` bound by `\"join\":`",
            results.any { it.isValidResult && it.element?.text == "c" }
        )
    }

    fun testBindingDeclaredByJoinResolvesFromSelect() {
        val results = resolveSilently("from(p in Post, join: c in Comment, select: <caret>c)")

        assertTrue(
            "`c` in `select:` should resolve to the `c` bound by `join:`",
            results.any { it.isValidResult && it.element?.text == "c" }
        )
    }

    /** A list of tuples, then pairs in keyword syntax, is a keyword list to Ecto. */
    fun testBindingDeclaredByJoinAfterTupleResolvesFromSelect() {
        val results = resolveSilently("from(p in Post, [{:prefix, \"public\"}, join: c in Comment, select: <caret>c])")

        assertTrue(
            "`c` in `select:` should resolve to the `c` bound by `join:`",
            results.any { it.isValidResult && it.element?.text == "c" }
        )
    }

    fun testPinnedOptionsDeclareNothing() {
        resolveSilently("from(p in Post, ^<caret>q)")
    }

    fun testPinnedSourceDeclaresNothing() {
        resolveSilently("from(^<caret>q in Post)")
    }

    fun testPinnedWithCteAsDeclaresNothing() {
        val results = resolveSilently("q |> with_cte(\"c\", [as: ^<caret>cte])")

        assertTrue(
            "`cte` declares no binding, so it resolves to nothing",
            results.none { it.isValidResult }
        )
    }

    fun testEctoQueryApiInJoinOn() = assertReachesApi(
        "join(q, :inner, [p], c in Comment, on: <caret>avg(c.x))",
        "def avg(value), do: value",
    )

    fun testEctoQueryApiInBracketedJoinOn() = assertReachesApi(
        "join(q, :inner, [p], c in Comment, [on: <caret>avg(c.x)])",
        "def avg(value), do: value",
    )

    /** Ecto ANDs every `on:`, so each is walked. */
    fun testEctoQueryApiInSecondJoinOn() = assertReachesApi(
        "join(q, :inner, [p], c in Comment, on: true, on: <caret>avg(c.x))",
        "def avg(value), do: value",
    )

    fun testEctoQueryApiInBracketedSecondJoinOn() = assertReachesApi(
        "join(q, :inner, [p], c in Comment, [on: true, on: <caret>avg(c.x)])",
        "def avg(value), do: value",
    )

    fun testEctoQueryApiInWithCteAs() = assertReachesApi(
        "with_cte(q, \"c\", as: <caret>fragment(\"x\"))",
        "def fragment(x), do: x",
    )

    fun testEctoQueryApiInBracketedWithCteAs() = assertReachesApi(
        "with_cte(q, \"c\", [as: <caret>fragment(\"x\")])",
        "def fragment(x), do: x",
    )

    fun testEctoQueryApiInAMapsEntryAfterAGapInSelect() = assertReachesApi(
        "from(p in q, select: %{a: 1, b: , c: <caret>avg(p.x)})",
        "def avg(value), do: value",
    )

    fun testBindingTupleOfUnexpectedArityDeclaresNothing() {
        resolveSilently("where(q, [{p, 1, 2}], <caret>x)")
    }

    fun testUnpinnedUnaryBindingDeclaresNothing() {
        resolveSilently("where(q, [!p], <caret>x)")
    }

    fun testLiteralBindingDeclaresNothing() {
        resolveSilently("where(q, [\"p\"], <caret>x)")
    }

    fun testAParenthesizedInBindsItsName() =
        assertBoundBy("from((p in Post), where: <caret>p.id == 1)", "p in Post")

    fun testATwiceParenthesizedInBindsItsName() =
        assertBoundBy("from(((p in Post)), where: <caret>p.id == 1)", "p in Post")

    fun testAParenthesizedJoinArgumentBindsItsName() =
        assertBoundBy("join(q, :inner, [p], (c in assoc(p, :x)), on: <caret>c.id == 1)", "c in assoc")

    fun testAParenthesizedJoinKeywordBindsItsName() =
        assertBoundBy("from(p in Post, join: (c in Comment), select: <caret>c)", "c in Comment")

    fun testAParenthesizedNameBeforeInIsBound() =
        assertBoundBy("from((p) in Post, select: <caret>p)", "p) in Post")

    fun testAParenthesizedBindingListBindsItsNames() =
        assertBoundBy("where(q, ([p]), <caret>p.id == 1)", "p]")

    fun testAParenthesizedNameInABindingListIsBound() =
        assertBoundBy("where(q, [(p)], <caret>p.id == 1)", "p)]")

    fun testAParenthesizedWindowCallInAFunctionsArgumentReachesTheWindowApi() {
        myFixture.addFileToProject(
            "lib/ecto/query/window_api.ex",
            """
            defmodule Ecto.Query.WindowAPI do
              def over(function, window), do: function
            end
            """.trimIndent()
        )

        assertReachesApi(
            "select(q, [p], type((<caret>over(p.x, :w)), :integer))",
            "def over(function, window), do: function",
        )
    }

    fun testAParenthesizedNamedBindingIsBound() =
        assertBoundBy("where(q, [posts: (p)], <caret>p.id == 1)", "p)]")

    fun testEmptyParenthesesBindNothing() {
        assertEmpty(resolveSilently("from((), select: <caret>p)").filter { it.isValidResult })
    }

    fun testParenthesesAroundTwoExpressionsBindNothing() {
        assertEmpty(resolveSilently("from((p; q), select: <caret>p)").filter { it.isValidResult })
    }

    fun testAParenthesizedCallInASelectReachesTheApi() =
        assertReachesApi("from(p in Post, select: (<caret>avg(p.x)))", "def avg(value), do: value")

    fun testAParenthesizedCallInAWhereReachesTheApi() =
        assertReachesApi("from(p in Post, where: (<caret>avg(p.x) > 1))", "def avg(value), do: value")

    fun testAParenthesizedCallInASelectsMapReachesTheApi() =
        assertReachesApi("from(p in Post, select: %{total: (<caret>avg(p.x))})", "def avg(value), do: value")

    fun testAParenthesizedSelectArgumentReachesTheApi() =
        assertReachesApi("select(q, [p], (<caret>avg(p.x)))", "def avg(value), do: value")

    fun testAParenthesizedWhereArgumentReachesTheApi() =
        assertReachesApi("where(q, [p], (<caret>avg(p.x) > 1))", "def avg(value), do: value")

    fun testACallInASelectsArrowPairValueReachesTheApi() =
        assertSelected("%{\"total\" => <caret>avg(p.x)}")

    fun testACallInASelectsArrowPairKeyReachesTheApi() =
        assertSelected("%{<caret>avg(p.x) => 1}")

    fun testACallInASelectsStructReachesTheApi() =
        assertSelected("%Data{total: <caret>avg(p.x)}")

    fun testACallInASelectsMapUpdateReachesTheApi() =
        assertSelected("%{p | total: <caret>avg(p.x)}")

    /** That the call at `<caret>` in the `select:` [value] is `Ecto.Query.API`'s, with Run the expander off and on. */
    private fun assertSelected(value: String) {
        val api = "def avg(value), do: value"
        assertReachesApi("from(p in q, select: $value)", api)
        myFixture.addFileToProject(
            "lib/data.ex",
            """
            defmodule Data do
              defstruct [:total]
            end
            """.trimIndent()
        )
        val call = myFixture.enclosingCallAtCaret()!!

        eachExpanderSetting(testRootDisposable) { setting ->
            val results = (call.reference as PsiPolyVariantReference).multiResolve(false)

            assertEquals(
                "Run the expander $setting",
                listOf(api),
                results.filter { it.isValidResult }.map { it.element!!.text.lines().first() },
            )
        }
    }

    /** That the variable at `<caret>` in [query] is the one [binding] starts with, with Run the expander off and on. */
    private fun assertBoundBy(query: String, binding: String) = eachExpanderSetting(testRootDisposable) { setting ->
        val results = resolveSilently(query)

        assertEquals(
            "Run the expander $setting",
            listOf(myFixture.file.text.indexOf(binding)),
            results.filter { it.isValidResult }.map { it.element?.textOffset },
        )
    }

    /** The callable walk reaches `Ecto.Query.API`'s function for the call at the caret, from inside the query. */
    private fun assertReachesApi(query: String, expected: String) {
        myFixture.addFileToProject(
            "lib/ecto/query/api.ex",
            """
            defmodule Ecto.Query.API do
              def avg(value), do: value
              def fragment(x), do: x
            end
            """.trimIndent()
        )
        myFixture.configureByText(
            "caller.ex",
            """
            defmodule Caller do
              import Ecto.Query

              def run(q) do
                $query
              end
            end
            """.trimIndent()
        )
        val found = LegacyWalkSource.candidates(Use.of(myFixture.enclosingCallAtCaret()!!)!!, false)

        assertEquals(
            listOf(expected to Reach.IMPORT),
            found.map { it.element.text.lines().first() to it.candidate.reach }
        )
    }

    private fun resolveSilently(query: String): Array<ResolveResult> {
        val (results, errors) = resolve(query)

        assertEmpty("a query shape the walker does not declare from is not an error", errors)

        return results
    }

    private fun resolve(query: String): Pair<Array<ResolveResult>, List<LoggedError>> {
        myFixture.configureByText(
            "query_test.ex",
            """
            defmodule QueryTest do
              import Ecto.Query

              def run(q) do
                $query
              end
            end
            """.trimIndent()
        )
        val usage = PsiTreeUtil.getParentOfType(
            myFixture.file.findElementAt(myFixture.caretOffset),
            UnqualifiedNoArgumentsCall::class.java
        )
        assertNotNull("caret is not on a variable usage", usage)
        val reference = usage!!.reference as PsiPolyVariantReference

        return captureLoggedErrors { reference.multiResolve(false) }
    }
}
