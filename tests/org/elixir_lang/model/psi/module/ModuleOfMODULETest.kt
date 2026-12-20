package org.elixir_lang.model.psi.module

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret

/** `__MODULE__` goes to the module Elixir expands it to where it is written, and nowhere where that is not known here. */
class ModuleOfMODULETest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testInAModuleItTargetsThatModule() = assertTargets(
        listOf("defmodule Foo do"),
        """
        defmodule Foo do
          def name, do: __MOD<caret>ULE__
        end
        """
    )

    fun testAStructNameTargetsThatModule() = assertTargets(
        listOf("defmodule Foo do"),
        """
        defmodule Foo do
          defstruct [:a]

          def new, do: %__MOD<caret>ULE__{}
        end
        """
    )

    /** A one-`for:` `defimpl` is the protocol and the `for:` concatenated, each expanded through the aliases in scope. */
    fun testInAnImplementationWithAnAliasedForItGoesToTheImplementation() = assertGoesToTheImplementation(
        """
        defprotocol P do
          def f(x)
        end

        defmodule Outer do
          alias Long.T

          defimpl P, for: T do
            def f(_), do: __MOD<caret>ULE__
          end
        end
        """
    )

    /** With no `for:`, a `defimpl` is for the module it is written in. */
    fun testInAnImplementationWithNoForItGoesToTheImplementation() = assertGoesToTheImplementation(
        """
        defprotocol P do
          def f(x)
        end

        defmodule Outer do
          defimpl P do
            def f(_), do: __MOD<caret>ULE__
          end
        end
        """
    )

    /** A `defimpl` for a list defines one module per element, and `__MODULE__` is each in turn, so it goes to the `defimpl`. */
    fun testInAnImplementationForAListItGoesToTheImplementation() = assertTargets(
        listOf("defimpl P, for: [Tuple, List] do"),
        """
        defprotocol P do
          def f(x)
        end

        defimpl P, for: [Tuple, List] do
          def f(_), do: __MOD<caret>ULE__
        end
        """
    )

    /** In a `quote`, `__MODULE__` is the module the code is injected into. */
    fun testInAQuoteItTargetsNothing() = assertTargets(
        emptyList(),
        """
        defmodule Macros do
          defmacro named do
            quote do
              __MOD<caret>ULE__
            end
          end
        end
        """
    )

    /** `for:` is read where `defimpl` is written. */
    fun testInAnImplementationsForItTargetsTheEnclosingModule() = assertTargets(
        listOf("defmodule Outer do"),
        """
        defprotocol P do
          def f(x)
        end

        defmodule Outer do
          defimpl P, for: __MOD<caret>ULE__ do
            def f(_), do: 1
          end
        end
        """
    )

    /** `bind_quoted:` is evaluated where the `quote` is written. */
    fun testInABindQuotedValueItTargetsTheModuleTheQuoteIsWrittenIn() = assertTargets(
        listOf("defmodule Macros do"),
        """
        defmodule Macros do
          defmacro named do
            quote bind_quoted: [m: __MOD<caret>ULE__] do
              m
            end
          end
        end
        """
    )

    /** Go to Declaration from the caret of [text] lands on the `defimpl` around it. */
    private fun assertGoesToTheImplementation(text: String) {
        myFixture.configureByText("user.ex", text.trimIndent())

        val destination = myFixture.gotoDeclarationDestinationAtCaret()

        assertEquals(myFixture.file.text.indexOf("defimpl"), destination?.textRange?.startOffset)
    }

    /** The line of each place Go to Declaration lands from the caret of [text]. */
    private fun assertTargets(expected: List<String>, text: String) {
        myFixture.configureByText("user.ex", text.trimIndent())

        assertEquals(expected, myFixture.gotoDeclarationLinesAtCaret())
    }
}
