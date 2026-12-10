package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch

/**
 * What basic completion offers at an unqualified caret of the functions the compilers add to every module: none.
 * `__info__/1` and `module_info/0,1` may only be called as a remote (`__MODULE__.module_info()`), and Elixir's
 * special-form import is `Kernel.SpecialForms`' macros, so neither is a local call. Both settings give the same answer.
 */
class CompilerAddedCompletionTest : ExpanderSettingTestCase() {
    fun testNoCompilerAddedFunctionIsOffered() = onTheWalk(::assertNoneOffered)

    fun testNoCompilerAddedFunctionIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        withExpanderSwitch(::assertNoneOffered)
    }

    private fun assertNoneOffered() {
        for (typed in listOf("__", "modu")) {
            val offered = myFixture.shownLookupStrings("added.ex", "defmodule M do\n  def f(x), do: $typed<caret>\nend\n")

            assertDoesntContain(offered, "__info__", "module_info")
        }
    }
}
