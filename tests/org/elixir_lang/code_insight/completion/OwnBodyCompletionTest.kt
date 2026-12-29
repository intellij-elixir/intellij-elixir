package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What completion offers of the definitions written in the caret's own module or `quote` body where the expansion
 * reaches no module for it, of a function each branch of a module-body condition defines, and of the name being typed.
 */
class OwnBodyCompletionTest : ExpanderSettingTestCase() {
    fun testAFunctionOfAnImplementationOfAMissingProtocolInsertsItsParametersOnTheWalk() = onTheWalk {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(MISSING_PROTOCOL_IMPLEMENTATION))
    }

    /** Elixir raises at the `defimpl` of a protocol that doesn't exist, before its body is expanded. */
    fun testAFunctionOfAnImplementationOfAMissingProtocolInsertsItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(MISSING_PROTOCOL_IMPLEMENTATION))
    }

    fun testAFunctionOfAnImplementationOfAMissingProtocolAQuoteWritesInsertsItsParametersOnTheWalk() = onTheWalk {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(QUOTED_MISSING_PROTOCOL_IMPLEMENTATION))
    }

    fun testAFunctionOfAnImplementationOfAMissingProtocolAQuoteWritesInsertsItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(QUOTED_MISSING_PROTOCOL_IMPLEMENTATION))
        }

    fun testAFunctionOfAnImplementationOfAMissingProtocolInAModuleInsertsItsParametersOnTheWalk() = onTheWalk {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(NESTED_MISSING_PROTOCOL_IMPLEMENTATION))
    }

    /** The `defimpl` raises in `Outer`'s body, so its own body runs in no module, `Outer` least of all. */
    fun testAFunctionOfAnImplementationOfAMissingProtocolInAModuleInsertsItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(NESTED_MISSING_PROTOCOL_IMPLEMENTATION))
        }

    /** `Kernel.defimpl`, written qualified, is the `defimpl` the unqualified call dispatches to. */
    fun testAFunctionOfAnImplementationOfAMissingProtocolAQuoteWritesQualifiedInsertsItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            val qualified = QUOTED_MISSING_PROTOCOL_IMPLEMENTATION.replace("defimpl Elixir.Proto", "Kernel.defimpl Elixir.Proto")
            assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", inserted(qualified))
        }

    fun testAFunctionAQuoteNoModuleUsesDefinesIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offeredInUnusedQuote(), "own_kay")
    }

    /** No module uses `U`, so nothing injects the quote, yet its own `own_kay` is written. */
    fun testAFunctionAQuoteNoModuleUsesDefinesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredInUnusedQuote(), "own_kay")
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_if", local = true)
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_if", local = true)
    }

    fun testAFunctionBothBranchesOfAnIfDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_if", local = false)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_unless", local = true)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_unless", local = true)
    }

    fun testAFunctionBothBranchesOfAnUnlessDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_unless", local = false)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceLocallyOnTheWalk() = onTheWalk {
        assertOfferedOnce("forked_case", local = true)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceLocallyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_case", local = true)
    }

    fun testAFunctionBothBranchesOfACaseDefineIsOfferedOnceRemotelyWithTheExpanderOn() = withTheExpanderOn {
        assertOfferedOnce("forked_case", local = false)
    }

    /** Elixir raises at a call in a module's body of a function the module defines. */
    fun testACallInAModuleBodyIsOfferedNoneOfItsModulesFunctionsWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(
            myFixture.shownLookupStrings(
                "queue.ex",
                "defmodule Queue do\n  def own_snoc(q, x), do: {q, x}\n\n  if true, do: own_sno<caret>\n\n  def own_snox(q), do: q\nend\n",
            ),
            "own_snoc",
            "own_snox",
        )
    }

    /** Nor is one a macro's output makes in the body of the module that uses it, as one in a `def` it writes is. */
    fun testACallAQuoteRunsInAModuleBodyIsOfferedNoneOfItsModulesFunctionsWithTheExpanderOn() = withTheExpanderOn {
        fun offered(quoted: String): List<String> =
            myFixture.shownLookupStrings(
                "queue.ex",
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      $quoted\n    end\n  end\nend\n\n" +
                    "defmodule Queue do\n  def own_snoc(q, x), do: {q, x}\n  def own_snox(q), do: q\n\n  use Gen\nend\n",
            )

        assertDoesntContain(offered("if true, do: own_sno<caret>"), "own_snoc", "own_snox")
        assertContainsElements(offered("def run, do: own_sno<caret>"), "own_snoc", "own_snox")
        assertContainsElements(offered("def run do\n        <caret>\n      end"), "own_snoc", "own_snox")
    }

    fun testANameTypedAsAMatchsValueIsNotOfferedAsAVariableOnTheWalk() = onTheWalk {
        assertEquals(listOf("forked_if"), offeredInRun("x = forked_i<caret>"))
    }

    /** The name being typed is not offered as a binding of itself. */
    fun testANameTypedAsAMatchsValueIsNotOfferedAsAVariableWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("forked_if"), offeredInRun("x = forked_i<caret>"))
    }

    fun testANameTypedInAPatternIsNotOfferedAsAVariableOnTheWalk() = onTheWalk {
        assertEquals(listOf("forked_if"), offeredInRun("{forked_i<caret>} = y"))
    }

    fun testANameTypedInAPatternIsNotOfferedAsAVariableWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("forked_if"), offeredInRun("{forked_i<caret>} = y"))
    }

    /** What is offered at [line], the body of `Plain.run(y)`, beside `Plain.forked_if/1`. */
    private fun offeredInRun(line: String): List<String> =
        myFixture.shownLookupStrings(
            "plain.ex",
            "defmodule Plain do\n  def forked_if(x), do: x\n\n  def run(y) do\n    $line\n  end\nend\n"
        )

    /**
     * That [name], less its last letter, typed in `Branched.run` in place of its call, locally or on `Branched`, offers
     * [name] alone.
     */
    private fun assertOfferedOnce(name: String, local: Boolean) {
        val qualifier = if (local) "" else "Branched."
        myFixture.configureByText(
            "branched.ex",
            BRANCHED.replace("_ = $qualifier$name(1)\n", "_ = $qualifier${name.dropLast(1)}<caret>\n")
        )

        assertEquals(listOf(name), myFixture.shownLookupStrings())
    }

    /** The line `own_snoc` is completed on in [text]. */
    private fun inserted(text: String): String {
        myFixture.configureByText("written.ex", text.trimIndent() + "\n")
        myFixture.chooseItem(null, "own_snoc")

        return myFixture.file.text.lines().first { "def run" in it }.trim()
    }

    private fun offeredInUnusedQuote(): List<String> = myFixture.shownLookupStrings("u.ex", UNUSED_QUOTE.trimIndent() + "\n")

    private companion object {
        /** `__MODULE__.own_sn|` in a `defimpl` of `Proto`, which no module defines. */
        const val MISSING_PROTOCOL_IMPLEMENTATION = """
            defimpl Proto, for: Written do
              def own_snoc(q, x), do: {q, x}
              def own_snox(q), do: q
              def run(a, b), do: __MODULE__.own_sn<caret>
            end
        """

        /** [MISSING_PROTOCOL_IMPLEMENTATION] written by a `quote` that `Writes` injects. */
        const val QUOTED_MISSING_PROTOCOL_IMPLEMENTATION = """
            defmodule Writer do
              defmacro write() do
                quote do
                  defimpl Elixir.Proto, for: Elixir.Written do
                    def own_snoc(q, x), do: {q, x}
                    def own_snox(q), do: q
                    def run(a, b), do: __MODULE__.own_sn<caret>
                  end
                end
              end
            end

            defmodule Writes do
              require Writer

              Writer.write()
            end
        """

        /** [MISSING_PROTOCOL_IMPLEMENTATION] in `Outer`'s body, beside `Outer.own_snack/1`. */
        const val NESTED_MISSING_PROTOCOL_IMPLEMENTATION = """
            defmodule Outer do
              def own_snack(q), do: q

              defimpl Proto, for: Written do
                def own_snoc(q, x), do: {q, x}
                def own_snox(q), do: q
                def run(a, b), do: __MODULE__.own_sn<caret>
              end
            end
        """

        /** `own_k|` in a `quote` that defines `own_kay/1`, returned by `U.__using__/1`, which no module uses. */
        const val UNUSED_QUOTE = """
            defmodule U do
              defmacro __using__(_) do
                quote do
                  def own_kay(x), do: x
                  def f(y), do: own_k<caret>
                end
              end
            end
        """

        /** `Branched`, each function defined in both branches of a condition the expander can't decide and called in `run`. */
        val BRANCHED =
            """
            defmodule Branched do
              if System.get_env("BRANCH") do
                def forked_if(x), do: x
              else
                def forked_if(x), do: {x}
              end

              unless System.get_env("BRANCH") do
                def forked_unless(x), do: x
              else
                def forked_unless(x), do: {x}
              end

              case System.get_env("BRANCH") do
                nil ->
                  def forked_case(x), do: x

                _ ->
                  def forked_case(x), do: {x}
              end

              def run do
                _ = forked_if(1)
                _ = Branched.forked_if(1)
                _ = forked_unless(1)
                _ = Branched.forked_unless(1)
                _ = forked_case(1)
                _ = Branched.forked_case(1)
              end
            end
            """.trimIndent() + "\n"
    }
}
