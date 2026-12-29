package org.elixir_lang.model.psi.variable

import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpander

/** A name that a pattern writes twice is one variable, and one in a struct's braces, `%name{}`, is a variable like any other. */
class RepeatedVariableTest : MarkedVariablesTestCase() {
    fun testBracesInAHead() = assertRows(
        inFunction("run(%1!{} = 2!)", "1.new(2)"),
        inFunction("run(%1!{})", "1"),
        inFunction("run(%1!{name: 2!})", "{1, 2}"),
        inFunction("run(%1!{}) when is_atom(1)", "1"),
    )

    fun testBracesInAMatch() = assertRows(
        inFunction("run(3!)", "%1!{} = 3\n1"),
        inFunction("run(3!)", "2! = %1!{} = 3\n{1, 2}"),
    )

    fun testBracesInAClause() = assertRows(
        inFunction("run(3!)", "case 3 do\n  %1!{} -> 1\nend"),
        inFunction("run", "fn %1!{} -> 1 end"),
        inFunction("run(3!)", "for %1!{} <- 3, do: 1"),
        inFunction("run(3!)", "with %1!{} <- 3, do: 1"),
        inTest("run", "assert_receive %1!{}\n1"),
    )

    fun testBracesWrittenTwice() = assertRows(
        inFunction("run(%1!{} = 2!, %1b!{})", "{1, 2}"),
        inFunction("run(3!)", "{%1!{}, %1b!{}} = 3\n1"),
    )

    fun testBracesBesideAPlainName() = assertRows(
        inFunction("run(%1!{}, 1b!)", "1"),
        inFunction("run(1!, %1b!{})", "1"),
        inFunction("run(3!)", "{%1!{}, 1b!} = 3\n1"),
        inFunction("run(3!)", "{1!, %1b!{}} = 3\n1"),
    )

    fun testBracesBoundAgain() = assertRows(
        inFunction("run(%1!{} = 2!)", "1b! = 1.new(2)\n1b"),
        inFunction("run(1!)", "%1b!{} = 5\n1b"),
    )

    fun testAMatch() = assertRows(
        inFunction("run(3!)", "{1!, 1b!} = 3\n1"),
        inFunction("run(3!)", "[2!, 1!, 1b!] = 3\n{1, 2}"),
        inFunction("run(3!)", "%{a: 1!, b: 1b!} = 3\n1"),
        inFunction("run(3!)", "<<1!::8, 1b!::8>> = 3\n1"),
    )

    fun testTwoMatchesInTurn() = assertRows(inFunction("run(3!)", "{1!, 1b!} = 3\n1\n{1c!, 1d!} = 3\n1c"))

    fun testDestructure() = assertRows(inFunction("run(3!)", "destructure [1!, 1b!], 3\n1"))

    fun testAssertReceive() = assertRows(
        inTest("run", "assert_receive {:m, 1!, 1b!}\n1"),
        inTest("run", "assert_receive {:m, 1!, 1b!} when 1 > 5\n1"),
        inTest("run", "assert_received {:m, 1!, 1b!}\n1"),
    )

    fun testRefuteReceive() = assertRows(
        inTest("run", "refute_receive {:m, 1!, 1b!}"),
        inTest("run", "refute_receive {:m, 1!, 1b!} when 1 > 5"),
        inTest("run", "refute_received {:m, 1!, 1b!}"),
    )

    fun testRefuteReceiveUnderAParameterOfTheSameName() = assertRows(
        inTest("run(1!)", "refute_receive {:m, 4!}\n1"),
        inTest("run(1!)", "refute_receive {:m, 4!, 4b!}\n1"),
        inTest("run(1!)", "refute_received {:m, 4!}\n1"),
    )

    fun testAHeadAClauseAndMatchQuestion() = assertRows(
        inFunction("run(1!, 1b!)", "1"),
        inFunction("run(3!)", "case 3 do\n  {1!, 1b!} -> 1\nend"),
        inFunction("run(3!)", "match?({1!, 1b!} when 1 > 5, 3)"),
        inFunction("run(3!)", "{1!, _} = {1b!, 5} = 3\n1"),
    )

