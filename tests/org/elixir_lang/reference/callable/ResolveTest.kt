package org.elixir_lang.reference.callable

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.reference.CallDefinitionClause
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.CaptureNameArity

/**
 * What a call's, a capture's and a `@spec` head's reference resolves to: the first valid of its `multiResolve(false)`,
 * else nothing. Find Usages reads it through `TargetElementUtil.getTargetCandidates`, offering the reference's elements
 * beside the Symbol's search target unless a declaration the Symbol owns is among them.
 */
class ResolveTest : ExpanderSettingTestCase() {
    /** The wrong-arity `def` is a candidate, never the target, and Find Usages offers the Symbol alone. */
    fun testALoneWrongArityDefinitionIsNoTarget() {
        myFixture.configureByText("m.ex", "defmodule M do\n  def f(a), do: a\n\n  def run, do: <caret>f()\nend\n")

        assertResolves<Callable>(null, listOf("m.ex:2: def f(a), do: a (false)"))
    }

    /**
     * `module_info/0` is added by the compiler and may only be called as a remote, and the special-form import is
     * `Kernel.SpecialForms`' macros, so a local call has no candidate.
     */
    fun testALocalCallOfACompilerAddedFunctionHasNoCandidateWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("m.ex", "defmodule M do\n  def run, do: <caret>module_info()\nend\n")

