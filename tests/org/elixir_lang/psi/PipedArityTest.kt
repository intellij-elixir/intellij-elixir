package org.elixir_lang.psi

import com.intellij.openapi.application.ReadAction
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments

/** A value piped into a call counts as it does written first in the call's last arguments. */
class PipedArityTest : PlatformTestCase() {
    fun testAPipedValueCountsInASecondArgumentList() {
        assertFinalArity(2, "x", "unquote(f)(b)")
        assertFinalArity(2, "1", "M.unquote(f)(2)")
        assertFinalArity(1, "x", "unquote(f)()")
        assertFinalArity(2, "x", "unquote(f)() do\n  1\nend")
        assertFinalArity(2, "x", "unquote(f)(do: 1)")
    }

    fun testASecondArgumentListCountsItsOwnWithNoPipe() {
        assertFinalArity(1, null, "unquote(f)(b)")
        assertFinalArity(1, null, "M.unquote(f)(2)")
        assertFinalArity(0, null, "unquote(f)()")
        assertFinalArity(1, null, "unquote(f)() do\n  1\nend")
    }

    /** `f.(0).(2)` is a call of what `f.(0)` returns, with one argument list each. */
    fun testAPipedValueCountsInACallOfACallsResult() = assertFinalArity(2, "1", "f.(0).(2)")

    fun testAPipedValueCountsInACallOfAnUnquotedRemoteName() {
        for (pipe in listOf("x |> M.unquote(f)", "x |> (M.unquote(f))", "x |> ((M.unquote(f)))", "x |> (M.unquote(f) |> g())")) {
            assertEquals(pipe, ArityInterval.exactly(1), inQuote(pipe, "M.unquote(f)") { Unquote.arity(it) })
        }
        for (pipe in listOf("x |> M.unquote(f)(1)", "x |> (M.unquote(f)(1))")) {
            assertEquals(pipe, ArityInterval.exactly(2), inQuote(pipe, "M.unquote(f)(1)") { Unquote.arity(it) })
        }
        assertEquals(ArityInterval.exactly(0), inQuote("M.unquote(f)", "M.unquote(f)") { Unquote.arity(it) })
    }

    fun testAnUnquoteSplicingInParenthesesIsOneArgument() {
        for ((head, arity) in listOf(
            "f(unquote_splicing(a))" to ArityInterval(0, null),
            "f((unquote_splicing(a)))" to ArityInterval.exactly(1),
        )) {
            assertEquals(head, arity, ask("def $head, do: 1\n", "f") { ArityInterval.exactly(0).addArguments(it.finalArguments()) })
        }
    }

    /** Elixir runs a list's tail before its elements where it splices `l` of `unquote_splicing(l) | r`, and a block isn't spliced. */
    fun testOnlyASplicedTailRunsBeforeTheElementsAheadOfIt() {
        for ((list, order) in listOf(
            "[unquote(c), unquote_splicing(a) | b]" to listOf("a", "c"),
            "[unquote(c), (unquote_splicing(a)) | b]" to listOf("c", "a"),
        )) {
            assertEquals(list, order, ask("quote do\n  $list\nend\n", "quote") { quote -> Unquote.unquotedArguments(quote).map { it.text }.toList() })
        }
    }

    private fun assertFinalArity(expected: Int, piped: String?, call: String) {
        for (written in listOf(call, "($call)", "(($call))")) {
            val statement = if (piped == null) written else "$piped |> $written"

            assertEquals(statement, expected, inQuote(statement, call) { it.resolvedFinalArity() })
        }
    }

    private fun <T> inQuote(statement: String, call: String, question: (Call) -> T): T =
        ask("quote do\n$statement\nend\n", call, question)

    /** What [question] says of the outermost call written [call], or named it, in [source]. */
    private fun <T> ask(source: String, call: String, question: (Call) -> T): T {
        val file = myFixture.configureByText("piped.ex", source)

        return ReadAction.computeBlocking<T, Throwable> {
            question(PsiTreeUtil.findChildrenOfType(file, Call::class.java).first { it.text == call || it.functionName() == call })
        }
    }
}
