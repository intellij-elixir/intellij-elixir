package org.elixir_lang.psi

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import org.elixir_lang.NameArityInterval
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.expanderFlagOn
import org.elixir_lang.declaration.legSdkWhenTheExpanderIsOn
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.expander.psiLetGo
import org.elixir_lang.expander.quoteInjectorFileNames
import org.elixir_lang.psi.CallDefinitionClause.nameArityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.enclosingMacroCall

class UsingTest : PlatformTestCase() {
    /**
     * `__using__/1` reaching a cycle of mutually recursive call definition clauses terminates and still
     * yields the definitions injected by the non-cyclic clause.
     *
     * Recording a resolved clause as visited is not enough on its own: the walk has to check the record
     * before recursing, or the cycle re-enters forever.
     */
    fun testTreeWalkUpCyclicCallDefinitionClauseChain() {
        myFixture.configureByFiles("cyclic_use.ex", "cyclic_web.ex")

        val elementAtCaret = myFixture.file.findElementAt(myFixture.caretOffset)

        assertNotNull(elementAtCaret)

        val maybeCall = elementAtCaret!!.parent.parent

        assertInstanceOf(maybeCall, Call::class.java)

        val call = maybeCall as Call
        assertTrue(Use.`is`(call))

        val usedList = ArrayList<PsiElement>()
        val resolveState =
            ResolveState.initial().put(ENTRANCE, call.enclosingMacroCall()).putInitialVisitedElement(call)

        Use.treeWalkUp(call, resolveState) { element, _ ->
            usedList.add(element)
            true
        }

        val nameArityIntervalSet = usedList
            .map { used ->
                when (used) {
                    is Call -> nameArityInterval(used, ResolveState.initial())
                    else -> TODO()
                }
            }
            .toSet()

        assertEquals(setOf(NameArityInterval("injected_by_view", ArityInterval(0, 0))), nameArityIntervalSet)
    }

    /** The using file is found through its stored stub, with no PSI of it held when the index is read. */
    fun testTheUsingFileIsFoundFromItsStub() {
        val using = myFixture.addFileToProject("cyclic_use.ex", "defmodule CyclicClient do\n  use CyclicWeb\nend\n")
            .virtualFile
        assertTrue("cyclic_use.ex has no PSI", psiLetGo(project, using))

        assertEquals(listOf("cyclic_use.ex"), quoteInjectorFileNames(project, "CyclicWeb"))
    }

    fun testAUseBringsInWhatTheClauseBelowAHeadWithDefaultsQuotes() =
        assertGoesToHelper("defmacro __using__(opts, extra \\\\ nil)\n", "defmacro __using__(opts, _extra)")

    fun testAUseBringsInWhatAClauseWithADefaultQuotes() = assertGoesToHelper("", "defmacro __using__(opts, _extra \\\\ nil)")

    fun testAUseBringsInWhatAPlainClauseQuotes() = assertGoesToHelper("", "defmacro __using__(_opts)")

    /** `use` calls `__using__/1`. */
    fun testAUseBringsInNothingOfAnotherArity() =
        assertEquals(emptyList<String>(), destinationsOfHelper("", "defmacro __using__(_opts, _extra)"))

    fun testAUseBringsInWhatAnAppliedFunctionQuotes() = assertReached(":shown", "shown", "def from_shown(x), do: x")

    /** Elixir: "function Used.secret/0 is undefined or private". */
    fun testAUseBringsInNothingOfAnAppliedPrivateFunction() = assertReached(":secret", "secret", null)

    fun testAUseBringsInNothingOfAnAppliedMacro() = assertReached(":mac", "mac", null)

    fun testAUseThatDoesNotNameTheAppliedFunctionBringsInWhatItQuotes() =
        assertReached("[]", "shown", "def from_shown(x), do: x", "apply(__MODULE__, :shown, [])")

    fun testAUseThatDoesNotNameTheAppliedFunctionBringsInNothingOfAPrivateOne() =
        assertReached("[]", "secret", null, "apply(__MODULE__, :secret, [])")

    fun testAUseBringsInWhatAnotherModulesFunctionQuotes() =
        assertReached(":any", "shown", "def from_shown(x), do: x", "Used.Other.shown()")

    fun testAUseBringsInNothingOfAnotherModulesPrivateFunction() =
        assertReached(":any", "secret", null, "Used.Other.secret()")

    fun testAUseBringsInWhatAFunctionThatIsAppliedAgainQuotes() =
        assertReached(":again", "again", "def from_again(x), do: x")

    /** `Enum` has only its `.beam` here, whose definitions quote nothing the walk can read. */
    fun testAUseThatAppliesACompiledModulesFunctionBringsInNothing() {
        if (!expanderFlagOn()) LegSdk.heldUntil(module, testRootDisposable)
        assertReached(":count", "shown", null, "apply(Enum, which, [])")
    }

    fun testAUseThatDoesNotNameTheAppliedFunctionOfACompiledModuleBringsInNothing() {
        if (!expanderFlagOn()) LegSdk.heldUntil(module, testRootDisposable)
        assertReached("[]", "shown", null, "apply(Enum, :count, [[]])")
    }

    /**
     * Where Go To Declaration lands from a call of the function that [definition] quotes, in a module with
     * `use Used, <argument>`, whether the `__using__` that returns [returned] is written with a `do` block or `do:`.
     */
    private fun assertReached(
        argument: String,
        definition: String,
        expected: String?,
        returned: String = "apply(__MODULE__, which, [])"
    ) {
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        legSdkWhenTheExpanderIsOn(module, testRootDisposable)
        myFixture.addFileToProject("other.ex", "defmodule Used.Other do\n$DEFINITIONS\nend\n")
        val bodies = listOf(" do\n    _ = which\n    $returned\n  end", ", do: (_ = which; $returned)", ", do: $returned")

        val found = bodies.map { body ->
            myFixture.configureByText("used.ex", "defmodule Used do\n$DEFINITIONS\n  defmacro __using__(which)$body\nend\n")
            myFixture.configureByText(
                "user.ex", "defmodule User do\n  use Used, $argument\n\n  def run(x), do: from_<caret>$definition(x)\nend\n"
            )
            body to myFixture.gotoDeclarationLinesAtCaret()
        }

        assertEquals(bodies.map { it to listOfNotNull(expected) }, found)
    }

    private fun assertGoesToHelper(head: String, clause: String) =
        assertEquals(listOf("def helper(x), do: x"), destinationsOfHelper(head, clause))

    private fun destinationsOfHelper(head: String, clause: String): List<String> {
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        legSdkWhenTheExpanderIsOn(module, testRootDisposable)
        myFixture.addFileToProject(
            "used.ex",
            "defmodule Used do\n  $head\n  $clause do\n    quote do\n      def helper(x), do: x\n    end\n  end\nend\n"
        )
        myFixture.configureByText("user.ex", "defmodule User do\n  use Used\n\n  def run(x), do: hel<caret>per(x)\nend\n")

        return myFixture.gotoDeclarationLinesAtCaret()
    }

    /*
     * Protected Instance Methods
     */

    override fun getTestDataPath(): String = "testData/org/elixir_lang/psi/using"

    private companion object {
        val DEFINITIONS = "  def again, do: apply(__MODULE__, :again, [[]])\n" +
                listOf("def shown", "defp secret", "defmacro mac", "def again(_opts)").joinToString("\n") {
                    val name = it.substringAfter(' ').substringBefore('(')
                    "  $it do\n    quote do\n      def from_$name(x), do: x\n    end\n  end"
                }
    }
}
