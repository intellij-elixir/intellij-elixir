package org.elixir_lang.model.psi

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.structure_view.element.CallDefinition

/**
 * Elixir drops the parentheses round one expression as it parses, so each form is read the same with no, one and two
 * pairs of them, with Run the expander off and on.
 */
class ParenthesizedExpressionTest : PlatformTestCase() {
    fun testAnAliasBeforeACall() = assertReached("$LONG_NAME\ndefmodule Uses do\n  alias Long.Name, as: L\n\n  USES\nend\n", *calls("L"))

    fun testAWholeModuleNameBeforeACall() = assertReached("$LONG_NAME\ndefmodule Uses do\n  USES\nend\n", *calls("Long.Name"))

    fun testTheModuleItselfBeforeACall() = assertReached("defmodule Uses do\n  def «=f»(), do: 1\n\n  USES\nend\n", *calls("__MODULE__"))

    fun testAnUnquotedAliasBeforeACall() = assertReached(quoted("alias Long.Name, as: L", LONG_NAME), *unquotedCalls("L"))

    fun testAnUnquotedModuleItselfBeforeACall() =
        assertReached(quoted("def «=f»(), do: 1", ""), *unquotedCalls("__MODULE__"))

    fun testTheFirstAliasOfALongerName() =
        assertReached("$LONG_NAME\ndefmodule Uses do\n  USES\nend\n", *pairs("Long").map { "$it.Name.«f»()" }.toTypedArray())

    fun testAMemberOfAMultipleAlias() {
        for (member in pairs("A")) {
            assertReached(
                "defmodule Foo.A do\n  def «=f»(), do: 1\nend\n\ndefmodule Uses do\n  alias Foo.{$member, B}\n\n  USES\nend\n",
                "A.«f»()",
            )
        }
    }

    fun testAMemberOfAMultipleAliasGoesToItsModule() {
        for (member in listOf("<caret>Abc", "(<caret>Abc)", "((<caret>Abc))")) {
            val written = member.replace("<caret>", "")

            myFixture.assertGoesTo(
                listOf("defmodule Foo.Abc do"),
                "defmodule Foo.Abc do\nend\n\ndefmodule Uses do\n  alias Foo.{$written, B}\nend\n",
                "{$member",
            )
        }
    }

    fun testAModuleAProtocolIsImplementedFor() {
        for (list in listOf("[<caret>Abc, B]", "[(<caret>Abc), B]", "[((<caret>Abc)), B]", "([<caret>Abc, B])", "(<caret>Abc)")) {
            myFixture.assertGoesTo(
                listOf("defmodule Foo.Abc do"),
                "defmodule Foo.Abc do\nend\n\ndefprotocol P do\nend\n\ndefmodule Uses do\n  alias Foo.Abc\n\n" +
                    "  defimpl P, for: ${list.replace("<caret>", "")} do\n  end\nend\n",
                "for: $list",
            )
        }
    }

    fun testAModulesName() {
        for (name in pairs("Foo")) {
            assertReached("defmodule $name do\n  def «=f»(), do: 1\nend\n\ndefmodule Uses do\n  USES\nend\n", "Foo.«f»()")
        }
    }

    fun testACapture() = assertReached(
        ONE_ARGUMENT,
        "&((«f»/1))",
        "&«f»/(1)",
        "&«f»/((1))",
        "&(__MODULE__).«f»/1",
        "&((__MODULE__).«f»/1)",
    )

    fun testACapturedNameIsNoCallWithoutArguments() = assertReached(
        ONE_ARGUMENT.replace("USES", "def f(), do: 0\n\n  USES"),
        *pairs("«f»").flatMap { listOf("&$it/1", "&($it/1)") }.toTypedArray(),
    )

    fun testApply() = assertReached(
        ONE_ARGUMENT,
        "apply(Uses, :«f», [1])",
        "apply((Uses), :«f», [1])",
        "apply(Uses, (:«f»), [1])",
        "apply(Uses, ((:«f»)), [1])",
        "apply(Uses, :«f», ([1]))",
        "apply(((Uses)), ((:«f»)), (([1])))",
    )

    fun testAModuleFunctionArityTuple() = assertReached(
        ONE_ARGUMENT,
        "{Uses, :«f», 1}",
        "{(Uses), :«f», 1}",
        "{Uses, (:«f»), 1}",
        "{Uses, :«f», (1)}",
        "{((Uses)), ((:«f»)), ((1))}",
    )

    fun testADefaultArgument() {
        for (parameter in pairs("a \\\\ 1")) {
            assertReached("defmodule Uses do\n  def «=f»($parameter), do: a\n\n  USES\nend\n", "«f»()", "«f»(2)", "Uses.«f»()")
        }
    }

