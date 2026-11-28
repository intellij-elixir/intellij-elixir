package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Computable
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.call.Call

/**
 * Locks the Symbol-API variable resolution path ([VariableReference.resolveSymbols]) so that a
 * variable usage resolves to its declaration through the Symbol providers alone, independent of the
 * legacy `Call.reference` fallback.
 */
class VariableReferenceResolutionTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/variable"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testResolveVariableUsageToDeclaration() {
        myFixture.configureByFiles("goto_declaration_variable_usage.ex")
        val file = myFixture.file
        val offset = myFixture.caretOffset

        val symbols = ApplicationManager.getApplication().runReadAction(Computable {
            val leaf = file.findElementAt(offset)!!
            VariableReference.resolveSymbols(hostOf(leaf)).toList()
        })

        assertEquals(
            "Variable usage should resolve to exactly one declaration symbol via the Symbol API",
            1,
            symbols.size
        )
        val symbol = symbols.single()
        assertEquals("variable", symbol.name)
        assertEquals(VariableSymbol.Kind.VARIABLE, symbol.kind)
        assertTrue(
            "Resolved declaration should precede the usage (the `variable = 1` binding)",
            symbol.range.startOffset < offset
        )
    }

    fun testResolveParameterUsageToDeclaration() {
        myFixture.configureByFiles("goto_declaration_parameter_usage.ex")
        val file = myFixture.file
        val offset = myFixture.caretOffset

        val symbols = ApplicationManager.getApplication().runReadAction(Computable {
            val leaf = file.findElementAt(offset)!!
            VariableReference.resolveSymbols(hostOf(leaf)).toList()
        })

        assertEquals(
            "Parameter usage should resolve to exactly one declaration symbol via the Symbol API",
            1,
            symbols.size
        )
        assertEquals(VariableSymbol.Kind.PARAMETER, symbols.single().kind)
    }

    /** A `do:` keyword in a head is a pattern, so the variable it binds is a parameter. */
    fun testResolveBlockKeywordParameterUsageToItsParameter() {
        val text = "defmodule M do\n  defmacro unless(condition, do: block) do\n    block\n  end\nend\n"
        myFixture.configureByText("m.ex", text)
        val file = myFixture.file
        val use = text.lastIndexOf("block")

        val symbols = ApplicationManager.getApplication().runReadAction(Computable {
            VariableReference.resolveSymbols(hostOf(file.findElementAt(use)!!)).toList()
        })

        assertEquals(listOf(VariableSymbol.Kind.PARAMETER to text.indexOf("block")), symbols.map { it.kind to it.range.startOffset })
    }

    /** A `quote` binds nothing where it is written, so a read after it is the earlier assignment's. */
    fun testAReadAfterAQuoteResolvesToTheEarlierAssignment() =
        assertResolvesToTheEarlierAssignment("a = 1\n    quote(do: a)\n    <caret>a")

    /** A `bind_quoted:` value runs where the `quote` is, outside the code it quotes. */
    fun testAReadInABindQuotedValueResolvesToTheEarlierAssignment() =
        assertResolvesToTheEarlierAssignment("a = 1\n    quote(bind_quoted: [b: <caret>a], do: a)")

    fun testAReadInABracketedBindQuotedValueResolvesToTheEarlierAssignment() =
        assertResolvesToTheEarlierAssignment("a = 1\n    quote([bind_quoted: [b: <caret>a], do: a])")

    /** An operator has no body, so a `[do: ...]` operand is a value, and a match of it binds for the code after it. */
    fun testAReadAfterAMatchOfADoListResolvesToTheMatch() =
        assertResolvesToTheEarlierAssignment("a = [do: 1]\n    <caret>a", "a = [do: 1]")

    private fun assertResolvesToTheEarlierAssignment(body: String, assignment: String = "a = 1") {
        myFixture.configureByText("m.ex", "defmodule M do\n  defmacro m do\n    $body\n  end\nend\n")
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset) as PsiPolyVariantReference

        assertEquals(
            listOf(assignment),
            reference.multiResolve(false).filter { it.isValidResult }.map { it.element?.parent?.text }
        )
    }

    /**
     * A binding made inside a `quote` block resolves from a use in the same block. Macro bodies are
     * the one place resolution has to look through quoting, and nothing else asserts that it does.
     */
    fun testPlainBindingInsideQuoteIsResolvedFromUsage() {
        myFixture.configureByFiles("plain_binding_inside_quote.ex")
        val file = myFixture.file
        val offset = myFixture.caretOffset

        val symbols = ApplicationManager.getApplication().runReadAction(Computable {
            val leaf = file.findElementAt(offset)!!
            VariableReference.resolveSymbols(hostOf(leaf)).toList()
        })

        assertEquals(
            "A plain `bar = 1` inside a quote should resolve to its binding",
            1,
            symbols.size
        )
        assertEquals("bar", symbols.single().name)
    }

    fun testAQuotesOnlyVariableResolvesToItselfControl() = assertQuotesOnlyVariableResolvesToItself("quote(do: query)")

    fun testAQuotesOnlyVariableInBracketsResolvesToItself() = assertQuotesOnlyVariableResolvesToItself("quote([do: query])")

    fun testAQuotesOnlyVariableWithoutParenthesesResolvesToItself() =
        assertQuotesOnlyVariableResolvesToItself("quote do: query")

    /** The `query` that [quote] quotes is a variable of the quoted code. */
    private fun assertQuotesOnlyVariableResolvesToItself(quote: String) {
        val text = "defmodule M do\n  defmacro m do\n    $quote\n  end\nend\n"
        myFixture.configureByText("m.ex", text)
        val use = text.indexOf("query")
        val call = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(use), Call::class.java)!!

        assertEquals(
            listOf(use),
            (call.reference as PsiPolyVariantReference).multiResolve(false).map { it.element?.textOffset }
        )
    }

    fun testAnUnresolvedReadIsOfferedAQuotesMatchControl() = assertOfferedTheQuotedMatch("quote(do: quoted = 1)")

    fun testAnUnresolvedReadIsOfferedAQuotesMatchWithoutParentheses() = assertOfferedTheQuotedMatch("quote do: quoted = 1")

    fun testAnUnresolvedReadIsOfferedAQuotesMatchInACallsArguments() =
        assertOfferedTheQuotedMatch("quote do: foo(quoted = 1)")

    fun testAnUnresolvedReadIsOfferedAQuotesMatchInAModuleItWrites() =
        assertOfferedTheQuotedMatch("quote do: (defmodule N do quoted = 1 end)")

    fun testAnUnresolvedReadIsOfferedAQuotesMatchInAFunctionItWrites() =
        assertOfferedTheQuotedMatch("quote do: (def g do quoted = 1 end)")

    /** A read nothing in scope binds is offered, unresolved, each variable of its name that a `quote` binds. */
    private fun assertOfferedTheQuotedMatch(quote: String) {
        val text = "defmodule M do\n  defmacro m do\n    $quote\n  end\n\n  def f(y), do: y + quoted\nend\n"
        myFixture.configureByText("m.ex", text)
        val reference = myFixture.file.findReferenceAt(text.lastIndexOf("quoted")) as PsiPolyVariantReference

        assertEquals(
            listOf(text.indexOf("quoted") to false),
            reference.multiResolve(false).map { it.element?.textOffset to it.isValidResult }
        )
    }

    private fun hostOf(leaf: PsiElement): PsiElement =
        generateSequence(leaf) { it.parent }
            .firstOrNull { it is Call || it is ElixirVariable }
            ?: leaf
}
