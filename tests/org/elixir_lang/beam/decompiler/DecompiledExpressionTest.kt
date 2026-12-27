package org.elixir_lang.beam.decompiler

import com.ericsson.otp.erlang.OtpErlangBinary
import org.elixir_lang.beam.Decompiler
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.compiledList
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.elixirString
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

    fun testAnAccessKeyIsNotPrintedAsAList() = assertDecompiledAsWritten("a[65]", "a[[b, c]]", "a[{:b, c}]")

    fun testANameEndingInEndIsNotGrouped() = assertDecompiledAsWritten("line_end - a", "a.backend + b")

    /** How these are printed depends on the Elixir that compiled them. */
    fun testAConditionalGivesWhatItsSourceGives() {
        val written = listOf(
            "if a, do: b, else: c",
            "if a, do: b",
            "unless a, do: b, else: c",
            "if a || b, do: b, else: if(c, do: a, else: b)",
            "!a",
            "a || b",
            "a || b || c",
            "a && b",
            "(a || b) && c",
            "a || (b && c)",
            "(a || b) == c",
            "(a && b) == c",
        )

        assertEquals(answers(written), answers(decompiledBodies(written)))
    }

    /** What each of [expressions] gives for every combination of a few values of `a`, `b` and `c`. */
    private fun answers(expressions: List<String>): String =
        compiledList(
            """
            answers = fn expression ->
              try do
                for a <- [nil, false, 1], b <- [false, 2], c <- [nil, 3] do
                  expression |> Code.eval_string(a: a, b: b, c: c) |> elem(0)
                end
              rescue
                error -> error
              end
            end

            IntellijElixir.Quoter.Probe.send(__ENV__, Enum.map([${expressions.joinToString { elixirString(it) }}], &inspect(answers.(&1))))
            """.trimIndent()
        ).joinToString("\n") { (it as OtpErlangBinary).binaryValue().decodeToString() }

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
