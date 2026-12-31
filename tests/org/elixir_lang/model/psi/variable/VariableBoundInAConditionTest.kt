package org.elixir_lang.model.psi.variable

/** A variable bound in the condition of an `if`, or in what a `case` matches, is seen by the code after it, wherever that is. */
class VariableBoundInAConditionTest : MarkedVariablesTestCase() {
    fun testAnIfThatIsAMatchsValue() = assertRows(
        inFunction("run(g)", "y = if (1! = g) do\n  1\nend\n{y, 1}"),
        inFunction("run(r)", "y = if user(name: 1!) = r do\n  1\nend\n{y, 1}"),
    )

    fun testInsideAnotherExpression() = assertRows(
        inFunction("run(g)", "[if (1! = g) do\n  1\nend]\n1"),
        inFunction("run(g)", "y = case (1! = g) do\n  _ -> 1\nend\n{y, 1}"),
        inFunction("run(g)", "f((if (1! = g) do\n  1\nend; 1))\n1"),
        inModule("@foo(if (1! = 5) do\n  1\nend)"),
    )

    fun testAStatement() = assertRows(
        inFunction("run(g)", "if (1! = g) do\n  1\nend\n1"),
        "script.exs" to "if (1! = f()) do\n  1\nend\n1\n",
        "page.html.eex" to "<%= if (1! = @x) do %><%= 1 %><% end %><%= 1 %>",
    )

    fun testWhatTheBlockBindsStaysInIt() = assertRows(
        inFunction("run(g)", "y = if g do\n  1! = 5\n  1\nend\n{y, 0}"),
        inFunction("run(g)", "if g do\n  1! = 5\n  1\nend\n0"),
    )
}
