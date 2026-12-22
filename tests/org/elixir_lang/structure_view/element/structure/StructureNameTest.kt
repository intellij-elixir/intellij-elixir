package org.elixir_lang.structure_view.element.structure

import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.CallDefinition
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.structureViewElements
import org.elixir_lang.structure_view.element.Exception as ExceptionElement
import java.util.concurrent.Callable

/**
 * A struct is named after the `defmodule` it is compiled onto, so the label must not vary with the
 * file name or with what the enclosing node happens to present.
 */
class StructureNameTest : PlatformTestCase() {
    private fun structure(code: String): StructureViewTreeElement {
        myFixture.configureByText("a_file_whose_name_has_dots.ex", code)

        val found = structureViewElements<Structure>(myFixture.file as ElixirFile)
        assertEquals("the fixture must build exactly one struct node", 1, found.size)

        return found.single()
    }

    fun testUnqualifiedModule() {
        val presentation = structure("defmodule Foo do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%Foo{}", presentation.presentableText)
        assertNull("an unqualified module leaves the struct with no qualifier", presentation.locationString)
    }

    fun testQualifiedModule() {
        val presentation = structure("defmodule Foo.Bar do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Foo", presentation.locationString)
    }

    /** The name comes from the module, not from the `def` the `defstruct` is written in. */
    fun testInsideACallDefinition() {
        val presentation =
            structure("defmodule Foo do\n  def f do\n    defmodule Inner do\n      defstruct [:a]\n    end\n  end\nend\n")
                .presentation

        assertEquals("%Inner{}", presentation.presentableText)
        assertEquals("Foo", presentation.locationString)
    }

    /** A lexically nested `defmodule` defines `Foo.Bar`, so it must read as `defmodule Foo.Bar` does. */
    fun testLexicallyNestedModule() {
        val nested = structure("defmodule Foo do\n  defmodule Bar do\n    defstruct [:a]\n  end\nend\n").presentation
        val dotted = structure("defmodule Foo.Bar do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%Bar{}", nested.presentableText)
        assertEquals("Foo", nested.locationString)
        assertEquals(dotted.presentableText, nested.presentableText)
        assertEquals(dotted.locationString, nested.locationString)
    }

    /** `defexception` named itself the same broken way, and shares the fix. */
    fun testAnExceptionIsNamedAfterItsModule() {
        myFixture.configureByText(
            "a_file_whose_name_has_dots.ex",
            "defmodule Foo.Bar do\n  defexception [:message]\nend\n"
        )

        val found = structureViewElements<ExceptionElement>(myFixture.file as ElixirFile)
        assertEquals("the fixture must build exactly one exception node", 1, found.size)

        assertEquals("Bar", found.single().presentation.presentableText)
        assertEquals("Foo", found.single().presentation.locationString)
    }

    /** `Module.is` accepts a parenthesised `defmodule`, so the tree builds a node and the struct in it
     *  must be named rather than falling back. */
    fun testParenthesisedModule() {
        val presentation = structure("defmodule(Foo) do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%Foo{}", presentation.presentableText)
    }

