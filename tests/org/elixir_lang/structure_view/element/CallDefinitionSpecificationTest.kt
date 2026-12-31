package org.elixir_lang.structure_view.element

import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.moduleAttributeName
import org.elixir_lang.structure_view.Model
import java.io.File

/**
 * A `@spec` head the parser resolves to no function name must not crash the structure view.
 *
 * `@spec foo.() :: term` and `@spec bar not in baz :: term` are the shapes an editor sees mid-edit;
 * both parse to a [org.elixir_lang.psi.call.Call] whose `functionNameElement()` is a hard-coded
 * `null`, which `typeNameArity` used to force-unwrap.
 */
class CallDefinitionSpecificationTest : PlatformTestCase() {
    private fun specAttributes(): List<AtUnqualifiedNoParenthesesCall<*>> =
        PsiTreeUtil
            .findChildrenOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)
            .filter { moduleAttributeName(it) == "@spec" }

    private fun walk(element: StructureViewTreeElement) {
        for (child in element.children) {
            if (child is StructureViewTreeElement) {
                walk(child)
            }
        }
    }

    private fun walkStructureView() = walk(Model(myFixture.file as ElixirFile, null).root)

    fun testHeadWithoutFunctionNameHasNoNameArity() {
        myFixture.configureByText(
            "spec_head_without_function_name.ex",
            "defmodule A do\n" +
                "  @spec foo.() :: term\n" +
                "  @spec bar not in baz :: term\n" +
                "  def foo, do: :ok\n" +
                "end\n"
        )

        val nameArities = specAttributes().map { CallDefinitionSpecification.moduleAttributeNameArity(it) }

        assertEquals(2, nameArities.size)
        assertEquals(listOf(null, null), nameArities)
    }

    fun testHeadWithFunctionNameStillHasNameArity() {
        myFixture.configureByText(
            "spec_head_with_function_name.ex",
            "defmodule A do\n" +
                "  @spec ok(term) :: term\n" +
                "  def ok(x), do: x\n" +
                "end\n"
        )

        val nameArity = specAttributes().single().let { CallDefinitionSpecification.moduleAttributeNameArity(it) }

        assertEquals(org.elixir_lang.NameArity("ok", 1), nameArity)
    }

    /** Elixir reads a head in parentheses as the head alone. */
    fun testAHeadInParenthesesNamesItsFunction() {
        val heads = mapOf("(foo(a))" to "foo/1", "(+value)" to "+/1", "(a + b)" to "+/2", "((foo(a)))" to "foo/1")
        val specs = heads.flatMap { (head, function) ->
            listOf("$head :: b", "$head :: b when b: term", "($head :: b) when b: term", "$head when b: term", "$head = b", head)
                .map { it to function }
        }

        assertEquals(specs.joinToString("\n"), specs.map { (spec, _) -> spec to nameArity(spec) }.joinToString("\n"))
    }

    /** The decompiler writes a unary operator's head in parentheses. */
    fun testADecompiledUnaryOperatorsSpecsNameIt() {
        myFixture.configureByText("Elixir.Kernel.ex", File("testData/org/elixir_lang/beam/decompiler/OTP20/Elixir.Kernel.ex").readText())
        val specs = specAttributes().filter { it.text.startsWith("@spec (") }

        assertEquals(listOf("+/1", "-/1", "-/1", "-/1", "-/1"), specs.map(::nameArity))
    }

    private fun nameArity(spec: String): String? {
        myFixture.configureByText("parenthesized_head.ex", "defmodule A do\n  @spec $spec\nend\n")

        return nameArity(specAttributes().single())
    }

    private fun nameArity(spec: AtUnqualifiedNoParenthesesCall<*>): String? =
        CallDefinitionSpecification.moduleAttributeNameArity(spec)?.let { "${it.name}/${it.arity}" }

    fun testStructureViewDoesNotThrowOnHeadWithoutFunctionName() {
        myFixture.configureByText(
            "structure_view_spec_head.ex",
            "defmodule A do\n" +
                "  @spec foo.() :: term\n" +
                "  @spec bar not in baz :: term\n" +
                "  @spec baz.() :: term when term: any\n" +
                "  def foo, do: :ok\n" +
                "end\n"
        )

        walkStructureView()
    }

    /** A spec is listed with the clauses of the function its head names, by the atom both quote to. */
    fun testSpecIsListedWithTheClausesItSpecifies() {
        myFixture.configureByText(
            "spec_decomposed.ex",
            "defmodule A do\n  @spec snoc\u0301(integer) :: integer\n  def snoc\u0301(x), do: x\nend\n"
        )
        val module = Model(myFixture.file as ElixirFile, null).root.children.single()

        assertEquals(
            listOf("sno\u0107/1"),
            module.children.filterIsInstance<CallDefinition>().map { it.presentation.presentableText },
        )
    }

    /** A `@spec` is listed with the function its head names while its `::` isn't typed yet. */
    fun testAnUnfinishedSpecIsListedWithTheClausesItSpecifies() {
        myFixture.configureByText(
            "unfinished_spec.ex",
            "defmodule A do\n  @spec f(integer)\n  def f(x), do: x\nend\n"
        )
        val module = Model(myFixture.file as ElixirFile, null).root.children.single()
        val function = module.children.filterIsInstance<CallDefinition>().single()

        assertEquals("f/1", function.presentation.presentableText)
        assertEquals(
            listOf("f(integer)"),
            function.children.filterIsInstance<CallDefinitionSpecification>().map { it.presentation.presentableText },
        )
    }

    /** A `when` leaves the `@spec` naming the function its head does, before its `::` is typed too. */
    fun testAnUnfinishedSpecWithAWhenIsListedWithTheFunctionItNamesOnly() {
        myFixture.configureByText(
            "unfinished_spec.ex",
            "defmodule A do\n  @spec f(a) when a: term\n  def f(x), do: x\n  def g(x), do: x\nend\n"
        )
        val module = Model(myFixture.file as ElixirFile, null).root.children.single()

        assertEquals(
            mapOf("f/1" to 1, "g/1" to 0),
            module.children.filterIsInstance<CallDefinition>().associate { function ->
                function.presentation.presentableText to function.children.count { it is CallDefinitionSpecification }
            },
        )
    }

    /** `@spec unquote(spec)` computes its `::` too, so it names no function to list it under. */
    fun testAWhollyComputedSpecIsListedUnderNoFunction() {
        myFixture.configureByText(
            "computed_spec.ex",
            "defmodule A do\n  @spec unquote(spec)\n  def f(x), do: x\nend\n"
        )
        val module = Model(myFixture.file as ElixirFile, null).root.children.single()

        assertEquals(
            listOf("f/1"),
            module.children.filterIsInstance<CallDefinition>().map { it.presentation.presentableText },
        )
    }
}
