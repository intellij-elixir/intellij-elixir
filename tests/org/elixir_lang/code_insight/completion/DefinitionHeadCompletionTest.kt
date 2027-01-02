package org.elixir_lang.code_insight.completion

import com.intellij.openapi.application.ReadAction
import org.elixir_lang.beam.BeamBytes
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.quickDocumentationOf
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.model.psi.callback.BeamOnly

/**
 * What basic completion offers at the name of a `def`, `defp`, `defmacro` or `defmacrop` being written in a module: the
 * module's own definitions of that form, and where the form is `def` or `defmacro`, the callbacks, or macro callbacks,
 * of its `@behaviour`s that no clause written in the module defines, each name inserted alone. A behaviour held as a
 * `.beam` gives the callbacks the `.beam` lists, each as its attached source writes it. The expander keeps the
 * behaviours and the definitions; with the setting off the walk, which reads no behaviour, offers none of them, as before.
 */
class DefinitionHeadCompletionTest : ExpanderSettingTestCase() {
    fun testADefHeadTheWalkOffersNone() = assertNoneOffered("def <caret>")

    fun testADefHeadOffersTheCallbacksAndTheModulesPublicFunctionsWithTheExpanderOn() =
        withTheExpanderOn {
            configure("def <caret>")
            val offered = myFixture.shownLookupStrings()

            assertContainsElements(offered, "ping", "pong", "helper")
            assertDoesntContain(offered, "mac", "secret", "own_macro")
        }

    fun testATypedNameTheWalkOffersNone() = assertNoneOffered("def p<caret>")

    fun testATypedNameOffersThoseStartingWithItWithTheExpanderOn() = withTheExpanderOn {
        configure("def p<caret>")
        val offered = myFixture.shownLookupStrings()

        // The platform's matcher also matches a name with a word that has the typed text inside it, as `hel|p|er`.
        assertEquals(listOf("ping", "pong"), offered.filter { it.startsWith("p") }.sorted())
        assertDoesntContain(offered, "mac", "secret", "own_macro")
    }

    fun testATypedNameTheWalkInsertsNone() = assertNoneOffered("def pi<caret>")

