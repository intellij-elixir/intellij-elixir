package org.elixir_lang.code_insight

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.OverriddenDefaults

/** A function a module overrides keeps the parameters Elixir recorded from the clauses it overrides. */
class OverriddenParameterInfoTest : ExpanderSettingTestCase() {
    /**
     * `GenServer.__using__` defines `handle_call/3` first and makes it overridable, so Elixir names its parameters from
     * that clause: `msg, from, state`.
     */
    fun testAGenServerCallbackIsNamedByTheDefaultItOverridesWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(
            listOf("msg, from, state"),
            shown(
                """
                defmodule Server do
                  use GenServer

                  def handle_call(:get, _from, state), do: {:reply, state, state}
                end

                defmodule Caller do
                  def calls(x), do: Server.handle_call(x<caret>, x, x)
                end
                """.trimIndent()
            )
        )
    }

    /** The clause the `use` defines and makes overridable comes first, so its head names the parameter. */
    fun testAnOverriddenClauseNamesTheParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(
            listOf("a"),
            shown(
                """
                defmodule Injecting do
                  defmacro __using__(_) do
                    quote do
                      def f(a), do: a
                      defoverridable f: 1
                    end
                  end
                end

                defmodule Using do
                  use Injecting

                  def f(b), do: b
                end

                defmodule Caller do
                  def calls(x), do: Using.f(x<caret>)
                end
                """.trimIndent()
            )
        )
    }

    fun testAFunctionBetweenTheAritiesOfAnotherIsListedBesideIt() = onTheWalk { assertGaps(OverriddenDefaults.Place.PROJECT) }

    fun testAFunctionBetweenTheAritiesOfAnotherIsListedBesideItWithTheExpanderOn() =
        withTheExpanderOn { assertGaps(OverriddenDefaults.Place.PROJECT) }

    fun testACompiledFunctionBetweenTheAritiesOfAnotherIsListedBesideIt() =
        onTheWalk { assertGaps(OverriddenDefaults.Place.COMPILED_WITH_SOURCE) }

    fun testACompiledFunctionBetweenTheAritiesOfAnotherIsListedBesideItWithTheExpanderOn() =
        withTheExpanderOn { assertGaps(OverriddenDefaults.Place.COMPILED_WITH_SOURCE) }

    fun testACompiledFunctionWithNoSourceIsListedBesideTheOneItsArityIsBetween() =
        onTheWalk { assertGaps(OverriddenDefaults.Place.COMPILED) }

    fun testACompiledFunctionWithNoSourceIsListedBesideTheOneItsArityIsBetweenWithTheExpanderOn() =
        withTheExpanderOn { assertGaps(OverriddenDefaults.Place.COMPILED) }

    fun testAFunctionOverAUsesDefaultIsListedBesideIt() = onTheWalk(::assertItems)

    fun testAFunctionOverAUsesDefaultIsListedBesideItWithTheExpanderOn() = withTheExpanderOn(::assertItems)

    /** A call may still get another argument, so each function of its name is listed at each arity, as Elixir records it. */
    private fun assertGaps(place: OverriddenDefaults.Place) {
        OverriddenDefaults.addGaps(myFixture, place)

        assertEachShows(setOf("a, b \\\\ 1, c \\\\ 2", "x, y"), "Gaps.f(1<caret>)", "Gaps.f(1, 2<caret>)", "Gaps.f(1, 2, 3<caret>)")
    }

    private fun assertItems() {
        myFixture.addFileToProject("items.ex", OverriddenDefaults.ITEMS)

        assertEachShows(setOf("struct, opts \\\\ []", "only"), "Items.insert(1<caret>)", "Items.insert(1, <caret>)", "Items.insert(1, 2<caret>)")
    }

    private fun assertEachShows(signatures: Set<String>, vararg calls: String) {
        assertEquals(
            calls.joinToString("\n") { "$it $signatures" },
            calls.joinToString("\n") { "$it ${shown(OverriddenDefaults.caller(it)).sortedBy(signatures.toList()::indexOf)}" },
        )
    }

    private fun shown(text: String): List<String> = myFixture.parameterInfoSignaturesIn("overridden.ex", text)
}
