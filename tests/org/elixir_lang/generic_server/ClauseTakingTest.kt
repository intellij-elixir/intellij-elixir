package org.elixir_lang.generic_server

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.expander.ExpanderSourceRows
import org.elixir_lang.model.psi.generic_server.ClauseAnswer
import org.elixir_lang.model.psi.generic_server.GenServerDispatch
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.Modular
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

    /** No written place says where the argument lands, so the clause may take it, and doesn't write it. */
    fun testAnArgumentASpliceMovesMayBeTaken() {
        assertEquals("may, may run", answer(module("def f(a \\\\ 1, unquote_splicing(args)), do: 1"), 2, 0, A))
        assertEquals("may, may run", answer(module("def f(unquote_splicing(args)), do: 1"), 2, 1, A))
        assertEquals("may, may run", answer(module("def f(:a, unquote_splicing(args)), do: 1"), 3, 2, A))
    }

    fun testAnArgumentBesideADefaultAndASpliceMayBeTaken() {
        val clause = module("def f(a \\\\ 1, :edit, unquote_splicing(args)), do: 1")

        assertEquals(listOf("may, may run", "may, may run"), listOf(0, 1).map { answer(clause, 2, it, Given.atom("edit")) })
    }

    fun testAnArgumentBeforeASpliceIsItsParameters() {
        val clause = module("def f(:a, unquote_splicing(args)), do: 1")

        assertEquals(listOf("surely, may run, writes", "can't"), listOf(A, Given.atom("b")).map { answer(clause, 2, 0, it) })
    }

    fun testADefaultBeforeTheArgumentInTheClauseThatDeclaresIt() {
        val clause = module("def f(a \\\\ 1, :a), do: 1")

        assertEquals("surely, runs, writes", answer(clause, 1, 0, A))
        assertEquals(listOf("surely, may run", "surely, runs, writes"), listOf(0, 1).map { answer(clause, 2, it, A) })
    }

    /** A parameter the call leaves out is given its default. */
    fun testAClauseWhoseOtherParameterRefusesItsDefaultCantRun() {
        assertEquals("surely", answer(module("def f(x \\\\ 1, y)\n  def f(2, _), do: 1"), 1, 0, A))
        assertEquals("surely, runs", answer(module("def f(x \\\\ 1, y)\n  def f(1, _), do: 1"), 1, 0, A))
    }

    fun testHeadsWithDefaultsInTwoBranchesReadOnlyTheirOwnClause() {
        val text = branches("def f(a \\\\ 1, :x, c), do: 1", "def f(:x, b \\\\ 1, c), do: 1", "def f(:z, :z, c), do: 1")

        assertEquals(listOf("surely, may run, writes", "surely, may run, writes", "may, may run"), answers(text, 2, 0, Given.atom("x")))
        assertEquals(listOf("can't", "can't", "may, may run"), answers(text, 2, 0, Given.atom("y")))
    }

    fun testAHeadWithDefaultsOverAClauseWithASplice() {
        val text = module("def f(x \\\\ 0, y, z)\n  def f(0, unquote_splicing(rest)), do: 1")

        assertEquals(listOf(null, "may, may run"), answers(text, 2, 0, Given.atom("k")))
    }

    fun testAHeadWithADefaultAndASplice() {
        val text = module("def f(tag \\\\ :internal, unquote_splicing(args))\n  def f(:internal, :tick, state), do: 1\n  def f(:tick), do: 1")

        assertEquals(listOf(null, "may, may run", null), answers(text, 2, 0, Given.atom("tick")))
    }

    fun testAClauseWithDefaultsOfItsOwnIsNoClauseAtAnArityItsHeadDoesntTake() {
        val text = branches("def f(a \\\\ 1, b \\\\ 2, c), do: 1", "def f(:x, b \\\\ 1, c), do: 1")

        assertEquals(listOf("surely, may run", null), answers(text, 1, 0, Given.atom("x")))
    }

    fun testAClauseWithAParameterForEachArgumentBesideADefaultAndASplice() {
        val text = module("def f(a, b \\\\ nil)\n  def f(:load, b), do: 1\n  def f(:gen, unquote_splicing(rest)), do: 1")

        assertEquals(listOf(null, "surely, runs, writes", "can't"), answers(text, 2, 0, Given.atom("load")))
        assertEquals(listOf(null, "can't", "surely, may run, writes"), answers(text, 2, 0, Given.atom("gen")))
    }

    fun testAParameterBeforeTheDefaultOfAHeadBesideASpliceTakesTheArgumentAtItsPlace() {
        val text = module("def f(a, b, c \\\\ nil)\n  def f(:x, :y, :z, unquote_splicing(rest)), do: 1\n  def f(:x, unquote_splicing(rest)), do: 1")

        for (arity in 2..3) {
            assertEquals(listOf(null, "surely, may run, writes", "surely, may run, writes"), answers(text, arity, 0, Given.atom("x")))
        }
        assertEquals(listOf(null, "surely, may run, writes", "may, may run"), answers(text, 2, 1, Given.atom("y")))
        assertEquals(listOf(null, "surely, may run, writes", "may, may run"), answers(text, 3, 2, Given.atom("z")))
    }

    /** With two arguments no default of `f/2` is left out, and with one its first is. */
    fun testADefaultThatNoCallWithThatManyArgumentsLeavesOutMovesNoArgument() {
        val text = module("def f(a \\\\ 0, b)\n  def f(:x, unquote_splicing(rest)), do: 1")

        assertEquals(listOf(null, "surely, may run, writes"), answers(text, 2, 0, Given.atom("x")))
        assertEquals(listOf(null, "may, may run"), answers(text, 1, 0, Given.atom("x")))
    }

    /** The heads are of one function, so no more than one of them is defined. */
    fun testAClauseWithADefaultAndASpliceOfItsOwnIsReadByItsOwnHead() {
        val text = branches("def f(a \\\\ 1, :x), do: 1", "def f(:x, b \\\\ 1, unquote_splicing(rest)), do: 1")

        assertEquals(listOf("surely, may run, writes", "surely, may run, writes"), answers(text, 1, 0, Given.atom("x")))
    }

    fun testAClauseWithMoreParametersThanTheHeadWhoseDefaultsACallLeavesOut() {
        val text = module("def f(a \\\\ 1, b \\\\ 2)\n  def f(:k, unquote_splicing(rest)), do: 1\n  def f(:k, x, y), do: 1")

        assertEquals(listOf(null, "may, may run", null), answers(text, 1, 0, Given.atom("k")))
    }

    /** `f/1` and `f/2` are the first head's, and the clauses with three parameters are of another function. */
    fun testAClauseWithMoreParametersThanAHeadWithDefaultsGivesBesideASpliceIsNoClause() {
        val text = module("def f(x \\\\ 0, y), do: 1\n  def f(:k, x, y, unquote_splicing(rest)), do: 1\n  def f(:k, x, y), do: 1")

        assertEquals(listOf("surely, runs", null, null), answers(text, 2, 0, Given.atom("k")))
    }

    /** With four parameters `f` has one default, so it is called with three arguments or four. */
    fun testAClauseWithMoreParametersThanTheDefaultsOfAHeadWithASpliceGive() {
        val text = module("def f(tag \\\\ :internal, unquote_splicing(args))\n  def f(:tick, a, b, c), do: 1")

        assertEquals(listOf(null, null), answers(text, 2, 0, Given.atom("tick")))
        assertEquals(listOf(null, "may, may run"), answers(text, 3, 0, Given.atom("tick")))
    }

    fun testAClauseWithMoreParametersThanTheCallGivesBesideASplice() {
        val text = module("def f(x \\\\ 0, y, z)\n  def f(:k, x, unquote_splicing(rest)), do: 1\n  def f(:k, x, y, unquote_splicing(rest)), do: 1\n  def f(:k, x, y), do: 1")

        assertEquals(listOf(null, "may, may run", "may, may run", "may, may run"), answers(text, 2, 0, Given.atom("k")))
    }

    /** As typed, before `b: c` is a parameter with a default: Elixir refuses each of these heads. */
    fun testAHeadWhoseLastParameterIsNoDefaultButWritesTheOperator() {
        for (last in listOf("b: c \\\\ 2", "b c \\\\ 2")) {
            val clause = module("def f(a \\\\ 1, $last), do: 1")

            assertEquals(last, "may, may run", answer(clause, 1, 0, A))
            assertEquals(last, "surely", answer(clause, 2, 0, A)?.replace(RUNS, ""))
        }
    }

    // The clauses a value reaches.

    fun testTheClausesReachedEndAtTheFirstThatSurelyRuns() {
        assertReached(listOf(2), "def f(x, _), do: 1", "def f(:a, _), do: 1")
        assertReached(listOf(2, 4, 5), "def f(:a, 1), do: 1", "def f(:b, _), do: 1", "def f(x, _) when x, do: 1", "def f(x, _), do: 1", "def f(:a, _), do: 1")
        assertReached(listOf(2, 3), "def f(x, x), do: 1", "def f(_, _), do: 1")
    }

    fun testAClauseThatMayNotBeCompiledDoesntEndTheClausesReached() =
        assertReached(listOf(3, 5), "if A.b() do\n    def f(:a, _), do: 1\n  end\n  def f(value, _), do: 1")

    /** A clause left out doesn't end the list. */
    fun testOfTheClausesReachedOnlyThoseThatWriteTheValue() =
        assertReached(listOf(3), "def f(x, _), do: 1", "def f(:a, _), do: 1", onlyWriting = true)

    /** The lines of the clauses of `f/2` in a module of [definitions] that `:a`, its first argument, reaches. */
    private fun assertReached(expected: List<Int>, vararg definitions: String, onlyWriting: Boolean = false) {
        myFixture.configureByText("m.ex", module(definitions.joinToString("\n  ")))
        val clauses = Modular.callDefinitionClauseCallSequence(PsiTreeUtil.findChildOfType(myFixture.file, Call::class.java)!!)

        assertEquals(
            definitions.joinToString("\n"),
            expected,
            GenServerDispatch.clausesReached(clauses, "f", 2, 0, A, onlyWriting).map(ExpanderSourceRows::lineOf),
        )
    }

    /** A module with [one] and [other] in the branches of an `if`, and [after] below it. */
    private fun branches(one: String, other: String, vararg after: String) =
        module((listOf("if A.b() do\n    $one\n  else\n    $other\n  end") + after).joinToString("\n  "))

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
    private fun answer(text: String, arity: Int, index: Int, given: Given): String? = answers(text, arity, index, given).last()

    /** What each definition of [text] answers for `f`/[arity]; `null` for one that is no clause of it. */
    private fun answers(text: String, arity: Int, index: Int, given: Given): List<String?> {
        myFixture.configureByText("m.ex", text)

        return PsiTreeUtil.collectElementsOfType(myFixture.file, Call::class.java)
            .filter { CallDefinitionClause.`is`(it) }
            .map { GenServerDispatch.clauseMatches(it, "f", arity, index, given)?.let(::describe) }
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
