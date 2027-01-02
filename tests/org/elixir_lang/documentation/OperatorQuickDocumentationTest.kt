package org.elixir_lang.documentation

/**
 * Quick Documentation with the caret inside an operator, or touching it, documents the operator's operation, as it does
 * at a call's name.
 */
class OperatorQuickDocumentationTest : QuickDocumentationTestCase() {
    /** An infix operation is the call of the function its operator names, here the module's own `+++`/2. */
    fun testAnInfixOperatorDocumentsItsOperation() =
        assertShowsAdds("def run(a, b), do: a +<caret>++ b")

    fun testAnInfixOperatorsFirstCharacterDocumentsItsOperation() =
        assertShowsAdds("def run(a, b), do: a <caret>+++ b")

    fun testAnInfixOperatorsLastCharacterDocumentsItsOperation() =
        assertShowsAdds("def run(a, b), do: a ++<caret>+ b")

    /** The operator's `@doc` is shown at the `def` that writes it, as at any `def`. */
    fun testTheDefinitionOfAnInfixOperatorDocumentsIt() = assertShowsAdds("def left +<caret>++ right, do: left")

    /** A `@spec`'s head documents the function it specifies, an infix head included. */
    fun testAnInfixOperatorOfASpecHeadDocumentsItsFunction() =
        assertShowsAdds("@spec left +<caret>++ right :: integer")

    fun testTheCaretJustAfterAnInfixOperatorDocumentsItsOperation() =
        assertShowsAdds("def run(a, b), do: a +++<caret> b")

    fun testTheCaretJustAfterADefinedOperatorDocumentsIt() = assertShowsAdds("def left +++<caret> right, do: left")

    fun testTheCaretJustAfterAnOperatorOfASpecHeadDocumentsItsFunction() =
        assertShowsAdds("@spec left +++<caret> right :: integer")

    fun testTheCaretJustAfterACapturedOperatorDocumentsIt() = assertShowsAdds("def run, do: &+++<caret>/2")

    /** A name ends where the caret is, and the operator starts there: the caret is on the operator. */
    fun testTheCaretBeforeAnOperatorWrittenAgainstANameDocumentsItsOperation() =
        assertShowsAdds("def run(a, b), do: a<caret>+++b")

    fun testTheCaretBeforeADefinedOperatorWrittenAgainstANameDocumentsIt() =
        assertShowsAdds("def left<caret>+++right, do: left")

