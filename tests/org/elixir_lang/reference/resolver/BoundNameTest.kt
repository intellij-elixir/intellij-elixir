package org.elixir_lang.reference.resolver

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSource.Probe
import org.elixir_lang.inspection.References
import org.elixir_lang.psi.ElementFactory
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource

/**
 * A name a variable binds is answered from the variables alone, with no function looked up, and a head that an
 * `unquote` names is no result for a name it only starts.
 */
class BoundNameTest : ExpanderSettingTestCase() {
    private var files = 0

    fun testABoundNameRunsNoFunctionWalk() = eachExpander(module, testRootDisposable) {
        val walks = BOUND.mapValues { (_, body) ->
            val use = module("def value, do: 2\n\n  $body")

            walks {
                assertTrue("$body binds nothing", use.multiResolve(false).any { it.isValidResult })
            }
        }

        assertEquals(BOUND.mapValues { 0 }, walks)
    }

    fun testABoundNameAsksNoIndexAfterAStop() = withTheExpanderOn { assertNoIndexQuery("1.f()") }

    fun testABoundNameAsksNoIndexAfterAnUnresolvedUse() = withTheExpanderOn { assertNoIndexQuery("use Missing") }

    fun testABoundNameAsksNoIndexWithNoSdk() {
        enableExpander(testRootDisposable)
        assertNull(ModuleRootManager.getInstance(module).sdk)

        assertNoIndexQuery("")
    }

    fun testAnUnboundNameRunsNoWalkWithTheExpanderOn() = withTheExpanderOn { assertUnboundWalks(0) }

    fun testAnUnboundNameWalksOnceWithTheExpanderOff() = onTheWalk { assertUnboundWalks(1) }

    fun testCompletionOff() = onTheWalk(::assertCompletionWorkIsTheSameUnderEveryParameter)

    fun testCompletionOn() = withTheExpanderOn(::assertCompletionWorkIsTheSameUnderEveryParameter)

    fun testAHeadThatAnUnquoteNamesIsNoResult() = eachExpander(module, testRootDisposable) {
        val delegation = "name = :a\n  defdelegate unquote(name)(), to: N\n\n  "

        assertEquals(listOf("u"), results(module(delegation + "def go(u), do: <caret>u")))
        assertEquals(emptyList<String>(), results(module(delegation + "def go, do: <caret>u")))
        assertEquals(emptyList<String>(), results(module(delegation + "def go, do: <caret>u()")))

        val others = mapOf(
            "@callback" to module("name = :a\n  @callback unquote(name)() :: term\n\n  def go, do: <caret>u"),
            "@macrocallback" to module("name = :a\n  @macrocallback unquote(name)() :: term\n\n  def go, do: <caret>u"),
            "use" to useOfAnInjector(),
            "own body" to module("name = :a\n  def unquote(name)(x), do: <caret>u"),
        ).mapValues { (_, reference) -> results(reference) }

        assertEquals(others.mapValues { emptyList<String>() }, others)
    }

    fun testACallToUnquoteIsNoHeadThatAnUnquoteNames() = eachExpander(module, testRootDisposable) {
        val uses = mapOf(
            "beside a defdelegate" to
                module("name = :a\n  defdelegate unquote(name)(), to: N\n\n  def go(x), do: <caret>unquote(x)"),
            "own body" to module("name = :a\n  def unquote(name)(x), do: <caret>unquote(name)"),
        )

        for ((label, use) in uses) {
            val results = results(use)

            assertEmpty("$label: $results", results.filter { "unquote(name)" in it })
            assertTrue("$label: $results", results.any { it.startsWith("defmacro unquote(") })
        }
    }

    fun testInspectionOff() = onTheWalk {
        assertEquals(
            mapOf("@callback" to UNRESOLVED_U, "@macrocallback" to UNRESOLVED_U, "defdelegate" to UNRESOLVED_U),
            unboundReports(),
        )
    }

