package org.elixir_lang.model.psi.callback

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.model.psi.PsiSymbolReferenceService
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.impl.ElixirPsiImplUtil

/**
 * Behavior-level tests for reverse navigation: "Go To Declaration" on an implementing `def`/`defmacro`
 * navigates to the `@callback` it implements.
 *
 * Assertions are on IDE behavior only (the Go To Declaration action, and resolution through the
 * platform's [PsiSymbolReferenceService]) - never on internal resolver classes - so they survive
 * refactoring of the implementation.
 */
@Suppress("UnstableApiUsage")
class CallbackImplGotoDeclarationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/callback"

    override fun setUp() {
        super.setUp()
        // The Go To Declaration action needs a real DataContext (see platform SearchTargetTest).
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    /** Flagship end-to-end: the action moves the caret onto the `@callback` name. */
    fun testGoToDeclarationNavigatesToCallback() {
        myFixture.configureByFiles("goto_use_injected.ex", "kernel.ex")

        val target = myFixture.gotoDeclarationDestinationAtCaret()

        assertNotNull("Go To Declaration should navigate somewhere", target)
        assertEquals("perform", target!!.text)
        val enclosingAttribute = generateSequence(target) { it.parent }
            .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
            .firstOrNull()
        assertNotNull("Expected the caret to land inside the @callback", enclosingAttribute)
        assertEquals("@callback", ElixirPsiImplUtil.moduleAttributeName(enclosingAttribute!!))
    }

    /** The behaviour's `.beam` lists `kept/1` alone, though its attached source writes `gone/1` as well. */
    fun testGoToDeclarationGoesToTheCallbacksABehavioursBeamLists() =
        assertGoesToOfBeamOnly(
            "Chosen",
            "gone" to listOf("caller.ex: def gone(x), do: x"),
            "kept" to listOf("written.ex: @callback kept(term) :: term"),
        )

    /** Macros write both callbacks, so only the decompiled text has an `@callback` for each. */
    fun testGoToDeclarationGoesToTheDecompiledCallbackWhereTheSourceWritesNone() =
        assertGoesToOfBeamOnly(
            "Made",
            "run" to listOf("Elixir.BeamOnly.Made.beam.decompiled.ex: @callback run(term()) :: term()"),
            "walk" to listOf("Elixir.BeamOnly.Made.beam.decompiled.ex: @callback walk(term()) :: term()"),
        )

    /** Go to Declaration from the head of each function of a module of `BeamOnly`'s [behaviour], whose source is attached. */
    private fun assertGoesToOfBeamOnly(behaviour: String, vararg destinations: Pair<String, List<String>>) {
        BeamOnly.addTo(myFixture, sources = true)

        eachExpander(module, testRootDisposable) {
            for ((name, lines) in destinations) {
                myFixture.configureByText("caller.ex", "defmodule Caller do\n  @behaviour BeamOnly.$behaviour\n\n  def <caret>$name(x), do: x\nend\n")

                assertEquals(name, lines, myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine() }.map { "${it.file}: ${it.text}" })
            }
        }
    }

    /** The head's defaults give the clause the arity the `@callback` declares. */
    fun testGoToDeclarationFromAClauseBehindADefaultsHeadNavigatesToCallback() =
        assertGoesToTheCallback(
            "foo(term)",
            """
              def foo(x, option \\ nil)
              def f<caret>oo(x, :a), do: x
            """
        )

    /** Both heads implement the callback, which is one target. */
    fun testGoToDeclarationFromAClauseBelowAHeadInEachBranchNavigatesToCallback() =
        assertGoesToTheCallback(
            "foo(term, term)",
            """
              if true do
                def foo(a, b \\ nil), do: {a, b}
              else
                def foo(a, b \\ :none), do: [a, b]
              end

              def f<caret>oo(:z, c), do: c
            """
        )

    /** The other branch's macro is another definition, so its defaults aren't the function's. */
    fun testGoToDeclarationFromAFunctionBesideAMacroWithDefaultsNavigatesToCallback() =
        assertGoesToTheCallback(
            "foo(term, term)",
            """
              if true do
                defmacro foo(a, b \\ nil), do: {a, b}
              else
                def f<caret>oo(a, b), do: [a, b]
              end
            """
        )

    fun testGoToDeclarationFromAFunctionBesideAPrivateOneWithDefaultsNavigatesToCallback() =
        assertGoesToTheCallback(
            "foo(term, term)",
            """
              if true do
                defp foo(a, b \\ nil), do: {a, b}
              else
                def f<caret>oo(a, b), do: [a, b]
              end
            """
        )

    /**
     * Ctrl-Click decision: on an implementing `def`, "Go To Declaration or Usages" (the very handler
     * Ctrl-Click uses - `GotoDeclarationAction implements CtrlMouseAction` -> `GotoDeclarationOrUsageHandler2`)
     * chooses **Go To Declaration** (navigate to the `@callback`), not Show Usages.
     */
    fun testCtrlClickOnImplementingDefChoosesGoToDeclaration() {
        myFixture.configureByFiles("goto_use_injected.ex", "kernel.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testResolvesToCallbackViaUseInjectedBehaviour() {
        val callbacks = resolvedCallbacksAtCaretDef("goto_use_injected.ex", "kernel.ex")
        assertTrue(
            "Expected the impl to resolve to GotoUseInjectedBehaviour.perform, got $callbacks",
            callbacks.any { it.name == "perform" && it.moduleName == "GotoUseInjectedBehaviour" }
        )
    }

    fun testResolvesToCallbackViaLiteralBehaviour() {
        val callbacks = resolvedCallbacksAtCaretDef("goto_literal_behaviour.ex", "kernel.ex")
        assertTrue(
            "Expected the impl to resolve to GotoLiteralBehaviour.perform, got $callbacks",
            callbacks.any { it.name == "perform" && it.moduleName == "GotoLiteralBehaviour" }
        )
    }

    fun testResolvesToCallbackViaQuotedAtomBehaviour() {
        val callbacks = resolvedCallbacksAtCaretDef("goto_quoted_atom_behaviour.ex", "kernel.ex")
        assertTrue(
            "Expected the impl to resolve to :\"goto.quoted\".perform, got $callbacks",
            callbacks.any { it.name == "perform" }
        )
    }

    fun testResolvesToCallbackViaAtomBehaviourWrittenUnquoted() {
        val callbacks = resolvedCallbacksAtCaretDef("goto_requoted_atom_behaviour.ex", "kernel.ex")
        assertTrue(
            "Expected the impl to resolve to :goto_requoted.perform, got $callbacks",
            callbacks.any { it.name == "perform" }
        )
    }

    fun testNonImplementingDefResolvesNoCallback() {
        val callbacks = resolvedCallbacksAtCaretDef("goto_non_implementing.ex", "kernel.ex")
        assertEmpty(callbacks)
    }

    /**
     * Configures [files] (caret on an implementing `def` name), then returns the [Callback] symbols the
     * def's symbol reference resolves to, via the platform [PsiSymbolReferenceService].
     */
    private fun resolvedCallbacksAtCaretDef(vararg files: String): List<Callback> {
        myFixture.configureByFiles(*files)
        val defClause = myFixture.enclosingCallAtCaret { CallDefinitionClause.`is`(it) }!!
        return PsiSymbolReferenceService.getService()
            .getReferences(defClause)
            .flatMap { it.resolveReference() }
            .filterIsInstance<Callback>()
    }

    private fun assertGoesToTheCallback(callback: String, definitions: String) {
        myFixture.configureByText(
            "b.ex",
            "defmodule B do\n  @callback $callback :: term\nend\n\ndefmodule M do\n  @behaviour B\n$definitions\nend\n"
        )

        assertEquals(myFixture.file.text.indexOf(callback), myFixture.gotoDeclarationDestinationAtCaret()!!.textOffset)
    }
}
