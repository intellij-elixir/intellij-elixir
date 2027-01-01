package org.elixir_lang.expander

import com.intellij.openapi.progress.ProcessCanceledException
import org.elixir_lang.FIXED_STACK
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.onAStack

/**
 * Code nested deeper than a thread's stack can expand, which Elixir compiles, declines: a macro's output stops its module
 * at the call, a source form at its module's body, and nothing escapes the expansion.
 */
class DeepOutputTest : ExpanderTestCase() {
    override val exports: Exports = legExports
    override val kernel: KernelImports = legKernel
    override val structs: Structs = legStructs

    /** `def g, do: f(f(...))`, written by a macro in the module body: its body expands with the module's. */
    fun testADefinitionTooDeepToExpandStopsItsModuleAtTheCall() =
        assertStopsAtTheCall(
            { depth -> "defmacro m, do: (c = 1; ${nested(depth)}{:def, [], [{:g, [], []}, [do: c]]})" },
            "A.m()\n  def f(x), do: x",
        )

    /**
     * `f(f(...))`, the output of a macro called in a function body: it expands in place of the call, or its module stops
     * at the definition, where the output expands but is too deep to write into it.
     */
    fun testAnOutputTooDeepToExpandStopsItsModuleAtTheCall() =
        assertStopsAtTheCall(
            { depth -> "defmacro m, do: (c = 1; ${nested(depth)}c)" },
            "def f(x), do: x\n  def g, do: A.m()",
            definition = "def g, do: A.m()",
        )

    /**
     * `@x 1 + 1 + ...`, written in the source: its module stops at its body, as at a macro's call, or at its `defmodule`
     * where the walk's evaluation of the attribute is too deep before its expansion is.
     */
    fun testAnAttributeTooDeepToExpandStopsItsModuleAtItsBody() {
        var depth = FIRST_DEPTH

        while (true) {
            val body = "def y, do: 1\n  @x ${"1 + ".repeat(depth)}1\n  def x, do: @x"
            val code = "defmodule B do\n  $body\nend\n"
            val ended = expandedOnAFixedStack(code, depth).modules.single { it.module == "Elixir.B" }.ended

            if (ended is ExpansionResult.Ended.Stopped) {
                val at = ended.at.meta.origin.substring(code)

                assertTrue("at depth $depth: $at", at == body || at == code.trimEnd())

                return
            }

            assertTrue("no stop by depth $depth: $ended", depth < LAST_DEPTH)

            depth += depth / 4
        }
    }

    /** `x = 1 + 1 + ...`, written in the source outside any module: the file's top level stops, as a module's body does. */
    fun testAFormTooDeepToExpandOutsideAModuleStopsTheFile() {
        var depth = FIRST_DEPTH

        while (true) {
            val code = "x = ${"1 + ".repeat(depth)}1\n"
            val top = expandedOnAFixedStack(code, depth).top

            if (top is Expansion.Unported) {
                assertEquals("at depth $depth", "nests too deeply to run", top.declined)

                return
            }

            assertTrue("no stop by depth $depth: $top", depth < LAST_DEPTH)

            depth += depth / 4
        }
    }

    /** `def x, do: 1 + 1 + ...`, written in the source: the stop at the definition says why. */
    fun testADefinitionBodyTooDeepToExpandSaysSo() {
        var depth = FIRST_DEPTH

        while (true) {
            val code = "defmodule B do\n  def x, do: ${"1 + ".repeat(depth)}1\nend\n"
            val result = expandedOnAFixedStack(code, depth).modules.single { it.module == "Elixir.B" }
            val ended = result.ended

            if (ended is ExpansionResult.Ended.Stopped) {
                val stop = result.units.map { it.expansion }.filterIsInstance<Expansion.Unported>().single()

                assertEquals("at depth $depth", "nests too deeply to run", stop.declined)

                return
            }

            assertTrue("no stop by depth $depth: $ended", depth < LAST_DEPTH)

            depth += depth / 4
        }
    }