        assertResolves<Callable>(null, emptyList())
    }

    fun testSeveralValidClausesGiveTheFirst() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def f(1), do: 1\n  def f(n), do: n\n\n  def run, do: <caret>f(2)\nend\n"
        )

        assertResolves<Callable>("m.ex:2: def f(1), do: 1", listOf("m.ex:2: def f(1), do: 1 (true)", "m.ex:3: def f(n), do: n (true)"))
    }

    /** Bindings in a variable give the EEx function no known arity, so the call's candidate is `OPAQUE`. */
    fun testALoneOpaqueCandidateIsTheTarget() {
        myFixture.addFileToProject(
            "eex.ex",
            "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
                "    {kind, name, source, args, options}\n  end\nend\n"
        )
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  require EEx\n  args = [:a]\n  EEx.function_from_string(:def, :render, \"<%= a %>\", args)\n\n" +
                "  def run, do: <caret>render(1)\nend\n"
        )

        val eex = "m.ex:4: EEx.function_from_string(:def, :render, \"<%= a %>\", args)"

        assertResolves<Callable>(eex, listOf("$eex (true)"))
    }

    /** Bindings with a literal `|` tail are counted through it. */
    fun testAnEExFunctionWhoseBindingsHaveATailIsTheTarget() {
        myFixture.addFileToProject(
            "eex.ex",
            "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
                "    {kind, name, source, args, options}\n  end\nend\n"
        )
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  require EEx\n  EEx.function_from_string(:def, :render, \"<%= a %>\", [:a | [:b]])\n\n" +
                "  def run, do: <caret>render(1, 2)\nend\n"
        )

        val eex = "m.ex:3: EEx.function_from_string(:def, :render, \"<%= a %>\", [:a | [:b]])"

        assertResolves<Callable>(eex, listOf("$eex (true)"))
    }

    fun testAnEExFunctionWhoseBindingsHaveATailIsNoTargetBelowTheirCount() {
        myFixture.addFileToProject(
            "eex.ex",
            "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
                "    {kind, name, source, args, options}\n  end\nend\n"
        )
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  require EEx\n  EEx.function_from_string(:def, :render, \"<%= a %>\", [:a | [:b]])\n\n" +
                "  def run, do: <caret>render(1)\nend\n"
        )

        val eex = "m.ex:3: EEx.function_from_string(:def, :render, \"<%= a %>\", [:a | [:b]])"

        assertResolves<Callable>(null, listOf("$eex (false)"))
    }

    /** An EEx function of unknown arity does not end the search, so an imported function of the call's arity is found. */
    fun testAnEExFunctionOfUnknownArityLeavesAnImportedFunctionTheTarget() {
        myFixture.addFileToProject(
            "eex.ex",
            "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
                "    {kind, name, source, args, options}\n  end\nend\n"
        )
        myFixture.addFileToProject("kernel.ex", "defmodule Kernel do\n  def length(list), do: list\nend\n")
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  require EEx\n  args = [:a, :b]\n" +
                "  EEx.function_from_string(:def, :length, \"<%= a %>\", args)\n\n  def run, do: <caret>length([])\nend\n"
        )

        val eex = "m.ex:4: EEx.function_from_string(:def, :length, \"<%= a %>\", args)"
        val imported = "kernel.ex:2: def length(list), do: list"

        assertResolves<Callable>(imported, listOf("$eex (true)", "$imported (true)"))
    }

    /** `embed_template` defines `page_template/1` only. */
    fun testAZeroArityCallOfAnEmbeddedTemplateIsNoTarget() {
        embedTemplate("page_template()")

        assertResolves<Callable>(null, listOf("$EMBED_TEMPLATE (false)"))
    }

    fun testAOneArityCallOfAnEmbeddedTemplateIsTheTarget() {
        embedTemplate("page_template(a: 1)")

        assertResolves<Callable>(EMBED_TEMPLATE, listOf("$EMBED_TEMPLATE (true)"))
    }

    /**
     * With Run the expander on, the function is read from the expansion of an `embed_template` that writes
     * `page_template/1`, as Elixir's does, so a zero-arity call has no target and a one-arity call is the target.
     */
    fun testAZeroArityCallOfAnEmbeddedTemplateIsNoTargetWithTheExpanderOn() = withTheExpanderOn {
        embedTemplate("page_template()", WRITING_EMBED_TEMPLATE)

        assertResolves<Callable>(null, listOf("$EMBED_TEMPLATE (false)"))
    }

    fun testAOneArityCallOfAnEmbeddedTemplateIsTheTargetWithTheExpanderOn() = withTheExpanderOn {
        embedTemplate("page_template(a: 1)", WRITING_EMBED_TEMPLATE)

        assertResolves<Callable>(EMBED_TEMPLATE, listOf("$EMBED_TEMPLATE (true)"))
    }

    /** A name `unquote` gives is unknown, so every function of the module is an `OPAQUE` candidate, and none the target. */
    fun testAQualifiedUnquoteOfSeveralFunctionsIsNoTarget() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  def f(a), do: a\n  def g(a), do: a\nend\n")
        myFixture.configureByText(
            "use.ex",
            "defmodule U do\n  defmacro m(name) do\n    quote do\n      M.<caret>unquote(name)(1)\n    end\n  end\nend\n"
        )

        assertResolves<Callable>(null, listOf("m.ex:2: def f(a), do: a (true)", "m.ex:3: def g(a), do: a (true)"))
    }

    fun testAQualifiedUnquoteOfALoneFunctionIsTheTarget() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  def f(a), do: a\nend\n")
        myFixture.configureByText(
            "use.ex",
            "defmodule U do\n  defmacro m(name) do\n    quote do\n      M.<caret>unquote(name)(1)\n    end\n  end\nend\n"
        )

        assertResolves<Callable>("m.ex:2: def f(a), do: a", listOf("m.ex:2: def f(a), do: a (true)"))
    }

    fun testACallOfADelegationResolvesToTheDelegation() {
        delegation()
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>x(1)\nend\n")

        assertResolves<Callable>(DELEGATION, listOf("$DELEGATION (true)", "$TARGET (true)"))
    }

    /** The `import` the use reaches the delegation through is how it was reached, not something it names. */
    fun testAnImportedDelegationResolvesToTheDelegationWithoutTheImport() {
        delegation()
        myFixture.configureByText("use.ex", "defmodule U do\n  import M\n\n  def run, do: <caret>x(1)\nend\n")

        assertResolves<Callable>(DELEGATION, listOf("$DELEGATION (true)", "$TARGET (true)"))
    }

    /** `import Tools.{Lib}` imports each member, so a call resolves to `Tools.Lib`'s function. */
    fun testACallAfterAGroupedImportResolvesToTheMembersFunction() {
        myFixture.addFileToProject("lib.ex", "defmodule Tools.Lib do\n  def helper, do: 1\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  import Tools.{Lib}\n\n  def run, do: <caret>helper()\nend\n")

        assertResolves<Callable>(HELPER, listOf("$HELPER (true)"))
    }

    /** `use Tools.{Lib}` uses each member, so a call its `__using__` imports resolves to `Tools.Lib`'s function. */
    fun testACallAfterAGroupedUseResolvesToTheFunctionItsUsingImports() {
        myFixture.addFileToProject(
            "lib.ex",
            "defmodule Tools.Lib do\n  def helper, do: 1\n\n  defmacro __using__(_) do\n    quote do\n      import Tools.Lib\n    end\n  end\nend\n"
        )
        myFixture.configureByText("use.ex", "defmodule U do\n  use Tools.{Lib}\n\n  def run, do: <caret>helper()\nend\n")

        assertResolves<Callable>(HELPER, listOf("$HELPER (true)"))
    }

    /** `import Tools.{:"Elixir.Lib"}` imports `Tools.Lib`, the atom joined to its group's base, not `Lib`. */
    fun testACallAfterAGroupedImportOfAnAtomResolvesToTheMembersFunction() {
        addToolsLibAndLib()
        myFixture.configureByText("use.ex", "defmodule U do\n  import Tools.{:\"Elixir.Lib\"}\n\n  def run, do: <caret>helper()\nend\n")

        assertResolves<Callable>(HELPER, listOf("$HELPER (true)"))
    }

    /** `alias Tools.{:"Elixir.Lib"}` aliases `Tools.Lib` as `Lib`, so `Lib.helper()` is `Tools.Lib`'s. */
    fun testACallThroughAGroupedAliasOfAnAtomResolvesToTheMembersFunction() {
        addToolsLibAndLib()
        myFixture.configureByText("use.ex", "defmodule U do\n  alias Tools.{:\"Elixir.Lib\"}\n\n  def run, do: Lib.<caret>helper()\nend\n")

        assertResolves<Callable>(HELPER, listOf("$HELPER (true)"))
    }

    /** `alias Tools.{:Lib}` joins the atom as `Tools.{:"Elixir.Lib"}` does, aliasing `Tools.Lib` as `Lib`. */
    fun testACallThroughAGroupedAliasOfAnAtomWithoutElixirResolvesToTheMembersFunction() {
        addToolsLibAndLib()
        myFixture.configureByText("use.ex", "defmodule U do\n  alias Tools.{:Lib}\n\n  def run, do: Lib.<caret>helper()\nend\n")

        assertResolves<Callable>(HELPER, listOf("$HELPER (true)"))
    }

    /** The atom of `alias Tools.{:"Elixir.Lib"}` names `Tools.Lib`, so Go to Declaration goes there. */
    fun testAnAtomInAGroupedAliasResolvesToTheMembersModule() {
        addToolsLibAndLib()
        myFixture.configureByText("use.ex", "defmodule U do\n  alias Tools.{<caret>:\"Elixir.Lib\"}\nend\n")

        val resolved = readAction { myFixture.file.findReferenceAt(myFixture.caretOffset)?.resolve()?.let(::describe) }

        assertEquals("lib.ex:1: defmodule Tools.Lib do", resolved)
    }

    /**
     * A function is given its `do` block as a value, which runs in the caller's scope: a module defined there is
     * nested in the module around the call, and Elixir reads `X` after it as that module.
     */
    fun testACallThroughAModuleDefinedInAFunctionsDoBlockResolvesToTheNestedModule() {
        myFixture.addFileToProject("top.ex", "defmodule X do\n  def x, do: :top\nend\n")
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  IO.inspect do\n    defmodule X do\n      def x, do: :nested\n    end\n  end\n\n" +
                "  def run, do: X.<caret>x()\nend\n"
        )

        assertResolves<Callable>("m.ex:4: def x, do: :nested", listOf("m.ex:4: def x, do: :nested (true)"))
    }

    /** A function defined in a function's `do` block is defined in the module around the call. */
    fun testACallOfAFunctionDefinedInAFunctionsDoBlockResolvesToIt() {
        myFixture.configureByText(
            "m.ex",
            "defmodule N do\n  IO.inspect do\n    def helper, do: :helper\n  end\n\n  def run, do: <caret>helper()\nend\n"
        )

        assertResolves<Callable>("m.ex:3: def helper, do: :helper", listOf("m.ex:3: def helper, do: :helper (true)"))
    }

    private fun addToolsLibAndLib() {
        myFixture.addFileToProject("lib.ex", "defmodule Tools.Lib do\n  def helper, do: 1\nend\n")
        myFixture.addFileToProject("top.ex", "defmodule Lib do\n  def helper, do: 2\nend\n")
    }

    /** A name a variable binds is the variable, so Quick Documentation documents nothing. */
    fun testABoundNameIsOnlyItsVariable() {
        myFixture.configureByText(
            "use.ex",
            "defmodule U do\n  def snoc(q, x), do: {q, x}\n\n  def run(a, b), do: (fn snoc -> <caret>snoc end).({a, b})\nend\n"
        )

        assertResolves<Callable>(
            "use.ex:4: def run(a, b), do: (fn snoc -> snoc end).({a, b})",
            listOf("use.ex:4: def run(a, b), do: (fn snoc -> snoc end).({a, b}) (true)")
        )
        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testACaptureOfSeveralValidClausesGivesTheFirst() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def f(1), do: 1\n  def f(n), do: n\n\n  def run, do: &<caret>f/1\nend\n"
        )

        assertResolves<CaptureNameArity>(
            "m.ex:2: def f(1), do: 1",
            listOf("m.ex:2: def f(1), do: 1 (true)", "m.ex:3: def f(n), do: n (true)")
        )
    }

    fun testACaptureOfADelegationResolvesToTheDelegation() {
        delegation()
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: &M.<caret>x/1\nend\n")

        assertResolves<CaptureNameArity>(DELEGATION, listOf("$DELEGATION (true)", "$TARGET (true)"))
    }

    /** Elixir reads `0x1` as `1`, so `&f/0x1` captures `f/1`. */
    fun testACaptureAtAHexadecimalArityResolvesToThatArity() {
        myFixture.configureByText("m.ex", "defmodule M do\n  def f(a), do: a\n\n  def run, do: &<caret>f/0x1\nend\n")

        assertResolves<CaptureNameArity>("m.ex:2: def f(a), do: a", listOf("m.ex:2: def f(a), do: a (true)"))
    }

    /** The wrong-arity `def` is a candidate, never the target, and Find Usages offers the Symbol alone. */
    fun testACaptureAtAWrongArityIsNoTarget() {
        myFixture.configureByText("m.ex", "defmodule M do\n  def f(a), do: a\n\n  def run, do: &<caret>f/2\nend\n")

        assertResolves<CaptureNameArity>(null, listOf("m.ex:2: def f(a), do: a (false)"))
    }

    fun testASpecOfSeveralClausesGivesTheFirst() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @spec <caret>f(term) :: term\n  def f(1), do: 1\n  def f(n), do: n\nend\n"
        )

        assertResolves<CallDefinitionClause>(
            "m.ex:3: def f(1), do: 1",
            listOf("m.ex:3: def f(1), do: 1 (true)", "m.ex:4: def f(n), do: n (true)")
        )
    }

    fun testASpecOfADelegationResolvesToTheDelegation() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.configureByText("m.ex", "defmodule M do\n  @spec <caret>x(term) :: term\n  defdelegate x(a), to: T\nend\n")

        assertResolves<CallDefinitionClause>("m.ex:3: defdelegate x(a), to: T", listOf("m.ex:3: defdelegate x(a), to: T (true)"))
    }

    /** A `@callback` is a contract, not a body: a candidate, but never the target, of a call or a `@spec`. */
    fun testACallBesideACallbackOfItsNameResolvesToTheDefinition() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @callback f(term) :: term\n  def f(a), do: a\n\n  def run, do: <caret>f(1)\nend\n"
        )

        assertResolves<Callable>(
            "m.ex:3: def f(a), do: a",
            listOf("m.ex:2: @callback f(term) :: term (false)", "m.ex:3: def f(a), do: a (true)")
        )
    }

    fun testASpecBesideACallbackOfItsNameResolvesToTheDefinition() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @callback f(term) :: term\n  @spec <caret>f(term) :: term\n  def f(a), do: a\nend\n"
        )

        assertResolves<CallDefinitionClause>(
            "m.ex:4: def f(a), do: a",
            listOf("m.ex:2: @callback f(term) :: term (false)", "m.ex:4: def f(a), do: a (true)")
        )
    }

    fun testASpecWithOnlyACallbackOfItsNameIsNoTarget() {
        myFixture.configureByText("m.ex", "defmodule M do\n  @callback f(term) :: term\n  @spec <caret>f(term) :: term\nend\n")

        assertResolves<CallDefinitionClause>(null, listOf("m.ex:2: @callback f(term) :: term (false)"))
    }

    /**
     * The variable is the target: a function of the name beside it is never what the use names. Find Usages offers no
     * second target: a guard of `TargetElementEvaluator`'s `VariableSymbol.isHead` arm.
     */
    fun testAVariableBesideAFunctionOfItsNameIsTheTarget() {
        myFixture.configureByText("m.ex", "defmodule M do\n  def f, do: 1\n\n  def run(f), do: <caret>f\nend\n")

        assertResolves<Callable>("m.ex:4: def run(f), do: f", listOf("m.ex:4: def run(f), do: f (true)"))
        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    /** A `bind_quoted:` key binds its name in the quote's body, with no `=`, so a read there documents no function. */
    fun testABindQuotedKeyBesideAFunctionOfItsNameHasNoDocumentation() {
        myFixture.configureByText("m.ex", BIND_QUOTED_BESIDE_A_FUNCTION)

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testABindQuotedKeyOfAQuoteOnTheRightOfAMatchBesideAFunctionOfItsNameHasNoDocumentation() {
        myFixture.configureByText("m.ex", MATCHED_BIND_QUOTED_BESIDE_A_FUNCTION)

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testADestructuredVariableBesideAFunctionOfItsNameHasNoDocumentation() {
        myFixture.configureByText("m.ex", DESTRUCTURED_BESIDE_A_FUNCTION)

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testACallAfterATupleStatementHoldingItIsDocumentedAsTheFunction() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of f/0.\"\n  def f, do: 1\n\n  def run do\n    {f, 1}\n    <caret>f\n  end\nend\n"
        )

        assertTrue(myFixture.quickDocumentationAtCaret(project).orEmpty().contains("Doc of f/0."))
    }

    fun testACallAfterAMatchQuestionIsDocumentedAsTheFunction() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of f/0.\"\n  def f, do: 1\n\n  def run(value) do\n    match?({:ok, f}, value)\n    <caret>f\n  end\nend\n"
        )

        assertTrue(myFixture.quickDocumentationAtCaret(project).orEmpty().contains("Doc of f/0."))
    }

    fun testACallInAMatchQuestionsValueIsDocumentedAsTheFunction() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of f/0.\"\n  def f, do: {:ok, 1}\n\n  def run do\n    match?({:ok, f}, <caret>f)\n  end\nend\n"
        )

        assertTrue(myFixture.quickDocumentationAtCaret(project).orEmpty().contains("Doc of f/0."))
    }

    fun testAVariableBoundInAPipedMatchQuestionsValueHasNoDocumentation() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of x/0.\"\n  def x, do: 1\n\n  def run do\n    {:ok, _} |> match?(x = {:ok, 1})\n    <caret>x\n  end\nend\n"
        )

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testAVariableBoundInAMatchQuestionsValueHasNoDocumentation() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of x/0.\"\n  def x, do: 1\n\n  def run do\n    match?({:ok, _}, x = {:ok, 1})\n    <caret>x\n  end\nend\n"
        )

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testAGuardOfAPatternPipedIntoAMatchQuestionHasNoDocumentation() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of x/0.\"\n  def x, do: 1\n\n  def run(v), do: ({:ok, x} when <caret>x > 0) |> match?(v)\nend\n"
        )

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testACallAfterAPatternPipedIntoAMatchQuestionIsDocumentedAsTheFunction() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @doc \"Doc of x/0.\"\n  def x, do: 1\n\n  def run(v) do\n    {:ok, x = 1} |> match?(v)\n    <caret>x\n  end\nend\n"
        )

        assertTrue(myFixture.quickDocumentationAtCaret(project).orEmpty().contains("Doc of x/0."))
    }

    fun testATestContextVariableBesideAFunctionOfItsNameHasNoDocumentation() {
        myFixture.configureByText("m_test.exs", TEST_CONTEXT_BESIDE_A_FUNCTION)

        assertNull(myFixture.quickDocumentationAtCaret(project))
    }

    fun testAVariableBoundByAnAssignedMacroCallBesideAFunctionOfItsNameHasNoDocumentation() {
        val bodies = listOf(
            "y = destructure([x], [1])\n    <caret>x",
            "msg = assert_receive {:m, x}\n    <caret>x",
            "ok? = match?({:ok, x} when <caret>x > 1, v)\n    ok?",
        )

        eachExpander(module, testRootDisposable) {
            val documented = bodies.filter { body ->
                myFixture.configureByText(
                    "m.ex",
                    "defmodule M do\n  import ExUnit.Assertions\n\n  @doc \"Doc of x/0.\"\n  def x, do: 1\n\n  def run(v) do\n    $body\n  end\nend\n"
                )
                myFixture.quickDocumentationAtCaret(project) != null
            }

            assertEquals(emptyList<String>(), documented)
        }
    }

    /** Elixir reads a segment's built-in type before any function of its name. */
    fun testABitstringSegmentsTypeBesideAFunctionOfItsNameHasNoDocumentation() {
        val bodies = listOf(
            "fn <<b::<caret>binary>> -> b end",
            "fn <<(b::<caret>binary)>> -> b end",
            "for <<b::<caret>binary <- v>>, do: b",
            "for <<(b::<caret>binary) <- v>>, do: b",
        )

        eachExpander(module, testRootDisposable) {
            val documented = bodies.filter { body ->
                myFixture.configureByText(
                    "m.ex",
                    "defmodule M do\n  @doc \"Doc of binary/0.\"\n  def binary, do: 1\n\n  def run(v) do\n    $body\n  end\nend\n"
                )
                myFixture.quickDocumentationAtCaret(project) != null
            }

            assertEquals(emptyList<String>(), documented)
        }
    }

    /** A call in a macro's `do` block resolves to a function the macro's `quote` defines before `unquote(block)`. */
    fun testACallInAMacrosDoBlockResolvesToTheFunctionItsQuoteDefinesControl() =
        assertResolvesToTheInjectedHelper("defmacro with_helpers(x, do: block) do")

    /** A head's `[do: block]` is the same pattern as `do: block`. */
    fun testACallInAMacrosDoBlockResolvesToTheFunctionItsQuoteDefinesWithABracketedHead() =
        assertResolvesToTheInjectedHelper("defmacro with_helpers(x, [do: block]) do")

    /** The macro's body, and its `quote`'s, are read written with `do:` too. */
    fun testACallInAMacrosDoBlockResolvesToTheFunctionItsQuoteDefinesWithAKeywordBody() =
        assertResolvesToTheInjectedHelper("defmacro with_helpers(x, do: block), do: (", end = ")")

    fun testACallInAMacrosDoBlockResolvesToTheFunctionItsKeywordQuoteDefines() =
        assertResolvesToTheInjectedHelper("defmacro with_helpers(x, do: block) do", quote = "quote do: (", endQuote = ")")

    private fun assertResolvesToTheInjectedHelper(
        head: String, end: String = "end", quote: String = "quote do", endQuote: String = "end"
    ) {
        myFixture.configureByText(
            "m.ex",
            "defmodule Macros do\n  $head\n    $quote\n      def injected_helper(a), do: a\n      unquote(block)\n    $endQuote\n  $end\nend\n\n" +
                "defmodule UsesMacro do\n  import Macros\n\n  with_helpers 1 do\n    def inside, do: <caret>injected_helper(1)\n  end\nend\n"
        )

        assertResolves<Callable>(
            "m.ex:4: def injected_helper(a), do: a",
            listOf("m.ex:4: def injected_helper(a), do: a (true)")
        )
    }

    private fun delegation() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a), to: T\nend\n")
    }

    /** [call] in a module that embeds `:page` with the `embed_template` [macro] defines. */
    private fun embedTemplate(call: String, macro: String = "defmacro embed_template(name, contents), do: {name, contents}") {
        myFixture.addFileToProject("mix_generator.ex", "defmodule Mix.Generator do\n  $macro\nend\n")
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  require Mix.Generator\n\n  Mix.Generator.embed_template(:page, \"Hi\")\n\n" +
                "  def run, do: <caret>$call\nend\n"
        )
    }

    private inline fun <reified T : PsiPolyVariantReference> assertResolves(resolved: String?, results: List<String>) {
        readAction {
            val reference = references().filterIsInstance<T>().single()

            assertEquals(
                "multiResolve(false)",
                results,
                reference.multiResolve(false).map { "${describe(it.element!!)} (${it.isValidResult})" }
            )
            assertEquals("resolve()", resolved, reference.resolve()?.let(::describe))
        }
        assertEquals("Find Usages' second targets", emptyList<String>(), secondTargets())
    }

    private fun references(): List<PsiReference> =
        when (val reference = myFixture.file.findReferenceAt(myFixture.caretOffset)) {
            is PsiMultiReference -> reference.references.toList()
            null -> emptyList()
            else -> listOf(reference)
        }

    /** What Find Usages offers beside the Symbol's search targets: the PSI elements the platform reads off the reference. */
    private fun secondTargets(): List<String> =
        readAction {
            TargetElementUtil.getInstance()
                .getTargetCandidates(TargetElementUtil.findReference(myFixture.editor, myFixture.caretOffset)!!)
                .map(::describe)
        }

    private fun describe(element: PsiElement): String =
        lineAt(element.containingFile, element.textRange.startOffset).let { (file, number, text) -> "$file:$number: $text" }

    private fun <T> readAction(block: () -> T): T = ReadAction.computeBlocking<T, Throwable> { block() }

    private companion object {
        const val WRITING_EMBED_TEMPLATE =
            "defmacro embed_template(name, contents) do\n    quote do\n" +
                "      def unquote(:\"#{name}_template\")(assigns), do: {assigns, unquote(contents)}\n    end\n  end"
        const val BIND_QUOTED_BESIDE_A_FUNCTION =
            "defmodule M do\n  def x(arg), do: arg\n\n  defmacro m do\n    quote bind_quoted: [x: 1] do\n      <caret>x\n    end\n  end\nend\n"
        const val MATCHED_BIND_QUOTED_BESIDE_A_FUNCTION =
            "defmodule M do\n  @doc \"Doc of x/1.\"\n  def x(arg), do: arg\n\n  defmacro m do\n    q = quote bind_quoted: [x: 1] do\n      <caret>x\n    end\n    q\n  end\nend\n"
        const val DESTRUCTURED_BESIDE_A_FUNCTION =
            "defmodule M do\n  @doc \"Doc of x/1.\"\n  def x(arg), do: arg\n\n  def name do\n    destructure([x], [1])\n    <caret>x\n  end\nend\n"
        const val TEST_CONTEXT_BESIDE_A_FUNCTION =
            "defmodule MTest do\n  use ExUnit.Case\n\n  @doc \"Doc of user/0.\"\n  def user, do: :u\n\n  test \"t\", %{user: user} do\n    <caret>user\n  end\nend\n"
        const val DELEGATION = "m.ex:2: defdelegate x(a), to: T"
        const val EMBED_TEMPLATE = "m.ex:4: Mix.Generator.embed_template(:page, \"Hi\")"
        const val TARGET = "t.ex:2: def x(a), do: a"
        const val HELPER = "lib.ex:2: def helper, do: 1"
    }
}
