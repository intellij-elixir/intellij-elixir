package org.elixir_lang.beam.decompiler

import org.elixir_lang.beam.Decompiler
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.intellij_elixir.Quoter
import kotlin.time.Duration.Companion.seconds

/** A decompiled function's body is the expression it was compiled from, not another its text could be read as. */
class DecompiledExpressionTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testOperandsKeepTheirParentheses() = assertDecompiledAsWritten(
        "(a + b) * c",
        "a - (b - c)",
        "a - b - c",
        "a - b * c",
        "(a - b) * (b - c)",
        "a * (b * c)",
        "a * b + c",
        "(a ++ b) ++ c",
        "a ++ b ++ c",
        "(a and b) == c",
        "(a + b)[c]",
        "x = a + b",
    )

    fun testANameEndingInEndIsNotGrouped() = assertDecompiledAsWritten("line_end - a", "a.backend + b")

    private fun assertDecompiledAsWritten(vararg expressions: String) =
        assertEquals(expressions.joinToString("\n"), decompiledBodies(expressions.toList()).joinToString("\n"))

    /** The body of a compiled function written with each of [expressions]. */
    private fun decompiledBodies(expressions: List<String>): List<String> {
        val functions = expressions.withIndex().joinToString("\n") { (index, expression) ->
            "  def f$index(a, b, c, line_end) do\n    _ = {a, b, c, line_end}\n    $expression\n  end"
        }
        val library = myFixture.addCompiledLibrary("defmodule Compiled do\n$functions\nend", CompiledBuild("Expressions"))
        val decompiled = Decompiler().decompile(library.findChild("Elixir.Expressions.beam")!!).toString()

        return expressions.indices.map { index ->
            Regex("""\n {2}def f$index\(.*?\n *_ = \{a, b, c, line_end}\n(.*?)\n *\)?\n {2}end\n""", RegexOption.DOT_MATCHES_ALL)
                .find(decompiled)?.groupValues?.get(1)?.trimIndent() ?: decompiled
        }
    }
}