    /**
     * A `quote` too deep to write into the expanded function, after a macro nobody can run, so that its expansion never
     * reached it: the function alone stops, as too deep, and the module runs on.
     */
    fun testAnOverflowInThePassEndsItsDefinitionOnly() {
        var depth = FIRST_DEPTH

        while (true) {
            val code = "defmodule A do\n  defmacro m, do: :no_such_module.f()\nend\n\n" +
                "defmodule B do\n  require A\n\n  def x do\n    A.m()\n    quote([unquote: false], do: ${"1 + ".repeat(depth)}1)\n  end\n\n" +
                "  def g, do: 1\nend\n"
            val result = expandedOnAFixedStack(code, depth).modules.single { it.module == "Elixir.B" }
            val unit = result.units.singleOrNull { (it.owner as? ExpansionResult.Owner.Definition)?.name == "x" }
            val stop = unit?.expansion

            if (stop !is Expansion.Opaque) {
                assertEquals("at depth $depth, ended ${result.ended}", "nests too deeply to run", (stop as? Expansion.Unported)?.declined)
                assertEquals("at depth $depth", listOf("g/0", "x/0"), result.table.entries.keys.map { "${it.name}/${it.arity}" }.sorted())

                return
            }

            assertTrue("no stop by depth $depth: $stop", depth < LAST_DEPTH)

            depth += depth / 4
        }
    }

    /**
     * `x = f.(f, 100_000)`, a recursion the evaluator runs deeper than the thread's stack: its module stops at the match,
     * and what the match binds is unknown there, as where its right side declines, so a module nested after it defines
     * nothing from the value `x` held before.
     */
    fun testAMatchTooDeepToRunLeavesWhatItBindsUnknown() = assertMatchStops("", recursiveFn("  "), "f.(f, $RECURSION)", RECURSION)

    /** `x = f.(f, 100_000)` outside any module: the file stops at the match, and a module after it reads `x` as unknown. */
    fun testAMatchTooDeepToRunOutsideAModuleLeavesWhatItBindsUnknown() {
        val match = "x = f.(f, $RECURSION)"
        val code = "x = :a\n${recursiveFn("")}\n$match\n\ndefmodule T do\n  def unquote(x)(), do: 1\nend\n"
        val expansion = expandedOnAFixedStack(code, RECURSION)
        val top = expansion.top

        assertTrue("top: $top", top is Expansion.Unported && top.at.meta.origin.substring(code) == match)
        assertDefinesNoA(expansion.modules.single { it.module == "Elixir.T" })
    }

    /**
     * `def unquote(f.(f, 100_000))()`: a fragment the evaluator runs deeper than the thread's stack is unknown, as one
     * it declines is, so the definition is stored unnamed, its module stops at the fragment, and the definition after it
     * is stored.
     */
    fun testADefinitionFragmentTooDeepToRunStoresTheDefinitionUnnamed() {
        val fragment = "unquote(f.(f, $RECURSION))"
        val code = "defmodule O do\n  ${recursiveFn("  ")}\n  def $fragment(), do: 1\n  def g, do: 1\nend\n"
        val result = expandedOnAFixedStack(code, RECURSION).modules.single { it.module == "Elixir.O" }

        assertStoppedAt(code, fragment, result.ended)
        assertEquals("${result.table.unnamed}", 1, result.table.unnamed.size)
        assertTrue("${result.table.entries.keys}", result.table.entries.keys.any { it.name == "g" && it.arity == 0 })
    }

    /**
     * A macro's output defining a chain of shallow functions longer than a thread's stack holds, each calling the next:
     * the checks once the body has run walk the chain, and `B` compiles, as in Elixir.
     */
    fun testAChainOfGeneratedFunctionsLongerThanTheStackCompiles() {
        val definitions = listOf("{:def, [], [{:f0, [], []}, [do: {:f1, [], []}]]}") +
            (1 until LAST_DEPTH).map { "{:defp, [], [{:f$it, [], []}, [do: {:f${it + 1}, [], []}]]}" } +
            "{:defp, [], [{:f$LAST_DEPTH, [], []}, [do: :ok]]}"
        val code = "defmodule A do\n  defmacro m, do: {:__block__, [], [${definitions.joinToString()}]}\nend\n\n" +
            "defmodule B do\n  require A\n  A.m()\nend\n"
        val ended = expandedOnAFixedStack(code, LAST_DEPTH)
            .modules.single { it.module == "Elixir.B" }.ended

        assertTrue(
            "not compiled: ${(ended as? ExpansionResult.Ended.Stopped)?.at?.meta?.origin?.substring(code) ?: ended}",
            ended is ExpansionResult.Ended.Compiled,
        )
    }

