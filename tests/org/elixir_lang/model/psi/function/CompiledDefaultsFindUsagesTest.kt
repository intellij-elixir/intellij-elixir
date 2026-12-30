package org.elixir_lang.model.psi.function

import com.intellij.psi.search.GlobalSearchScope
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.config.caret
import kotlin.time.Duration.Companion.seconds

/**
 * Find Usages of a dependency's function lists the uses at every arity its defaults give, from a use at any of them,
 * where its `.beam` says which they are. Without documentation or debug info nothing does, and each arity is its own.
 */
class CompiledDefaultsFindUsagesTest : LegSdkFixtureTestCase() {
    fun testAFunction() = assertDefaults(
        1 to "M.<caret>f(x)",
        2 to "M.<caret>f(x, 3)",
        1 to "apply(M, :<caret>f, [x])",
        2 to "apply(M, :<caret>f, [x, 3])",
        1 to "&M.<caret>f/1",
        2 to "&M.<caret>f/2",
        1 to "{M, :<caret>f, [x]}",
    )

    fun testAMacro() = assertDefaults(1 to "M.<caret>m(x)", 2 to "M.<caret>m(x, 3)")

    fun testADelegate() = assertDefaults(1 to "M.<caret>d(x)", 2 to "M.<caret>d(x, 3)")

    fun testAHeadAboveItsClauses() = assertDefaults(1 to "M.<caret>h(x)", 2 to "M.<caret>h(x, 3)")

    fun testSeveralDefaults() = assertDefaults(1 to "M.<caret>p(x)", 2 to "M.<caret>p(x, 3)", 3 to "M.<caret>p(x, 3, 4)")

    fun testFunctionsWrittenApart() =
        assertUses(BUILDS.map { it.name }, 1 to "M.<caret>g(x)", 2 to "M.<caret>g(x, 3)") { arity, other -> arity == other }

    /** The overrides take no default, so the arity they leave is the overridden function's still. */
    fun testAnOverriddenFunction() =
        assertUses(DEBUG_INFO_BUILDS, 1 to "M.<caret>o(x)", 2 to "M.<caret>o(x, 3)", 3 to "M.<caret>o(x, 3, 4)") { arity, other -> arity == other }

    fun testAnOverriddenMacro() =
        assertUses(DEBUG_INFO_BUILDS, 1 to "M.<caret>q(x)", 2 to "M.<caret>q(x, 3)", 3 to "M.<caret>q(x, 3, 4)") { arity, other -> arity == other }

    /** [uses], each at its arity, are one function's in every build whose `.beam` says so, and each arity's own in the other. */
    private fun assertDefaults(vararg uses: Pair<Int, String>) {
        val (one, apart) = BUILDS.map { it.name }.partition { it != NEITHER }

        assertUses(one, *uses) { _, _ -> true }
        assertUses(apart, *uses) { arity, other -> arity == other }
    }

    /** From each of [uses] of each of [modules], `M` in them, the usage view lists those of its arity that are [together] with it. */
    private fun assertUses(modules: List<String>, vararg uses: Pair<Int, String>, together: (Int, Int) -> Boolean) {
        val differences = mutableListOf<String>()

        for (name in modules) {
            val path = "lib/${name.lowercase()}_caller.ex"
            val written = uses.map { (_, use) -> use.replace("M", name) }
            caller(
                "defmodule ${name}Caller do\n  require $name\n\n" +
                    written.withIndex().joinToString("") { (index, use) -> "  def u$index(x), do: {x, ${use.replace("<caret>", "")}}\n" } +
                    "end",
                path,
            )

            eachExpanderSetting(testRootDisposable) { setting ->
                for ((index, use) in uses.withIndex()) {
                    val expected = uses.indices.filter { together(use.first, uses[it].first) }.map { "$path:${it + 4}" }.sorted()

                    myFixture.caret(path, "{x, ${written[index]}}")
                    val actual = usages()

                    if (actual != expected) differences += "$setting ${written[index]}: expected $expected but was $actual"
                }
            }
        }

        assertEquals("", differences.joinToString("\n"))
    }

    /** The file and line of each use the Find Usages tool window lists from the caret. */
    private fun usages(): List<String> {
        val found = myFixture.usageViewUsagesAtCaret(project, GlobalSearchScope.projectScope(project))

        return read { found.map { (file, range) -> place(file.findElementAt(range.startOffset)!!) } }.sorted()
    }

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
        myFixture.addCompiledLibrary(SOURCE, *BUILDS.toTypedArray())
    }

    private companion object {
        const val NEITHER = "Neither"

        val BUILDS = listOf(
            CompiledBuild("Both"),
            CompiledBuild("DebugOnly", docs = false),
            CompiledBuild("DocsOnly", debugInfo = false),
            CompiledBuild(NEITHER, debugInfo = false, docs = false),
        )

        /** Those that say which defaults an override took away. */
        val DEBUG_INFO_BUILDS = BUILDS.filter { it.debugInfo }.map { it.name }

        val SOURCE =
            """
            defmodule Compiled do
              def f(a, b \\ 2), do: {a, b}

              defmacro m(a, b \\ 2), do: {a, b}

              defdelegate d(a, b \\ 2), to: Enum, as: :at

              def h(a, b \\ 1)
              def h(nil, b), do: b
              def h(a, b), do: {a, b}

              def p(a \\ 1, b, c \\ 3), do: {a, b, c}

              def g(a), do: a
              def g(a, b), do: {a, b}

              def o(a, b \\ 1, c \\ 2), do: {a, b, c}
              defoverridable o: 2, o: 3
              def o(a, b), do: {a, b}
              def o(a, b, c), do: {a, b, c}

              defmacro q(a, b \\ 1, c \\ 2), do: {a, b, c}
              defoverridable q: 2, q: 3
              defmacro q(a, b), do: {a, b}
              defmacro q(a, b, c), do: {a, b, c}
            end
            """.trimIndent()
    }
}
