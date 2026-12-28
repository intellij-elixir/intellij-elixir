package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.usageView.UsageViewTypeLocation
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.model.psi.variable.VariableSymbol.Kind.IGNORED
import org.elixir_lang.model.psi.variable.VariableSymbol.Kind.PARAMETER
import org.elixir_lang.model.psi.variable.VariableSymbol.Kind.VARIABLE

/** A variable whose name starts with `_` is meant to be unused, which is all that sets it apart from any other. */
class IgnoredVariableTest : PlatformTestCase() {
    fun testAVariableWhoseNameStartsWithAnUnderscoreIsIgnored() = assertKinds(
        "def f(v), do: <caret>_name = v" to (IGNORED to "ignored"),
        "def f(<caret>_name), do: 1" to (IGNORED to "ignored"),
        "def f(%<caret>_name{}), do: 1" to (IGNORED to "ignored"),
        "def f(_name), do: <caret>_name[:k]" to (IGNORED to null),
    )

    fun testAnUnderscoreIsIgnoredAndAnyOtherNameIsNot() = assertKinds(
        "def f(v), do: <caret>_ = v" to (IGNORED to "ignored"),
        "def f(<caret>_), do: 1" to (IGNORED to "ignored"),
        "def f(%<caret>_{}), do: 1" to (IGNORED to "ignored"),
        "def f(v), do: assert_reply(v, <caret>_)" to (IGNORED to "ignored"),
        "def f(v), do: <caret>name = v" to (VARIABLE to "variable"),
        "def f(<caret>name), do: 1" to (PARAMETER to "parameter"),
        "def f(name), do: <caret>name[:k]" to (VARIABLE to null),
        "def f(<caret>__MODULE__), do: 1" to (null to "call"),
        "def f(%<caret>__MODULE__{}), do: 1" to (null to "call"),
    )

    fun testAFunctionWhoseNameStartsWithAnUnderscoreIsNoVariable() {
        assertKinds(
            "def <caret>_name, do: 1" to (PARAMETER to "function"),
            "for _ <- [1], do: (def <caret>_name, do: 1)" to (PARAMETER to "function"),
            "case 1 do\n    _ -> def <caret>_name, do: 1\n  end" to (PARAMETER to "function"),
            "def f(v), do: v |> <caret>_name" to (null to "call"),
            "def f, do: <caret>_name" to (null to "call"),
        )

        myFixture.configureByText("ignored.ex", module("def _name, do: 1\n  def f, do: <caret>_name"))
        assertEquals(
            listOf(myFixture.file.text.indexOf("_name")),
            myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destination?.textOffset }
        )
    }

    fun testItIsFollowedFoundAndRenamedAsAnyOther() {
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)

        assertEquals(
            emptyList<String>(),
            listOf("def f(1!), do: {1, 1[:k]}", "def f(2!) do\n    1! = 2\n    1\n  end")
                .flatMap { MarkedVariables(module(it)) { digit -> "_name$digit" }.mismatches(myFixture, "ignored.ex") }
        )
    }

    /** The kind and the description of the name at each caret; the receiver of `m[k]` has no description of its own. */
    private fun assertKinds(vararg rows: Pair<String, Pair<VariableSymbol.Kind?, String?>>) =
        assertEquals(
            rows.toMap().toString().replace("), ", ")\n"),
            rows.associate { (line, expected) -> line to answer(line, expected.second != null) }.toString().replace("), ", ")\n")
        )

    private fun answer(line: String, described: Boolean): Pair<VariableSymbol.Kind?, String?> {
        myFixture.configureByText("ignored.ex", module(line))
        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)
        val element = generateSequence(leaf) { it.parent }.first { VariableSymbol.variableName(it) != null }

        return VariableSymbol.classify(element) to
            if (described) ElementDescriptionUtil.getElementDescription(element, UsageViewTypeLocation.INSTANCE) else null
    }

    private fun module(line: String): String = "defmodule Foo do\n  $line\nend\n"
}
