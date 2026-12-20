package org.elixir_lang.inlay_hints

import com.intellij.codeInsight.hints.declarative.InlayHintsProvider

class CurrentModuleHintsProviderTest : InlayHintsTestCase() {
    override val providerId = "elixir.current.module"

    override fun provider(): InlayHintsProvider = CurrentModuleHintsProvider()

    fun testItIsOffByDefault() = assertRegistered(enabledByDefault = false)

    fun testAModuleBodyShowsItsModule() = assertHints(
        """
        defmodule Foo do
          def name, do: __MODULE__/*<# Foo #>*/
        end
        """
    )

    fun testANestedModuleShowsItsFullName() = assertHints(
        """
        defmodule Outer do
          defmodule Inner do
            def name, do: __MODULE__/*<# Outer.Inner #>*/
          end
        end
        """
    )

    fun testAnAtomNamedModuleShowsAsElixirWritesIt() = assertHints(
        """
        defmodule :erlang_style do
          def name, do: __MODULE__/*<# :erlang_style #>*/
        end
        """
    )

    fun testAnImplementationShowsItsModule() = assertHints(
        """
        defimpl Inspect, for: Tuple do
          def inspect(_, _), do: __MODULE__/*<# Inspect.Tuple #>*/
        end
        """
    )

    /** The protocol and `for:` are read through the aliases in scope, as Elixir names the implementation. */
    fun testAnImplementationForAnAliasedModuleShowsItsExpandedName() = assertHints(
        """
        defmodule Outer do
          alias Long.T

          defimpl Inspect, for: T do
            def inspect(_, _), do: __MODULE__/*<# Inspect.Long.T #>*/
          end
        end
        """
    )

    fun testAnImplementationOfAnAliasedProtocolAfterAUseShowsItsExpandedName() = assertHints(
        """
        defmodule S do
          alias X.P
          use GenServer

          defimpl P, for: T do
            def f, do: __MODULE__/*<# X.P.T #>*/
          end
        end
        """
    )

    /** After a `use`, the hint names the module the protocol and `for:` name through the aliases written there. */
    fun testAnImplementationAfterAUseShowsItsModule() = assertHints(
        """
        defmodule S do
          use GenServer

          defimpl Inspect do
            def inspect(_, _), do: __MODULE__/*<# Inspect.S #>*/
          end
        end
        """
    )

    fun testAnImplementationForAModuleAfterAUseShowsItsModule() = assertHints(
        """
        defmodule S do
          use GenServer

          defimpl Inspect, for: Tuple do
            def inspect(_, _), do: __MODULE__/*<# Inspect.Tuple #>*/
          end
        end
        """
    )

    /** `for:` is read where `defimpl` is written, so `__MODULE__` there is the enclosing module. */
    fun testAnImplementationForTheEnclosingModuleShowsThatModuleInItsFor() = assertHints(
        """
        defmodule Outer do
          defimpl Inspect, for: __MODULE__/*<# Outer #>*/ do
            def inspect(_, _), do: __MODULE__/*<# Inspect.Outer #>*/
          end
        end
        """
    )

    /** A `for:` list of one module defines that one implementation. */
    fun testAnImplementationForAOneElementListShowsItsModule() = assertHints(
        """
        defimpl Inspect, for: [Tuple] do
          def inspect(_, _), do: __MODULE__/*<# Inspect.Tuple #>*/
        end
        """
    )

    fun testAnImplementationForAListShowsNothing() = assertHints(
        """
        defimpl Inspect, for: [Tuple, List] do
          def inspect(_, _), do: __MODULE__
        end
        """
    )

    fun testAnImplementationForAVariableShowsNothing() = assertHints(
        """
        for target <- [Tuple, List] do
          defimpl Inspect, for: target do
            def inspect(_, _), do: __MODULE__
          end
        end
        """
    )

    fun testAnImplementationForAnUnquoteFragmentShowsNothing() = assertHints(
        """
        for target <- [Tuple, List] do
          defimpl Inspect, for: unquote(target) do
            def inspect(_, _), do: __MODULE__
          end
        end
        """
    )

    fun testAModuleNamedByUnquoteShowsNothing() = assertHints(
        """
        defmodule unquote(name) do
          def name, do: __MODULE__
        end
        """
    )

    fun testTheTopLevelShowsNothing() = assertHints(
        """
        IO.inspect(__MODULE__)
        """
    )

    fun testAMacroBodyOutsideQuoteShowsTheDefiningModule() = assertHints(
        """
        defmodule Macros do
          defmacro named do
            IO.inspect(__MODULE__/*<# Macros #>*/)

            quote do
              __MODULE__
            end
          end
        end
        """
    )

    fun testAnUnquoteInAQuoteShowsTheModuleTheQuoteIsWrittenIn() = assertHints(
        """
        defmodule Macros do
          defmacro named do
            quote do
              {__MODULE__, unquote(__MODULE__/*<# Macros #>*/)}
            end
          end
        end
        """
    )

    /** `bind_quoted:` is evaluated where the `quote` is written. */
    fun testABindQuotedValueShowsTheModuleTheQuoteIsWrittenIn() = assertHints(
        """
        defmodule Macros do
          defmacro named do
            quote bind_quoted: [m: __MODULE__/*<# Macros #>*/] do
              {m, __MODULE__}
            end
          end
        end
        """
    )

    fun testAStructNameShowsItsModule() = assertHints(
        """
        defmodule Foo do
          defstruct [:a]

          def new, do: %__MODULE__/*<# Foo #>*/{}
        end
        """
    )

    fun testAnAliasQualifierShowsItsModule() = assertHints(
        """
        defmodule Foo do
          def child, do: __MODULE__/*<# Foo #>*/.Child
        end
        """
    )
}