    /** `for:` a list compiles to one module per entry, but the tree builds one node for all of them. */
    fun testInsideAnImplementationForAList() {
        val presentation = structure("defimpl Enumerable, for: [A, B] do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%[A, B]{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    /** The list is assembled from the `for:` aliases, not read off the source, so a `.` in an entry
     *  is not mistaken for the qualifier separator and newlines cannot reach the label. */
    fun testInsideAnImplementationForAnAwkwardList() {
        val dotted = structure("defimpl Enumerable, for: [A.B, C] do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%[A.B, C]{}", dotted.presentableText)
        assertEquals("Enumerable", dotted.locationString)

        val multiline = structure(
            "defimpl Enumerable,\n  for: [\n    A,\n    B\n  ] do\n  defstruct [:a]\nend\n"
        ).presentation

        assertEquals("%[A, B]{}", multiline.presentableText)
    }

    /** `defprotocol` defines a module too, so the walk must stop at it rather than climb past. */
    fun testInsideAProtocol() {
        val presentation = structure("defmodule Foo do\n  defprotocol Bar do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Foo", presentation.locationString)
    }

    /** `for: :foo` compiles onto `:"Elixir.Enumerable.foo"`, an atom with no qualifier to split off. */
    fun testInsideAnImplementationForAnAtom() {
        val presentation = structure("defimpl Enumerable, for: :foo do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%:\"Elixir.Enumerable.foo\"{}", presentation.presentableText)
        assertNull(presentation.locationString)
    }

    fun testAModuleInsideAnImplementationForAnAtom() {
        val presentation =
            structure("defimpl Enumerable, for: :foo do\n  defmodule Inner do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%:\"Elixir.Enumerable.foo.Inner\"{}", presentation.presentableText)
        assertNull(presentation.locationString)
    }

    fun testAModuleInsideAnAtomNamedModule() {
        val presentation = structure("defmodule :bar do\n  defmodule Inner do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%:\"Elixir.bar.Inner\"{}", presentation.presentableText)
        assertNull(presentation.locationString)
    }

    /** A name that is no atom or alias, known only when the code runs, is shown as written. */
    fun testAnUnquotedModuleName() {
        val presentation =
            structure("defmodule unquote(name) do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%unquote(name){}", presentation.presentableText)
        assertNull(presentation.locationString)
    }

    /** An empty `for:` list is still a list, not a missing `for:`. */
    fun testInsideAnImplementationForAnEmptyList() {
        val presentation = structure("defimpl Enumerable, for: [] do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%[]{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    /** A qualified outer module exercises the rejoin the nested walk does before re-splitting. */
    fun testANestedModuleUnderAQualifiedOuterModule() {
        val presentation = structure("defmodule Foo.Bar do\n  defmodule Baz do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Baz{}", presentation.presentableText)
        assertEquals("Foo.Bar", presentation.locationString)
    }

    /** The walk out of a nested module must not lose the list implementation above it. */
    fun testAModuleInsideAnImplementationForAList() {
        val presentation = structure("defimpl Enumerable, for: [A, B] do\n  defmodule Inner do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Inner{}", presentation.presentableText)
        assertEquals("Enumerable.[A, B]", presentation.locationString)
    }

    /** `defimpl P` with no `for:` means the module it is written in, so the module is `P.That`. */
    fun testInsideAnImplementationWithoutAFor() {
        val presentation = structure("defmodule Foo do\n  defimpl Enumerable do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Foo{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    /** The nearest modular wins: a `defmodule` inside a `defimpl` is not overridden by it. */
    fun testAModuleInsideAnImplementation() {
        val presentation = structure("defimpl Enumerable, for: Bar do\n  defmodule Baz do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Baz{}", presentation.presentableText)
        assertEquals("Enumerable.Bar", presentation.locationString)
    }

    /** A parenthesised `defmodule` nested in a plain one must still be qualified by it. */
    fun testParenthesisedModuleNestedInAPlainOne() {
        val presentation = structure("defmodule Foo do\n  defmodule(Bar) do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Foo", presentation.locationString)
    }

    fun testParenthesisedModuleNestedInAParenthesisedOne() {
        val presentation = structure("defmodule(Foo) do\n  defmodule(Bar) do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Foo", presentation.locationString)
    }

    /** `defimpl Proto, for: For` compiles onto `Proto.For`, not onto the module around it. */
    fun testInsideAnImplementation() {
        val presentation =
            structure("defmodule Foo do\n  defimpl Enumerable, for: Bar do\n    defstruct [:a]\n  end\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    /** An alias names the protocol, so the struct is in the module Elixir compiles, `X.Enumerable.Bar`. */
    fun testInsideAnImplementationOfAnAliasedProtocol() {
        val presentation = structure("alias X.Enumerable\n\ndefimpl Enumerable, for: Bar do\n  defstruct [:a]\nend\n").presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("X.Enumerable", presentation.locationString)
    }

    /** `for: __MODULE__` is the module the `defimpl` is written in, as an omitted `for:` is. */
    fun testInsideAnImplementationForModule() {
        val presentation =
            structure("defmodule Foo do\n  defimpl Enumerable, for: __MODULE__ do\n    defstruct [:a]\n  end\nend\n")
                .presentation

        assertEquals("%Foo{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    fun testInsideAnImplementationWithoutAForInAModuleOfModuleAlias() {
        val presentation = structure(
            "defmodule Foo do\n  defmodule __MODULE__.Bar do\n    defimpl Enumerable do\n      defstruct [:a]\n    end\n  end\nend\n"
        ).presentation

        assertEquals("%Bar{}", presentation.presentableText)
        assertEquals("Enumerable.Foo", presentation.locationString)
    }

    /** Inside a `quote`, the module is the one the quote is injected into, which is not known here. */
    fun testInsideAnImplementationWithoutAForInAQuote() {
        val presentation = structure(
            "defmodule Foo do\n  defmacro m do\n    quote do\n      defimpl Enumerable do\n        defstruct [:a]\n      end\n    end\n  end\nend\n"
        ).presentation

        assertEquals("%?{}", presentation.presentableText)
        assertEquals("Enumerable", presentation.locationString)
    }

    /** A name known only when the code runs is shown as written, as `Base`'s `defp unquote(name)(byte)` in a `for`
     *  (Elixir v1.20.4 `base.ex:438-443`). */
    fun testAnUnquotedFunctionName() {
        assertEquals(
            listOf("unquote(name)/1"),
            callDefinitionNames(UNQUOTED_NAME_IN_A_FOR)
        )
    }

    /**
     * A computed `@spec` is listed with the function it specifies, as bandit 1.15.0's `@spec unquote(name)()` over
     * `def unquote(name)()` in a `for` (`lib/bandit/http2/errors.ex:41-46`).
     */
    fun testAnUnquotedFunctionNamesSpecificationIsListedWithIt() {
        myFixture.configureByText("errors.ex", UNQUOTED_SPECIFICATION_IN_A_FOR)

        val callDefinitions = structureViewElements<CallDefinition>(myFixture.file as ElixirFile)

        assertEquals(listOf("unquote(name)/0", "to_reason/1"), callDefinitions.map { it.name })
        assertTrue(
            "the `@spec` is not among `unquote(name)/0`'s children",
            callDefinitions.first().children.any { it is CallDefinitionSpecification }
        )
    }

    /**
     * A stepped range's `@spec` is listed with the `..//`/3 it specifies. A `def`, as the tree lists a spec with functions
     * only, and never with a `defmacro` such as Kernel's.
     */
    fun testASteppedRangeSpecificationIsListedWithItsFunction() {
        myFixture.configureByText(
            "steps.ex",
            "defmodule Steps do\n  @spec first..last//step :: Range.t()\n  def first..last//step do\n    {first, last, step}\n  end\nend\n"
        )

        val callDefinitions = structureViewElements<CallDefinition>(myFixture.file as ElixirFile)

        assertEquals(listOf("..///3"), callDefinitions.map { it.name })
        assertTrue(
            "the `@spec` is not among `..///3`'s children",
            callDefinitions.single().children.any { it is CallDefinitionSpecification }
        )
    }

    /** As `ExUnit.Case.test/1`'s `def unquote(name)(_)` in a quote (Elixir v1.20.4 `ex_unit/case.ex:508`). */
    fun testAnUnquotedFunctionNameInAQuote() {
        assertEquals(
            listOf("test/1", "unquote(name)/1"),
            callDefinitionNames("defmodule Case do\n  defmacro test(message) do\n    quote bind_quoted: binding() do\n      name = register_test(message)\n      def unquote(name)(_), do: flunk(\"Not implemented\")\n    end\n  end\nend\n")
        )
    }

    /** As `Bitwise`'s `def unquote(:"~~~")(expr)` (Elixir v1.20.4 `bitwise.ex:69`). */
    fun testAnUnquotedAtomFunctionName() {
        assertEquals(
            listOf("~~~/1"),
            callDefinitionNames("defmodule Bitwise do\n  def unquote(:\"~~~\")(expr), do: expr\nend\n")
        )
    }

    /** The clause's own presentation, as Find Usages and the navigation popups show it, is as written too. */
    fun testAnUnquotedFunctionNameClausePresentation() {
        myFixture.configureByText("unquoted.ex", UNQUOTED_NAME_IN_A_FOR)

        val presentation = ReadAction.nonBlocking(Callable {
            val clause = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).first { it.text.startsWith("defp") }

            (clause as NavigationItem).presentation!!.let { it.presentableText to it.locationString }
        }).executeSynchronously()

        assertEquals("unquote(name)(byte)" to "/src/unquoted.ex defmodule Base", presentation)
    }

    private fun callDefinitionNames(code: String): List<String> {
        myFixture.configureByText("unquoted.ex", code)

        return structureViewElements<CallDefinition>(myFixture.file as ElixirFile).map { it.name }
    }
}

/** `Base`'s `defp unquote(name)(byte)` in a `for` (Elixir v1.20.4 `base.ex:438-443`). */
private const val UNQUOTED_NAME_IN_A_FOR =
    "defmodule Base do\n  for base <- [:upper, :lower] do\n    name = :\"encode16#{base}\"\n    defp unquote(name)(byte), do: byte\n  end\nend\n"

/** bandit 1.15.0's `lib/bandit/http2/errors.ex:41-46`. */
private const val UNQUOTED_SPECIFICATION_IN_A_FOR =
    "defmodule Bandit.HTTP2.Errors do\n  for {name, value} <- Enum.sort(error_codes) do\n" +
        "    @spec unquote(name)() :: unquote(Macro.var(name, Elixir)) :: unquote(value)\n" +
        "    def unquote(name)(), do: unquote(value)\n\n" +
        "    def to_reason(unquote(value)), do: unquote(name)\n  end\nend\n"