    fun testANameIsInsertedAloneWithTheExpanderOn() = withTheExpanderOn {
        configure("def pi<caret>")
        myFixture.completeBasic()

        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("\n  def ping\nend\n"))
    }

    fun testACallbackAWrittenClauseDefinesTheWalkOffersNone() = assertNoneOffered("def pon<caret>")

    fun testACallbackAWrittenClauseDefinesIsOfferedOnceAsThatClauseWithTheExpanderOn() =
        withTheExpanderOn {
            configure("def pon<caret>")
            val items = myFixture.shownLookup().items

            assertEquals(listOf("pong"), items.map { it.lookupString })
            assertEquals("user.ex", ReadAction.computeBlocking<String?, Throwable> { items.single().psiElement?.containingFile?.name })
        }

    fun testADefmacroHeadTheWalkOffersNone() = assertNoneOffered("defmacro <caret>")

    fun testADefmacroHeadOffersTheMacroCallbacksAndTheModulesPublicMacrosWithTheExpanderOn() =
        withTheExpanderOn {
            configure("defmacro <caret>")
            val offered = myFixture.shownLookupStrings()

            assertContainsElements(offered, "mac", "own_macro")
            assertDoesntContain(offered, "ping", "pong", "helper", "secret")
        }

    fun testADefpHeadTheWalkOffersNone() = assertNoneOffered("defp <caret>")

    fun testADefpHeadOffersTheModulesPrivateFunctionsAndNoCallbackWithTheExpanderOn() =
        withTheExpanderOn {
            configure("defp <caret>")
            val offered = myFixture.shownLookupStrings()

            assertContainsElements(offered, "secret")
            assertDoesntContain(offered, "ping", "pong", "helper", "mac", "own_macro")
        }

    fun testTheNameBeingWrittenIsNotOffered() = assertNoneOffered("def zq<caret>")

    fun testTheNameBeingWrittenIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure("def zq<caret>")

        assertEmpty(myFixture.shownLookupStrings())
    }

    fun testANameWithAGuardAfterTheCaretTheWalkOffersNone() {
        configureServer(GUARDED)

        assertDoesntContain(myFixture.shownLookupStrings(), "later")
    }

    fun testANameWithAGuardAfterTheCaretOffersTheModulesLaterFunctionsWithTheExpanderOn() = withTheExpanderOn {
        configureServer(GUARDED)

        assertContainsElements(myFixture.shownLookupStrings(), "later")
    }

    fun testANameWithADefaultAfterTheCaretTheWalkOffersNone() {
        configureServer(DEFAULTED)

        assertDoesntContain(myFixture.shownLookupStrings(), "later")
    }

    fun testANameWithADefaultAfterTheCaretOffersTheModulesLaterFunctionsWithTheExpanderOn() = withTheExpanderOn {
        configureServer(DEFAULTED)

        assertContainsElements(myFixture.shownLookupStrings(), "later")
    }

    fun testABodyIsNoHead() = assertNoneOffered("def f(x), do: pi<caret>")

    fun testABodyIsNoHeadWithTheExpanderOn() = withTheExpanderOn {
        assertNoneOffered("def f(x), do: pi<caret>")
    }

    fun testACompiledBehaviourWithNoSourceOffersNoCallback() {
        configureServer("@behaviour GenServer\n\n  def handle_<caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), SERVER_CALLBACKS)
    }

    fun testACompiledBehaviourWithNoSourceOffersItsCallbacksWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer("@behaviour GenServer\n\n  def handle_<caret>")

            assertContainsElements(myFixture.shownLookupStringsOnce(), SERVER_CALLBACKS)
        }

    /** `handle_continue` is no default `use GenServer` injects, so only the behaviour offers it. */
    fun testUseGenServerWithNoSourceOffersItsCallbacksOnceWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer("use GenServer\n\n  def handle_<caret>")

            assertContainsElements(myFixture.shownLookupStringsOnce(), SERVER_CALLBACKS)
        }

    fun testUseGenServerWithNoSourceOffersTheInjectedDefaultForItsCallbackWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer("use GenServer\n\n  def handle_<caret>")
            val item = myFixture.shownLookup().items.single { it.lookupString == "handle_call" }

            assertEquals("defmacro __using__(opts)", item.psiElement?.text?.substringBefore(" do"))
        }

    fun testAnErlangBehaviourOffersItsCallbacksWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer("@behaviour :gen_server\n\n  def handle_<caret>")

            assertContainsElements(myFixture.shownLookupStringsOnce(), SERVER_CALLBACKS)
        }

    fun testABehaviourPresentOnlyAsABeamOffersItsCallbacksWithTheExpanderOn() =
        withTheExpanderOn {
            BeamOnly.addTo(myFixture)
            configureServer("@behaviour BeamOnly.Beh\n\n  def <caret>")

            assertContainsElements(myFixture.shownLookupStringsOnce(), "perform", "documented")
        }

    /** A macro's callbacks are a `defmacro`'s, a function's a `def`'s, and neither a `defp`'s. */
    fun testEachFormOffersTheCallbacksItImplementsWithTheExpanderOn() =
        withTheExpanderOn {
            BeamOnly.addTo(myFixture)
            fun offeredAt(form: String): List<String> {
                configureServer("@behaviour BeamOnly.More\n\n  $form <caret>")

                return myFixture.shownLookupStringsOnce()
            }

            val functions = offeredAt("def")
            assertContainsElements(functions, "lower", "several", "same")
            assertDoesntContain(functions, "plain", "guarded")

            val macros = offeredAt("defmacro")
            assertContainsElements(macros, "plain", "guarded")
            assertDoesntContain(macros, "lower", "several", "same", "MACRO-plain")

            assertDoesntContain(offeredAt("defp"), "lower", "several", "same", "plain", "guarded")
        }

    fun testTakingACallbackWithNoSourceInsertsItsNameAloneWithTheExpanderOn() =
        withTheExpanderOn {
            BeamOnly.addTo(myFixture)
            configureServer("@behaviour BeamOnly.Beh\n\n  def perfo<caret>")
            myFixture.completeBasic()

            assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("\n  def perform\nend\n"))
        }

    fun testQuickDocumentationOfACallbackWithNoSourceIsTheCallbacksWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer("@behaviour GenServer\n\n  def handle_ca<caret>")
            val item = myFixture.shownLookup().items.single { it.lookupString == "handle_call" }
            val documentation = myFixture.quickDocumentationOf(project, item).orEmpty()

            assertTrue("Expected the callback, got: $documentation", "@callback handle_call(" in documentation)
            assertFalse("Expected nothing of the module's page, got: $documentation", "A behaviour module for implementing" in documentation)
        }

    fun testADefimplOfACompiledProtocolOffersItsFunctionsWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.configureByText("impl.ex", "defimpl String.Chars, for: Tuple do\n  def to_<caret>\nend\n")

            assertContainsElements(myFixture.shownLookupStringsOnce(), "to_string")
        }

    /** `defprotocol`'s `def` makes each `@callback`, so the protocol's source writes none. */
    fun testADefimplOfACompiledProtocolWithItsSourceOffersItsFunctionsWithTheExpanderOn() =
        withTheExpanderOn {
            attachSdkSources(module)

            for ((protocol, functions) in listOf("String.Chars" to listOf("to_string"), "Enumerable" to listOf("count", "member?", "reduce", "slice"))) {
                myFixture.configureByText("impl.ex", "defimpl $protocol, for: Tuple do\n  def <caret>\nend\n")

                assertContainsElements(myFixture.shownLookupStringsOnce(), functions)
            }
        }

    fun testACallbackAMacroWritesIsOfferedOnceWithTheBehavioursSourceWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addCompiledLibrary(
                """
                defmodule Compiled.Gen do
                  defmacro __using__(_) do
                    quote do
                      @callback made(term) :: term
                    end
                  end
                end

                defmodule Compiled do
                  use Compiled.Gen
                  @callback written(term) :: term
                end
                """.trimIndent(),
                CompiledBuild("Library"),
                sources = true,
            )
            configureServer("@behaviour Library\n\n  def <caret>")

            assertContainsElements(myFixture.shownLookupStringsOnce(), "made", "written")
        }

    /** What a `.beam`'s behaviour declares is read from its debug info. */
    fun testABehaviourWithNoDebugInfoOffersNoCallbackWithTheExpanderOn() =
        withTheExpanderOn {
            BeamOnly.addTo(myFixture)
            configureServer("@behaviour BeamOnly.NoDebugInfo\n\n  def <caret>")

            assertDoesntContain(myFixture.shownLookupStrings(), "unlisted")
        }

    fun testABehaviourStrippedOfItsDebugInfoOffersNoCallbackWithTheExpanderOn() =
        withTheExpanderOn {
            BeamOnly.addTo(myFixture, changed = mapOf("Beh" to BeamBytes.withoutChunk(BeamOnly.beam("Beh"), "Dbgi")))
            configureServer("@behaviour BeamOnly.Beh\n\n  def <caret>")

            assertDoesntContain(myFixture.shownLookupStrings(), "perform", "documented")
        }

    fun testACompiledBehaviourWithItsSourceOffersItsCallbacksWithTheExpanderOn() =
        withTheExpanderOn {
            attachSdkSources(module)
            configureServer("@behaviour GenServer\n\n  def handle_<caret>")

            assertContainsElements(myFixture.shownLookupStrings(), SERVER_CALLBACKS)
        }

    fun testUseGenServerTheWalkOffersNoCallback() {
        configureServer("use GenServer\n\n  def handle_cast(_request, state), do: {:noreply, state}\n\n  def <caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), "init", "handle_call")
    }

    fun testUseGenServerLeavesInitAndHandleCallOfferedWithTheExpanderOn() =
        withTheExpanderOn {
            attachSdkSources(module)
            configureServer("use GenServer\n\n  def handle_cast(_request, state), do: {:noreply, state}\n\n  def <caret>")

            assertContainsElements(myFixture.shownLookupStrings(), "init", "handle_call")
        }

    fun testUseGenServerOffersEachCallbackOnceWithTheExpanderOn() = withTheExpanderOn {
        attachSdkSources(module)
        configureServer("use GenServer\n\n  def <caret>")

        val offered = myFixture.shownLookupStringsOnce()

        assertContainsElements(offered, "init", "handle_call", "handle_info", "terminate", "code_change")
    }

    fun testAFunctionOfSeveralClausesTheWalkOffersNone() {
        configureServer("def two(1), do: 1\n  def two(2), do: 2\n\n  def <caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), "two")
    }

    fun testAFunctionOfSeveralClausesIsOfferedOnceWithTheExpanderOn() = withTheExpanderOn {
        configureServer("def two(1), do: 1\n  def two(2), do: 2\n\n  def <caret>")

        assertContainsElements(myFixture.shownLookupStringsOnce(), "two")
    }

    fun testAFunctionWhoseFirstClauseIsNotItsHeadTheWalkOffersNone() {
        configureServer(FIRST_CLAUSE_NOT_THE_HEAD)

        assertDoesntContain(myFixture.shownLookupStrings(), "two")
    }

    /** As completion offers a module's functions, a name stands for its bare head, not its first clause. */
    fun testAFunctionWhoseFirstClauseIsNotItsHeadIsOfferedAsItsHeadWithTheExpanderOn() =
        withTheExpanderOn {
            configureServer(FIRST_CLAUSE_NOT_THE_HEAD)
            val item = myFixture.shownLookup().items.single { it.lookupString == "two" }

            assertEquals("def two(n)", ReadAction.computeBlocking<String?, Throwable> { item.psiElement?.text })
            assertEquals("(n)", parameterTail(item))
        }

    fun testADefHeadInAQuoteOffersNone() = assertNoneOffered("defmacro __using__(_) do\n    quote do\n      def <caret>\n    end\n  end")

    fun testADefHeadInAQuoteOffersNoneWithTheExpanderOn() = withTheExpanderOn {
        assertNoneOffered("defmacro __using__(_) do\n    quote do\n      def <caret>\n    end\n  end")
    }

    fun testADefHeadInAProtocolOffersItsOtherFunctionsWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.configureByText("proto.ex", "defprotocol Proto do\n  def size(t)\n\n  def <caret>\nend\n")

            assertContainsElements(myFixture.shownLookupStringsOnce(), "size")
        }

    fun testADefHeadInAProtocolTheWalkOffersNone() {
        myFixture.configureByText("proto.ex", "defprotocol Proto do\n  def size(t)\n\n  def <caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "size")
    }

    fun testACallbackOfABehaviourWhoseBodyRaisedTheWalkOffersNone() {
        configureRaisedBehaviour(CALLBACK_HEAD, "  def raised_c<caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), "raised_callback")
    }

    /** Elixir loads no module whose body raised, yet the callbacks it declared before the raise are what it held. */
    fun testACallbackOfABehaviourWhoseBodyRaisedIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        configureRaisedBehaviour(CALLBACK_HEAD, "  def raised_c<caret>")

        assertEquals(listOf("raised_callback"), myFixture.shownLookupStrings())
    }

    fun testAMacroCallbackOfABehaviourWhoseBodyRaisedTheWalkOffersNone() {
        configureRaisedBehaviour(MACRO_CALLBACK_HEAD, "  defmacro raised_m<caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), "raised_macro")
    }

    fun testAMacroCallbackOfABehaviourWhoseBodyRaisedIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        configureRaisedBehaviour(MACRO_CALLBACK_HEAD, "  defmacro raised_m<caret>")

        assertEquals(listOf("raised_macro"), myFixture.shownLookupStrings())
    }

    /**
     * [typed] in place of [head] in a module whose `@behaviour` is `Raised`, whose body raises after its callbacks. The
     * struct literal that raises in `RaisedReader` is in a file of its own, so the expansion reaches the head.
     */
    private fun configureRaisedBehaviour(head: String, typed: String) {
        myFixture.addFileToProject(
            "lib/raised.ex",
            """
            defmodule Raised do
              @moduledoc "The raised module."
              defstruct [:raised_field]

              @doc "The raised callback."
              @callback raised_callback(term) :: term
              @macrocallback raised_macro(term) :: term

              @doc "The raised function."
              def raised_function(x), do: x

              def go, do: su
            end
            """.trimIndent() + "\n"
        )
        myFixture.addFileToProject(
            "lib/raised_reader.ex",
            """
            defmodule RaisedReader do
              def field, do: %Raised{raised_field: 1}
            end
            """.trimIndent() + "\n"
        )
        myFixture.configureByText(
            "raised_behaviour.ex",
            """
            defmodule RaisedBehaviour do
              @behaviour Raised
            $CALLBACK_HEAD
            $MACRO_CALLBACK_HEAD
            end
            """.trimIndent().replace(head, typed) + "\n"
        )
    }

    private fun assertNoneOffered(head: String) {
        configure(head)

        assertDoesntContain(myFixture.shownLookupStrings(), NAMES)
    }

    private fun configure(head: String) {
        myFixture.addFileToProject(
            "lib/beh.ex",
            "defmodule Beh do\n  @callback ping(term) :: term\n  @callback pong() :: term\n  @macrocallback mac(term) :: Macro.t()\nend\n"
        )
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n" +
                "  @behaviour Beh\n\n" +
                "  def pong, do: :ok\n" +
                "  def helper(x), do: x\n" +
                "  defp secret, do: :ok\n" +
                "  defmacro own_macro(x), do: x\n\n" +
                "  $head\n" +
                "end\n"
        )
    }

    private fun configureServer(body: String) {
        myFixture.configureByText("server.ex", "defmodule Server do\n  $body\nend\n")
    }

    private companion object {
        val NAMES = listOf("ping", "pong", "helper", "mac", "secret", "own_macro")
        val SERVER_CALLBACKS = listOf("handle_call", "handle_cast", "handle_info", "handle_continue")

        /** `RaisedBehaviour`'s implementation of `Raised`'s callback. */
        const val CALLBACK_HEAD = "  def raised_callback(x), do: x"

        /** `RaisedBehaviour`'s implementation of `Raised`'s macro callback. */
        const val MACRO_CALLBACK_HEAD = "  defmacro raised_macro(x), do: x"

        /** A caret before a guarded head's name, and a function written after it. */
        const val GUARDED = "def <caret>zz(x) when x > 1 do\n    x\n  end\n\n  def later(y), do: y"

        /** A caret before the name of a head with a default, and a function written after it. */
        const val DEFAULTED = "def <caret>zz(x \\\\ 1), do: x\n\n  def later(y), do: y"

        /** `two`'s first clause is `two/2`'s; its bare head, `two/1`'s, comes after. */
        const val FIRST_CLAUSE_NOT_THE_HEAD =
            "def two(a, b), do: {a, b}\n  def two(n)\n  def two(1), do: 1\n  def two(n), do: n\n\n  def <caret>"
    }
}