    fun testInspectionOn() = withTheExpanderOn {
        assertEquals(
            mapOf("@callback" to UNRESOLVED_U, "@macrocallback" to UNRESOLVED_U, "defdelegate" to emptyList()),
            unboundReports(),
        )
    }

    fun testACallAnUnquoteNamesIsReportedBesideACallbackAnUnquoteNames() = withTheExpanderOn {
        myFixture.enableInspections(References::class.java)
        myFixture.addFileToProject(
            "n.ex",
            "defmodule N do\n  name = :a\n  @callback unquote(name)(term, term, term, term) :: term\nend\n"
        )

        assertEquals(listOf(UNRESOLVED), reports(unquoteCall("N")).map { it.substringAfter(": ") })
    }

    fun testACallAnUnquoteNamesIsNotReportedBesideAHeadAnUnquoteNames() = eachExpander(module, testRootDisposable) {
        myFixture.enableInspections(References::class.java)

        val heads = mapOf(
            "def" to "def unquote(name)(a, b, c, d), do: {a, b, c, d}",
            "defdelegate" to "defdelegate unquote(name)(a, b, c, d), to: Kernel",
        )
        val reports = mutableMapOf<String, List<String>>()

        for ((form, head) in heads) {
            val here = "Here${++files}"
            reports["$form, same file"] =
                reports("defmodule $here do\n  name = :a\n  $head\nend\n\n" + unquoteCall(here))

            val there = "There${++files}"
            myFixture.addFileToProject("$there.ex", "defmodule $there do\n  name = :a\n  $head\nend\n")
            reports["$form, another file"] = reports(unquoteCall(there))
        }

        assertEquals(reports.mapValues { emptyList<String>() }, reports)
    }

    fun testIncompleteCodeStillGivesTheFunctions() = eachExpander(module, testRootDisposable) {
        val use = module("def value, do: 2\n\n  def go(value), do: <caret>value")

        assertEquals(listOf("value", "def value, do: 2"), use.multiResolve(true).map { it.element!!.text })
    }

    fun testACapturedNameIsNotBound() = eachExpander(module, testRootDisposable) {
        myFixture.configureByText("capture${++files}.ex", "defmodule Capture$files do\n  def go(value), do: &value/1\nend\n")
        val captured = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).last { it.text == "value" }

