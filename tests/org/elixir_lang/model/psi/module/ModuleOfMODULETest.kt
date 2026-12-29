package org.elixir_lang.model.psi.module

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewTypeLocation
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.psi.call.Call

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

    fun testInAnImplementationForTheModuleItIsWrittenInItGoesToTheImplementation() = assertGoesToTheImplementation(
        """
        defprotocol P do
          def f(x)
        end

        defmodule Outer do
          defimpl P, for: __MODULE__ do
            def f(_), do: __MOD<caret>ULE__
          end
        end
        """
    )

    /** `__MODULE__` in a macro's argument is expanded there, so the macro binds nothing by it. */
    fun testInTheBlockOfAMacroGivenItItTargetsTheModule() {
        for (argument in listOf("__MODULE__", "session: {__MODULE__, :session, []}", "%__MODULE__{}")) {
            assertTargets(
                listOf("defmodule Foo do"),
                "defmodule Foo do\n  live_session :a, $argument do\n    __MOD<caret>ULE__\n  end\nend"
            )
        }
    }

    /** In a pattern `__MODULE__` matches the module's own name, and binds nothing. */
    fun testInAPatternItIsNoParameter() = assertEquals(
        emptyMap<String, String>(),
        PATTERNS.associateWith { ElementDescriptionUtil.getElementDescription(moduleIn(it), UsageViewTypeLocation.INSTANCE) }
            .filterValues { it in listOf("parameter", "variable") }
    )

    fun testInAPatternItIsSearchedForOutsideTheClause() =
        assertEquals(emptyList<String>(), PATTERNS.filter { moduleIn(it).useScope is LocalSearchScope })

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

    /** The `__MODULE__` of [line], in a module. */
    private fun moduleIn(line: String): Call {
        myFixture.configureByText("user.ex", "defmodule Foo do\n  $line\nend")

        return PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { it.text == "__MODULE__" }
    }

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

    private companion object {
        val PATTERNS = listOf(
            "def f(__MODULE__), do: 1",
            "def f({__MODULE__, x}), do: x",
            "def f(__MODULE__ \\\\ 1), do: 1",
            "test \"a\", %{m: __MODULE__} do\n  end",
            "def f(v), do: match?({__MODULE__, _}, v)",
            "def f(v), do: (fn __MODULE__ -> v end)",
        )
    }
}
