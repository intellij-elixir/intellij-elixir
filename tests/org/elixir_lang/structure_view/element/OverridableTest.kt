package org.elixir_lang.structure_view.element

import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.structure_view.structureViewElements

/** The rows the structure view shows under a `defoverridable`: the name of each entry, and its arity where that is written. */
class OverridableTest : LightTestCase() {
    fun testEachEntryHasARow() = assertRows("init: 1, stop: 2", "init" to 1, "stop" to 2)

    fun testAnEntryInBracketsHasARow() = assertRows("[init: 1]", "init" to 1)

    fun testAVariableForTheArityLeavesTheRowWithoutOne() = assertRows("init: arity, stop: 2", "init" to null, "stop" to 2)

    fun testAKeyInQuotesHasItsName() = assertRows("\"hello world\": 1", "hello world" to 1)

    fun testABehaviourHasNoRow() = assertRows("Shop.Behaviour")

    private fun assertRows(entries: String, vararg rows: Pair<String, Int?>) {
        myFixture.configureByText("till.ex", "defmodule Till do\n  defoverridable $entries\nend\n")

        assertEquals(
            rows.toList(),
            structureViewElements<CallReference>(myFixture.file as ElixirFile).map { it.name() to it.arity() },
        )
    }
}