    /** `loop(n), do: loop(n)`, a tail loop that never ends, stops as one too deep to run does ([assertLoopStops]). */
    fun testATailLoopThatNeverEndsStopsAsTooDeep() = assertLoopStops("def loop(n), do: loop(n)", "", "H.loop(0)")

    /** `loop(n), do: loop(n + 1)`, a tail loop that never ends and gives each call a new value, stops as one too deep to run does. */
    fun testAnAccumulatingTailLoopStopsAsTooDeep() = assertLoopStops("def loop(n), do: loop(n + 1)", "", "H.loop(0)")

    /** `f.(f)`, where `f = fn f -> f.(f) end`, a tail loop of an `fn` that never ends, stops as one too deep to run does. */
    fun testATailFnLoopThatNeverEndsStopsAsTooDeep() = assertLoopStops("", "f = fn f -> f.(f) end", "f.(f)")

    /** A tail loop that never ends, cancelled, ends with the cancel. */
    fun testATailLoopEndsWhenCancelled() {
        val escaped = endedOnAFixedStack(calledFromAMacro("def loop(n), do: loop(n)", "", "H.loop(0)"), checks = 1_000).exceptionOrNull()

        assertTrue("escaped: $escaped", escaped is ProcessCanceledException)
    }

    /** A `@before_compile` callback that writes a module with the same callback nests modules without end: `B` stops. */
    fun testACallbackNestingModulesWithoutEndStopsItsModule() {
        val code = "defmodule CB do\n  defmacro __before_compile__(_) do\n" +
            "    quote(do: defmodule(Inner, do: @before_compile(CB)))\n  end\nend\n\n" +
            "defmodule B do\n  @before_compile CB\nend\n"
        val ended = expandedOnAFixedStack(code, depth = 0)
            .modules.single { it.module == "Elixir.B" }.ended

        assertTrue("not stopped: $ended", ended is ExpansionResult.Ended.Stopped)
    }

    /**
     * A macro that calls itself without end in each clause of a construct stops as too deep the first time it nests too
     * deeply, also after a clause the expander can't run: going on to the next clause at every level would take
     * exponential time.
     */
    fun testAMacroThatCallsItselfInEachClauseStopsAtTheFirstOneTooDeep() {
        for (construct in listOf(
            "if(x, do: A.m(), else: A.m())",
            "cond do\n        x -> A.opaque()\n        y -> A.m()\n        true -> A.m()\n      end",
            "case x do\n        1 -> A.m()\n        2 -> A.m()\n      end",
            "fn\n        1 -> A.m()\n        2 -> A.m()\n      end",
            "with 1 <- x do\n        A.m()\n      else\n        2 -> A.m()\n      end",
            "with 1 <- A.m() do\n        1\n      else\n        2 -> A.m()\n      end",
            "try do\n        A.m()\n      after\n        A.m()\n      end",
            "receive do\n        1 -> A.m()\n      after\n        1 -> A.m()\n      end",
            "for x <- x, reduce: 1 do\n        1 -> A.m()\n        2 -> A.m()\n      end",
        )) {
            val code = "defmodule A do\n  defmacro opaque, do: :no_such_module.f()\n\n  defmacro m do\n    quote do\n      x = y = 1\n" +
                "      $construct\n    end\n  end\nend\n\ndefmodule B do\n  require A\n  def f, do: A.m()\nend\n"
            val result = endedOnAFixedStack(code, NESTING_CHECKS).getOrElse { throw AssertionError("$construct: $it", it) }
                .modules.single { it.module == "Elixir.B" }
            val stop = result.units.single { (it.owner as? ExpansionResult.Owner.Definition)?.name == "f" }.expansion
            // The macro's body or its output overflows first, as the JIT has it: the stop is at the call, or at `f`.
            val declined = (stop as? Expansion.Opaque)?.declined ?: (stop as? Expansion.Unported)?.declined

            assertEquals("$construct: $stop", "nests too deeply to run", declined)
        }
    }

