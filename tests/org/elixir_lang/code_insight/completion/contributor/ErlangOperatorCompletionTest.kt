package org.elixir_lang.code_insight.completion.contributor

import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import java.io.File

/** A function whose name Elixir can only call quoted is offered under its name and inserted quoted. */
class ErlangOperatorCompletionTest : ExpanderSettingBeamLibraryTestCase() {
    override val ebinDirectory: File = File("testData/org/elixir_lang/model/psi/type/ebin").absoluteFile

    fun testOperatorFunctionInsertsQuotedRemoteCall() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def run do
                    :erlang.<caret>
                  end
                end
            """.trimIndent()
        )

        assertEquals(
            """
                defmodule Test do
                  def run do
                    :erlang."=:="(a, b)
                  end
                end
            """.trimIndent(),
            myFixture.completeCandidateAtCaret("=:=", '\n')
        )
    }
}
