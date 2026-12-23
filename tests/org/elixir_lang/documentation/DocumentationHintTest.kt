package org.elixir_lang.documentation

import org.elixir_lang.beam.BeamLibraryTestCase

/** The Ctrl+hover text for a call, a module alias and a call of a compiled function. */
class DocumentationHintTest : BeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    fun testHintAtACall() {
        myFixture.configureByText(
            "hint.ex",
            """
            defmodule Documented do
              @doc "Adds."
              def add(a, b), do: a + b
            end

            defmodule Caller do
              def calls, do: Documented.ad<caret>d(1, 2)
            end
            """.trimIndent()
        )

        assertEquals("function &quot;add&quot; [hint.ex]", myFixture.documentationHintAtCaret(project))
    }

    fun testHintAtAModuleAlias() {
        myFixture.configureByText(
            "hint.ex",
            """
            defmodule Documented do
            end

            defmodule Caller do
              def calls, do: Documen<caret>ted
            end
            """.trimIndent()
        )

        assertEquals("module &quot;Documented&quot; [hint.ex]", myFixture.documentationHintAtCaret(project))
    }

    fun testHintAtACallOfACompiledFunction() {
        myFixture.configureByText(
            "hint.ex",
            """
            defmodule Caller do
              def calls, do: :queue.ne<caret>w()
            end
            """.trimIndent()
        )

        val hint = myFixture.documentationHintAtCaret(project).orEmpty()

        assertTrue(hint, hint.startsWith("function &quot;") && hint.endsWith("&quot; [queue.beam]"))
    }

    /** The hint is HTML, so a name in it is text there, not markup. */
    fun testHintAtAnOperatorNamesIt() {
        myFixture.configureByText(
            "hint.ex",
            """
            defmodule Operator do
              def left <~> right, do: {left, right}
              def calls, do: 1 <~<caret>> 2
            end
            """.trimIndent()
        )

        val hint = myFixture.documentationHintAtCaret(project).orEmpty()

        assertTrue(hint, "&lt;~&gt;" in hint)
    }
}
