package org.elixir_lang.documentation

/** The name at the head of a `@spec` documents the function it specifies. */
class SpecificationQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testAtASpecHead() {
        myFixture.configureByText(
            "spec.ex",
            """
            defmodule Spec do
              @spec ad<caret>d(integer, integer) :: integer
              @doc "Adds two numbers together."
              def add(a, b), do: a + b
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Adds two numbers together.") == true)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation.orEmpty())
    }

    fun testAtASpecHeadWithTheExpanderOn() = withTheExpanderOn(::testAtASpecHead)

    /** A `@spec` names its function before its `::` is typed too. */
    fun testAtAnUnfinishedSpecHead() = assertDocumentsAdd("@spec ad<caret>d(integer, integer)")

    fun testAtAnUnfinishedSpecHeadWithTheExpanderOn() = withTheExpanderOn(::testAtAnUnfinishedSpecHead)

    fun testAtAnUnfinishedSpecHeadWithAWhen() = assertDocumentsAdd("@spec ad<caret>d(a, b) when a: term, b: term")

    fun testAtAnUnfinishedSpecHeadWithAWhenWithTheExpanderOn() = withTheExpanderOn(::testAtAnUnfinishedSpecHeadWithAWhen)

    fun testAtAParenthesizedUnfinishedSpecHead() = assertDocumentsAdd("@spec (ad<caret>d(integer, integer))")

    fun testAtAParenthesizedUnfinishedSpecHeadWithTheExpanderOn() = withTheExpanderOn(::testAtAParenthesizedUnfinishedSpecHead)

    fun testAtAParenthesizedSpecHead() {
        assertDocumentsAdd("@spec (ad<caret>d(integer, integer)) :: integer")
        assertDocumentsAdd("@spec (ad<caret>d(a, b)) :: a when a: term, b: term")
    }

    fun testAtAParenthesizedSpecHeadWithTheExpanderOn() = withTheExpanderOn(::testAtAParenthesizedSpecHead)

    /** A `@spec` is the function's that it names, whatever is written after it. */
    fun testASpecIsShownOnlyOnTheFunctionItNames() {
        val documentation = documentationOf("@spec g(integer) :: integer\n  @spec f() :: 1\n  def f<caret>, do: 1\n  def g(x), do: x")

        assertSpecs(documentation, "@spec f() :: 1")
    }

    fun testASpecIsShownOnlyOnTheFunctionItNamesWithTheExpanderOn() = withTheExpanderOn(::testASpecIsShownOnlyOnTheFunctionItNames)

    /** A function with defaults has a `@spec` for each arity it covers, and none for another. */
    fun testASpecIsShownAtEachArityADefinitionCovers() {
        val specs = "@spec f(1) :: 1\n  @spec f(1, 2) :: 2\n  @spec f(1, 2, 3) :: 3"
        val documentation = documentationOf("$specs\n  def f<caret>(a, b \\\\ 1), do: a + b\n  def f(a, b, c), do: a + b + c")

        assertTrue("Expected the spec at the least arity, got: $documentation", "@spec f(1) :: 1" in documentation)
        assertTrue("Expected the spec at the greatest arity, got: $documentation", "@spec f(1, 2) :: 2" in documentation)
        assertFalse("Expected no spec of another arity, got: $documentation", "@spec f(1, 2, 3) :: 3" in documentation)
    }

    fun testASpecIsShownAtEachArityADefinitionCoversWithTheExpanderOn() = withTheExpanderOn(::testASpecIsShownAtEachArityADefinitionCovers)

    /** A clause that declares the defaults gives its function its arities, whichever clause the `@spec`s are written above. */
    fun testASpecAtAnArityAnotherClausesDefaultsGiveIsShown() {
        val specs = "@spec f(1) :: 1\n  @spec f(1, 2) :: 2\n  @spec f(1, 2, 3) :: 3"
        val documentation = documentationOf("def f(a, b \\\\ 1)\n  $specs\n  def f<caret>(a, b), do: a + b\n  def f(a, b, c), do: a + b + c")

        assertTrue("Expected the spec at the arity the default gives, got: $documentation", "@spec f(1) :: 1" in documentation)
        assertTrue("Expected the spec at the clause's arity, got: $documentation", "@spec f(1, 2) :: 2" in documentation)
        assertFalse("Expected no spec of another arity, got: $documentation", "@spec f(1, 2, 3) :: 3" in documentation)
    }

    fun testASpecAtAnArityAnotherClausesDefaultsGiveIsShownWithTheExpanderOn() =
        withTheExpanderOn(::testASpecAtAnArityAnotherClausesDefaultsGiveIsShown)

    /** A `@spec` whose name is computed may be the function's it is written above, but not one of another arity. */
    fun testASpecWhoseNameIsComputedAtAnotherArityIsNotShown() {
        val documentation = documentationOf("@spec unquote(name)(1, 2) :: 2\n  @spec unquote(name)(1) :: 1\n  def f<caret>(a), do: a")

        assertSpecs(documentation, "@spec unquote(name)(1) :: 1")
    }

    fun testASpecWhoseNameIsComputedAtAnotherArityIsNotShownWithTheExpanderOn() =
        withTheExpanderOn(::testASpecWhoseNameIsComputedAtAnotherArityIsNotShown)

    /** `unquote(head)` writes no arity, so the `@spec` may be the function's. */
    fun testASpecWhoseHeadIsComputedIsShown() {
        assertSpecs(documentationOf("@spec unquote(head) :: 1\n  def f<caret>(a), do: a"), "@spec unquote(head) :: 1")
    }

    fun testASpecWhoseHeadIsComputedIsShownWithTheExpanderOn() = withTheExpanderOn(::testASpecWhoseHeadIsComputedIsShown)

    /** Each function a list of heads delegates has the `@spec` that names it. */
    fun testASpecAboveAListOfDelegationHeadsIsTheHeadsItNamesWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "@spec a(1) :: 1\n  @spec b(2) :: 2\n  defdelegate [a(x), b(x)], to: Target\nend\n\ndefmodule User do\n  def u, do: M.a<caret>(1)"
        )

        assertSpecs(documentation, "@spec a(1) :: 1")
    }

    /** Quick Documentation at [spec]'s caret shows `add/2`'s `@doc`. */
    private fun assertDocumentsAdd(spec: String) {
        myFixture.configureByText("spec.ex", "defmodule Spec do\n  $spec\n  @doc \"Adds two numbers together.\"\n  def add(a, b), do: a + b\nend\n")

        val documentation = quickDocumentationAtCaret()

        assertTrue("Expected the @doc, got: $documentation", documentation?.contains("Adds two numbers together.") == true)
    }

    private fun documentationOf(body: String): String = quickDocumentationIn("spec.ex", "defmodule M do\n  $body\nend\n")

    /** [documentation] shows exactly [specs]. */
    private fun assertSpecs(documentation: String, vararg specs: String) {
        val shown = Regex("@spec .*").findAll(documentation).map { it.value }.toList()

        assertEquals("Expected these specs, got: $documentation", specs.toList(), shown)
    }
}
