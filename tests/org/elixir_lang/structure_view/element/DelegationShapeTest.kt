package org.elixir_lang.structure_view.element

import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.Delegation.Companion.heads
import org.elixir_lang.structure_view.structureViewElements
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil

// If Delegation.is accepts a call, reading its head list must not throw - heads()
// is also on the variable-resolution path, not just the structure view.
class DelegationShapeTest : LightTestCase() {
    private data class Shape(val label: String, val source: String)

    private fun failureFor(shape: Shape): String? {
        myFixture.configureByText("delegation_${shape.label}.ex", shape.source)

        return PsiTreeUtil
            .findChildrenOfType(myFixture.file as ElixirFile, Call::class.java)
            .filter { call -> Delegation.`is`(call) }
            .firstNotNullOfOrNull { call ->
                try {
                    heads(call)
                    null
                } catch (throwable: Throwable) {
                    "${shape.label}: ${throwable.javaClass.name}: ${throwable.message} @ " +
                        throwable.stackTrace.take(2).joinToString(" <- ") {
                            "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})"
                        }
                }
            }
    }

    fun testAcceptedDelegationShapesReadTheirHeadListWithoutThrowing() {
        val shapes = listOf(
            // The ordinary forms, as controls.
            Shape("to", "defmodule A do\n  defdelegate foo(a), to: B\nend\n"),
            Shape("to_as", "defmodule A do\n  defdelegate foo(a), to: B, as: :bar\nend\n"),
            Shape("list", "defmodule A do\n  defdelegate [foo(a), bar(b)], to: B\nend\n"),
            // A do block and a pipe each raise the resolved arity without writing an argument, so these
            // are the shapes where the gate's count and the body's count come apart.
            Shape("do_block", "defmodule A do\n  defdelegate foo(a) do\n    :ok\n  end\nend\n"),
            Shape("piped", "defmodule A do\n  x |> defdelegate(foo(a))\nend\n"),
            Shape("piped_do_block", "defmodule A do\n  x |> defdelegate do\n    :ok\n  end\nend\n"),
            Shape("bare_do_block", "defmodule A do\n  defdelegate do\n    :ok\n  end\nend\n"),
        )

        val failures = shapes.mapNotNull { shape -> failureFor(shape) }

        assertEquals(
            "reading the head list threw for:\n" + failures.joinToString("\n"),
            emptyList<String>(),
            failures,
        )
    }

    fun testHeadsInParenthesesAreTheHeadsWithoutThem() {
        for (written in listOf("foo(a)", "(foo(a))", "((foo(a)))", "[foo(a)]", "[(foo(a))]", "([foo(a)])", "([((foo(a)))])")) {
            myFixture.configureByText("heads.ex", "defmodule A do\n  defdelegate $written, to: B\nend\n")

            val delegation = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { Delegation.`is`(it) }

            assertEquals(written, listOf("foo(a)"), heads(delegation).map { it.text })
        }
    }

    fun testWhatADelegationsHeadTakesIsItsParameter() {
        for (written in listOf("foo(a, b)", "a + b", "(a + b)", "[a + b]")) {
            myFixture.configureByText("parameters.ex", "defmodule A do\n  defdelegate $written, to: B\nend\n")

            val resolved = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java)
                .filter { it.text in listOf("a", "b") }
                .map { call -> (call.reference as PsiPolyVariantReference).multiResolve(false).map { it.element === call } }

            assertEquals(written, listOf(listOf(true), listOf(true)), resolved)
        }
    }

    /** `append_first: :true` and `:"true"` are `append_first: true`: the atom is the same. */
    fun testAppendFirstIsReadFromTheAtomItQuotesTo() {
        val expected = listOf(
            "true" to true,
            ":true" to true,
            ":\"true\"" to true,
            ":\"tru\\x65\"" to true,
            "false" to false,
            ":false" to false,
            ":\"false\"" to false,
            "nil" to false,
        )

        val actual = expected.map { (value, _) ->
            myFixture.configureByText("append_first.ex", "defmodule A do\n  defdelegate foo(a), to: B, append_first: $value\nend\n")

            value to structureViewElements<Delegation>(myFixture.file as ElixirFile).single().appendFirst()
        }

        assertEquals(expected, actual)
    }
}
