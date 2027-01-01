package org.elixir_lang.model.psi.module_attribute

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView

/** `@limit` reads the attribute, whatever variable `limit` is bound around it; the `limit` in `@other limit` is that variable. */
class ModuleAttributeBesideVariableTest : PlatformTestCase() {
    fun testRenameWritesTheAttributeOrTheVariable() = myFixture.assertRenames(SOURCE, "1", "2", "3", "4", "5", "6")

    fun testUsageViewListsTheAttributeOrTheVariable() = myFixture.assertUsageView(SOURCE, "1", "2", "3", "4", "5", "6")

    private companion object {
        val SOURCE = MarkedSource(
            """
            defmodule Shared do
              @«1=limit» 3
              def read(«2=limit»), do: {«2:limit», @«1:limit», @(«1:limit»), @«1:limit»()}
              def default(«3=limit» \\ @«1:limit»), do: «3:limit»
              def head(@«1:limit», «4=limit»), do: «4:limit»
              defmacro named(«5=limit»), do: quote(do: @unquote(«5:limit»))
              «6=limit» = 4
              @other «6:limit»
            end
            """.trimIndent()
        )
    }
}