    /** So does one whose clauses nest too deeply in code it expands or evaluates as it runs. */
    fun testAMacroThatNestsTooDeeplyInCodeItRunsStopsAtTheFirstClauseTooDeep() {
        for ((run, output) in listOf(
            "Macro.expand(quote(do: A.n()), __CALLER__)" to "if(true, do: A.m(), else: A.m())",
            "Code.eval_quoted(quote(do: A.n()), [], __CALLER__)" to "if(true, do: A.m(), else: A.m())",
            "Code.eval_quoted(quote(do: A.n()), [], __CALLER__)" to "with(1 <- A.m(), do: 1, else: (2 -> A.m()))",
            "Code.eval_quoted(quote(do: if(true, do: A.m(), else: A.m())), [], __CALLER__)" to ":ok",
        )) {
            val code = "defmodule A do\n  def deep(0), do: 0\n  def deep(n), do: 1 + deep(n - 1)\n\n" +
                "  defmacro n, do: deep(50)\n\n  defmacro m do\n    $run\n    quote(do: $output)\n  end\nend\n\n" +
                "defmodule B do\n  require A\n  def f, do: A.m()\nend\n"
            val result = endedOnAFixedStack(code, NESTING_CHECKS).getOrElse { throw AssertionError("$run, $output: $it", it) }
                .modules.single { it.module == "Elixir.B" }

            assertTrue("$run, $output: ${result.ended}", result.ended is ExpansionResult.Ended.Stopped)
        }
    }

    /** So does one the expander refuses some levels down, for a reason of its own or as its argument grows too large. */
    fun testAMacroRefusedInItsOwnExpansionStopsAtTheFirstClause() {
        for ((name, clauses, start) in listOf(
            Triple("refused at a level", "defmacro m(40), do: :no_such_module.f()\n  defmacro m(x), do: (y = x + 1; $BOTH_CLAUSES)", "1"),
            Triple("a doubled binary", "defmacro m(x), do: (y = x <> x; $BOTH_CLAUSES)", "\"a\""),
        )) {
            val code = "defmodule A do\n  $clauses\nend\n\ndefmodule B do\n  require A\n  def f, do: A.m($start)\nend\n"
            val result = endedOnAFixedStack(code, NESTING_CHECKS / 20).getOrElse { throw AssertionError("$name: $it", it) }
                .modules.single { it.module == "Elixir.B" }

            assertTrue("$name: ${result.ended}", result.ended is ExpansionResult.Ended.Stopped)
        }
    }

    /**
     * The loop [call] makes, after [setup], of [definitions], `H`'s where there are any, run from a macro called in a module body and from a
     * module-body match, each under a cancel well past the checks it makes before it stops, ends as an overflow does at
     * that site: its module stops at the call, or at the match, where what the match binds is unknown.
     */
    private fun assertLoopStops(definitions: String, setup: String, call: String) {
        val macroCode = calledFromAMacro(definitions, setup, call)
        val fromMacro = expandedOnAFixedStack(macroCode, depth = 0, checks = LOOP_CHECKS)

        assertStoppedAt(macroCode, "A.m()", fromMacro.modules.single { it.module == "Elixir.B" }.ended)
        assertMatchStops(helper(definitions), setup, call, depth = 0, checks = LOOP_CHECKS)
    }

    /**
     * `x = `[call], after [prefix] and, in `O`'s body, [setup], at [depth], cancelled at its [checks]th check where they
     * are given: `O` stops at the match, and what it binds is unknown, so `O.N`, nested after it, defines nothing from the
     * value `x` held before.
     */
    private fun assertMatchStops(prefix: String, setup: String, call: String, depth: Int, checks: Int? = null) {
        val match = "x = $call"
        val code = prefix +
            "defmodule O do\n  x = :a\n  $setup\n  $match\n\n  defmodule N do\n    def unquote(x)(), do: 1\n  end\nend\n"
        val outer = expandedOnAFixedStack(code, depth, checks).modules.single { it.module == "Elixir.O" }

        assertStoppedAt(code, match, outer.ended)
        assertDefinesNoA(outer.nested.single { it.module == "Elixir.O.N" })
    }

    /** `B`, which calls `A.m()`, a macro whose body makes [call], after [setup], of [definitions], `H`'s. */
    private fun calledFromAMacro(definitions: String, setup: String, call: String): String =
        helper(definitions) +
            "defmodule A do\n  defmacro m do\n    $setup\n    $call\n  end\nend\n\n" +
            "defmodule B do\n  require A\n  A.m()\nend\n"

