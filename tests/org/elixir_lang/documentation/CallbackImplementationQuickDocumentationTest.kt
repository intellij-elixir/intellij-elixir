package org.elixir_lang.documentation

/** Quick Documentation of a function that implements a `@callback` names the callback, linked. */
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

    private fun documentationOf(code: String): String = quickDocumentationIn("callback_implementation.ex", code)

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
