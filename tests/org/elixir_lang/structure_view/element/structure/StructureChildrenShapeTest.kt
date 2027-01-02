package org.elixir_lang.structure_view.element.structure

import com.intellij.ide.structureView.StructureViewTreeElement
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.structure_view.Model
import org.elixir_lang.structure_view.allStructureViewElements

// Drives defstruct/defexception shapes through the structure view, none of which may throw.
class StructureChildrenShapeTest : LightTestCase() {
    private data class Shape(val label: String, val source: String)

    // Recurses because getChildren() is where the crash lives, not just the root's own children.
    private fun walk(element: StructureViewTreeElement) {
        for (child in element.children) {
            if (child is StructureViewTreeElement) {
                walk(child)
            }
        }
    }

    private fun failureFor(shape: Shape): String? =
        try {
            myFixture.configureByText("issue_2107_${shape.label}.ex", shape.source)
            walk(Model(myFixture.file as ElixirFile, null).root)
            null
        } catch (throwable: Throwable) {
            "${shape.label}: ${throwable.javaClass.name}: ${throwable.message} @ " +
                throwable.stackTrace.take(3).joinToString(" <- ") { "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
        }

    fun testFieldsInParenthesesAreTheFieldsWithoutThem() {
        for (fields in listOf("[:a, b: 1]", "[(:a), b: 1]", "[((:a)), b: 1]", "([:a, b: 1])", "(([(:a), b: (1)]))")) {
            myFixture.configureByText("fields.ex", "defmodule A do\n  defstruct $fields\nend\n")

            assertEquals(fields, listOf("defmodule A", "%A{}", "a: nil", "b: 1"), names().drop(1))
        }
    }

    /** Only one expression is seen through: `(a; b)` is two, each a child. */
    fun testDefinitionsInTheParenthesesOfADoKeywordAreTheModulesChildren() {
        for ((body, children) in listOf(
            "(def a, do: 1; def b, do: 2)" to listOf("a/0", "b/0"),
            "(def a, do: 1)" to listOf("a/0"),
            "((def a, do: 1))" to listOf("a/0"),
            "def(a, do: 1)" to listOf("a/0"),
        )) {
            myFixture.configureByText("one_line.ex", "defmodule A, do: $body\n")

            assertEquals(body, children, names().filter { it in listOf("a/0", "b/0") })
        }
    }

    fun testAFilesCallsInParenthesesAreItsChildren() {
        for (call in listOf("defmodule A do\nend", "defimpl P, for: A do\nend", "defprotocol P do\nend", "quote do\nend", "some_macro do\nend")) {
            val children = listOf(call, "($call)", "(($call))").map { source ->
                myFixture.configureByText("file.ex", "$source\n")

                names().drop(1)
            }

            assertTrue(call, children.first().isNotEmpty())
            assertEquals(call, List(3) { children.first() }, children)
        }
    }

    fun testAnOperatorMacrosHeadIsReadThroughParenthesesAndItsGuard() {
        for (head in listOf("@expr", "(@expr)", "((@expr))", "@expr when is_atom(expr)", "@(expr) when is_atom(expr)", "(@expr) when is_atom(expr)")) {
            myFixture.configureByText("operator.ex", "defmodule A do\n  defmacro $head do\n    expr\n  end\nend\n")

            assertTrue(head, "@/1" in names())
        }
    }

    fun testAnUnquotedNameInParenthesesIsTheName() {
        for ((specified, defined) in listOf("name" to "name", "(name)" to "name", "name" to "(name)", "((name))" to "(name)")) {
            myFixture.configureByText("unquoted.ex", "defmodule A do\n  @spec unquote($specified)() :: term\n  def unquote($defined)(), do: 1\nend\n")

            assertEquals("$specified, $defined", listOf("unquote(name)/0"), names().filter { it?.endsWith("/0") == true })
        }
    }

    private fun names(): List<String?> =
        allStructureViewElements(myFixture.file as ElixirFile).map { it.presentation.presentableText }

    fun testStructureAndExceptionShapesDoNotThrowOutOfTheTreeWalk() {
        val shapes = listOf(
            // defstruct - the shape Structure was written for, as a control.
            Shape("defstruct_list", "defmodule A do\n  defstruct [:a, :b]\nend\n"),
            Shape("defstruct_keywords", "defmodule A do\n  defstruct a: 1, b: 2\nend\n"),
            Shape("defstruct_no_parens_single", "defmodule A do\n  defstruct :a\nend\n"),
            Shape("defstruct_parens", "defmodule A do\n  defstruct([:a])\nend\n"),
            Shape("defstruct_empty_list", "defmodule A do\n  defstruct []\nend\n"),
            Shape("defstruct_qualified", "defmodule A do\n  Kernel.defstruct([:a])\nend\n"),
            // defexception - the path that hands a non-defstruct call to Structure.
            Shape("defexception_list", "defmodule A do\n  defexception [:message]\nend\n"),
            Shape("defexception_keywords", "defmodule A do\n  defexception message: \"boom\"\nend\n"),
            Shape("defexception_parens", "defmodule A do\n  defexception([:message])\nend\n"),
            Shape("defexception_empty_list", "defmodule A do\n  defexception []\nend\n"),
            Shape("defexception_qualified", "defmodule A do\n  Kernel.defexception([:message])\nend\n"),
            // do-block forms, where resolvedFinalArity and finalArguments are most likely to diverge.
            Shape("defexception_do_block", "defmodule A do\n  defexception do\n    :ok\n  end\nend\n"),
            Shape("defstruct_do_block", "defmodule A do\n  defstruct do\n    :ok\n  end\nend\n"),
            Shape(
                "defexception_list_and_do_block",
                "defmodule A do\n  defexception [:message] do\n    :ok\n  end\nend\n",
            ),
            // Incomplete source, which the structure view sees while it is being typed.
            Shape("defexception_bare", "defmodule A do\n  defexception\nend\n"),
            Shape("defstruct_bare", "defmodule A do\n  defstruct\nend\n"),
        )

        val failures = shapes.mapNotNull { shape -> failureFor(shape) }

        assertEquals(
            "structure view tree walk threw for:\n" + failures.joinToString("\n"),
            emptyList<String>(),
            failures,
        )
    }
}
