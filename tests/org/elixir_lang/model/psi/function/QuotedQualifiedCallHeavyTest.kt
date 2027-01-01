package org.elixir_lang.model.psi.function

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.inspection.References
import org.elixir_lang.model.psi.config.caret

/**
 * A qualified call that a `quote` hands to a macro the expander can't run: the module its qualifier names in the module
 * the `quote` is injected into has the function, whatever that module defines itself.
 */
class QuotedQualifiedCallHeavyTest : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
        myFixture.enableInspections(References::class.java)
        caller("defmodule Wrap do\n  defmacro w(x) do\n    send(self(), :late)\n    x\n  end\nend", "lib/wrap.ex")
        caller("defmodule Deep.Other do\n  @doc \"The deep one.\"\n  def f(x), do: {:deep, x}\nend", "lib/deep.ex")
        caller("defmodule Other do\n  @doc \"The plain one.\"\n  def f(x), do: {:other, x}\nend", "lib/other.ex")
    }

    fun testACallThroughAnAliasReachesTheAliasedModuleAndNotTheInjectedOnesFunction() =
        assertReaches("def f(x), do: {:deep, x}", "The deep one.", "alias Deep.Other", "Wrap.w(Other.<caret>f(1))", OWN)

    fun testACallThroughAnAliasReachesTheAliasedModule() =
        assertReaches("def f(x), do: {:deep, x}", "The deep one.", "alias Deep.Other", "Wrap.w(Other.<caret>f(1))")

    fun testACallOnTheInjectedModuleReachesIt() =
        assertReaches("def f(x), do: {:caller, x}", "The caller's.", "", "Wrap.w(__MODULE__.<caret>f(1))", OWN)

    fun testAnUnqualifiedCallReachesTheInjectedModule() =
        assertReaches("def f(x), do: {:caller, x}", "The caller's.", "", "Wrap.w(<caret>f(1))", OWN)

    fun testACallThroughAnAliasOutsideTheMacroReachesTheAliasedModule() =
        assertReaches("def f(x), do: {:deep, x}", "The deep one.", "alias Deep.Other", "Other.<caret>f(1)", OWN)

    fun testACallOnAModuleWithNoAliasReachesIt() =
        assertReaches("def f(x), do: {:other, x}", "The plain one.", "", "Wrap.w(Other.<caret>f(1))", OWN)

    /** Elixir raises at a remote call of a private function, wrapped or not. */
    fun testACallOnTheInjectedModuleOfItsPrivateFunctionAnswersAsItDoesUnwrapped() {
        val answers = listOf("__MODULE__.<caret>p(1)", "Wrap.w(__MODULE__.<caret>p(1))").map { call ->
            injecting("", "def go, do: $call", "defp p(x), do: x\n  def q(x), do: p(x)")
            goTo(call) to reports()
        }

        assertEquals(answers[0], answers[1])
    }

    /** The plugin can run `Plain.w` and can't run `Wrap.w`. */
    fun testACallInjectedInTwoModulesOfAFileReachesBothWhereOnlyOnesMacroCanBeRun() = assertEquals(
        "def f(x), do: {:a, x}\ndef f(x), do: {:b, x}",
        injectedIn("Plain" to "def f(x), do: {:a, x}", "Wrap" to "def f(x), do: {:b, x}"),
    )

    /** Elixir doesn't compile `B`, whose macro raises. */
    fun testACallInjectedInAModuleBesideOneWhoseMacroRaisesReachesItsFunction() = assertEquals(
        "def f(x), do: {:a, x}",
        injectedIn("Wrap" to "def f(x), do: {:a, x}", "Raising" to "def f(x), do: {:b, x}"),
    )

    /** What a variable holds isn't known, so neither is the module the call reaches. */
    fun testACallOnAVariableFindsNothingAndIsNotReported() {
        injecting("", "def go(o), do: Wrap.w(o.f(1))", OWN)

        assertEquals("none" to emptyList<String>(), goTo("Wrap.w(o.<caret>f(1))") to reports())
    }

    /** Go to Declaration at [call], in the `def` a `quote` injects after [before], lands on [line], whose Quick Documentation has [doc]. */
    private fun assertReaches(line: String, doc: String, before: String, call: String, own: String = "") {
        injecting(before, "def go, do: $call", own)
        val landed = goTo(call)
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals("$line\nits doc: true", "$landed\nits doc: ${doc in documentation}")
    }

    /** [CALLER], whose `quote` holds [before] then [definition], used by a module of its own that holds [own]. */
    private fun injecting(before: String, definition: String, own: String) {
        caller("defmodule Caller do\n  use Injector\n\n  $own\nend", "lib/uses.ex")
        caller(
            "defmodule Injector do\n  defmacro __using__(_) do\n    quote do\n      require Wrap\n      $before\n" +
                "      ${definition.replace("<caret>", "")}\n    end\n  end\nend",
        )
    }

    /**
     * Where Go to Declaration on `f(1)` leads in a `quote` that hands it to a `w/1`, injected into modules `A` and `B` of
     * one file, each of which imports `w/1` from the module, and holds the definition, that [modules] gives it.
     */
    private fun injectedIn(vararg modules: Pair<String, String>): String {
        caller("defmodule Plain do\n  defmacro w(x), do: x\nend", "lib/plain.ex")
        caller("defmodule Raising do\n  defmacro w(_), do: raise(ArgumentError)\nend", "lib/raising.ex")
        caller(
            modules.withIndex().joinToString("\n\n") { (index, module) ->
                "defmodule ${'A' + index} do\n  import ${module.first}\n  require Injector\n  def go, do: Injector.m()\n  ${module.second}\nend"
            },
            "lib/uses.ex",
        )
        caller("defmodule Injector do\n  defmacro m do\n    quote do\n      w(__MODULE__.f(1))\n    end\n  end\nend")

        return goTo("w(__MODULE__.<caret>f(1))")
    }

    private fun goTo(call: String): String = destinations(call, ::line)

    private fun line(destination: PsiElement): String = lineAt(destination.containingFile, destination.textOffset).text

    /** The references inspection's reports in the `quote`'s file. */
    private fun reports(): List<String> {
        myFixture.caret(CALLER, "defmodule Inj<caret>ector")

        return myFixture.doHighlighting().filter { it.inspectionToolId == "ElixirReferences" }.map { "${it.text}: ${it.description}" }
    }

    private companion object {
        const val OWN = "@doc \"The caller's.\"\n  def f(x), do: {:caller, x}"
    }
}
