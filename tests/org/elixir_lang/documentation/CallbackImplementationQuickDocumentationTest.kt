package org.elixir_lang.documentation

import com.intellij.psi.util.parentOfType
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

/**
 * Quick Documentation of a function that implements a `@callback` names the callback, linked, and, where the function has
 * no doc of its own, shows the callback's, as IEx's `h` does for one with no doc. A callback's own documentation is every
 * clause's head and the `@doc` Elixir attaches to it at its first clause.
 */
class CallbackImplementationQuickDocumentationTest : QuickDocumentationTestCase() {
    // What is shown for an implementation

    fun testAnImplementationThroughAUseShowsTheCallbacksDocs() {
        val documentation = documentationOf(USED)

        assertStandsIn(documentation, "MyWorker.perform/1", "Worker", "@callback perform(job :: term) :: :ok", "Runs the job.")
        assertListed(documentation, "Worker.perform/1")
    }

    fun testAnImplementationThroughAUseShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationThroughAUseShowsTheCallbacksDocs)

    fun testTheListedCallbacksLinkOpensIt() {
        val documentation = documentationOf(USED)
        assertTrue("Expected a link to the callback, got: $documentation", "\"psi_element://c:Worker.perform/1\"" in documentation)

        val opened = myFixture.followedLinkAtCaret(project, "psi_element://c:Worker.perform/1").orEmpty()

        assertTrue("Expected the callback's head, got: $opened", "@callback perform(job :: term) :: :ok" in opened)
        assertTrue("Expected the callback's doc, got: $opened", "Runs the job." in opened)
    }

    fun testTheListedCallbacksLinkOpensItWithTheExpanderOn() = withTheExpanderOn(::testTheListedCallbacksLinkOpensIt)

    fun testAnImplementationNamingItsBehaviourShowsTheCallbacksDocs() {
        val documentation = documentationOf(implementing("@impl B\n  def f<caret>etch(k), do: k", FETCH))

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationNamingItsBehaviourShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationNamingItsBehaviourShowsTheCallbacksDocs)

    fun testAnImplementationWithNoImplShowsTheCallbacksDocs() {
        val documentation = documentationOf(implementing("def f<caret>etch(k), do: k", FETCH))

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationWithNoImplShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWithNoImplShowsTheCallbacksDocs)

    fun testAnImplementationKeepsItsOwnDocAndNamesTheCallback() {
        val documentation = documentationOf(implementing("@doc \"Own docs.\"\n  @impl true\n  def f<caret>etch(k), do: k", FETCH))

        assertTrue("Expected its own doc, got: $documentation", "Own docs." in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationKeepsItsOwnDocAndNamesTheCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationKeepsItsOwnDocAndNamesTheCallback)

    fun testAnImplementationsOwnDocFalseKeepsTheLine() {
        val documentation = documentationOf(implementing("@doc false\n  @impl true\n  def f<caret>etch(k), do: k", FETCH))

        assertHidden(documentation, "<code>@doc false</code>")
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testAnImplementationsOwnDocFalseKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationsOwnDocFalseKeepsTheLine)

    /** A doc that can't be read is not no doc, so the callback's isn't shown in its place. */
    fun testAnImplementationWithAnUnreadableDocShowsNoCallbackDocs() {
        for (value in listOf("\"Own docs.\"", "false")) {
            val documentation = documentationOf(implementing("@text $value\n  @doc @text\n  @impl true\n  def f<caret>etch(k), do: k", FETCH))

            assertNoStandIn(documentation, "Fetches.")
            assertListed(documentation, "B.fetch/1")
        }
    }

    fun testAnImplementationWithAnUnreadableDocShowsNoCallbackDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWithAnUnreadableDocShowsNoCallbackDocs)

    fun testImplFalseNamesNoCallback() {
        val documentation = documentationOf(implementing("@impl false\n  def f<caret>etch(k), do: k", FETCH))

        assertTrue("Expected the head, got: $documentation", "def fetch(k)" in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation)
    }

    fun testImplFalseNamesNoCallbackWithTheExpanderOn() = withTheExpanderOn(::testImplFalseNamesNoCallback)

    fun testImplTrueWithNoCallbackNamesNone() {
        val documentation = documentationOf(implementing("@impl true\n  def o<caret>ther(k), do: k", FETCH))

        assertHidden(documentation, "<code>@impl</code>")
        assertListed(documentation)
    }

    fun testImplTrueWithNoCallbackNamesNoneWithTheExpanderOn() = withTheExpanderOn(::testImplTrueWithNoCallbackNamesNone)

    /** As in IEx, a callback that is itself hidden documents nothing. It has nothing to open, so its name is no link. */
    fun testAHiddenCallbackIsPassedOver() {
        val hidden = "@doc false\n  @callback fetch(term) :: term"
        assertEquals("", openedCallback("fetch/1", hidden))

        val documentation = documentationOf(implementing("@impl true\n  def f<caret>etch(k), do: k", hidden))

        assertHidden(documentation, "<code>@impl</code>")
        assertNoStandIn(documentation, "@callback fetch(term)")
        assertListedAs(documentation, unlinkedCallback("B.fetch/1"))
    }

    fun testAHiddenCallbackIsPassedOverWithTheExpanderOn() = withTheExpanderOn(::testAHiddenCallbackIsPassedOver)

    fun testAHiddenCallbackIsPassedOverForAnotherBehaviours() {
        val documentation = documentationOf(
            """
            defmodule Hides do
              @doc false
              @callback fetch(term) :: term
            end

            defmodule Shows do
              @doc "Fetches."
              @callback fetch(term) :: term
            end

            defmodule M do
              @behaviour Hides
              @behaviour Shows

              @impl true
              def f<caret>etch(k), do: k
            end
            """.trimIndent()
        )

        assertStandsIn(documentation, "M.fetch/1", "Shows", "@callback fetch(term) :: term", "Fetches.")
        assertListedAs(documentation, unlinkedCallback("Hides.fetch/1"), linkedCallback("Shows.fetch/1"))
    }

    fun testAHiddenCallbackIsPassedOverForAnotherBehavioursWithTheExpanderOn() =
        withTheExpanderOn(::testAHiddenCallbackIsPassedOverForAnotherBehaviours)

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

        assertTrue("Expected the function's head, got: $documentation", "f(x)" in documentation)
        assertListed(documentation)
        assertNoStandIn(documentation, "Macro docs.")
    }

    fun testAnImplementationOfAnUndocumentedCallbackShowsItsHead() {
        val documentation = documentationOf(implementing("@impl true\n  def b<caret>(), do: 1", AFTER_ANOTHER))

        assertStandsIn(documentation, "M.b/0", "B", "@callback b() :: term", doc = null)
        assertFalse("Expected no doc of a/0, got: $documentation", "A." in documentation)
    }

    fun testAnImplementationOfAnUndocumentedCallbackShowsItsHeadWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfAnUndocumentedCallbackShowsItsHead)

    fun testAnImplementationOfATwoClauseCallbackShowsBothHeads() {
        val documentation = documentationOf(implementing("@impl true\n  def in<caret>fo(_), do: 1", TWO_CLAUSES))

        assertStandsIn(documentation, "M.info/1", "B", "@callback info(:a) :: term", "Info.")
        assertInfo(documentation)
        assertListed(documentation, "B.info/1")
    }

    fun testAnImplementationOfATwoClauseCallbackShowsBothHeadsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfATwoClauseCallbackShowsBothHeads)

    // What Elixir's own behaviours and a `use`'s defaults leave

    fun testAGenServerCallbackShowsTheCallbacksDocs() = onTheWalk(::assertAGenServerCallbackShowsTheCallbacksDocs)

    fun testAGenServerCallbackShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::assertAGenServerCallbackShowsTheCallbacksDocs)

    private fun assertAGenServerCallbackShowsTheCallbacksDocs() {
        attachSdkSources(module)

        val documentation = documentationOf(
            "defmodule Server do\n  use GenServer\n\n  @impl true\n  def handle_<caret>call(_request, _from, state), do: {:reply, :ok, state}\nend\n"
        )

        assertStandsIn(documentation, "Server.handle_call/3", "GenServer", "@callback handle_call(request :: term, from, state :: term)", "Invoked to handle synchronous")
        assertListed(documentation, "GenServer.handle_call/3")
    }

    /** The `@doc false` is the default's, which Elixir keeps, not the function's own. */
    fun testAnOverrideOfAUsesHiddenDefaultShowsTheCallbacksDocs() = onTheWalk(::assertAnOverrideOfAUsesHiddenDefaultShowsTheCallbacksDocs)

    fun testAnOverrideOfAUsesHiddenDefaultShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::assertAnOverrideOfAUsesHiddenDefaultShowsTheCallbacksDocs)

    private fun assertAnOverrideOfAUsesHiddenDefaultShowsTheCallbacksDocs() {
        val documentation = documentationOf(
            """
            defmodule Worker do
              @doc "Runs the job."
              @callback perform(job :: term) :: :ok

              defmacro __using__(_) do
                quote do
                  @behaviour Worker

                  @doc false
                  def perform(_job), do: :ok

                  defoverridable perform: 1
                end
              end
            end

            defmodule MyWorker do
              use Worker

              @impl true
              def per<caret>form(_job), do: :ok
            end
            """.trimIndent()
        )

        assertStandsIn(documentation, "MyWorker.perform/1", "Worker", "@callback perform(job :: term) :: :ok", "Runs the job.")
        assertListed(documentation, "Worker.perform/1")
    }

    /** The walk can't tell the definition replaced from the function's own, so it keeps the line. */
    fun testAnOverrideOfTheModulesOwnHiddenDefaultKeepsTheLineWithTheExpanderOff() {
        val documentation = documentationOf(ownDefault())

        assertHidden(documentation, "<code>@doc false</code>")
        assertNoStandIn(documentation, "Fetches.")
    }

    fun testAnOverrideOfTheModulesOwnHiddenDefaultShowsTheCallbacksDocsWithTheExpanderOn() = withTheExpanderOn {
        assertStandsIn(documentationOf(ownDefault()), "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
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

    /** Which branch runs isn't known, so the docs shown are those of the first clause that has any. */
    fun testAnImplementationShowsTheDocOfTheBranchThatHasOne() {
        for (undocumented in listOf("@doc false\n    ", "")) {
            val callbacks = "if false do\n    ${undocumented}@callback info(:a) :: term\n  else\n    @doc \"Info.\"\n    @callback info(:b) :: term\n  end"
            val documentation = documentationOf(implementing("@impl true\n  def in<caret>fo(_), do: 1", callbacks))

            assertStandsIn(documentation, "M.info/1", "B", "@callback info(:b) :: term", "Info.")
            assertListed(documentation, "B.info/1")

            val opened = openedCallback("info/1", callbacks)
            assertTrue("Expected the callback's doc, got: $opened", "Info." in opened)
        }
    }

    fun testAnImplementationShowsTheDocOfTheBranchThatHasOneWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationShowsTheDocOfTheBranchThatHasOne)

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

    // A `defdelegate` that implements a callback

    fun testADelegationToAnUndocumentedFunctionShowsTheCallbacksDocs() {
        val documentation = documentationOf(delegating("@impl true\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "def fetch(k), do: k"))

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
        assertTrue("Expected the target, got: $documentation", DELEGATES_TO in documentation)
    }

    fun testADelegationToAnUndocumentedFunctionShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationToAnUndocumentedFunctionShowsTheCallbacksDocs)

    fun testACallThroughADelegationToAnUndocumentedFunctionShowsTheCallbacksDocs() {
        val documentation = documentationOf(
            delegating("@impl true\n  defdelegate fetch(k), to: Impl", FETCH, "def fetch(k), do: k") +
                "\ndefmodule Caller do\n  def run, do: M.f<caret>etch(1)\nend\n"
        )

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testACallThroughADelegationToAnUndocumentedFunctionShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testACallThroughADelegationToAnUndocumentedFunctionShowsTheCallbacksDocs)

    fun testADelegationToADocumentedFunctionShowsItsDocsAndNamesTheCallback() {
        val documentation = documentationOf(
            delegating("@impl true\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the target's doc, got: $documentation", "The target's." in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
        assertTrue("Expected the target, got: $documentation", DELEGATES_TO in documentation)
    }

    fun testADelegationToADocumentedFunctionShowsItsDocsAndNamesTheCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationToADocumentedFunctionShowsItsDocsAndNamesTheCallback)

    fun testADelegationToAFunctionDocumentedAtAnotherArityShowsTheCallbacksDocs() {
        val documentation = documentationOf(
            delegating(
                "@impl true\n  defdelegate f<caret>etch(k), to: Impl",
                FETCH,
                "def fetch(k), do: k\n\n  @doc \"Of two.\"\n  def fetch(k, o), do: {k, o}"
            )
        )

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
    }

    fun testADelegationToAFunctionDocumentedAtAnotherArityShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationToAFunctionDocumentedAtAnotherArityShowsTheCallbacksDocs)

    /** `Impl.fetch/3` keeps the arity 1 of the `use`'s defaults, and the undocumented `Impl.fetch/2` is between the two. */
    fun testADelegationToAFunctionBetweenTheAritiesOfADocumentedOneShowsTheCallbacksDocsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n" +
                "      def fetch(a, b \\\\ 1, c \\\\ 2), do: {a, b, c}\n\n      defoverridable fetch: 2, fetch: 3\n    end\n  end\nend\n\n" +
                delegating(
                    "@impl true\n  defdelegate f<caret>etch(k, o), to: Impl",
                    "@doc \"Fetches.\"\n  @callback fetch(term, term) :: term",
                    "use Gen\n\n  def fetch(k, o), do: {k, o}\n\n  @doc \"Of three.\"\n  def fetch(k, o, p), do: {k, o, p}"
                )
        )

        assertStandsIn(documentation, "M.fetch/2", "B", "@callback fetch(term, term) :: term", "Fetches.")
    }

    /** One clause of `Impl.fetch/3` spans the arity `Impl.fetch/2` has. */
    fun testADelegationToAnArityWrittenOverADocumentedFunctionsDefaultShowsTheCallbacksDocs() {
        val documentation = documentationOf(
            delegating(
                "@impl true\n  defdelegate f<caret>etch(k, o), to: Impl",
                "@doc \"Fetches.\"\n  @callback fetch(term, term) :: term",
                "@doc \"Of three.\"\n  def fetch(a, b \\\\ 1, c \\\\ 2), do: {a, b, c}\n\n  defoverridable fetch: 2, fetch: 3\n\n" +
                    "  def fetch(k, o), do: {k, o}\n\n  def fetch(k, o, p), do: {k, o, p}"
            )
        )

        assertStandsIn(documentation, "M.fetch/2", "B", "@callback fetch(term, term) :: term", "Fetches.")
    }

    fun testADelegationToAnArityWrittenOverADocumentedFunctionsDefaultShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationToAnArityWrittenOverADocumentedFunctionsDefaultShowsTheCallbacksDocs)

    /** The target shows the callback's docs for its own. */
    fun testADelegationToAnotherImplementationShowsTheCallbacksDocsOnce() {
        val documentation = documentationOf(
            delegating("@impl true\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "@behaviour B\n\n  @impl true\n  def fetch(k), do: k")
        )

        assertEquals("Expected the docs once, got: $documentation", 2, documentation.split("Fetches.").size)
        assertListed(documentation, "B.fetch/1", "B.fetch/1")
    }

    fun testADelegationToAnotherImplementationShowsTheCallbacksDocsOnceWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationToAnotherImplementationShowsTheCallbacksDocsOnce)

    /** The block lists `fetch/1` beside the `fetch/2` at the caret, whose target's docs are shown. */
    fun testADelegationAtAnotherArityShowsItsCallbacksDocs() {
        val documentation = documentationOf(
            delegating(
                "@impl true\n  defdelegate fetch(k), to: Impl\n\n  defdelegate f<caret>etch(k, o), to: Impl",
                FETCH,
                "def fetch(k), do: k\n\n  @doc \"Of two.\"\n  def fetch(k, o), do: {k, o}"
            )
        )

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertTrue("Expected the target's doc, got: $documentation", "Of two." in documentation)
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationAtAnotherArityShowsItsCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationAtAnotherArityShowsItsCallbacksDocs)

    /** The block lists `fetch/1` beside the `fetch/2` at the caret, and its target is documented too. */
    fun testADelegationAtAnotherArityToADocumentedFunctionShowsNoCallbackDocs() {
        val documentation = documentationOf(
            delegating(
                "@impl true\n  defdelegate fetch(k), to: Impl\n\n  defdelegate f<caret>etch(k, o), to: Impl",
                FETCH,
                "@doc \"Of one.\"\n  def fetch(k), do: k\n\n  @doc \"Of two.\"\n  def fetch(k, o), do: {k, o}"
            )
        )

        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationAtAnotherArityToADocumentedFunctionShowsNoCallbackDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationAtAnotherArityToADocumentedFunctionShowsNoCallbackDocs)

    /** The docs at the end of the chain are the ones shown. */
    fun testADelegationThroughAnotherToADocumentedFunctionShowsNoCallbackDocs() {
        val documentation = documentationOf(
            "defmodule End do\n  @doc \"The end's.\"\n  def fetch(k), do: k\nend\n\n" +
                delegating("@impl true\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "defdelegate fetch(k), to: End")
        )

        assertTrue("Expected the end's doc, got: $documentation", "The end's." in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationThroughAnotherToADocumentedFunctionShowsNoCallbackDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationThroughAnotherToADocumentedFunctionShowsNoCallbackDocs)

    /** A `use` writes the delegation into the module that names the behaviour. */
    fun testADelegationAUseInjectsShowsTheCallbacksDocs() {
        val documentation = documentationOf(
            "defmodule Impl do\n  def fetch(k), do: k\nend\n\n" +
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      defdelegate fetch(k), to: Impl\n    end\n  end\nend\n\n" +
                implementing("use Gen", FETCH) +
                "\ndefmodule Caller do\n  def run, do: M.f<caret>etch(1)\nend\n"
        )

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationAUseInjectsShowsTheCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationAUseInjectsShowsTheCallbacksDocs)

    /** The default the `use` injects writes no docs either, and the target's are shown. */
    fun testADelegationOverAUsesDefaultToADocumentedFunctionShowsNoCallbackDocs() {
        val documentation = documentationOf(
            "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      def fetch(_), do: nil\n      defoverridable fetch: 1\n    end\n  end\nend\n\n" +
                delegating("use Gen\n\n  @impl true\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the target's doc, got: $documentation", "The target's." in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationOverAUsesDefaultToADocumentedFunctionShowsNoCallbackDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverAUsesDefaultToADocumentedFunctionShowsNoCallbackDocs)

    fun testADelegationOverADefaultToADocumentedFunctionShowsNoCallbackDocs() {
        val documentation = documentationOf(
            delegating(
                "def fetch(_), do: nil\n\n  defoverridable fetch: 1\n\n  @impl true\n  defdelegate f<caret>etch(k), to: Impl",
                FETCH,
                "@doc \"The target's.\"\n  def fetch(k), do: k"
            )
        )

        assertTrue("Expected the target's doc, got: $documentation", "The target's." in documentation)
        assertNoStandIn(documentation, "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testADelegationOverADefaultToADocumentedFunctionShowsNoCallbackDocsWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverADefaultToADocumentedFunctionShowsNoCallbackDocs)

    fun testADelegationOverAUsesHiddenDefaultShowsItsDeprecationAndNoHidingLine() {
        val documentation = documentationOf(
            "defmodule Impl do\n  @doc \"The target's.\"\n  def run(x), do: x\nend\n\n" +
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      @doc false\n      def run(x), do: x\n      defoverridable run: 1\n    end\n  end\nend\n\n" +
                "defmodule M do\n  use Gen\n\n  @deprecated \"Use go/1.\"\n  defdelegate r<caret>un(x), to: Impl\nend\n"
        )

        assertTrue("Expected the deprecation, got: $documentation", "Use go/1." in documentation)
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    fun testADelegationOverAUsesHiddenDefaultShowsItsDeprecationAndNoHidingLineWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverAUsesHiddenDefaultShowsItsDeprecationAndNoHidingLine)

    /** `run/1` keeps the deprecation written last, as Elixir does (`Module.compile_doc`). */
    fun testADelegationOverAUsesDeprecatedDefaultShowsItsOwnDeprecation() {
        val documentation = documentationOf(
            "defmodule Impl do\n  @doc \"The target's.\"\n  def run(x), do: x\nend\n\n" +
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      @deprecated \"Use old/1.\"\n      def run(x), do: x\n      defoverridable run: 1\n    end\n  end\nend\n\n" +
                "defmodule M do\n  use Gen\n\n  @deprecated \"Use go/1.\"\n  defdelegate r<caret>un(x), to: Impl\nend\n"
        )

        assertTrue("Expected its own deprecation, got: $documentation", "Use go/1." in documentation)
        assertFalse("Expected no other deprecation, got: $documentation", "Use old/1." in documentation)
    }

    fun testADelegationOverAUsesDeprecatedDefaultShowsItsOwnDeprecationWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverAUsesDeprecatedDefaultShowsItsOwnDeprecation)

    fun testADelegationOverAUsesDeprecatedDelegationShowsItsOwnDeprecation() {
        val documentation = documentationOf(
            "defmodule Impl do\n  @doc \"The target's.\"\n  def run(x), do: x\nend\n\n" +
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      @deprecated \"Use old/1.\"\n      defdelegate run(x), to: Impl\n      defoverridable run: 1\n    end\n  end\nend\n\n" +
                "defmodule M do\n  use Gen\n\n  @deprecated \"Use go/1.\"\n  defdelegate r<caret>un(x), to: Impl\nend\n"
        )

        assertTrue("Expected its own deprecation, got: $documentation", "Use go/1." in documentation)
        assertFalse("Expected no other deprecation, got: $documentation", "Use old/1." in documentation)
    }

    fun testADelegationOverAUsesDeprecatedDelegationShowsItsOwnDeprecationWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverAUsesDeprecatedDelegationShowsItsOwnDeprecation)

    /** `run/1` is one function, and its first clause's `@doc false` hides it. */
    fun testADelegationBesideAClauseWithDocFalseSaysItIsHidden() {
        val documentation = documentationOf(
            "defmodule Impl do\n  @doc \"The target's.\"\n  def run(x), do: x\nend\n\n" +
                "defmodule M do\n  @doc false\n  def run(:stop), do: :ok\n\n  defdelegate r<caret>un(x), to: Impl\nend\n"
        )

        assertTrue("Expected the hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    fun testADelegationBesideAClauseWithDocFalseSaysItIsHiddenWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationBesideAClauseWithDocFalseSaysItIsHidden)

    fun testADelegationBesideAClauseWithImplAndNoCallbackSaysItIsHidden() {
        val documentation = documentationOf(
            delegating("@impl true\n  def fetch(:stop), do: :ok\n\n  defdelegate f<caret>etch(k), to: Impl", "@callback other(term) :: term", "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    fun testADelegationBesideAClauseWithImplAndNoCallbackSaysItIsHiddenWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationBesideAClauseWithImplAndNoCallbackSaysItIsHidden)

    /** The target's docs are shown, not the callback's, and Elixir still hides the function. */
    fun testADelegationBesideAClauseWithImplAndADocumentedTargetSaysItIsHidden() {
        val documentation = documentationOf(
            delegating("@impl true\n  def fetch(:stop), do: :ok\n\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the hiding line, got: $documentation", NOT_PUBLIC in documentation)
        assertTrue("Expected the target's doc, got: $documentation", "The target's." in documentation)
        assertFalse("Expected no callback's doc, got: $documentation", "Fetches." in documentation)
    }

    fun testADelegationBesideAClauseWithImplAndADocumentedTargetSaysItIsHiddenWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationBesideAClauseWithImplAndADocumentedTargetSaysItIsHidden)

    fun testADelegationWithImplAndNoCallbackShowsItsTargetsDocsAlone() {
        val documentation = documentationOf(
            delegating("@impl true\n  defdelegate f<caret>etch(k), to: Impl", "@callback other(term) :: term", "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the target's doc, got: $documentation", "The target's." in documentation)
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
        assertListed(documentation)
    }

    fun testADelegationWithImplAndNoCallbackShowsItsTargetsDocsAloneWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationWithImplAndNoCallbackShowsItsTargetsDocsAlone)

    fun testADelegationShowsItsDeprecation() {
        val documentation = documentationOf(
            delegating("@deprecated \"Use get.\"\n  defdelegate f<caret>etch(k), to: Impl", FETCH, "@doc \"The target's.\"\n  def fetch(k), do: k")
        )

        assertTrue("Expected the deprecation, got: $documentation", "Use get." in documentation)
    }

    fun testADelegationShowsItsDeprecationWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationShowsItsDeprecation)

    /** One `quote` writes the delegation in two modules, so what it delegates to is asked of the module used. */
    fun testAnInjectedDelegationShowsTheCallbacksDocsOnlyWhereItsOwnModulesTargetHasNoneWithTheExpanderOn() = withTheExpanderOn {
        for (documented in listOf("A", "B")) {
            for (used in listOf("A", "B")) {
                val documentation = documentationOf(
                    injectedInTwoModules(listOf("fetch(k)"), "$used.f<caret>etch(1)") { module ->
                        (if (module == documented) "@doc \"The target's.\"\n  " else "") + "def fetch(k), do: k"
                    }
                )

                assertTrue("Expected $used's own target, got: $documentation", "Delegates to <a href=\"psi_element://$used.Impl.fetch/1\">" in documentation)
                if (used == documented) {
                    assertNoStandIn(documentation, "@callback fetch(term)")
                } else {
                    assertStandsIn(documentation, "$used.fetch/1", "Worker", "@callback fetch(term) :: term", "Fetches.")
                }
            }
        }
    }

    /** Also for the function beside the one called, and where the call is at an arity neither has. */
    fun testAnInjectedDelegationDelegatesToWhatItsOwnModuleSaysWithTheExpanderOn() = withTheExpanderOn {
        for ((used, other) in listOf("A" to "B", "B" to "A")) {
            for (arguments in listOf("1", "1, 2", "1, 2, 3")) {
                val documentation = documentationOf(
                    injectedInTwoModules(listOf("fetch(k)", "fetch(k, l)"), "$used.f<caret>etch($arguments)") { "def fetch(k), do: k\n  def fetch(k, l), do: {k, l}" }
                )

                for (arity in 1..2) {
                    assertTrue("Expected fetch/$arity's target, got: $documentation", "psi_element://$used.Impl.fetch/$arity" in documentation)
                }
                assertFalse("Expected nothing of the other module's, got: $documentation", "$other.Impl" in documentation)
            }
        }
    }

    /** The target is itself injected and delegates on at `fetch/1`, so docs of its target's `fetch/2` are not its. */
    fun testAnInjectedDelegationToAnInjectedOneShowsTheCallbacksDocsWithTheExpanderOn() = withTheExpanderOn {
        for (used in listOf("A", "B")) {
            val documentation = documentationOf(
                "defmodule Mid do\n  defmacro __using__(_) do\n    quote do\n      defdelegate fetch(k), to: __MODULE__.Deep\n    end\n  end\nend\n\n" +
                    listOf("A", "B").joinToString("") {
                        "defmodule $it.Impl.Deep do\n  def fetch(k), do: k\n\n  @doc \"The other arity's.\"\n  def fetch(k, l), do: {k, l}\nend\n\n"
                    } +
                    injectedInTwoModules(listOf("fetch(k)"), "$used.f<caret>etch(1)") { "use Mid" }
            )

            assertStandsIn(documentation, "$used.fetch/1", "Worker", "@callback fetch(term) :: term", "Fetches.")
        }
    }

    /** The nested module's own clause has no doc, and a hidden one its own `use` injects isn't its own. */
    fun testAClauseANestedUseInjectsLeavesTheNestedModulesCallbackDocsWithTheExpanderOn() = withTheExpanderOn {
        val inner = "defmodule Inner do\n  @behaviour Greeter\n  use Greets\n\n  @impl true\n  def greet(x), do: x\nend"

        for ((outer, hooks) in listOf(
            inner to "",
            "use Hooks" to "defmodule Hooks do\n  defmacro __using__(_) do\n    quote do\n${inner.prependIndent("      ")}\n    end\n  end\nend\n\n",
        )) {
            val documentation = documentationOf(
                "defmodule Greeter do\n  @doc \"Greets.\"\n  @callback greet(term) :: term\nend\n\n" +
                    "defmodule Greets do\n  defmacro __using__(_) do\n    quote do\n      @doc false\n      def greet(:x), do: :x\n    end\n  end\nend\n\n" +
                    "${hooks}defmodule Outer do\n${outer.prependIndent("  ")}\nend\n\ndefmodule User do\n  def u, do: Outer.Inner.gr<caret>eet(1)\nend\n"
            )

            assertStandsIn(documentation, "Outer.Inner.greet/1", "Greeter", "@callback greet(term) :: term", "Greets.")
        }
    }

    /** `A` and `B` each use a `quote` that delegates each of [heads] to their own `Impl`, whose body is [target]; then [call]. */
    private fun injectedInTwoModules(heads: List<String>, call: String, target: (String) -> String): String =
        "defmodule Worker do\n  @doc \"Fetches.\"\n  @callback fetch(term) :: term\nend\n\n" +
            "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      @behaviour Worker\n${heads.joinToString("") { "      defdelegate $it, to: __MODULE__.Impl\n" }}    end\n  end\nend\n\n" +
            listOf("A", "B").joinToString("") { "defmodule $it.Impl do\n  ${target(it)}\nend\n\ndefmodule $it do\n  use Gen\nend\n\n" } +
            "defmodule User do\n  def u, do: $call\nend\n"

    /** Expanded, the head defines `f/3` alone, though it is written as one argument or more. */
    fun testAHeadWithASplicedListImplementsTheCallbackOfItsOwnArityWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            implementing(
                "args = [1, 2]\n  def f<caret>(a, unquote_splicing(args)), do: a",
                "@doc \"One.\"\n  @callback f(term) :: term\n  @doc \"Three.\"\n  @callback f(term, term, term) :: term"
            )
        )

        assertStandsIn(documentation, "M.f/3", "B", "@callback f(term, term, term) :: term", "Three.")
        assertListed(documentation, "B.f/3")
    }

    // A `defdelegate` with a list of heads

    /** Elixir defines a function for each head of the list, each an implementation of its own callback. */
    fun testADelegationOfAListOfHeadsShowsItsCallbacksDocsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(delegating("@impl true\n  defdelegate [f<caret>etch(k)], to: Impl", FETCH, "def fetch(k), do: k"))

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testACallOfADelegationOfAListOfHeadsShowsItsCallbacksDocsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            delegating("@impl true\n  defdelegate [fetch(k)], to: Impl", FETCH, "def fetch(k), do: k") +
                "\ndefmodule User do\n  def f, do: M.f<caret>etch(1)\nend\n"
        )

        assertStandsIn(documentation, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(documentation, "B.fetch/1")
    }

    fun testEachHeadOfADelegationsListNamesItsOwnCallbackWithTheExpanderOn() = withTheExpanderOn {
        val callbacks = "$FETCH\n  @doc \"Stops.\"\n  @callback stop(term) :: term"
        val target = "def fetch(k), do: k\n  def stop(s), do: s"
        val fetch = documentationOf(delegating("@impl true\n  defdelegate [f<caret>etch(k), stop(s)], to: Impl", callbacks, target))
        val stop = documentationOf(delegating("@impl true\n  defdelegate [fetch(k), st<caret>op(s)], to: Impl", callbacks, target))

        assertStandsIn(fetch, "M.fetch/1", "B", "@callback fetch(term) :: term", "Fetches.")
        assertListed(fetch, "B.fetch/1")
        assertFalse("Expected no docs of stop/1's callback, got: $fetch", "Stops." in fetch)
        assertStandsIn(stop, "M.stop/1", "B", "@callback stop(term) :: term", "Stops.")
        assertListed(stop, "B.stop/1")
        assertFalse("Expected no docs of fetch/1's callback, got: $stop", "Fetches." in stop)
    }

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

    /** [implementing] with [definition], a delegation to a module `Impl` that defines [target]. */
    private fun delegating(definition: String, callbacks: String, target: String): String =
        "defmodule Impl do\n  $target\nend\n\n" + implementing(definition, callbacks)

    /** `M.fetch/1` implements `B.fetch/1` over a default of its own, written `@doc false`. */
    private fun ownDefault(): String =
        implementing("@doc false\n  def fetch(_), do: nil\n\n  defoverridable fetch: 1\n\n  @impl true\n  def f<caret>etch(k), do: k", FETCH)

    /** IEx's line for [function], then the [head] and [doc] of [behaviour]'s callback, and no line hiding it. */
    private fun assertStandsIn(documentation: String, function: String, behaviour: String, head: String, doc: String?) {
        val line = "<code>$function</code> has no docs but is a callback for behaviour <code>$behaviour</code>. Showing callback docs instead."

        assertTrue("Expected $line, got: $documentation", line in documentation)
        val shown = documentation.substringAfter(line)
        assertTrue("Expected the head $head, got: $shown", head in shown)
        doc?.let { assertTrue("Expected the doc $it, got: $shown", it in shown) }
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    private fun assertNoStandIn(documentation: String, callbacks: String) {
        assertFalse("Expected no callback docs, got: $documentation", "Showing callback docs" in documentation)
        assertFalse("Expected no $callbacks, got: $documentation", callbacks in documentation)
    }

    private fun assertHidden(documentation: String, reason: String) {
        assertTrue("Expected the hiding line, got: $documentation", NOT_PUBLIC in documentation)
        assertTrue("Expected the reason $reason, got: $documentation", reason in documentation.substringAfter(NOT_PUBLIC))
    }

    /** "Behaviors Implemented" lists exactly [callbacks], in order, each once; with none it isn't shown. */
    private fun assertListed(documentation: String, vararg callbacks: String) = assertListedAs(documentation, *callbacks.map(::linkedCallback).toTypedArray())

    /** "Behaviors Implemented" lists exactly [items], in order; with none it isn't shown. */
    private fun assertListedAs(documentation: String, vararg items: String) = assertCallbacksListed(documentation, *items)

    private companion object {
        const val NOT_PUBLIC = "Not part of the public API"
        const val DELEGATES_TO = "Delegates to <a href=\"psi_element://Impl.fetch/1\">"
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
