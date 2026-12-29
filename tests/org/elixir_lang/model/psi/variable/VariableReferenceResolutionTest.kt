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

    /** A `receive`'s `after` head is read, also where the clause is written as a keyword, as `Process.sleep/1`'s is. */
    fun testABodyReadInAKeywordAfterClauseResolvesToTheParameter() =
        assertTheLastTimeoutResolvesToTheFirst("usages_after_keyword.ex")

    fun testABodyReadInAParenthesizedKeywordAfterClauseResolvesToTheParameter() =
        assertTheLastTimeoutResolvesToTheFirst("usages_after_keyword_parentheses.ex")

    /** A pattern binds a name at its first writing, however often a list in a head writes it. */
    fun testABodyReadOfANameWrittenTwiceInAHeadListResolvesToItsFirstWriting() {
        val text = "defmodule M do\n  def same([{:eq, elem}, {:ins, elem} | rest]), do: {<caret>elem, rest}\nend\n"
        myFixture.configureByText("m.ex", text)

        assertEquals(listOf(text.indexOf("elem")), resolvedOffsets(myFixture.caretOffset))
    }

    /** A record call in a head is a pattern, so the names in its arguments bind. */
    fun testABodyReadOfANameBoundByARecordCallInAHeadResolvesToIt() {
        val text = "defmodule M do\n  require Record\n  Record.defrecordp(:handler, [:module, :id])\n\n" +
            "  def module_of(handler(module: module)), do: <caret>module\nend\n"
        myFixture.configureByText("m.ex", text)
        val binding = text.indexOf("module: module") + "module: ".length

        assertEquals(listOf(binding), resolvedOffsets(myFixture.caretOffset))
    }

    /** The code a `quote` returns binds nothing where it is written, so a read after it is the earlier assignment's. */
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

    /** A function is given its `do` block as a value, expanded where the call is, so a match in it binds after the call. */
    fun testAReadAfterAMatchInAFunctionsDoBlockResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction("IO.inspect do\n      deps = [ghost: \"1.0\"]\n    end")

    fun testAReadAfterAMatchInAFunctionsDoKeywordResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction("IO.inspect(do: deps = [ghost: \"1.0\"])")

    /** A function's `do` block is its last argument, expanded after the others, so its match is the one read after. */
    fun testAReadAfterAMatchInAFunctionsDoBlockResolvesToItOverAMatchInAnEarlierArgument() =
        assertResolvesToTheMatchNotTheFunction("IO.inspect(deps = []) do\n      deps = [ghost: \"1.0\"]\n    end")

    fun testAReadAfterAMatchInAFunctionsDoKeywordResolvesToItOverAMatchInAnEarlierArgument() =
        assertResolvesToTheMatchNotTheFunction("IO.inspect(deps = [], do: deps = [ghost: \"1.0\"])")

    /** A function's arguments are values, so a variable given as one is read, not bound. */
    fun testAReadAfterAFunctionGivenTheVariableWithADoBlockResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction("deps = [ghost: \"1.0\"]\n    IO.inspect deps do\n      :ok\n    end")

    fun testAReadAfterAFunctionGivenTheVariableInADoKeywordResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction("deps = [ghost: \"1.0\"]\n    IO.inspect(:a, do: deps)")

    /** A function's arguments are expanded left to right, so the last match in them is the one read after the call. */
    fun testAReadAfterAFunctionsArgumentsResolvesToTheLastMatchInThem() =
        assertResolvesToTheMatchNotTheFunction("IO.inspect(deps = [], deps = [ghost: \"1.0\"])")

    fun testAReadAfterAMatchOfAFunctionsResultResolvesToTheLastMatchInItsArguments() =
        assertResolvesToTheMatchNotTheFunction("_ = IO.inspect(deps = [], deps = [ghost: \"1.0\"])")

    fun testAReadAfterAListOfAFunctionsResultResolvesToTheLastMatchInItsArguments() =
        assertResolvesToTheMatchNotTheFunction("[IO.inspect(deps = [], deps = [ghost: \"1.0\"])]")

    fun testAReadAfterAPipeIntoAFunctionResolvesToTheLastMatchInItsArguments() =
        assertResolvesToTheMatchNotTheFunction("(deps = []) |> IO.inspect(deps = [ghost: \"1.0\"])")

    fun testAReadAfterANestedMatchOfAFunctionsResultResolvesToTheLastMatchInItsArguments() =
        assertResolvesToTheMatchNotTheFunction("a = b = IO.inspect(deps = [], deps = [ghost: \"1.0\"])")

    fun testAReadAfterANestedMatchOfAFunctionsResultResolvesToTheMatchInItsArgumentsOverAReadAfterIt() =
        assertResolvesToTheMatchNotTheFunction("deps = []\n    a = b = IO.inspect(deps = [ghost: \"1.0\"], deps)")

    fun testAReadInTheArgumentsOfANestedMatchOfAFunctionsResultIsNotABinding() {
        configureDeps("a = b = IO.inspect(deps)")

        assertFalse(resolvedParentTexts().contains("(deps)"))
    }

    fun testAReadAfterAListOfAMatchOfAFunctionsResultResolvesToTheLastMatchInItsArguments() =
        assertResolvesToTheMatchNotTheFunction("[_ = IO.inspect(deps = [], deps = [ghost: \"1.0\"])]")

    /** Each of a function's arguments, its `do` block too, reads only what was bound before the call. */
    fun testAReadInAFunctionsArgumentAfterAMatchInAnEarlierOneIsNotTheMatch() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    IO.inspect(deps = [ghost: \"1.0\"], <caret>deps)\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertFalse(resolvedParentTexts().contains("deps = [ghost: \"1.0\"]"))
    }

    fun testAReadInAFunctionsArgumentResolvesToTheMatchBeforeTheCallOverOneInAnEarlierArgument() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    deps = [ghost: \"1.0\"]\n    IO.inspect(deps = [], <caret>deps)\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    fun testAReadInAFunctionsDoBlockResolvesToTheMatchBeforeTheCallOverOneInItsArguments() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    deps = [ghost: \"1.0\"]\n\n    IO.inspect deps = [] do\n      <caret>deps\n    end\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    /** A pattern binds a name at its first writing, so a default value in a head reads the first `x`. */
    fun testAReadInADefaultValueOfAHeadThatWritesTheVariableTwiceResolvesToItsFirstWriting() {
        val text = "defmodule M do\n  def f(x, x, y \\\\ <caret>x), do: y\nend\n"
        myFixture.configureByText("m.ex", text)
        val first = text.indexOf("(x") + 1

        assertEquals(listOf(first), resolvedOffsets(myFixture.caretOffset))
    }

    /** A pipe's left operand is the first argument of the call it pipes into, so a read in that call doesn't see it. */
    fun testAReadInAPipedIntoFunctionResolvesToTheMatchBeforeThePipeOverOneInItsLeftOperand() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    deps = [ghost: \"1.0\"]\n    (deps = []) |> IO.inspect(<caret>deps)\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    /** `||`, `or` and `and` read their left operand first, in the scope their right one is in. */
    fun testAReadInTheRightOperandOfAnOrElseResolvesToAMatchInItsLeftOperand() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    (deps = [ghost: \"1.0\"]) || <caret>deps\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    fun testAReadInTheRightOperandOfAnOrResolvesToAMatchInItsLeftOperand() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    (deps = true) or <caret>deps\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = true"), resolvedParentTexts())
    }

    fun testAReadInTheRightOperandOfAnAndResolvesToAMatchInItsLeftOperand() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    (deps = true) and <caret>deps\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = true"), resolvedParentTexts())
    }

    fun testAReadInAFunctionsArgumentBeforeAMatchInALaterOneIsNotTheMatch() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    IO.inspect(<caret>deps, deps = [ghost: \"1.0\"])\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertFalse(resolvedParentTexts().contains("deps = [ghost: \"1.0\"]"))
    }

    fun testAReadInAFunctionsDoBlockAfterTheVariableGivenAsAnArgumentResolvesToTheMatch() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    deps = [ghost: \"1.0\"]\n\n    IO.inspect deps do\n      [app: :a, deps: <caret>deps]\n    end\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    /** What a `quote` unquotes runs where the `quote` is written, so a match there binds after the `quote`. */
    fun testAReadAfterAMatchAQuoteUnquotesResolvesToIt() =
        assertAReadAfterAQuoteResolvesTo("x = 1", "quote do\n        unquote(x = 1)\n      end")

    /** A `quote`'s `unquote`s run in turn, so the last match in them is the one in scope after it. */
    fun testAReadAfterTwoMatchesAQuoteUnquotesResolvesToTheLast() =
        assertAReadAfterAQuoteResolvesTo("x = 2", "quote do\n        unquote(x = 1)\n        unquote(x = 2)\n      end")

    /** The receiver of `unquote(receiver).unquote(name)()` runs before its name, so the name's match is the last. */
    fun testAReadAfterMatchesInAnUnquotedReceiverAndNameResolvesToTheName() =
        assertAReadAfterAQuoteResolvesTo("x = :bar", "quote do\n        unquote(x = Foo).unquote(x = :bar)()\n      end")

    /** A list ending in `unquote_splicing(l) | r` runs `l`, then `r`, then the elements before them. */
    fun testAReadAfterMatchesInAListEndingInASplicedTailResolvesToTheFirstElement() =
        assertAReadAfterAQuoteResolvesTo(
            "x = 1",
            "quote do\n        [unquote(x = 1), unquote_splicing(x = [2]) | unquote(x = [3])]\n      end"
        )

    /** A list whose tail follows an element other than a splice runs in the order it is written. */
    fun testAReadAfterMatchesInAListEndingInATailAfterAnElementResolvesToTheTail() =
        assertAReadAfterAQuoteResolvesTo(
            "x = [3]",
            "quote do\n        [unquote(x = 1), unquote_splicing(x = [2]), unquote(x = 4) | unquote(x = [3])]\n      end"
        )

    /** A list ending in `unquote_splicing(l)` runs in the order it is written. */
    fun testAReadAfterMatchesInAListEndingInASpliceResolvesToTheSplice() =
        assertAReadAfterAQuoteResolvesTo("x = [2]", "quote do\n        [unquote(x = 1), unquote_splicing(x = [2])]\n      end")

    /**
     * Known limit: Elixir runs a call's arguments ending in `unquote_splicing(l) | r` as it runs such a list, so it
     * leaves `x = 1`, but only a list literal's spliced tail runs first here (#4884).
     */
    fun testAReadAfterMatchesInACallsArgumentsEndingInASplicedTailResolvesToTheTail() =
        assertAReadAfterAQuoteResolvesTo(
            "x = [3]",
            "quote do\n        g(unquote(x = 1), unquote_splicing(x = [2]) | unquote(x = [3]))\n      end"
        )

    /** An `unquote` in a definition the `quote` holds still runs where the `quote` is written. */
    fun testAReadAfterAMatchAnUnquoteInAQuotedDefinitionHoldsResolvesToIt() =
        assertAReadAfterAQuoteResolvesTo("x = 1", "quote do\n        def g, do: unquote(x = 1)\n      end")

    /** A `quote` with `bind_quoted:` unquotes nothing, so the match is code it returns. */
    fun testAReadAfterAMatchABindQuotedQuoteHoldsInAnUnquoteResolvesToTheMatchBeforeIt() =
        assertAReadAfterAQuoteResolvesTo("x = 0", "quote bind_quoted: [a: 1] do\n        unquote(x = 1)\n      end")

    /** An `unquote` in a nested `quote` belongs to that `quote`, so the match is code the outer one returns. */
    fun testAReadAfterAMatchAnUnquoteInANestedQuoteHoldsResolvesToTheMatchBeforeIt() =
        assertAReadAfterAQuoteResolvesTo("x = 0", "quote do\n        quote do\n          unquote(x = 1)\n        end\n      end")

    /** A nested `quote` given one argument quotes all of it, options included, so the match is code the outer one returns. */
    fun testAReadAfterAMatchAnUnquoteInTheSoleArgumentOfANestedQuoteHoldsResolvesToTheMatchBeforeIt() =
        assertAReadAfterAQuoteResolvesTo("x = 0", "quote do\n        quote(bind_quoted: [a: unquote(x = 1)], do: a)\n      end")

    /** A nested `quote`'s options apart from its body are unquoted by the outer `quote`, so the match binds after it. */
    fun testAReadAfterAMatchAnUnquoteInTheOptionsListOfANestedQuoteHoldsResolvesToIt() =
        assertAReadAfterAQuoteResolvesTo("x = 1", "quote do\n        quote([bind_quoted: [a: unquote(x = 1)]], do: a)\n      end")

    /** The options before a nested `quote`'s `do` block are unquoted by the outer `quote`, so the match binds after it. */
    fun testAReadAfterAMatchAnUnquoteInTheOptionsBeforeANestedQuotesDoBlockHoldsResolvesToIt() =
        assertAReadAfterAQuoteResolvesTo("x = 1", "quote do\n        quote location: unquote(x = 1) do\n          :a\n        end\n      end")

    /** A `quote`'s options run where it is written, so a match in a `bind_quoted:` value binds after it. */
    fun testAReadAfterAMatchInABindQuotedValueResolvesToIt() =
        assertAReadAfterAQuoteResolvesTo("x = 1", "quote bind_quoted: [a: x = 1], do: a")

    /**
     * What a `quote` unquotes runs where the `quote` is, so a `require` there makes `Macros.ignore` a macro, whose `do`
     * block is a scope of its own.
     */
    fun testAReadAfterAMatchInTheDoBlockOfARemoteCallRequiredByAnUnquoteResolvesToTheMatchBeforeIt() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def f do\n    x = 0\n\n    _ =\n      quote do\n        unquote(require Macros)\n      end\n\n    Macros.ignore do\n      x = 1\n    end\n\n    <caret>x\n  end\nend\n"
        )

        assertEquals(listOf("x = 0"), resolvedParentTexts())
    }

    /**
     * A known limit (#4884): a `use` may inject a `require` of the call's module, as a `Setup.__using__` that gives
     * `require Macros` does, which makes `Macros.ignore` a macro whose `do` block is a scope of its own. Elixir then reads
     * `deps` as a call of `defp deps`, as the plugin did when every `do` block was a scope of its own. Telling the two
     * apart needs the `require`s that `__using__`'s expansion gives, so a remote call after a `use` is read as the
     * function most are, and `deps` resolves to the match.
     */
    fun testAReadAfterAMatchInTheDoBlockOfARemoteCallAfterAUseResolvesToTheMatch() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  use Setup\n\n  def project do\n    Macros.ignore do\n      deps = [ghost: \"1.0\"]\n    end\n\n    [app: :a, deps: <caret>deps]\n  end\n\n  defp deps, do: []\nend\n"
        )

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    /** A macro's `do` block, such as `if`'s, is a scope of its own, so a read after it is the function's. */
    fun testAReadAfterAMatchInAMacrosDoBlockIsNotTheMatch() {
        configureDeps("if true do\n      deps = [ghost: \"1.0\"]\n    end")

        assertFalse(resolvedParentTexts().contains("deps = [ghost: \"1.0\"]"))
    }

    /** A name an `alias` gives a required module calls its macros, so a match in such a call's `do` block isn't read after it. */
    fun testAReadAfterAMatchInTheDoBlockOfAMacroCalledThroughAnAliasIsNotTheMatch() {
        configureDeps(
            "require Macros\n    alias Macros, as: Ms\n\n    Ms.ignore do\n      deps = [ghost: \"1.0\"]\n    end"
        )

        assertFalse(resolvedParentTexts().contains("deps = [ghost: \"1.0\"]"))
    }

    /** `K.if` after `alias Kernel, as: K` is `Kernel`'s `if`, whose `do` block is a scope of its own. */
    fun testAReadAfterAMatchInTheDoBlockOfAKernelMacroCalledThroughAnAliasIsNotTheMatch() {
        configureDeps("alias Kernel, as: K\n\n    K.if true do\n      deps = [ghost: \"1.0\"]\n    end")

        assertFalse(resolvedParentTexts().contains("deps = [ghost: \"1.0\"]"))
    }

    /** `Kernel` names `Foo.Kernel` through the first `alias`, so `K.if` is a function, given its `do` block as a value. */
    fun testAReadAfterAMatchInTheDoBlockOfAFunctionCalledThroughAnAliasOfAnAliasedKernelResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction(
            "alias Foo.Kernel\n    alias Kernel, as: K\n\n    K.if true do\n      deps = [ghost: \"1.0\"]\n    end"
        )

    /** `require X` requires `A.X`, and `Y` names `B.X`, so `Y.foo` is a function, given its `do` block as a value. */
    fun testAReadAfterAMatchInTheDoBlockOfAFunctionOfAModuleNamedLikeARequiredOneResolvesToTheMatch() =
        assertResolvesToTheMatchNotTheFunction(
            "alias A.X\n    alias B.X, as: Y\n    require X\n\n    Y.foo do\n      deps = [ghost: \"1.0\"]\n    end"
        )

    /** `deps` read after [binding] in a function that a `defp deps` follows resolves to the match alone. */
    private fun assertResolvesToTheMatchNotTheFunction(binding: String) {
        configureDeps(binding)

        assertEquals(listOf("deps = [ghost: \"1.0\"]"), resolvedParentTexts())
    }

    private fun configureDeps(binding: String) {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def project do\n    $binding\n    [app: :a, deps: <caret>deps]\n  end\n\n  defp deps, do: []\nend\n"
        )
    }

    private fun assertResolvesToTheEarlierAssignment(body: String, assignment: String = "a = 1") {
        myFixture.configureByText("m.ex", "defmodule M do\n  defmacro m do\n    $body\n  end\nend\n")

        assertEquals(listOf(assignment), resolvedParentTexts())
    }

    /** A read of `x` right after a [quote] resolves to [match]; `x = 0` is bound before it. */
    private fun assertAReadAfterAQuoteResolvesTo(match: String, quote: String) {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def f do\n    x = 0\n\n    _ =\n      $quote\n\n    <caret>x\n  end\nend\n"
        )

        assertEquals(listOf(match), resolvedParentTexts())
    }

    private fun assertTheLastTimeoutResolvesToTheFirst(fileName: String) {
        myFixture.configureByFiles(fileName)
        val text = myFixture.file.text

        assertEquals(listOf(text.indexOf("timeout")), resolvedOffsets(text.lastIndexOf("timeout")))
    }

    /** The offset of each valid target of the reference at [offset]. */
    private fun resolvedOffsets(offset: Int): List<Int?> = validTargets(offset).map { it?.textOffset }

    /** The text of the parent of each valid target of the reference at the caret. */
    private fun resolvedParentTexts(): List<String?> = validTargets(myFixture.caretOffset).map { it?.parent?.text }

    private fun validTargets(offset: Int): List<PsiElement?> =
        (myFixture.file.findReferenceAt(offset) as PsiPolyVariantReference)
            .multiResolve(false)
            .filter { it.isValidResult }
            .map { it.element }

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

    fun testAReadPastAPinInACaseClauseResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("case y do ^\nx -> <caret>x end")

    fun testAReadPastAPinInACaseClauseInATupleResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("case y do {:ok, ^\nx} -> <caret>x end")

    fun testAReadPastAPinInAFnParameterResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("fn ^\nx -> <caret>x end")

    fun testAReadPastAPinInAWithClauseResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("with {:ok, ^\nx} <- y, do: <caret>x")

    fun testAReadPastAPinInAMatchResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("^\nx = <caret>x")

    fun testAReadPastAPinInAMatchOnALaterLineResolvesToTheEarlierAssignment() =
        assertResolvesToTheFirstX("^\nx = 2\n<caret>x")

    /** `unquote(head)` with no second parentheses holds the whole head, so `head` is no parameter. */
    fun testAQuotedHeadReadInTheBodyResolvesToTheGenerator() {
        val loop = "defmodule M do\n  for "

        assertEquals(
            listOf(loop.length),
            resolvedOffsets(
                "${loop}head <- [quote(do: a()), quote(do: b(1))] do\n" +
                    "    def unquote(head), do: unquote(Macro.to_string(<caret>head))\n  end\nend\n"
            ),
        )
    }

    /** That the read at `<caret>` in [body], below `x = 1`, resolves to that `x` alone. */
    private fun assertResolvesToTheFirstX(body: String) {
        assertEquals(listOf(0), resolvedOffsets("x = 1\n$body\n"))
    }

    /** Where each variable that the read at `<caret>` in [text] resolves to is declared. */
    private fun resolvedOffsets(text: String): List<Int> {
        myFixture.configureByText("m.ex", text)

        return ApplicationManager.getApplication().runReadAction(Computable {
            VariableReference.resolveSymbols(hostOf(myFixture.file.findElementAt(myFixture.caretOffset)!!)).map { it.range.startOffset }
        })
    }

    private fun hostOf(leaf: PsiElement): PsiElement =
        generateSequence(leaf) { it.parent }
            .firstOrNull { it is Call || it is ElixirVariable }
            ?: leaf
}
