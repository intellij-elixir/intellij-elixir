package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.eachExpander

/** A name that a macro's argument binds is a variable: Go To Declaration, Find Usages and Rename from its binding and each read. */
class MacroArgumentVariableTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        myFixture.addFileToProject("macros.ex", MACROS)
        myFixture.addFileToProject("ecto_query.ex", ECTO_QUERY)
        myFixture.addFileToProject("brings.ex", BRINGS)
    }

    fun testATestsContext() = assertRows(
        inTest("test \"a\", %{user: 1!} do\n  1\nend"),
        inTest("test \"a\", %{user: 1!} do\n  1\nend\n\ntest \"b\", %{user: 4!} do\n  4\nend"),
        inTest("test \"a\", %{user: 1!} do\n  1\nend\n\ntest \"b\" do\n  0\nend"),
        inTest("test \"a\", 1! do\n  1.user\nend"),
        inTest("test \"a\", %{user: _} = 1! do\n  1.user\nend"),
        inTest("test \"a\", %{user: 1!} do\n  1b! = f(1)\n  1b\nend"),
        inTest("describe \"d\" do\n  test \"a\", %{user: 1!} do\n    1\n  end\nend"),
        inTest("for 1! <- [5] do\n  test \"a #{1}\", %{user: 2!} do\n    {unquote(1), 2}\n  end\nend"),
        inTest("test \"a\", %{user: 1!}, do: 1"),
        inTest("import Macros\ntest \"a\", 1! do\n  my_if 1 do\n    1\n  end\nend"),
    )

    fun testSetup() = assertRows(
        inTest("setup 1! do\n  IO.inspect(1)\nend"),
        inTest("setup %{user: 1!} do\n  1\nend"),
        inTest("setup_all 1! do\n  1\nend"),
    )

    fun testDestructure() = assertRows(
        inFunction("run(values)", "destructure [1!, 2!], values\n{1, 2}"),
        inFunction("run(1!)", "destructure [2!], 1\n{1, 2}"),
        inFunction("run(1!)", "destructure [1b!], 1\n1b"),
        inFunction("run", "y = destructure([1!], [5])\n1"),
        inFunction("run(1!)", "[2!] |> destructure(1)\n{1, 2}"),
    )

    fun testExUnitsAssertions() = assertRows(
        inFunction("run", "assert_receive {:m, 1!}\n1"),
        inFunction("run", "msg = assert_receive {:m, 1!}\n1"),
        inFunction("run", "assert_received {:m, 1!}\n1"),
        inFunction("run(2!)", "assert_receive {^2, 1!}\n{1, 2}"),
        inFunction("run", "assert_receive {:m, 1!} when 1 > 5\n1"),
    )

    fun testMatchQuestion() = assertRows(
        inFunction("run(1!)", "match?({:ok, 2!} when 2 > 5, 1)"),
        inFunction("run(1!)", "({:ok, 2!} when 2 > 5) |> match?(1)"),
        inFunction("run(1!)", "assert match?({:ok, 2!} when 2 > 5, 1)\n1"),
        inFunction("run(1!)", "ok? = match?({:ok, 2!} when 2 > 5, 1)\n1"),
        inFunction("run(1!)", "Enum.filter(1, &match?({:ok, 2!} when 2 > 5, &1))"),
        inFunction("run(1!)", "match?({:ok, 4!} when 4 > 5, 1)\n1"),
        inFunction("run", "refute match?({:ok, 1!} when 1 > 5, 5)\n0"),
    )

    fun testAnyOtherMacroWithADoBlock() = assertRows(
        inFunction("run", "1! = 5\nmy_if 1 do\n  1\nend\n1"),
        inFunction("run", "fn 1! -> my_if 1 do\n  1\nend end"),
        inFunction("run", "for 1! <- [] do\n  my_if 1 do\n    1\n  end\nend"),
        inFunction("run", "given {:ok, 1!} do\n  1\nend"),
        inFunction("run", "given {:ok, 1!} do\n  1\nend\n0"),
        inFunction("run", "f = given {:ok, 1!} do\n  1\nend\n0"),
        inFunction("run(2!)", "given {2, 1!} do\n  {1, 2}\nend"),
        inFunction("run", "unknown {:ok, 1!} do\n  1\nend"),
        inFunction("run", "2! = given f(fn ->\n  1! = 5\n  1\nend) do\n  5\nend\n2"),
    )

    fun testAQuery() = assertRows(
        inFunction("run", "from(1! in \"tokens\", where: 1.id == 5)"),
        inFunction("run", "from((1! in \"tokens\"), select: 1.id)"),
        inFunction("run", "from((1!) in \"tokens\", select: 1.id)"),
        inFunction("run", "from(1! in \"tokens\", select: 1)\n0"),
        inFunction("run(2!)", "from(1! in \"tokens\", where: 1.id == 2)"),
        inFunction("run(1!)", "from(4! in \"tokens\", where: 4.id == 5)"),
        inFunction("run(1!)", "from(4! in \"tokens\", where: 4.id == ^1)"),
        inFunction("run(1!)", "from(4! in \"tokens\", where: 4.id == ^5, limit: ^5)"),
        inFunction("run", "q = from 1! in \"tokens\", join: 2! in \"users\", on: 1.id == 2.id, select: {1, 2}\nq"),
        inFunction("run", "from 1! in \"tokens\", join: 2! in \"users\", on: 1.id == 2.id, select: {1, 2}"),
        inFunction("run(2!)", "from 1! in 2, select: 1"),
        inFunction("run(3!)", "from [1!, 2!] in 3, select: {1, 2}"),
        inFunction("run(3!)", "3 |> where([1!], 1.id == 5) |> select([2!], 2)"),
        inFunction("run(3!)", "where(3, [1!], 1.id == 5)"),
        inFunction("run(1!)", "where(1, [4!], 4.id == 5)"),
    )

    fun testASourcePipedIntoFrom() = assertRows(inFunction("run(1!)", "\"tokens\" |> from()\n1"))

    fun testASourcePipedIntoFromWithAJoin() = assertRows(
        inFunction("run(3!)", "3 |> from(join: 2! in \"users\", on: 2.id == 5, select: 2)")
    )

    fun testAnExpressionPipedIntoDynamic() = assertRows(inFunction("run(1!)", "5 |> dynamic()\n1"))

    fun testBindingsPipedIntoDynamic() = assertRows(inFunction("run(1!)", "[] |> dynamic(1.id == 5)"))

    fun testWhatIsPipedBinds() = assertRows(
        inFunction("run(1!)", "[4!] |> dynamic(4.id == 5)"),
        inFunction("run(3!)", "1! in 3 |> from(join: 2! in \"users\", on: 1.id == 2.id, select: {1, 2})"),
        inFunction("run(1!)", "4! in \"tokens\" |> from(where: 4.id == ^1)"),
        inFunction("run", "{:m, 1!} |> assert_receive()\n1"),
    )

    fun testABitstringsSizeInAMacrosArgument() = assertRows(
        inTest("test \"a\", <<1!::8, 2!::binary-size(1)>> do\n  {1, 2}\nend"),
        inFunction("run", "given <<1!::8, 2!::binary-size(1)>> do\n  {1, 2}\nend"),
        inFunction("run", "assert_receive <<1!::8, 2!::binary-size(1)>>\n{1, 2}"),
    )

    fun testABitstringsSizeInAHeadAnFnAndAFor() = assertRows(
        inFunction("run(<<1!::8, 2!::binary-size(1)>>)", "{1, 2}"),
        inFunction("run", "fn <<1!::8, 2!::binary-size(1)>> -> {1, 2} end"),
        inFunction("run", "fn <<1!::8, (2!::binary-size(1))>> -> {1, 2} end"),
        inFunction("run(1!, 3!)", "for <<2!::binary-size(1) <- 3>>, do: 2"),
    )

    fun testAHeadWithADoKeyword() = assertRows(
        inModule("defmacro m(1!, do: 2!) do\n  quote do\n    unquote(1)\n    unquote(2)\n  end\nend"),
        inModule("defmacro m(1!, do: 2!) when is_binary(1) do\n  {1, 2}\nend"),
    )

    fun testVarBang() = assertRows(
        inFunction("run", "var!(1!) = 5\n1"),
        inFunction("run", "var!(1!) = 5\nvar!(1)"),
    )

    fun testANameReadByAMacroStaysTheOuterOne() = assertRows(
        inFunction("run(1!)", "my_if 1 do\n  1\nend\n1"),
        inFunction("run(1!, 2!)", "my_if 1 do\n  my_if 2 do\n    {1, 2}\n  end\nend"),
        inFunction("run(1!)", "my_if f(1) do\n  1\nend"),
        inFunction("run(1!)", "if 1 do\n  1\nend\n1"),
        inFunction("run", "1! = 5\nif 1 do\n  1\nend\n1"),
        inFunction("run(1!)", "unknown 1 do\n  1\nend"),
        inTest("test \"a\", 1! = %{user: _} do\n  1.user\nend"),
        inTest("for 1! <- [5] do\n  test \"a #{1}\" do\n    unquote(1)\n  end\nend"),
        inTest("for 1! <- [5] do\n  describe \"a #{1}\" do\n    test \"b\" do\n    end\n  end\nend"),
        inFunction("run(2!)", "assert {:ok, 1!} = 2\n1"),
        inFunction("run(1!)", "assert 1\n1"),
        inModule("defmacro m do\n  quote do\n    var!(1!) = 5\n    var!(1)\n  end\nend"),
        inModule("defmacro m do\n  quote do\n    var!(1!) = 5\n    1\n  end\nend"),
        inModule("import Macros\ndefmacro m(1!) do\n  quote do\n    my_if unquote(1) do\n      unquote(1)\n    end\n  end\nend"),
        inFunction("run(1!)", "y = var!(1)\n{y, 1}"),
        inFunction("run(1!)", "var!(1b!) = 1\n1b"),
        inFunction("run", "1! = [url: 5]\nvar!(1)[:url]"),
        inFunction("run(1!, 2! \\\\ 5)", "{1, 2}"),
        inFunction("run(rec(name: 1!))", "1"),
        inFunction("run(3!)", "<<1!::8, 2!::binary-size(1)>> = 3\n{1, 2}"),
        inFunction("run(3!, 1!)", "<<2!::binary-size(1)>> = 3\n{1, 2}"),
        inTest("use Brings\n\ntest \"a\" do\n  0\nend\n\ndef run, do: 0"),
    )

    fun testATypeInAMacrosArgumentIsNotBound() {
        val sources = listOf(
            inFunction("run", "given {1! :: 0!, _} do\n  1\nend"),
            inModule("import Macros\ngiven run(1! :: 0!) :: 0! do\n  1\nend"),
        )

        eachExpander(module, testRootDisposable) {
            for ((fileName, marked) in sources) {
                val variables = MarkedVariables(marked) { digit -> if (digit == '0') "typed" else "task" }
                assertEquals("", variables.mismatches(myFixture, fileName).joinToString("\n"))
            }
        }
    }

    fun testASpecialFormsNameIsNotBound() {
        for (name in listOf("__ENV__", "__DIR__", "__CALLER__", "__STACKTRACE__")) {
            for (body in listOf("given <caret>$name.line do\n  :ok\nend", "given $name.line do\n  <caret>$name\nend")) {
                val (fileName, source) = inModule("import Macros\n\n$body")

                eachExpander(module, testRootDisposable) {
                    myFixture.configureAfresh(fileName, source)

                    // `Kernel.SpecialForms` is where it is declared
                    val files = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destination?.containingFile?.name }
                    assertDoesntContain(files, fileName)
                }
            }
        }
    }

    /** Checks each of [sources], a file name and its marked text, with the expander off and on. */
    private fun assertRows(vararg sources: Pair<String, String>) {
        val mismatches = mutableListOf<String>()

        eachExpander(module, testRootDisposable) {
            sources.flatMapTo(mismatches) { (fileName, marked) -> MarkedVariables(marked, ::nameOf).mismatches(myFixture, fileName) }
        }

        assertEquals("", mismatches.joinToString("\n"))
    }

    private fun nameOf(digit: Char): String =
        when (digit) {
            '2' -> "user"
            '3' -> "rest"
            else -> "task"
        }

    private fun inModule(body: String): Pair<String, String> = "demo.ex" to "defmodule Demo do\n${body.prependIndent("  ")}\nend\n"

    private fun inTest(body: String): Pair<String, String> =
        "demo_test.exs" to "defmodule DemoTest do\n  use ExUnit.Case\n\n${body.prependIndent("  ")}\nend\n"

    private fun inFunction(head: String, body: String): Pair<String, String> = inModule(
        "import Macros\nimport Ecto.Query\nimport ExUnit.Assertions\n\ndef $head do\n${body.prependIndent("  ")}\nend"
    )

    private companion object {
        val MACROS = """
            defmodule Macros do
              defmacro my_if(condition, do: block), do: quote(do: if(unquote(condition), do: unquote(block)))
              defmacro given(pattern, do: block), do: quote(do: fn unquote(pattern) -> unquote(block) end)
            end
        """.trimIndent()

        val ECTO_QUERY = """
            defmodule Ecto.Query do
              defmacro from(expr, kw \\ []), do: {expr, kw}
              defmacro where(query, binding \\ [], expr), do: {query, binding, expr}
              defmacro select(query, binding \\ [], expr), do: {query, binding, expr}
              defmacro dynamic(binding \\ [], expr), do: {binding, expr}
            end
        """.trimIndent()

        val BRINGS = """
            defmodule Brings do
              defmacro __using__(_) do
                quote do
                  setup %{user: task} do
                    task
                  end
                end
              end
            end
        """.trimIndent()
    }
}