    /** As `Kernel` writes `defmacro @expr` (Elixir v1.20.4 `kernel.ex:3711`). */
    fun testAnOperatorMacrosParameter() {
        for (parameter in pairs("expr")) {
            myFixture.assertGoesTo(
                listOf("defmacro @$parameter when is_atom(expr) do"),
                "defmodule Uses do\n  @expr 1\n\n  defmacro @$parameter when is_atom(expr) do\n    [expr]\n  end\nend\n",
                "is_atom(<caret>expr)",
                "[<caret>expr]",
            )
        }
    }

    fun testADefinitionsUnquotedAtom() {
        for (name in pairs(":«=f»")) {
            assertReached("defmodule Uses do\n  def unquote($name)(), do: 1\n\n  USES\nend\n", "«f»()", "Uses.«f»()")
        }
    }

    fun testADelegationsHead() {
        for (head in pairs("f(a)")) {
            myFixture.assertGoesTo(
                listOf("def f(a), do: a"),
                "defmodule Target do\n  def f(a), do: a\nend\n\ndefmodule Uses do\n  defdelegate $head, to: (Target)\n\n" +
                    "  def run, do: f(1)\nend\n\ndefmodule Other do\n  def run, do: Uses.f(1)\nend\n",
                "run, do: <caret>f(",
                "Uses.<caret>f(",
            )
        }
    }

    fun testADefinitionAsAStatement() {
        for (definition in pairs("def «=f»(), do: 1")) {
            val source = "defmodule Uses do\n  $definition\n\n  USES\nend\n"

            assertReached(source, "«f»()", "Uses.«f»()")
            assertEquals(definition, listOf("f/0", "use0/1"), definitionsInTheStructureView(source.replace("USES", "def use0(v), do: v")))
        }
    }

    fun testADefinitionAsAOneLineModulesBody() {
        for (definition in pairs("def(«=f»(), do: 1)") + "(def «=f»(), do: 1)") {
            val source = "defmodule One, do: $definition\n\ndefmodule Uses do\n  USES\nend\n"

            assertReached(source, "One.«f»()")
            assertEquals(definition, listOf("f/0"), definitionsInTheStructureView(source.substringBefore("\n")))
        }
    }

    fun testRenameKeepsTheParenthesesOfADefinitionsUnquotedAtom() {
        for (name in pairs(":«f»")) {
            myFixture.assertRenames(MarkedSource("defmodule Uses do\n  def unquote($name)(), do: 1\n\n  def run, do: «f»()\nend\n"))
        }
    }

    fun testRenameKeepsTheParenthesesOfTheFirstAliasOfALongerName() {
        for (first in pairs("Long")) {
            myFixture.assertRenames(MarkedSource("${LONG_NAME.replace("=", "")}\ndefmodule Uses do\n  def run, do: $first.Name.«f»()\nend\n"))
        }
    }

    /**
     * From the `«f»` of each of [forms], the body of a function at `USES` in [source], Go To Declaration goes to the line
     * of the `«=f»`, and the usage view lists each of them.
     */
    private fun assertReached(source: String, vararg forms: String) {
        val functions = forms.mapIndexed { index, form -> "def use$index(v), do: $form" }
        val marked = MarkedSource(source.replace("USES", functions.joinToString("\n  ")))
        val declaration = MarkedSource(source.lines().single { "«=f»" in it }).text.trim()

        myFixture.assertGoesTo(
            listOf(declaration),
            marked.text,
            *functions.map { it.substringBefore("»").replace("«", "<caret>") }.toTypedArray()
        )
        myFixture.assertUsageView(marked)
    }

    private fun definitionsInTheStructureView(marked: String): List<String> {
        myFixture.configureByText("marked.ex", MarkedSource(marked).text)

        return myFixture.structureViewElements().filterIsInstance<CallDefinition>().map(CallDefinition::getName)
    }

    private companion object {
        const val LONG_NAME = "defmodule Long.Name do\n  def «=f»(), do: 1\nend\n"
        const val ONE_ARGUMENT = "defmodule Uses do\n  def «=f»(a), do: a\n\n  USES\nend\n"

        fun pairs(expression: String): List<String> = listOf(expression, "($expression)", "(($expression))")

        fun calls(module: String): Array<String> = pairs(module).map { "$it.«f»()" }.toTypedArray()

        fun unquotedCalls(module: String): Array<String> = pairs(module).map { "unquote($it).«f»()" }.toTypedArray()

        /** The functions at `USES` in the `quote` of a macro of a module with [line], after [modules], that another module calls. */
        fun quoted(line: String, modules: String): String =
            "$modules\ndefmodule Uses do\n  $line\n\n  defmacro m do\n    quote do\n      USES\n    end\n  end\nend\n\n" +
                "defmodule Caller do\n  require Uses\n  Uses.m()\nend\n"
    }
}
