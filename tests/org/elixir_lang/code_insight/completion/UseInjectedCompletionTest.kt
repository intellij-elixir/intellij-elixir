package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * After a module's name completion offers the functions a `use` injects into it, as it does those written there. With
 * the expander on they are read from what the expansion defined. The walk reads only the definitions written in the
 * module, so with it off the injected function is not offered.
 */
class UseInjectedCompletionTest : ExpanderSettingTestCase() {
    fun testAnInjectedFunctionIsNotOfferedOnTheWalk() {
        assertDoesntContain(offered(), "snoc")
    }

    fun testAnInjectedFunctionIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(), "snoc")
    }

    /** What completion shows at `M.sno|(q, x)`, where `M`'s `use Provider` injects `snoc/2`. */
    private fun offered(): List<String> =
        myFixture.shownLookupStrings(
            "use.ex",
            """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def snoc(list, x), do: list ++ [x]
                end
              end
            end

            defmodule M do
              use Provider
            end

            defmodule Caller do
              def go(q, x), do: M.sno<caret>(q, x)
            end
            """.trimIndent()
        )
}
