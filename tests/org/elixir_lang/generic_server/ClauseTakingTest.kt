package org.elixir_lang.generic_server

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.model.psi.generic_server.ClauseAnswer
import org.elixir_lang.model.psi.generic_server.GenServerDispatch
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.Takes
import org.elixir_lang.psi.call.Call

/** Whether a clause takes a value that one argument of a call gives it, and whether it is then the clause that runs. */
class ClauseTakingTest : PlatformTestCase() {
    fun testTheAtomItself() = assertAnswers(A, ":a" to "surely, writes", ":\"a\"" to "surely, writes", "(:a)" to "surely, writes")

    fun testAnotherValueOrAPatternOfAnotherTypeCantTakeAnAtom() =
        assertAnswers(A, *listOf(":b", "nil", "\"a\"", "1", "[]", "{:a}", "%{}", "%Post{}", "{x, x}", "[x, x]").map { it to "can't" }.toTypedArray())

    fun testAVariableTakesAnAtom() =
        assertAnswers(A, "x" to "surely", "_" to "surely", "x \\\\ 1" to "surely", "(x)" to "surely")

    fun testAPatternReadNowhereElseMayTakeAnAtom() =
        assertAnswers(A, "@a" to "may", "^a" to "may", "m(:a)" to "may", "__MODULE__" to "may")

    fun testBothSidesOfAMatchTakeAnAtom() =
        assertAnswers(A, ":a = x" to "surely, writes", "x = :a" to "surely, writes", ":b = x" to "can't", "x = @a" to "may", "x = x" to "may")

    fun testParamsWithTheKeysOfThePath() =
        assertAnswers(
            ID,
            "params" to "surely",
            "params \\\\ %{}" to "surely",
            "%{}" to "surely",
            "%{\"id\" => id}" to "surely",
            "%{\"id\" => id} = params" to "surely",
        )

    fun testParamsThatAskForMoreThanThePathGives() =
        assertAnswers(
            ID,
            "%{\"id\" => id, \"tab\" => tab}" to "may",
            "%{\"id\" => \"x\"}" to "may",
            "%{\"id\" => \"a-\" <> id}" to "may",
            "%{^k => v}" to "may",
        )

    fun testAPatternOfAnotherTypeCantTakeParams() =
        assertAnswers(
            ID,
            *listOf("%{id: id}", "%{:id => id}", ":x", "\"x\"", "[]", "{}", "%Post{}", "1").map { it to "can't" }.toTypedArray(),
        )

    fun testAVariableWrittenTwiceInParamsAsksForEqualValues() =
        assertAnswers(
            Given.Params(setOf("id", "tab")),
            "%{\"id\" => x, \"tab\" => x}" to "may",
            "%{\"id\" => x, \"tab\" => y}" to "surely",
            "%{\"id\" => _, \"tab\" => _}" to "surely",
        )

    fun testAClauseThatNothingElseCanRefuseSurelyRuns() {
        assertRuns(A, ":a, socket, _session", "surely, runs, writes")
        assertRuns(A, "x, _, _", "surely, runs")
        assertRuns(A, "x \\\\ 1, b, c", "surely, runs")
        assertRuns(ID, "%{\"id\" => id} = params, _session, socket", "surely, runs")
    }

    fun testAClauseThatSomethingElseCanRefuse() {
        assertRuns(A, "x, y, z", "surely, may run", guard = " when y")
        assertRuns(A, "x, %{} = s, z", "surely, may run")
        assertRuns(A, "x, 1, z", "surely, may run")
        assertRuns(A, "x, same, same", "surely, may run")
        assertRuns(A, "x, x, z", "surely, may run")
        assertEquals(
            "surely, may run",
            answer("defmodule M do\n  if A.b() do\n    def f(x, y, z), do: 1\n  end\nend\n", 3, 0, A),
        )
    }

    fun testAnArgumentAtAnotherIndex() {
        assertEquals("surely, runs, writes", answer(module("def f(_, :a), do: 1"), 2, 1, A))
        assertEquals("can't", answer(module("def f(_, :a), do: 1"), 2, 2, A))
    }

    fun testAHeadWithoutABodyIsNoClause() = assertNull(answer(module("def f(x, :a)"), 2, 1, A))

    fun testAClauseOfAnotherFunction() {
        assertNull(answer(module("def f(:a), do: 1"), 2, 0, A))
        assertNull(answer(module("def g(:a), do: 1"), 1, 0, A))
        assertNull(answer(module("defmacro f(:a), do: 1"), 1, 0, A))
    }

    fun testADefaultBeforeTheArgumentInTheHeadThatDeclaresIt() =
        assertEquals(
            "surely, runs, writes",
            answer(module("def f(prefix \\\\ \"\", socket, action)\n  def f(_, socket, :edit), do: socket"), 2, 1, Given.atom("edit")),
        )

    /** Each parameter alone in its clause, `writes` where it writes the value, compared at once. */
    private fun assertAnswers(given: Given, vararg expected: Pair<String, String>) =
        assertEquals(
            expected.joinToString("\n") { (parameter, answer) -> "$parameter: $answer" },
            expected.joinToString("\n") { (parameter, _) ->
                "$parameter: ${answer(module("def f($parameter), do: 1"), 1, 0, given)?.replace(RUNS, "")}"
            },
        )

    private fun assertRuns(given: Given, parameters: String, expected: String, guard: String = "") =
        assertEquals("$parameters$guard", expected, answer(module("def f($parameters)$guard, do: 1"), 3, 0, given))

    private fun module(body: String) = "defmodule M do\n  $body\nend\n"

    /** What the last definition of [text] answers for `f`/[arity]; `null` where it is no clause of it. */
    private fun answer(text: String, arity: Int, index: Int, given: Given): String? {
        myFixture.configureByText("m.ex", text)
        val clause = PsiTreeUtil.collectElementsOfType(myFixture.file, Call::class.java).last { CallDefinitionClause.`is`(it) }

        return GenServerDispatch.clauseMatches(clause, "f", arity, index, given)?.let(::describe)
    }

    private fun describe(answer: ClauseAnswer): String =
        listOfNotNull(
            when (answer.takes) {
                Takes.CANT -> "can't"
                Takes.MAY -> "may"
                Takes.SURELY -> "surely"
            },
            when (answer.runs) {
                Takes.CANT -> null
                Takes.MAY -> "may run"
                Takes.SURELY -> "runs"
            },
            "writes".takeIf { answer.writes },
        ).joinToString()

    private companion object {
        val RUNS = Regex(", (may run|runs)")
        val A = Given.atom("a")
        val ID = Given.Params(setOf("id"))
    }
}
