package org.elixir_lang.model.psi.function

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.ReadAction
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.psi.CallDefinitionClause
import java.util.concurrent.Callable

/**
 * Regression for the default-argument declaration collapse: a `def foo(a, b \\ 1)` clause yields one
 * [FunctionSymbol] per arity (foo/1 + foo/2) sharing the same name range, but
 * [FunctionSymbolDeclarationProvider] must expose exactly ONE declaration so Go-To-Declaration and
 * Shift+F6 do not pop a spurious arity chooser.
 */
class FunctionDefaultArgumentDeclarationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/function"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    @RequiresReadLock
    fun testDefaultArgumentClauseExposesSingleDeclaration() {
        myFixture.configureByFiles("default_argument_declaration.ex")
        val clause = myFixture.enclosingCallAtCaret { CallDefinitionClause.`is`(it) }!!

        // Guard the test itself: the clause must really expand to multiple arities, otherwise
        // collapsing to a single declaration would prove nothing.
        assertTrue(
            "Default-argument def should expand to multiple arities",
            FunctionSymbol.fromClause(clause).size >= 2
        )

        val declarations = FunctionSymbolDeclarationProvider().getDeclarations(clause, 0)
        assertEquals(
            "A default-argument def must expose exactly one declaration (no arity chooser)",
            1,
            declarations.size
        )
    }

    /** As `Base`'s `defp unquote(name)(byte)` in a `for` (Elixir v1.20.4 `base.ex:438-443`). */
    fun testAnUnquotedNameDeclaresNoFunction() {
        val symbols = fromClause(
            "defmodule Base do\n  for base <- [:upper, :lower] do\n    name = :\"encode16#{base}\"\n    defp <caret>unquote(name)(byte), do: byte\n  end\nend\n"
        )

        assertEmpty("a name known only when the code runs declares no function", symbols)
    }

    /** As `ExUnit.Case.test/1`'s `def unquote(name)(_)` in a quote (Elixir v1.20.4 `ex_unit/case.ex:508`). */
    fun testAnUnquotedNameInAQuoteDeclaresNoFunction() {
        val symbols = fromClause(
            "defmodule Case do\n  defmacro test(message) do\n    quote bind_quoted: binding() do\n      name = register_test(message)\n      def <caret>unquote(name)(_), do: flunk(\"Not implemented\")\n    end\n  end\nend\n"
        )

        assertEmpty("a name known only when the code runs declares no function", symbols)
    }

    /** As `Bitwise`'s `def unquote(:"~~~")(expr)` (Elixir v1.20.4 `bitwise.ex:69`). */
    fun testAnUnquotedAtomNameDeclaresItsFunction() {
        val symbols = fromClause("defmodule Bitwise do\n  def <caret>unquote(:\"~~~\")(expr), do: expr\nend\n")

        assertEquals(listOf("Bitwise.~~~/1"), symbols.map { "${it.moduleName}.${it.name}/${it.arity}" })
    }

    private fun fromClause(code: String): List<FunctionSymbol> {
        myFixture.configureByText("unquoted.ex", code)

        return ReadAction.nonBlocking(Callable {
            FunctionSymbol.fromClause(myFixture.enclosingCallAtCaret { CallDefinitionClause.`is`(it) }!!)
        }).executeSynchronously()
    }
}
