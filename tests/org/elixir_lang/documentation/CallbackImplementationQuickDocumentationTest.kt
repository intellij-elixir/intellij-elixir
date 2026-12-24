package org.elixir_lang.documentation

import com.intellij.psi.util.parentOfType
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

/**
 * Quick Documentation of a function that implements a `@callback` names the callback, linked. A callback's own
 * documentation is every clause's head and the `@doc` Elixir attaches to it at its first clause.
 */
class CallbackImplementationQuickDocumentationTest : QuickDocumentationTestCase() {
    // What is shown for an implementation

    fun testTheListedCallbacksLinkOpensIt() {
        val documentation = documentationOf(USED)
        assertTrue("Expected a link to the callback, got: $documentation", "\"psi_element://c:Worker.perform/1\"" in documentation)

        val opened = myFixture.followedLinkAtCaret(project, "psi_element://c:Worker.perform/1").orEmpty()

        assertTrue("Expected the callback's head, got: $opened", "@callback perform(job :: term) :: :ok" in opened)
        assertTrue("Expected the callback's doc, got: $opened", "Runs the job." in opened)
    }

    fun testTheListedCallbacksLinkOpensItWithTheExpanderOn() = withTheExpanderOn(::testTheListedCallbacksLinkOpensIt)

    fun testAnImplementationKeepsItsOwnDocAndNamesTheCallback() {
        val documentation = documentationOf(implementing("@doc \"Own docs.\"\n  @impl true\n  def f<caret>etch(k), do: k", FETCH))

        assertTrue("Expected its own doc, got: $documentation", "Own docs." in documentation)
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationKeepsItsOwnDocAndNamesTheCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationKeepsItsOwnDocAndNamesTheCallback)

    fun testAnImplementationsOwnDocFalseKeepsTheLine() {
        val documentation = documentationOf(implementing("@doc false\n  @impl true\n  def f<caret>etch(k), do: k", FETCH))

        assertHidden(documentation, "<code>@doc false</code>")
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationsOwnDocFalseKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationsOwnDocFalseKeepsTheLine)

    fun testImplFalseNamesNoCallback() {
        val documentation = documentationOf(implementing("@impl false\n  def f<caret>etch(k), do: k", FETCH))

        assertTrue("Expected the head, got: $documentation", "def fetch(k)" in documentation)
        assertListed(documentation)
    }

    fun testImplFalseNamesNoCallbackWithTheExpanderOn() = withTheExpanderOn(::testImplFalseNamesNoCallback)

    fun testImplTrueWithNoCallbackNamesNone() {
        val documentation = documentationOf(implementing("@impl true\n  def o<caret>ther(k), do: k", FETCH))

        assertHidden(documentation, "<code>@impl</code>")
        assertListed(documentation)
    }

    fun testImplTrueWithNoCallbackNamesNoneWithTheExpanderOn() = withTheExpanderOn(::testImplTrueWithNoCallbackNamesNone)

    fun testATwoClauseImplementationNamesItsCallbackOnce() {
        val documentation = documentationOf(implementing("@impl true\n  def f<caret>etch(:a), do: 1\n  def fetch(:b), do: 2", FETCH))

        assertListed(documentation, "B.fetch/1")
    }

    fun testATwoClauseImplementationNamesItsCallbackOnceWithTheExpanderOn() =
        withTheExpanderOn(::testATwoClauseImplementationNamesItsCallbackOnce)

    /** The clause after the head has only the full arity, and implements both callbacks as the head does. */
    fun testAnImplementationWithDefaultsNamesEachCallbackOnce() {
        val documentation = documentationOf(
            implementing(
                "@impl true\n  def f<caret>etch(k, opts \\\\ [])\n  def fetch(k, _), do: k",
                "@callback fetch(term) :: term\n  @callback fetch(term, keyword) :: term"
            )
        )

        assertListed(documentation, "B.fetch/1", "B.fetch/2")
    }