    /** [code], expanded on a thread of [FIXED_STACK] bytes, cancelled at its [checks]th check there, with nothing thrown. */
    private fun expandedOnAFixedStack(code: String, depth: Int, checks: Int? = null): FileExpansion =
        endedOnAFixedStack(code, checks).getOrElse { throw AssertionError("escaped at depth $depth: $it", it) }

    /**
     * [code], expanded on a thread of [FIXED_STACK] bytes, cancelled at its [checks]th check there where they are
     * given: its expansion, or what escaped it.
     */
    private fun endedOnAFixedStack(code: String, checks: Int?): Result<FileExpansion> {
        val forms = onAStack(LOWERING_STACK) { lower(code, LEVEL) }!!.getOrThrow()
        val expand = { Expander.expandFile(forms, Env.empty(LEVEL, kernel), LEVEL, exports, structs, NO_APP_ENV) }

        return onAStack(FIXED_STACK) {
            if (checks == null) expand() else whileCheckingIndicators(CancelAt(checks), expand)
        }!!
    }

    /**
     * `B`, which calls `A`'s [macros] by [call], expanded on a thread of [FIXED_STACK] bytes, first stops at `A.m()`, or
     * at the [definition] around it where one is given, as the output deepens, with nothing thrown at any depth. How deep
     * a thread's stack reaches moves with the JIT, so the depth grows by a quarter at a time: the output overflows at a
     * depth some way short of the one where the body does.
     */
    private fun assertStopsAtTheCall(macros: (Int) -> String, call: String, definition: String? = null) {
        var depth = FIRST_DEPTH

        while (true) {
            val code = "defmodule A do\n  ${macros(depth)}\nend\n\ndefmodule B do\n  require A\n  $call\nend\n"
            val ended = expandedOnAFixedStack(code, depth).modules.single { it.module == "Elixir.B" }.ended

            if (ended is ExpansionResult.Ended.Stopped) {
                val at = ended.at.meta.origin.substring(code)

                assertTrue("at depth $depth: $at", at == "A.m()" || at == definition)

                return
            }

            assertTrue("no stop by depth $depth: $ended", depth < LAST_DEPTH)

            depth += depth / 4
        }
    }

    /** `H`, which defines [definitions], where there are any. */
    private fun helper(definitions: String): String =
        if (definitions.isEmpty()) "" else "defmodule H do\n  $definitions\nend\n\n"

    private fun assertStoppedAt(code: String, source: String, ended: ExpansionResult.Ended) {
        assertTrue("not stopped: $ended", ended is ExpansionResult.Ended.Stopped)
        assertEquals(source, (ended as ExpansionResult.Ended.Stopped).at.meta.origin.substring(code))
    }

    /** [result]'s module defines no `a`, the value `x` held before the match that stopped. */
    private fun assertDefinesNoA(result: ExpansionResult) {
        assertFalse("${result.module} defines ${result.table.entries.keys}", result.table.entries.keys.any { it.name == "a" })
    }

    private companion object {
        /** The level each case expands at. */
        val LEVEL: ElixirLanguageLevel = ElixirLanguageLevel.of("1.20.4")

        /** Shallow enough to expand on any thread. */
        const val FIRST_DEPTH = 256

        /** Deeper than the evaluator runs a recursion on [FIXED_STACK]. */
        const val RECURSION = 100_000

        /** `f`, which calls itself `n` times, not in tail position, written at [indent]. */
        fun recursiveFn(indent: String): String = "f = fn\n$indent  _, 0 -> :b\n$indent  f, n -> hd([f.(f, n - 1)])\n${indent}end"

        /** Well past the checks these tail loops make before they stop as too deep to run, at most 16 a call. */
        const val LOOP_CHECKS = 50_000_000

        /** A macro's output that calls the macro again, with `y`, in both clauses. */
        const val BOTH_CLAUSES = "quote(do: (z = 1; if(z, do: A.m(unquote(y)), else: A.m(unquote(y)))))"

        /** Well past the checks a macro makes that nests on [FIXED_STACK] once. */
        const val NESTING_CHECKS = 1_000_000

        /** Holds the lowering of any source here, which nests as deep as its expansion. */
        const val LOWERING_STACK = 256L shl 20

        /** Deep enough to overflow [FIXED_STACK]. */
        const val LAST_DEPTH = 1 shl 14

        /** `c` nested in `f(...)` [depth] times. */
        fun nested(depth: Int): String = "c = {:f, [], [c]}; ".repeat(depth)
    }
}
