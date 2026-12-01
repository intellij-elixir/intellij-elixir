package org.elixir_lang.model.psi.protocol

import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * Where Go To Declaration on `@protocol` lands, where the `defimpl` names its protocol through a nesting or an alias.
 * With "Run the expander" on, it lands on the protocol Elixir expands the name to; with it off, on the one the aliases
 * in scope give the written name.
 */
class ProtocolAttributePairingTest : ExpanderSettingTestCase() {
    fun testANestedImplementationWithTheSettingOff() =
        assertEquals(listOf("outer.ex:2"), protocolLines(NESTED))

    fun testANestedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("outer.ex:2"), protocolLines(NESTED))
    }

    fun testAnAliasedImplementationWithTheSettingOff() =
        assertEquals(listOf("x.ex:2"), protocolLines(ALIASED))

    fun testAnAliasedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("x.ex:2"), protocolLines(ALIASED))
    }

    fun testAnImplementationOfAnAsAliasWithTheSettingOff() =
        assertEquals(listOf("chars.ex:1"), protocolLines(AS_ALIASED))

    fun testAnImplementationOfAnAsAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("chars.ex:1"), protocolLines(AS_ALIASED))
    }

    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOff() =
        assertEquals(listOf("outer.ex:2"), protocolLines(TOP_LEVEL_AND_NESTED))

    /** `defimpl P` in `Outer` beside its own `defprotocol P` implements `Outer.P`, not the top-level `P`. */
    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("outer.ex:2"), protocolLines(TOP_LEVEL_AND_NESTED))
    }

    fun testAnImplementationAfterAUseThatAliasesItsProtocolWithTheSettingOff() =
        assertEquals(listOf("x.ex:2"), protocolLines(USE_ALIASED))

    fun testAnImplementationAfterAUseThatAliasesItsProtocolWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("x.ex:2"), protocolLines(USE_ALIASED))
    }

    fun testAnImplementationBeforeAnAliasWithTheSettingOff() =
        assertEquals(listOf("p.ex:1"), protocolLines(ALIASED_AFTER))

    fun testAnImplementationBeforeAnAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("p.ex:1"), protocolLines(ALIASED_AFTER))
    }

    fun testAnImplementationAfterAFunctionThatAliasesWithTheSettingOff() =
        assertEquals(listOf("p.ex:1"), protocolLines(ALIASED_IN_A_FUNCTION))

    fun testAnImplementationAfterAFunctionThatAliasesWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("p.ex:1"), protocolLines(ALIASED_IN_A_FUNCTION))
    }

    /** Where Go To Declaration on the `@protocol` in [files]' last file lands, as `file:line`, the others added first. */
    private fun protocolLines(files: List<Pair<String, String>>): List<String> {
        for ((name, text) in files.dropLast(1)) myFixture.addFileToProject(name, text)
        val (name, text) = files.last()
        myFixture.configureByText(name, text)

        return myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().let { line -> "${line.file}:${line.number}" } }.sorted()
    }

    private companion object {
        val NESTED = listOf(
            "outer.ex" to "defmodule Outer do\n  defprotocol P do\n    def p(x)\n  end\n\n" +
                "  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val ALIASED = listOf(
            "x.ex" to "defmodule X do\n  defprotocol P do\n    def p(x)\n  end\nend\n",
            "y.ex" to "defmodule Y do\n  alias X.P\n\n  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val AS_ALIASED = listOf(
            "chars.ex" to "defprotocol Str.Chars do\n  def to_s(x)\nend\n",
            "z.ex" to "defmodule Z do\n  alias Str.Chars, as: SC\n\n  defimpl SC, for: Atom do\n" +
                "    def to_s(_), do: @proto<caret>col\n  end\nend\n",
        )
        val USE_ALIASED = listOf(
            "x.ex" to "defmodule X do\n  defprotocol P do\n    def p(x)\n  end\nend\n",
            "aliases.ex" to "defmodule Aliases do\n  defmacro __using__(_) do\n    quote do\n      alias X.P\n    end\n  end\nend\n",
            "y.ex" to "defmodule Y do\n  use Aliases\n\n  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val ALIASED_AFTER = listOf(
            "p.ex" to "defprotocol P do\n  def p(x)\nend\n",
            "x.ex" to "defmodule X do\n  defprotocol P do\n    def p(x)\n  end\nend\n",
            "y.ex" to "defmodule Y do\n  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\n\n  alias X.P\nend\n",
        )
        val ALIASED_IN_A_FUNCTION = listOf(
            "p.ex" to "defprotocol P do\n  def p(x)\nend\n",
            "x.ex" to "defmodule X do\n  defprotocol P do\n    def p(x)\n  end\nend\n",
            "y.ex" to "defmodule Y do\n  def f do\n    alias X.P\n  end\n\n" +
                "  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
        val TOP_LEVEL_AND_NESTED = listOf(
            "p.ex" to "defprotocol P do\n  def p(x)\nend\n",
            "outer.ex" to "defmodule Outer do\n  defprotocol P do\n    def p(x)\n  end\n\n" +
                "  defimpl P, for: Map do\n    def p(_), do: @proto<caret>col\n  end\nend\n",
        )
    }
}