        assertFalse(Callable.bound(captured, false))
    }

    fun testEditingANonPhysicalCopyReadsItsVariablesAgain() {
        myFixture.configureByText("copy.ex", "defmodule Copy do\n  def go(value), do: value\nend\n")
        val copy = myFixture.file.copy() as PsiFile
        assertFalse(copy.isPhysical)
        val values = PsiTreeUtil.findChildrenOfType(copy, Call::class.java).filter { it.text == "value" }
        val (parameter, read) = values
        val reference = read.reference as PsiPolyVariantReference
        assertTrue(reference.multiResolve(false).any { it.isValidResult })

        WriteCommandAction.runWriteCommandAction(project) {
            parameter.replace(ElementFactory.createUnqualifiedNoArgumentsCall(project, "other"))
        }

        assertEmpty(reference.multiResolve(false).filter { it.isValidResult })
    }

    /** A module of [body], a new one in a new file each time, so nothing an earlier read cached answers. */
    private fun module(body: String): PsiPolyVariantReference {
        val name = "Bound${++files}"

        return use("defmodule $name do\n  $body\nend\n")
    }

    private fun use(text: String): PsiPolyVariantReference {
        myFixture.configureByText("bound${++files}.ex", text)

        return myFixture.file.findReferenceAt(myFixture.caretOffset) as PsiPolyVariantReference
    }

    private fun useOfAnInjector(): PsiPolyVariantReference {
        val injector = "Injector${++files}"
        myFixture.addFileToProject(
            "$injector.ex",
            """
            defmodule $injector do
              defmacro __using__(_) do
                name = :a

                quote do
                  def unquote(name)(), do: 1
                end
              end
            end
            """.trimIndent() + "\n"
        )

        return module("use $injector\n\n  def go, do: <caret>u")
    }

    private fun results(reference: PsiPolyVariantReference): List<String> =
        reference.multiResolve(false).map { it.element!!.text.lineSequence().first() }

    private fun walks(block: () -> Unit): Int {
        val before = LegacyWalkSource.walkCount()
        block()

        return LegacyWalkSource.walkCount() - before
    }

    private fun indexQueries(block: () -> Unit): Long {
        Probe.reset()
        Probe.counting(block)

        return Probe.snapshot().getValue(Probe.Counter.INDEX_QUERIES)
    }

    private fun assertNoIndexQuery(above: String) {
        val use = module("$above\n\n  def value, do: 2\n  def go(value), do: <caret>value")

        assertEquals(0L, indexQueries { assertTrue(use.multiResolve(false).any { it.isValidResult }) })
    }

    private fun assertUnboundWalks(expected: Int) {
        val use = module("def value, do: 2\n  def go, do: <caret>value")

        assertEquals(expected, walks { use.multiResolve(false) })
    }

    private fun assertCompletionWorkIsTheSameUnderEveryParameter() {
        completionWork(1)

        assertEquals(completionWork(1), completionWork(12))
    }

    /** The function walks and index queries one basic completion does under [parameters] parameters. */
    private fun completionWork(parameters: Int): Pair<Int, Long> {
        val names = (1..parameters).joinToString(", ") { "a$it" }
        val module = "Completion${++files}"
        myFixture.configureByText(
            "$module.ex",
            "defmodule $module do\n  use Missing\n\n  def go($names) do\n    x = other<caret>\n  end\nend\n"
        )

        var walks = 0
        val queries = indexQueries { walks = walks { myFixture.completeBasic() } }

        return walks to queries
    }

    /** The reports on an unbound `u` beside each head that an `unquote` names. */
    private fun unboundReports(): Map<String, List<String>> {
        myFixture.enableInspections(References::class.java)

        return mapOf(
            "@callback" to "@callback unquote(name)() :: term",
            "@macrocallback" to "@macrocallback unquote(name)() :: term",
            "defdelegate" to "defdelegate unquote(name)(), to: Target",
        ).mapValues { (_, head) ->
            reports("defmodule Unbound${++files} do\n  name = :a\n  $head\n\n  def go, do: u\nend\n")
                .filter { it.startsWith("u: ") }
        }
    }

    private fun unquoteCall(module: String): String =
        "defmodule Caller${++files} do\n  def go(f) do\n    quote [] do\n      $module.unquote(f)(1, 2, 3, 4)\n" +
            "    end\n  end\nend\n"

    /** The References inspection's reports on [text], each as `<reported text>: <message>`. */
    private fun reports(text: String): List<String> {
        myFixture.configureByText("reports${++files}.ex", text)

        return myFixture.doHighlighting()
            .filter { it.inspectionToolId == "ElixirReferences" }
            .map { "${it.text}: ${it.description}" }
    }

    private companion object {
        const val UNRESOLVED = "Does not resolve to anything"
        val UNRESOLVED_U = listOf("u: $UNRESOLVED")

        /** A read, at the caret, of a name a variable binds, or of `_`. */
        val BOUND = mapOf(
            "parameter" to "def go(value), do: <caret>value",
            "match" to "def go do\n    value = 1\n    <caret>value\n  end",
            "fn" to "def go, do: fn value -> <caret>value end",
            "case" to "def go(x) do\n    case x do\n      value -> <caret>value\n    end\n  end",
            "for" to "def go(list), do: for(value <- list, do: <caret>value)",
            "pin" to "def go(value, x) do\n    case x do\n      ^<caret>value -> 1\n    end\n  end",
            "interpolation" to "def go(value), do: \"#{<caret>value}\"",
            "at the parameter" to "def go(<caret>value), do: 1",
            "underscore" to "def go(x) do\n    <caret>_ = x\n  end",
        )
    }
}