    fun testAnImplementationWithDefaultsNamesEachCallbackOnceWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWithDefaultsNamesEachCallbackOnce)

    /** What a compiled macro defines is placed at the macro's clause, `f/3` here, whose callback isn't the function's. */
    fun testAFunctionACompiledMacroDefinesNamesNoCallbackOfTheMacrosWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addCompiledLibrary(SAME_NAME_MACRO_LIB, CompiledBuild("CompiledSameNameCallback"))
        val documentation = documentationOf(
            """
            defmodule B do
              @doc "Macro docs."
              @macrocallback f(term, term, term) :: Macro.t()
            end

            defmodule Placed do
              @behaviour B
              require CompiledSameNameCallback
              CompiledSameNameCallback.f(1, 2, 3)

              def calls(y), do: <caret>f(y)
            end
            """.trimIndent()
        )

        assertTrue("Expected the function's head, got: $documentation", "f(arg1)" in documentation)
        assertListed(documentation)
    }

    // Which `@doc` is a callback's

    fun testACallbackAfterAnothersDocHasNone() {
        val documentation = openedCallback("b/0", AFTER_ANOTHER)

        assertTrue("Expected the callback's head, got: $documentation", "@callback b() :: term" in documentation)
        assertFalse("Expected no doc of a/0, got: $documentation", "A." in documentation)
    }

    fun testACallbackAfterAnothersDocHasNoneWithTheExpanderOn() = withTheExpanderOn(::testACallbackAfterAnothersDocHasNone)

    fun testACallbackAfterADocumentedFunctionHasNoDoc() {
        val documentation = openedCallback("b/0", "@doc \"F.\"\n  def f, do: 1\n\n  @callback b() :: term")

        assertTrue("Expected the callback's head, got: $documentation", "@callback b() :: term" in documentation)
        assertFalse("Expected no doc of f/0, got: $documentation", "F." in documentation)
    }

    fun testACallbackAfterADocumentedFunctionHasNoDocWithTheExpanderOn() =
        withTheExpanderOn(::testACallbackAfterADocumentedFunctionHasNoDoc)

    /** Elixir takes the `@doc` at a callback's first clause, so one written before a later clause isn't its. */
    fun testATwoClauseCallbackIsOneWithBothHeadsAndItsFirstClausesDoc() {
        assertInfo(openedCallback("info/1", TWO_CLAUSES))

        assertInfo(documentationOfWritten("@callback info(:b)"))
    }

    fun testATwoClauseCallbackIsOneWithBothHeadsAndItsFirstClausesDocWithTheExpanderOn() =
        withTheExpanderOn(::testATwoClauseCallbackIsOneWithBothHeadsAndItsFirstClausesDoc)

    private fun assertInfo(documentation: String) {
        assertTrue("Expected the first clause's head, got: $documentation", "@callback info(:a) :: term" in documentation)
        assertTrue("Expected the second clause's head, got: $documentation", "@callback info(:b) :: term" in documentation)
        assertTrue("Expected the callback's doc, got: $documentation", "Info." in documentation)
        assertFalse("Expected no doc between the clauses, got: $documentation", "Not info" in documentation)
    }

    /** Only one branch of an `if` runs, so what each declares is a callback of its own. */
    fun testACallbackInEachBranchOfAnIfShowsItsOwnDocAndHead() =
        assertEachBranchShowsItsOwn("if @flag do", "else")

    fun testACallbackInEachBranchOfAnIfShowsItsOwnDocAndHeadWithTheExpanderOn() =
        withTheExpanderOn(::testACallbackInEachBranchOfAnIfShowsItsOwnDocAndHead)

    fun testACallbackInEachClauseOfACaseShowsItsOwnDocAndHead() =
        assertEachBranchShowsItsOwn("case @flag do\n    true ->", "_ ->")

    fun testACallbackInEachClauseOfACaseShowsItsOwnDocAndHeadWithTheExpanderOn() =
        withTheExpanderOn(::testACallbackInEachClauseOfACaseShowsItsOwnDocAndHead)

    private fun assertEachBranchShowsItsOwn(first: String, second: String) {
        myFixture.configureByText(
            "callback_implementation.ex",
            "defmodule B do\n  @flag true\n\n  $first\n    @doc \"First.\"\n    @callback info(:a) :: term\n  $second\n    @doc \"Second.\"\n    @callback info(:b) :: term\n  end\nend\n"
        )

        val inFirst = documentationOfWritten("@callback info(:a)")
        val inSecond = documentationOfWritten("@callback info(:b)")

        assertTrue("Expected the first's own, got: $inFirst", "First." in inFirst && "info(:a)" in inFirst)
        assertFalse("Expected nothing of the second's, got: $inFirst", "Second." in inFirst || "info(:b)" in inFirst)
        assertTrue("Expected the second's own, got: $inSecond", "Second." in inSecond && "info(:b)" in inSecond)
        assertFalse("Expected nothing of the first's, got: $inSecond", "First." in inSecond || "info(:a)" in inSecond)
    }

    fun testADocFalseInOneBranchOfAnIfHidesNothingOfTheOthers() {
        myFixture.configureByText(
            "callback_implementation.ex",
            "defmodule B do\n  if false do\n    @doc false\n    @callback info(:a) :: term\n  else\n    @doc \"Info.\"\n    @callback info(:b) :: term\n  end\nend\n"
        )

        assertTrue("Expected the callback's doc", "Info." in documentationOfWritten("@callback info(:b)"))
    }

    fun testADocFalseInOneBranchOfAnIfHidesNothingOfTheOthersWithTheExpanderOn() =
        withTheExpanderOn(::testADocFalseInOneBranchOfAnIfHidesNothingOfTheOthers)

    /** What an `if` declares can run with what follows it, so a clause in each is one callback. */
    fun testAClauseInAnIfAndOneAfterItAreOneCallback() {
        myFixture.configureByText(
            "callback_implementation.ex",
            "defmodule B do\n  if true do\n    @doc \"Info.\"\n    @callback info(:a) :: term\n  end\n\n  @doc \"Not info's.\"\n  @callback info(:b) :: term\nend\n"
        )

        assertInfo(documentationOfWritten("@callback info(:b)"))
    }

    fun testAClauseInAnIfAndOneAfterItAreOneCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testAClauseInAnIfAndOneAfterItAreOneCallback)

    fun testTheDocOfACallbackInAnElseIsNotTheNextFunctions() {
        val documentation = documentationOf(
            "defmodule B do\n  if false do\n    @callback info(:a) :: term\n  else\n    @doc \"Info.\"\n    @callback info(:b) :: term\n    def x<caret>, do: 1\n  end\nend\n"
        )

        assertFalse("Expected no doc of the callback's, got: $documentation", "Info." in documentation)
    }

    fun testTheDocOfACallbackInAnElseIsNotTheNextFunctionsWithTheExpanderOn() =
        withTheExpanderOn(::testTheDocOfACallbackInAnElseIsNotTheNextFunctions)

    /** A later clause of a callback leaves the `@doc` before it for what is declared next. */
    fun testADocBeforeALaterClauseIsWhatIsDeclaredNexts() {
        val callbacks = "@callback info(:a) :: term\n\n  @doc \"D.\"\n  @callback info(:b) :: term\n"

        val callback = openedCallback("next/0", "$callbacks\n  @callback next() :: term")
        val function = documentationOf("defmodule B do\n  $callbacks\n  def x<caret>, do: 1\nend\n")

        assertTrue("Expected the doc before the later clause for the callback, got: $callback", "D." in callback)
        assertTrue("Expected the doc before the later clause for the function, got: $function", "D." in function)
    }

    fun testADocBeforeALaterClauseIsWhatIsDeclaredNextsWithTheExpanderOn() =
        withTheExpanderOn(::testADocBeforeALaterClauseIsWhatIsDeclaredNexts)

    /** A callback takes only the `@doc`, so the `@deprecated` above it is the next function's. */
    fun testADeprecationAboveACallbackIsTheNextFunctions() {
        val attributes = "@doc \"For c.\"\n  @deprecated \"Old.\"\n  @callback c() :: term"
        val documentation = documentationOf("defmodule M do\n  $attributes\n  def f<caret>, do: 1\nend\n")

        assertTrue("Expected the function's deprecation, got: $documentation", "Old." in documentation)
        assertFalse("Expected no doc of the callback's, got: $documentation", "For c." in documentation)
    }

    fun testADeprecationAboveACallbackIsTheNextFunctionsWithTheExpanderOn() =
        withTheExpanderOn(::testADeprecationAboveACallbackIsTheNextFunctions)

    /** The last `@deprecated` before a function is its deprecation. */
    fun testTheLastDeprecationAroundACallbackIsTheNextFunctions() {
        val attributes = "@deprecated \"Older.\"\n  @callback c() :: term\n  @deprecated \"Newer.\""
        val documentation = documentationOf("defmodule M do\n  $attributes\n  def f<caret>, do: 1\nend\n")

        assertTrue("Expected the last deprecation, got: $documentation", "Newer." in documentation)
        assertFalse("Expected no replaced deprecation, got: $documentation", "Older." in documentation)
    }

    fun testTheLastDeprecationAroundACallbackIsTheNextFunctionsWithTheExpanderOn() =
        withTheExpanderOn(::testTheLastDeprecationAroundACallbackIsTheNextFunctions)

    /** A `@spec` is the function's that it names, not the next one's. */
    fun testASpecAboveACallbackIsTheFunctionsItNames() {
        val attributes = "@spec f() :: 1\n  @spec g(integer) :: integer\n  @callback c() :: term"
        val documentation = documentationOf("defmodule M do\n  $attributes\n  def f<caret>, do: 1\n  def g(x), do: x\nend\n")

        assertTrue("Expected the function's spec, got: $documentation", "@spec f() :: 1" in documentation)
        assertFalse("Expected no spec of another function, got: $documentation", "@spec g(" in documentation)
    }

    fun testASpecAboveACallbackIsTheFunctionsItNamesWithTheExpanderOn() =
        withTheExpanderOn(::testASpecAboveACallbackIsTheFunctionsItNames)

    /** The `@impl` above a callback is the next function's too. */
    fun testAnImplAboveACallbackIsTheNextFunctions() {
        val documentation = documentationOf("defmodule M do\n  @impl true\n  @callback c() :: term\n  def f<caret>, do: 1\nend\n")

        assertHidden(documentation, "<code>@impl</code>")
    }

    fun testAnImplAboveACallbackIsTheNextFunctionsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplAboveACallbackIsTheNextFunctions)

    fun testAKeywordDocBeforeACallbackKeepsItsDoc() {
        val documentation = openedCallback("b/0", "@doc \"Kept.\"\n  @doc since: \"1.2.0\"\n  @callback b() :: term")

        assertTrue("Expected the doc before the metadata, got: $documentation", "Kept." in documentation)
    }

    fun testAKeywordDocBeforeACallbackKeepsItsDocWithTheExpanderOn() =
        withTheExpanderOn(::testAKeywordDocBeforeACallbackKeepsItsDoc)

    private fun documentationOf(code: String): String = quickDocumentationIn("callback_implementation.ex", code)

    /** The documentation of the module attribute whose text starts with [start], in the file configured. */
    private fun documentationOfWritten(start: String): String {
        val attribute = myFixture.file.findElementAt(myFixture.file.text.indexOf(start))
            ?.parentOfType<AtUnqualifiedNoParenthesesCall<*>>()!!

        return ElixirDocumentationProvider().generateDoc(attribute, null).orEmpty()
    }

    /** What the link to [callback] of a behaviour `B` declaring [callbacks] opens, followed from the documentation of `B`. */
    private fun openedCallback(callback: String, callbacks: String): String {
        myFixture.configureByText(
            "callback_implementation.ex",
            "defmodule B do\n  @moduledoc \"A behaviour.\"\n\n  $callbacks\nend\n\ndefmodule User do\n  def f, do: B<caret>\nend\n"
        )

        return myFixture.followedLinkAtCaret(project, "psi_element://c:B.$callback").orEmpty()
    }

    /** A behaviour `B` declaring [callbacks], and a module `M` implementing it with [definition]. */
    private fun implementing(definition: String, callbacks: String): String =
        "defmodule B do\n  $callbacks\nend\n\ndefmodule M do\n  @behaviour B\n\n  $definition\nend\n"

    private fun assertHidden(documentation: String, reason: String) {
        assertTrue("Expected the hiding line, got: $documentation", NOT_PUBLIC in documentation)
        assertTrue("Expected the reason $reason, got: $documentation", reason in documentation.substringAfter(NOT_PUBLIC))
    }

    /** "Behaviors Implemented" lists exactly [callbacks], in order, each once; with none it isn't shown. */
    private fun assertListed(documentation: String, vararg callbacks: String) {
        val listed = Regex("<a href=\"psi_element://c:([^\"]+)\"><code>([^<]+)</code></a>")
            .findAll(documentation.substringAfter(SECTION, missingDelimiterValue = ""))
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()

        assertEquals("Expected these callbacks listed, got: $documentation", callbacks.map { it to it }, listed)
        assertEquals("Expected the section only where a callback is listed, got: $documentation", callbacks.isNotEmpty(), SECTION in documentation)
    }

    private companion object {
        const val NOT_PUBLIC = "Not part of the public API"
        const val SECTION = "Behaviors Implemented"
        const val FETCH = "@doc \"Fetches.\"\n  @callback fetch(term) :: term"

        /** `b/0`, with no doc, after the documented `a/0`. */
        const val AFTER_ANOTHER = "@doc \"A.\"\n  @callback a() :: term\n  @callback b() :: term"

        /** `info/1` in two clauses, with a `@doc` before each. */
        const val TWO_CLAUSES = "@doc \"Info.\"\n  @callback info(:a) :: term\n  @doc \"Not info's.\"\n  @callback info(:b) :: term"

        val USED =
            """
            defmodule Worker do
              @doc "Runs the job."
              @callback perform(job :: term) :: :ok

              defmacro __using__(_) do
                quote do
                  @behaviour Worker
                end
              end
            end

            defmodule MyWorker do
              use Worker

              @impl true
              def per<caret>form(_job), do: :ok
            end
            """.trimIndent()
    }
}
