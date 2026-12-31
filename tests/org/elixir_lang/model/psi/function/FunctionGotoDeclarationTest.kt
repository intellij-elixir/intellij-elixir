package org.elixir_lang.model.psi.function

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.model.psi.PsiSymbolReferenceService
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertGotoDeclarationLandsIn
import org.elixir_lang.code_insight.assertNoNavigationAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.OverriddenDefaults
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR
import org.elixir_lang.expander.legLevel
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.CallDefinitionClause

/**
 * Behavior-level tests for reverse navigation: "Go To Declaration" on a call site navigates to
 * the `def` that defines the function.
 *
 * Mirrors [org.elixir_lang.model.psi.protocol.ProtocolImplGotoDeclarationTest] but for regular module functions rather than protocol
 * implementations.
 */
@Suppress("UnstableApiUsage")
class FunctionGotoDeclarationTest : ExpanderSettingTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/function"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    /** Ctrl-Click on a call site - an element with a symbol reference - should choose Go To Declaration. */
    fun testCtrlClickOnCallSiteChoosesGotoDeclaration() {
        myFixture.configureByFiles("goto_declaration.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    /** The Go To Declaration action moves the caret onto the `def` name in the same module. */
    fun testGoToDeclarationNavigatesToFunctionDef() {
        myFixture.configureByFiles("goto_declaration.ex")
        myFixture.assertGotoDeclarationLandsIn("perform", "a def clause") { CallDefinitionClause.`is`(it) }
    }

    /** A `@spec` above a `defdelegate` names the delegation, whose Go To Declaration lands on what it delegates to. */
    fun testGoToDeclarationFromSpecLandsOnTheDelegationsTarget() {
        myFixture.configureByFiles("goto_declaration_spec_delegation.ex")
        myFixture.assertGotoDeclarationLandsIn("count", "Counter's def") { CallDefinitionClause.`is`(it) }
    }

    /** A use of a delegation lands on every clause of what it delegates to, as a call of that function does. */
    fun testGoToDeclarationFromAUseOfADelegationLandsOnEveryTargetClause() {
        val target = "defmodule T do\n  def f(0), do: 0\n  def f(x), do: x\nend\n"
        myFixture.addFileToProject("t.ex", target)
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate f(x), to: T\nend\n")
        myFixture.configureByText("u.ex", "defmodule U do\n  def run, do: M.<caret>f(1)\nend\n")

        assertEquals(
            listOf("t.ex" to target.indexOf("f(0)"), "t.ex" to target.indexOf("f(x)")),
            destinations()
        )
    }

    /** The reference at the call site must resolve to at least one [FunctionSymbol]. */
    fun testCallSiteReferenceResolvesToFunctionSymbol() {
        myFixture.configureByFiles("goto_declaration.ex")
        val callElement = myFixture.enclosingCallAtCaret { !CallDefinitionClause.`is`(it) }
        assertNotNull("Call site element at caret should exist", callElement)

        val references = PsiSymbolReferenceService.getService().getReferences(callElement!!)
        assertTrue("Call site should have at least one symbol reference", references.isNotEmpty())

        val resolved = references.flatMap { it.resolveReference() }
        assertTrue("Reference should resolve to at least one FunctionSymbol", resolved.any { it is FunctionSymbol })
    }

    fun testMultiClauseTargetsHaveDistinctPresentation() {
        myFixture.configureByFiles("choose_declaration_multi_clause.ex")
        val callElement = myFixture.enclosingCallAtCaret { !CallDefinitionClause.`is`(it) }
        assertNotNull("Call site element at caret should exist", callElement)

        val references = PsiSymbolReferenceService.getService().getReferences(callElement!!)
        val symbols = references
            .flatMap { it.resolveReference() }
            .filterIsInstance<FunctionSymbol>()

        assertTrue("Expected multiple declaration targets for a multi-clause function", symbols.size >= 2)

        val presentationTexts = symbols.map { it.presentation().presentableText }.distinct()
        assertEquals(
            "Each resolved multi-clause target should have a distinguishable chooser row",
            symbols.size,
            presentationTexts.size
        )
    }

    fun testGoToDeclarationNavigatesToPrivateFunctionDef() {
        myFixture.configureByFiles("goto_declaration_private.ex")
        myFixture.assertGotoDeclarationLandsIn("perform", "a defp clause") { CallDefinitionClause.`is`(it) }
    }

    /** A private function is no function a remote call reaches, so Go To from one lands nowhere. */
    fun testGoToDeclarationFromARemoteCallOfAPrivateFunctionLandsNowhere() {
        myFixture.addFileToProject("p.ex", "defmodule P do\n  defp priv(a, b), do: {a, b}\nend\n")
        myFixture.configureByText("caller.ex", "defmodule Caller do\n  def run, do: P.pr<caret>iv(1, 2)\nend\n")

        myFixture.assertNoNavigationAtCaret()
    }

    fun testGoToDeclarationNavigatesToMacroDef() {
        myFixture.configureByFiles("goto_declaration_macro.ex")
        myFixture.assertGotoDeclarationLandsIn("perform", "a defmacro clause") { CallDefinitionClause.`is`(it) }
    }

    /**
     * A capture, `&Mod.fun/arity`, must navigate to the same `def` the equivalent qualified call does.
     * The capture carries its arity in the source rather than in an argument list, so it reaches the
     * resolver by a different route and needs its own case; the call below is the control.
     */
    fun testGoToDeclarationNavigatesFromQualifiedCapture() {
        myFixture.configureByFiles("goto_declaration_qualified_capture.ex", "goto_declaration_capture_referenced.ex")
        myFixture.assertGotoDeclarationLandsIn("changeset", "a def clause") { CallDefinitionClause.`is`(it) }
    }

    fun testGoToDeclarationNavigatesFromQualifiedCall() {
        myFixture.configureByFiles("goto_declaration_qualified_call.ex", "goto_declaration_capture_referenced.ex")
        myFixture.assertGotoDeclarationLandsIn("changeset", "a def clause") { CallDefinitionClause.`is`(it) }
    }

    fun testCtrlClickOnErlangQualifiedCallDoesNothingYet() {
        myFixture.configureByFiles("goto_declaration_erlang_qualified_call.ex")
        myFixture.assertNoNavigationAtCaret()
    }

    /** A one-line `do:` body is the function's body, as a `do` block is, not part of its head. */
    fun testGoToDeclarationFromABareCallInAOneLineBodyLandsOnItsDef() =
        assertLandsOn("def foo", "defmodule M do\n  def foo, do: 1\n  def name, do: fo<caret>o\nend\n")

    fun testGoToDeclarationFromABareCallInAOneLineBodyOfAHeadWithParametersLandsOnItsDef() =
        assertLandsOn("def foo", "defmodule M do\n  def foo, do: 1\n  def name(x), do: fo<caret>o\nend\n")

    fun testGoToDeclarationFromABareCallInAOneLineIfLandsOnItsDef() =
        assertLandsOn("def foo", "defmodule M do\n  def foo, do: 1\n\n  def name(x) do\n    if x, do: fo<caret>o\n  end\nend\n")

    fun testGoToDeclarationFromABareCallInAOneLineElseLandsOnItsDef() =
        assertLandsOn("def foo", "defmodule M do\n  def foo, do: 1\n\n  def name(x) do\n    if x, do: 1, else: fo<caret>o\n  end\nend\n")

    /** A module's function reached through an `import` of that module and through its own body is one definition. */
    fun testGoToDeclarationFromACallAfterAModuleImportsItselfLandsOnce() =
        assertLandsOn("def f", "defmodule L do\n  def f, do: 1\n\n  def run do\n    import L\n    <caret>f()\n  end\nend\n")

    fun testGoToDeclarationFromACallAfterImportOfTheQuotingModuleInAUsingQuoteLandsOnce() =
        assertLandsOn(
            "def f",
            "defmodule L do\n  def f, do: 1\n\n  defmacro __using__(_) do\n    quote do\n      import unquote(__MODULE__)\n\n" +
                "      def run, do: <caret>f()\n    end\n  end\nend\n"
        )

    /** `__MODULE__` in a module a `quote` defines by its full name is that module, so the macro's own `helper/0` is no target. */
    fun testGoToDeclarationFromAModuleQualifiedCallInAModuleAQuoteDefinesLandsInThatModule() =
        assertModuleQualifiedCallInAModuleAQuoteDefinesLandsInThatModule()

    fun testWithTheExpanderOnGoToDeclarationFromAModuleQualifiedCallInAModuleAQuoteDefinesLandsInThatModule() =
        withTheExpanderOn(::assertModuleQualifiedCallInAModuleAQuoteDefinesLandsInThatModule)

    private fun assertModuleQualifiedCallInAModuleAQuoteDefinesLandsInThatModule() =
        assertLandsOn(
            "def helper, do: 1",
            "defmodule L do\n  def helper, do: 0\n\n  defmacro m do\n    quote do\n" +
                "      defmodule Elixir.Generated do\n        def helper, do: 1\n" +
                "        def run, do: __MODULE__.hel<caret>per()\n      end\n    end\n  end\nend\n\n" +
                "defmodule U do\n  require L\n  L.m()\nend\n"
        )

    /** `unquote(__MODULE__)` runs where the `quote` is written, so it is the macro's own module. */
    fun testGoToDeclarationFromACallOnAnUnquotedModuleInAQuoteLandsInTheQuotingModule() =
        assertCallOnAnUnquotedModuleInAQuoteLandsInTheQuotingModule()

    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquotedModuleInAQuoteLandsInTheQuotingModule() =
        withTheExpanderOn(::assertCallOnAnUnquotedModuleInAQuoteLandsInTheQuotingModule)

    private fun assertCallOnAnUnquotedModuleInAQuoteLandsInTheQuotingModule() =
        assertLandsOn(
            "def helper",
            "defmodule L do\n  def helper(x), do: x\n\n  defmacro m do\n    quote do\n" +
                "      def run, do: unquote(__MODULE__).hel<caret>per(1)\n    end\n  end\nend\n"
        )

    /** An alias written after `unquote(__MODULE__)` is under the macro's own module. */
    fun testGoToDeclarationFromACallOnAnAliasUnderAnUnquotedModuleInAQuoteLandsInTheQuotingModulesNestedModule() =
        assertCallOnAnAliasUnderAnUnquotedModuleInAQuoteLandsInTheQuotingModulesNestedModule()

    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnAliasUnderAnUnquotedModuleInAQuoteLandsInTheQuotingModulesNestedModule() =
        withTheExpanderOn(::assertCallOnAnAliasUnderAnUnquotedModuleInAQuoteLandsInTheQuotingModulesNestedModule)

    private fun assertCallOnAnAliasUnderAnUnquotedModuleInAQuoteLandsInTheQuotingModulesNestedModule() =
        assertLandsOn(
            "def helper",
            "defmodule L do\n  defmodule Sub do\n    def helper(x), do: x\n  end\n\n  defmacro m do\n    quote do\n" +
                "      def run, do: unquote(__MODULE__).Sub.hel<caret>per(1)\n    end\n  end\nend\n"
        )

    /** `unquote(:lower)` names the module `:lower` itself, which no alias segment puts under `Elixir`. */
    fun testGoToDeclarationFromACallOnAnUnquotedAtomInAQuoteLandsInThatModule() =
        assertCallOnAnUnquotedAtomInAQuoteLandsInThatModule()

    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquotedAtomInAQuoteLandsInThatModule() =
        withTheExpanderOn(::assertCallOnAnUnquotedAtomInAQuoteLandsInThatModule)

    private fun assertCallOnAnUnquotedAtomInAQuoteLandsInThatModule() =
        assertLandsOn(
            "def helper",
            "defmodule :lower do\n  def helper(x), do: x\nend\n\ndefmodule L do\n  defmacro m do\n    quote do\n" +
                "      def run, do: unquote(:lower).hel<caret>per(1)\n    end\n  end\nend\n"
        )

    /** An unquote fragment in a `def` names the module the comprehension gives it, as the expansion records. */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAModuleAnUnquoteFragmentNamesLandsInThatModule() =
        withTheExpanderOn {
            assertLandsOn(
                "def helper",
                "defmodule A do\n  def helper, do: 1\nend\n\ndefmodule M do\n  for mod <- [A] do\n" +
                    "    def f, do: unquote(mod).hel<caret>per()\n  end\nend\n"
            )
        }

    /** An `alias` in an earlier `unquote` of the same `quote` changes what a later `unquote` names, as Elixir expands them in order. */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquotedAliasAnEarlierUnquoteRebindsLandsInTheRebound() =
        withTheExpanderOn {
            assertLandsOn(
                "def helper, do: 2",
                "defmodule First.Target do\n  def helper, do: 1\nend\n\n" +
                    "defmodule Other.Target do\n  def helper, do: 2\nend\n\n" +
                    "defmodule L do\n  alias First.Target, as: Target\n\n  defmacro m do\n    quote do\n" +
                    "      unquote(alias Other.Target, as: Target)\n" +
                    "      def run, do: unquote(Target).hel<caret>per()\n    end\n  end\nend\n"
            )
        }

    /** With `unquote: false` the `unquote` is quoted code, run where the `quote` is injected, so it names nothing here. */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquoteAQuoteKeepsLandsNowhere() =
        withTheExpanderOn {
            myFixture.configureByText(
                "m.ex",
                "defmodule L do\n  def helper(x), do: x\n\n  defmacro m do\n    quote unquote: false do\n" +
                    "      def run, do: unquote(__MODULE__).hel<caret>per(1)\n    end\n  end\nend\n"
            )

            myFixture.assertNoNavigationAtCaret()
        }

    /**
     * The `unquote` a `quote unquote: false` keeps runs where the code is injected, which the expander doesn't follow, so
     * it lands nowhere; the walk reads the alias as written.
     */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquotedAliasAQuoteKeepsLandsNowhere() =
        assertCallOnAKeptUnquoteLandsNowhere("quote unquote: false do")

    fun testGoToDeclarationFromACallOnAnUnquotedAliasAQuoteKeepsLandsInTheAliasesModule() =
        assertCallOnAKeptUnquoteLandsInTheAliasesModule("quote unquote: false do")

    /** `bind_quoted:` keeps every `unquote` in the `quote` too. */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquotedAliasABindQuotedQuoteKeepsLandsNowhere() =
        assertCallOnAKeptUnquoteLandsNowhere("quote bind_quoted: [x: 1] do")

    fun testGoToDeclarationFromACallOnAnUnquotedAliasABindQuotedQuoteKeepsLandsInTheAliasesModule() =
        assertCallOnAKeptUnquoteLandsInTheAliasesModule("quote bind_quoted: [x: 1] do")

    /** An `unquote` in a nested `quote` is the inner `quote`'s, which runs where the outer one's code is injected. */
    fun testWithTheExpanderOnGoToDeclarationFromACallOnAnUnquoteOfANestedQuoteLandsNowhere() =
        assertCallOnAKeptUnquoteLandsNowhere("quote do\n      quote do", "\n      end")

    fun testGoToDeclarationFromACallOnAnUnquoteOfANestedQuoteLandsInTheAliasesModule() =
        assertCallOnAKeptUnquoteLandsInTheAliasesModule("quote do\n      quote do", "\n      end")

    private fun assertCallOnAKeptUnquoteLandsNowhere(quote: String, close: String = "") =
        withTheExpanderOn {
            myFixture.configureByText("m.ex", keptUnquote(quote, close))

            myFixture.assertNoNavigationAtCaret()
        }

    private fun assertCallOnAKeptUnquoteLandsInTheAliasesModule(quote: String, close: String = "") =
        assertLandsOn("def helper", keptUnquote(quote, close))

    /** `L.m`'s [quote], closed by [close], keeping a call on `unquote(Target)`. */
    private fun keptUnquote(quote: String, close: String): String =
        "defmodule Target do\n  def helper(x), do: x\nend\n\ndefmodule L do\n  defmacro m do\n    $quote\n" +
            "      def run, do: unquote(Target).hel<caret>per(1)$close\n    end\n  end\nend\n"

    /** The head's parameters are still parameters, so a use of one in the body lands on it. */
    fun testGoToDeclarationFromAParameterInAOneLineBodyLandsOnTheParameter() =
        assertLandsOn("name(x", "defmodule M do\n  def name(x), do: <caret>x\nend\n", "name(".length)

    /** A parameter shadows a function of the same name, so its use lands on the parameter alone. */
    fun testGoToDeclarationFromAParameterNamedAsAFunctionInAOneLineBodyLandsOnTheParameter() =
        assertLandsOn("name(x", "defmodule M do\n  def x, do: 1\n  def name(x), do: <caret>x\nend\n", "name(".length)

    fun testGoToDeclarationFromAParameterNamedAsAFunctionInABodyLandsOnTheParameter() =
        assertLandsOn("name(x", "defmodule M do\n  def x, do: 1\n\n  def name(x) do\n    <caret>x\n  end\nend\n", "name(".length)

    /** A piped name is a call, `x(v)`, whatever variable shares its name, so it lands on the function alone. */
    fun testGoToDeclarationFromAPipedNameNamedAsAParameterLandsOnTheFunction() =
        assertLandsOn("def x", "defmodule M do\n  def x(a), do: a\n  def name(x, v), do: v |> <caret>x\nend\n")

    /** A piped name in a match is a call too. */
    fun testGoToDeclarationFromAPipedNameInAMatchNamedAsAParameterLandsOnTheFunction() =
        assertLandsOn("def x", "defmodule M do\n  def x(a), do: a\n\n  def name(x, v) do\n    y = v |> <caret>x\n    y\n  end\nend\n")

    /** A captured name is the function's, `&x/1`, whatever variable shares its name. */
    fun testGoToDeclarationFromACapturedNameNamedAsAParameterLandsOnTheFunction() =
        assertLandsOn("def x", "defmodule M do\n  def x(a), do: a\n  def name(x), do: &<caret>x/1\nend\n")

    /** A name with a `do` block is a call, `x(do: 1)`, whatever variable shares its name. */
    fun testGoToDeclarationFromANameWithADoBlockNamedAsAParameterLandsOnTheFunction() =
        assertLandsOn("def x", "defmodule M do\n  def x(a), do: a\n\n  def name(x) do\n    <caret>x do\n      1\n    end\n  end\nend\n")

    /** A read on the right of `=` binds nothing, so a bare name after it is still a call. */
    fun testGoToDeclarationFromACallAfterACallOnTheRightOfAMatchLandsOnItsDef() =
        assertLandsOn("def f", "defmodule M do\n  def f, do: 1\n\n  def name do\n    x = f\n    <caret>f\n  end\nend\n")

    /** A container on a line of its own is a value, so a bare name in it calls the function and binds nothing. */
    fun testGoToDeclarationFromACallAfterATupleStatementHoldingItLandsOnItsDef() =
        assertLandsOn("def f", "defmodule M do\n  def f, do: 1\n\n  def name do\n    {f, 1}\n    <caret>f\n  end\nend\n")

    fun testGoToDeclarationFromACallAfterAListStatementHoldingItLandsOnItsDef() =
        assertLandsOn("def f", "defmodule M do\n  def f, do: 1\n\n  def name do\n    [f]\n    <caret>f\n  end\nend\n")

    /** A `match?` pattern binds only inside the call, so a bare name after it calls the function. */
    fun testGoToDeclarationFromACallAfterAMatchQuestionLandsOnItsDef() =
        assertLandsOn(
            "def f",
            "defmodule M do\n  def f, do: 1\n\n  def name(value) do\n    match?({:ok, f}, value)\n    <caret>f\n  end\nend\n"
        )

    fun testGoToDeclarationFromACallInAMatchQuestionsValueLandsOnItsDef() =
        assertLandsOn(
            "def f",
            "defmodule M do\n  def f, do: {:ok, 1}\n\n  def name do\n    match?({:ok, f}, <caret>f)\n  end\nend\n"
        )

    /** Piped, `match?`'s written argument is the value matched, whose bindings stay after the call. */
    fun testGoToDeclarationFromAVariableBoundInAPipedMatchQuestionsValueLandsOnTheBinding() =
        assertLandsOn(
            "x = {:ok, 1}",
            "defmodule M do\n  def x, do: 1\n\n  def run do\n    {:ok, _} |> match?(x = {:ok, 1})\n    <caret>x\n  end\nend\n",
            0
        )

    /** `match?` is a `case` on its value, so what the value binds stays after the call. */
    fun testGoToDeclarationFromAVariableBoundInAMatchQuestionsValueLandsOnTheBinding() =
        assertLandsOn(
            "x = {:ok, 1}",
            "defmodule M do\n  def x, do: 1\n\n  def run do\n    match?({:ok, _}, x = {:ok, 1})\n    <caret>x\n  end\nend\n",
            0
        )

    fun testGoToDeclarationFromAReadInAPipedMatchQuestionsValueLandsOnTheParameter() =
        assertLandsOn(
            "run(x)",
            "defmodule M do\n  def f(a), do: a\n\n  def run(x), do: {:ok, 1} |> match?(x = f(<caret>x))\nend\n",
            "run(".length
        )

    /** Piped, the pipe's left operand is `match?`'s pattern, which binds nothing after the call nor in the value. */
    fun testGoToDeclarationFromACallAfterAPatternPipedIntoAMatchQuestionLandsOnItsDef() =
        assertLandsOn(
            "def x",
            "defmodule M do\n  def x, do: 1\n\n  def run(v) do\n    {:ok, x = 1} |> match?(v)\n    <caret>x\n  end\nend\n"
        )

    fun testGoToDeclarationFromACallInAMatchQuestionsValueAfterAPipedPatternLandsOnItsDef() =
        assertLandsOn(
            "def y",
            "defmodule M do\n  def y, do: 1\n  def f(a), do: a\n\n  def run, do: {:ok, y = 1} |> match?(f(<caret>y))\nend\n"
        )

    fun testGoToDeclarationFromACallAfterAMatchInAMatchQuestionsPatternLandsOnItsDef() =
        assertLandsOn(
            "def x",
            "defmodule M do\n  def x, do: 1\n\n  def run(v) do\n    match?({:ok, x = 1}, v)\n    <caret>x\n  end\nend\n"
        )

    fun testGoToDeclarationFromACallInAnIfOnAMatchQuestionLandsOnItsDef() =
        assertLandsOn(
            "def f",
            "defmodule M do\n  def f, do: 1\n\n  def name(value) do\n    if match?({:ok, f}, value), do: <caret>f\n  end\nend\n"
        )

    /** A head is a pattern, so a `do:` keyword in it binds a parameter, as in a DSL's `defmacro`. */
    fun testGoToDeclarationFromABlockKeywordParameterLandsOnTheParameter() =
        assertLandsOn(
            "do: block",
            "defmodule M do\n  defmacro unless(condition, do: block) do\n    bl<caret>ock\n  end\nend\n",
            "do: ".length
        )

    fun testGoToDeclarationFromABlockKeywordParameterOfAGuardedHeadLandsOnTheParameter() =
        assertLandsOn(
            "do: block",
            "defmodule M do\n  defmacro unless(condition, do: block) when is_atom(condition) do\n    bl<caret>ock\n  end\nend\n",
            "do: ".length
        )

    /**
     * With "Run the expander" on, Go To at a call of a function whose bodiless head declares its defaults lists the head
     * and each clause once.
     */
    fun testWithTheExpanderOnACallOfAFunctionWithABodilessDefaultsHeadListsEachClauseOnce() {
        expanderOn()
        val text = "defmodule M do\n  def f(a, b \\\\ 1)\n  def f(a, b) when a > b, do: a\n  def f(_, b), do: b\n\n  def g, do: <caret>f(2)\nend\n"
        myFixture.configureByText("m.ex", text)

        assertEquals(
            listOf("f(a, b \\\\ 1)", "f(a, b) when", "f(_, b)").map { "m.ex" to text.indexOf(it) },
            destinations(),
        )
    }

    /**
     * With "Run the expander" on, Go To from a call of a protocol's function lands on the protocol's head, and from a
     * call of an implementation's function on that implementation's head, each once.
     */
    fun testWithTheExpanderOnACallOfAProtocolOrAnImplementationLandsOnItsHeadOnce() {
        expanderOn()
        val text = """
            defprotocol Impl.Queue do
              def snoc(queue, item)
            end

            defimpl Impl.Queue, for: List do
              def snoc(queue, item), do: snoc(queue, item, :tail)
              defp snoc(queue, item, :tail), do: queue ++ [item]
            end

            defimpl Impl.Queue, for: Tuple do
              def snoc(tuple, item), do: Tuple.insert_at(tuple, tuple_size(tuple), item)
              def snoc(tuple), do: tuple
            end

            defmodule Impl.Caller do
              def run do
                [
                  Impl.Queue.snoc([], 1),
                  Impl.Queue.List.snoc([], 1),
                  Impl.Queue.Tuple.snoc({}, 1)
                ]
              end
            end
        """.trimIndent() + "\n"
        val heads = listOf(
            "Impl.Queue.snoc([], 1)" to "def snoc(queue, item)\n",
            "Impl.Queue.List.snoc([], 1)" to "def snoc(queue, item), do:",
            "Impl.Queue.Tuple.snoc({}, 1)" to "def snoc(tuple, item)",
        )
        myFixture.addFileToProject("m.ex", text)

        assertEquals(
            heads.map { (call, anchor) -> call to listOf("m.ex" to text.indexOf(anchor) + "def ".length) },
            heads.map { (call, _) ->
                myFixture.caret("m.ex", call.replaceFirst("snoc", "s<caret>noc"))

                call to destinations()
            }
        )
    }

    /**
     * With "Run the expander" on, Go To from a call of a protocol nested in the calling module lands on its head once,
     * beside another module's protocol of the same short name.
     */
    fun testWithTheExpanderOnACallOfANestedProtocolLandsOnItsHeadOnce() {
        expanderOn()

        assertLandsOn(
            "def snoc(queue, item)",
            "defmodule First do\n  defprotocol Queue do\n    def snoc(queue, item)\n  end\n\n" +
                "  def run, do: Queue.sn<caret>oc([], 1)\nend\n\n" +
                "defmodule Second do\n  defprotocol Queue do\n    def snoc(queue, item)\n  end\n\n" +
                "  def run, do: Queue.snoc([], 1)\nend\n"
        )
    }

    /**
     * Elixir raises at a call in a module's body of a function the module defines, whether it is written above or below, as
     * at one of a function nothing defines.
     */
    fun testWithTheExpanderOnACallInAModuleBodyLandsOnNoneOfItsModulesFunctions() {
        expanderOn()

        val calls = listOf(
            "if true, do: sn<caret>oc([], 1)",
            "sn<caret>oc(snoc([], 1), 1)",
            "snoc(sn<caret>oc([], 1), 1)",
            "[] |> sn<caret>oc(1) |> snoc(1)",
        )

        for (body in calls.map { "  $it\n\n$SNOC" } + "$SNOC\n  IO.inspect(sn<caret>oc([], 1))\n") {
            myFixture.configureByText("m.ex", "defmodule Queue do\n${body}end\n")

            assertEquals(body, emptyList<Pair<String?, Int?>>(), destinations().orEmpty())
        }
    }

    /** Two files define one module through one `quote`, whose one `defdelegate` is listed once. */
    fun testWithTheExpanderOnACallOfADelegationOfAModuleTwoFilesDefineLandsOnItOnce() {
        expanderOn()
        val gen = "defmodule Gen do\n  defmacro __using__(opts) do\n    quote do\n      defdelegate fetch(k), to: unquote(opts[:to])\n    end\n  end\nend\n"
        myFixture.addFileToProject("gen.ex", gen)
        myFixture.addFileToProject("a_x.ex", "defmodule A do\n  use Gen, to: X\nend\n")
        myFixture.configureByText("a_y.ex", "defmodule A do\n  use Gen, to: Y\n\n  def calls, do: <caret>fetch(1)\nend\n")

        assertEquals(listOf("gen.ex" to gen.indexOf("fetch(k)")), destinations())
    }

    fun testACallOfAFunctionWithDefaultsLandsOnTheDefinitionThatTakesItsArity() = onTheWalk { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.PROJECT) }

    fun testACallOfAFunctionWithDefaultsLandsOnTheDefinitionThatTakesItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.PROJECT) }

    fun testACallOfACompiledFunctionWithDefaultsLandsOnTheDefinitionThatTakesItsArity() =
        onTheWalk { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.COMPILED_WITH_SOURCE) }

    fun testACallOfACompiledFunctionWithDefaultsLandsOnTheDefinitionThatTakesItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.COMPILED_WITH_SOURCE) }

    fun testACallOfACompiledFunctionWithNoSourceLandsOnTheDefinitionThatTakesItsArity() =
        onTheWalk { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.COMPILED) }

    fun testACallOfACompiledFunctionWithNoSourceLandsOnTheDefinitionThatTakesItsArityWithTheExpanderOn() =
        withTheExpanderOn { assertLandsOnWhatTakesTheArity(OverriddenDefaults.Place.COMPILED) }

    private fun assertLandsOnWhatTakesTheArity(place: OverriddenDefaults.Place) {
        OverriddenDefaults.addGaps(myFixture, place)
        val landed = listOf("Gaps.<caret>f(1)", "Gaps.<caret>f(1, 2)", "Gaps.<caret>f(1, 2, 3)").map { call ->
            myFixture.configureByText("caller.ex", OverriddenDefaults.caller(call))
            myFixture.gotoDeclarationLinesAtCaret().map { it.trim().substringBefore(", do:").substringBefore(" do") }
        }

        // A `.beam` holds no default, only the function of that arity it makes.
        val first = if (place == OverriddenDefaults.Place.COMPILED) "def f(x)" else "def f(a, b \\\\ 1, c \\\\ 2)"

        assertEquals(listOf(listOf(first), listOf("def f(x, y)"), listOf("def f(x, y, z)")), landed)
    }

    /** Elixir raises there too where a macro's output makes the call in the body of the module that uses it. */
    fun testWithTheExpanderOnACallAQuoteRunsInAModuleBodyLandsOnNoneOfItsModulesFunctions() {
        expanderOn()

        val calls = listOf<(String) -> String>(
            { "if true, do: $it([], 1)" },
            { "$it(snoc([], 1), 1)" },
            { "snoc($it([], 1), 1)" },
            { "[] |> $it(1) |> snoc(1)" },
        )
        val answered = calls.flatMap { call -> listOf<(String) -> String>({ using(call(it)) }, { building(call(it)) }) }.map { text ->
            myFixture.configureByText("m.ex", text("sn<caret>oc"))

            text("snoc") to destinations().orEmpty()
        }

        assertEquals(answered.map { (text, _) -> text to emptyList<Pair<String?, Int?>>() }, answered)
    }

    /**
     * A call that raises holds one Elixir would run in a function, or in a block it may run in another module, which still
     * names the module's function.
     */
    fun testWithTheExpanderOnACallInABlockOfACallThatRaisesLandsOnItsModulesFunction() {
        expanderOn()

        for (body in listOf(
            "def run(x), [{:do, sn<caret>oc([], x)} | :tail]",
            "missing do\n    sn<caret>oc([], 1)\n  else\n    snoc([], 2)\n  end",
            "missing do\n    snoc([], 1)\n  else\n    sn<caret>oc([], 2)\n  end",
            "memo def run(x), do: sn<caret>oc([], x)",
            "memo def run(x \\\\ sn<caret>oc([], 1)), do: x",
        )) {
            assertLandsInFileOn("  def snoc", "defmodule Queue do\n$SNOC\n  $body\nend\n", shift = "  def ".length)
        }
    }

    /** What such a block imports or aliases itself still names what follows it there. */
    fun testWithTheExpanderOnACallAfterADirectiveInABlockOfACallThatRaisesLandsOnWhatItNames() {
        expanderOn()
        val helpers = "defmodule Helpers do\n  def help(x), do: x\nend\n\n"
        val repo = "defmodule My.Repo do\n  def all, do: []\nend\n\n"

        assertLandsInFileOn("def help", "${helpers}defmodule A do\n  missing do\n    import Helpers\n    he<caret>lp(1)\n  end\nend\n")
        assertLandsInFileOn("def all", "${repo}defmodule A do\n  missing do\n    alias My.Repo\n    Repo.a<caret>ll()\n  end\nend\n")
        assertLandsInFileOn(
            "def help",
            "${helpers}defmodule Gen do\n  defmacro wrap(do: block) do\n    quote do\n      import Helpers\n      missing(unquote(block))\n    end\n  end\nend\n\n" +
                "defmodule A do\n  require Gen\n\n  Gen.wrap do\n    he<caret>lp(1)\n  end\nend\n",
        )
    }

    /** A capture there of a function the module defines is as undefined. */
    fun testWithTheExpanderOnACaptureInAModuleBodyLandsOnNoneOfItsModulesFunctions() {
        expanderOn()

        val captures = listOf<(String) -> String>({ "&$it/2" }, { "&$it(&1, &2)" }, { "&$it(&1, 1)" }, { "&max($it(&1, 1), &2)" }, { "&$it(snoc(&1, 1), &2)" }, { "&snoc($it(&1, 1), &2)" })
        val answered = captures.flatMap { capture ->
            listOf<(String) -> String>({ "defmodule Queue do\n$SNOC\n  IO.inspect(${capture(it)})\nend\n" }, { using("IO.inspect(${capture(it)})") }).map { text ->
                fun destinationsOf(name: String): List<Pair<String?, Int?>> {
                    myFixture.configureByText("m.ex", text(name))

                    return destinations().orEmpty()
                }

                text("snoc") to (destinationsOf("sn<caret>oc") - destinationsOf("no<caret>ne").toSet())
            }
        }

        assertEquals(answered.map { (text, _) -> text to emptyList<Pair<String?, Int?>>() }, answered)
    }

    /** What a `quote` writes that the module's body doesn't run still names its function: a `@spec`, and a `def`'s body, though the module raises before Elixir expands it. */
    fun testWithTheExpanderOnWhatAQuoteWritesOutsideTheModulesBodyLandsOnItsFunction() {
        expanderOn()

        for (quoted in listOf(
            "@spec sn<caret>oc(list, term) :: list",
            "def run, do: sn<caret>oc([], 1)",
            "def run, do: sn<caret>oc([], 1)\n      missing()",
        )) {
            assertLandsOn("  def snoc", using(quoted), shift = "  def ".length)
        }
    }

    /** A `@spec` above its function, in the module's body, names it. */
    fun testWithTheExpanderOnASpecAboveItsFunctionLandsOnIt() {
        expanderOn()

        assertLandsOn("  def snoc", "defmodule Queue do\n  @spec sn<caret>oc(list, term) :: list\n$SNOC\nend\n", shift = "  def ".length)
    }

    /**
     * As `Enum.to_list(1..arity//1)` (Elixir v1.20.4 `exception.ex:2696`): Elixir parses `first..last//step` as one call
     * of `Kernel`'s `..//`, so Go To Declaration at its `//` lands on `defmacro first..last//step`.
     */
    fun testGoToDeclarationFromASteppedRangesStepLandsOnTheRangeStepMacro() =
        assertSteppedRangesStepLandsOn(listOf("kernel.ex:2: defmacro first..last//step do"))

    /** "Run the expander" reads the leg's Elixir, which parses `first..last//step` only from 1.12, so before it no `..//`. */
    fun testWithTheExpanderOnGoToDeclarationFromASteppedRangesStepLandsOnTheRangeStepMacro() = withTheExpanderOn {
        if (STEP_OPERATOR.isSufficient(legLevel())) {
            testGoToDeclarationFromASteppedRangesStepLandsOnTheRangeStepMacro()
        } else {
            assertSteppedRangesStepLandsOn(null)
        }
    }

    private fun assertSteppedRangesStepLandsOn(expected: List<String>?) {
        myFixture.addFileToProject(
            "kernel.ex",
            "defmodule Kernel do\n  defmacro first..last//step do\n    {first, last, step}\n  end\nend\n"
        )
        myFixture.configureByText("exception.ex", "defmodule E do\n  def args(arity), do: Enum.to_list(1..arity/<caret>/1)\nend\n")

        assertEquals(
            expected,
            myFixture.gotoDeclarationTargetsAtCaret()?.map { it.destinationLine().let { line -> "${line.file}:${line.number}: ${line.text}" } }
        )
    }

    /** Each target Go To offers at the caret: its file's name and its offset. */
    private fun destinations(): List<Pair<String?, Int?>>? =
        myFixture.gotoDeclarationTargetsAtCaret()?.map { it.destination?.containingFile?.name to it.destination?.textOffset }

    /** The list may be of either length, and only the injected call says whose `f` it is. */
    fun testWithTheExpanderOnASplicedCallLandsOnTheFunctionAtEachArityWhereItIsInjected() {
        expanderOn()
        val functions = listOf("def f(a), do: a", "def f(a, b), do: {a, b}")
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  defmacro m(args) do\n    quote do\n      <caret>f(unquote_splicing(args))\n    end\n  end\nend\n\n" +
                "defmodule C do\n  require M\n  ${functions.joinToString("\n  ")}\n  def go, do: M.m([1, 2])\nend\n",
        )

        assertEquals(functions, myFixture.gotoDeclarationLinesAtCaret())
    }

    /** [anchor] is text just before the expected destination, which starts [shift] characters into it. */
    private fun assertLandsOn(anchor: String, text: String, shift: Int = "def ".length) {
        myFixture.configureByText("m.ex", text)
        val expected = myFixture.file.text.indexOf(anchor) + shift

        assertEquals(
            listOf("m.ex" to expected),
            destinations()
        )
    }

    /** [assertLandsOn], leaving out what other files' functions of the name are offered beside it. */
    private fun assertLandsInFileOn(anchor: String, text: String, shift: Int = "def ".length) {
        myFixture.configureByText("m.ex", text)

        assertEquals(text, listOf("m.ex" to myFixture.file.text.indexOf(anchor) + shift), destinations()?.filter { it.first == "m.ex" })
    }

    /** `Queue`, which defines `snoc/2`, using a macro that returns [quoted]. */
    private fun using(quoted: String): String =
        "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      $quoted\n    end\n  end\nend\n\n" +
            "defmodule Queue do\n${SNOC}\n  use Gen\nend\n"

    /** `Queue`, which defines `snoc/2`, calling a macro of `Gen` that returns [quoted]. */
    private fun building(quoted: String): String =
        "defmodule Gen do\n  defmacro build do\n    quote do\n      $quoted\n    end\n  end\nend\n\n" +
            "defmodule Queue do\n${SNOC}\n  require Gen\n  Gen.build()\nend\n"

    private companion object {
        const val SNOC = "  def snoc(queue, item), do: [item | queue]\n"
    }
}