    fun testTheCaretJustAfterAnInfixOperatorDocumentsItsOperationWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretJustAfterAnInfixOperatorDocumentsItsOperation)

    fun testTheCaretJustAfterADefinedOperatorDocumentsItWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretJustAfterADefinedOperatorDocumentsIt)

    fun testTheCaretJustAfterAnOperatorOfASpecHeadDocumentsItsFunctionWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretJustAfterAnOperatorOfASpecHeadDocumentsItsFunction)

    fun testTheCaretJustAfterACapturedOperatorDocumentsItWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretJustAfterACapturedOperatorDocumentsIt)

    fun testTheCaretBeforeAnOperatorWrittenAgainstANameDocumentsItsOperationWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretBeforeAnOperatorWrittenAgainstANameDocumentsItsOperation)

    fun testTheCaretBeforeADefinedOperatorWrittenAgainstANameDocumentsItWithTheExpanderOn() =
        withTheExpanderOn(::testTheCaretBeforeADefinedOperatorWrittenAgainstANameDocumentsIt)

    fun testAnInfixOperatorOfASpecHeadDocumentsItsFunctionWithTheExpanderOn() =
        withTheExpanderOn(::testAnInfixOperatorOfASpecHeadDocumentsItsFunction)

    fun testAnInfixOperatorDocumentsItsOperationWithTheExpanderOn() = withTheExpanderOn(::testAnInfixOperatorDocumentsItsOperation)

    fun testAnInfixOperatorsFirstCharacterDocumentsItsOperationWithTheExpanderOn() =
        withTheExpanderOn(::testAnInfixOperatorsFirstCharacterDocumentsItsOperation)

    fun testAnInfixOperatorsLastCharacterDocumentsItsOperationWithTheExpanderOn() =
        withTheExpanderOn(::testAnInfixOperatorsLastCharacterDocumentsItsOperation)

    fun testTheDefinitionOfAnInfixOperatorDocumentsItWithTheExpanderOn() =
        withTheExpanderOn(::testTheDefinitionOfAnInfixOperatorDocumentsIt)

    /** A pipe passes the value on to its first call and takes none itself, so a pipe piped into is still `|>/2`. */
    fun testThePipeOfAPipedIntoParenthesesDocumentsThePipe() {
        for (call in listOf("add(1) |<caret>> total()", "(add(1) |<caret>> total())", "((add(1) |<caret>> total()))")) {
            myFixture.configureByText(
                "operator_quick_doc.ex",
                "defmodule Pipes do\n  @doc \"Pipes.\"\n  defmacro left |> right, do: {left, right}\n\n  def run(l), do: l |> $call\nend\n"
            )

            val documentation = quickDocumentationAtCaret()

            assertTrue("$call, got: $documentation", documentation.orEmpty().contains("Pipes."))
        }
    }

    fun testThePipeOfAPipedIntoParenthesesDocumentsThePipeWithTheExpanderOn() =
        withTheExpanderOn(::testThePipeOfAPipedIntoParenthesesDocumentsThePipe)

    /** The `/` of a capture's `name/arity` calls nothing, so a caret at it documents no division. */
    fun testASlashOfACaptureDocumentsNoDivision() = assertSlashOfACapture()

    fun testASlashOfACaptureDocumentsNoDivisionWithTheExpanderOn() = withTheExpanderOn(::testASlashOfACaptureDocumentsNoDivision)

    /** The documentation at the `/` of `&f/1` is the captured function's, not the division's. */
    private fun assertSlashOfACapture() {
        myFixture.configureByText(
            "operator_quick_doc.ex",
            """
            defmodule Docs do
              @doc "Divides."
              def left / right, do: left

              @doc "F doc."
              def f(a), do: a

              def g, do: &f<caret>/1
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertFalse("Expected no division's @doc, got: $documentation", documentation.orEmpty().contains("Divides."))
        assertTrue("Expected \"F doc.\", got: $documentation", documentation.orEmpty().contains("F doc."))
    }

    /** A caret just after a qualifier, before its `.`, documents the module the qualifier names. */
    fun testACaretBeforeADotDocumentsTheQualifier() {
        configureDocs("def g(a), do: Docs<caret>.f(a)")

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected \"Docs module.\", got: $documentation", documentation.orEmpty().contains("Docs module."))
    }

    fun testAStabKeepsItsAnswer() = assertNothing("def g(a), do: fn x -<caret>> x end")

    fun testAMapPrefixKeepsItsAnswer() = assertNothing("def g, do: {<caret>%Docs{}}")

    fun testAnAtPrefixKeepsItsAnswer() = assertNothing("<caret>@moduledoc \"Docs module.\"")

    fun testACapturePrefixKeepsItsAnswer() = assertNothing("def g, do: {<caret>&f/1}")

    fun testACaretBeforeADotDocumentsTheQualifierWithTheExpanderOn() =
        withTheExpanderOn(::testACaretBeforeADotDocumentsTheQualifier)

    fun testAStabKeepsItsAnswerWithTheExpanderOn() = withTheExpanderOn(::testAStabKeepsItsAnswer)

    fun testAMapPrefixKeepsItsAnswerWithTheExpanderOn() = withTheExpanderOn(::testAMapPrefixKeepsItsAnswer)

    fun testAnAtPrefixKeepsItsAnswerWithTheExpanderOn() = withTheExpanderOn(::testAnAtPrefixKeepsItsAnswer)

    fun testACapturePrefixKeepsItsAnswerWithTheExpanderOn() = withTheExpanderOn(::testACapturePrefixKeepsItsAnswer)

    /** `Ops` defining `+++`/2 with a `@doc`, then [line] in it, which holds the caret. */
    private fun assertShowsAdds(line: String) {
        myFixture.configureByText(
            "operator_quick_doc.ex",
            """
            defmodule Ops do
              @doc "Adds three."
              def left +++ right, do: left

              $line
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown at the operator", documentation)
        assertTrue("Expected the operator's @doc, got: $documentation", documentation!!.contains("Adds three."))
    }

    /** Documents nothing at the caret in [line], with the module `Docs` around it. */
    private fun assertNothing(line: String) {
        configureDocs(line)

        assertNull(quickDocumentationAtCaret())
    }

    /** `Docs`, documented "Docs module.", whose body is [line], which holds the caret. */
    private fun configureDocs(line: String) {
        myFixture.configureByText(
            "operator_quick_doc.ex",
            """
            defmodule Docs do
              @moduledoc "Docs module."
              defstruct [:a]

              @doc "F doc."
              def f(a), do: a

              $line
            end
            """.trimIndent()
        )
    }
}