    fun testARepeatedNameBoundBefore() = assertRows(
        inFunction("run(1!, 3!)", "{1b!, 1c!} = 3\n1b"),
        inFunction("run(3!)", "1! = 5\n{1b!, 1c!} = 3\n1b"),
        inTest("run(1!)", "assert_receive {:m, 1b!, 1c!}\n1b"),
        inFunction("run(3!)", "1! = 5\n{%{a: 1b!} = 2!, %{b: 1c!}} = 3\n{1b, 2}"),
        inTest("run(1!)", "assert_receive {%{a: 1b!} = 2!, 1c!}\n{1b, 2}"),
    )

    fun testANameAnUnquoteInAMatchBinds() = assertRows(
        inQuote("{unquote(1! = 5), 4!} = 6\n4"),
        inQuote("destructure [unquote(1! = 5), 4!], 6\n4"),
    )

    fun testANameAnUnquoteInAClauseBinds() = assertRows(
        inQuote("case 6 do\n  {unquote(1! = 5), 4!} -> 4\nend"),
        inQuote("fn unquote(1! = 5), 4! -> 4 end"),
        inQuote("for {unquote(1! = 5), 4!} <- 6, do: 4"),
        inQuote("def run(unquote(1! = 5), 4!), do: 4"),
    )

    fun testAClauseInADefault() = assertRows(
        inFunction("run(2! \\\\ fn 1! -> 1 end, 4!)", "{2, 4}"),
        inFunction("run(4!, 2! \\\\ fn 1! -> 1 end)", "{2, 4}"),
    )

    fun testAParameterWithADefault() = assertRows(
        inFunction("run(1! \\\\ :v, 1b!)", "1"),
        inFunction("run(1!, 1b! \\\\ :v)", "1"),
        inFunction("run(1! \\\\ :v, 1b! \\\\ :v)", "1"),
    )

    fun testANameInADefault() = assertRows(
        inFunction("run(2! \\\\ for(1! <- [], do: 1), 4!)", "{2, 4}"),
        inFunction("run(4!, 2! \\\\ for(1! <- [], do: 1))", "{2, 4}"),
        inFunction("run(2! \\\\ (1! = :v), 4!)", "{2, 4}"),
    )

    fun testAPinAndASize() = assertRows(
        inFunction("run(1!, 3!)", "{1b!, ^1} = 3\n1b"),
        inFunction("run(3!)", "<<1!::8, 2!::binary-size(1)>> = 3\n{1, 2}"),
    )

    /** Asked from the binding alone: a pinned name in braces has no reference of its own. */
    fun testAPinInBraces() = eachExpander(module, testRootDisposable) {
        val bodies = mapOf(
            "def run(ta<caret>sk, rest) do\n  %^task{} = rest\n  task\nend" to "def run(renamed, rest) do\n  %^renamed{} = rest\n  renamed\nend",
            "def run(rest) do\n  ta<caret>sk = 5\n  %^task{} = rest\n  task\nend" to
                "def run(rest) do\n  renamed = 5\n  %^renamed{} = rest\n  renamed\nend",
            "def run(ta<caret>sk, rest) do\n  case rest do\n    %^task{a: 1} -> task\n  end\nend" to
                "def run(renamed, rest) do\n  case rest do\n    %^renamed{a: 1} -> renamed\n  end\nend",
        )

        for ((body, expected) in bodies) {
            val (fileName, source) = inModule(body)
            myFixture.configureAfresh(fileName, source)
            assertEquals(body, 2, myFixture.usageViewUsagesAtCaret(project).size)

            myFixture.renameTargetAtCaret("renamed")

            assertEquals(body, inModule(expected).second, myFixture.file.text)
        }
    }

    private fun inQuote(body: String): Pair<String, String> =
        inModule("defmacro run do\n  quote do\n${body.prependIndent("    ")}\n  end\nend")

    private fun inTest(head: String, body: String): Pair<String, String> =
        inModule("import ExUnit.Assertions\n\ndef $head do\n${body.prependIndent("  ")}\nend")
}
