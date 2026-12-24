package org.elixir_lang.expander

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Computable
import org.elixir_lang.FIXED_STACK
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.onAStack
import org.elixir_lang.psi.Import.Term

/** Files expanded and rendered module by module, and what a read finds after a macro's output too deep to expand. */
abstract class MacroOutputDepthTestCase : ExpanderTestCase() {
    override val exports: Exports = ModuleFixtures.EXPORTS
    override val kernel: KernelImports = ModuleFixtures.KERNEL

    /**
     * A macro output too deep to expand is given up on at the innermost guard on the stack, the macro's own or a port's
     * inside its output, in a function body, in the module body or in a module two levels in, without ending every
     * module around the caller, so a read of a module the output would have written, after the give-up, must not find
     * the old value: at every depth the read is Elixir's or declines. An output that expands but is too deep to run in
     * the module body is given up on once, at the unit running it: were the units nested in it run again from the body,
     * one at every level of a nested `if`, each would descend to the same boundary and be given up on there in turn,
     * each repeat redoing the work below it, and the attempt would not finish. Each attempt runs on [FIXED_STACK] and
     * is cancelled at a bound. [depths] start at 100, below the depth whose run overflows, as the overflow points move
     * with the JIT.
     */
    protected fun assertNoReadMisled(depths: List<Int>) {
        val inFunction = { ones: String, nest: String ->
            """
            defmodule W do
              defmacro w do
                Module.put_attribute(Enum.at(__CALLER__.context_modules, 1), :x, :b)
                :ok
              end
              defmacro deep(l), do: Enum.reduce(l, quote(do: W.w()), $nest)
              defmacro r(module, key), do: Module.get_attribute(module, key)
            end

            defmodule NS do
              Module.put_attribute(__MODULE__, :x, :a)

              defmodule Inner do
                require W
                def h, do: W.deep([$ones])
                def g, do: W.r(:"Elixir.NS", :x)

                defmodule Two do
                  require W
                  def unquote(W.r(:"Elixir.NS", :x))(), do: 1
                end
              end
            end
            """.trimIndent()
        }
        val inBody = { ones: String, nest: String ->
            """
            defmodule W do
              defmacro deep(l), do: Enum.reduce(l, quote(do: Module.put_attribute(__MODULE__, :x, :b)), $nest)
              defmacro r(module, key), do: Module.get_attribute(module, key)
            end

            defmodule NS do
              require W
              Module.put_attribute(__MODULE__, :x, :a)
              W.deep([$ones])
              def g, do: W.r(:"Elixir.NS", :x)

              defmodule Two do
                require W
                def unquote(W.r(:"Elixir.NS", :x))(), do: 1
              end
            end
            """.trimIndent()
        }
        val twoLevelsOut = { ones: String, nest: String ->
            """
            defmodule W do
              defmacro deep(l), do: Enum.reduce(l, quote(do: Module.put_attribute(:"Elixir.O2", :x, :b)), $nest)
              defmacro r(module, key), do: Module.get_attribute(module, key)
            end

            defmodule O2 do
              Module.put_attribute(__MODULE__, :x, :a)

              defmodule O1 do
                defmodule NS do
                  require W
                  W.deep([$ones])
                end

                defmodule Two do
                  require W
                  def unquote(W.r(:"Elixir.O2", :x))(), do: 1
                end
              end
            end
            """.trimIndent()
        }

        // The output nests lists, or `if`s, whose port's guard is the innermost one on the stack when it overflows.
        val nests = listOf("list" to "fn _, acc -> [acc] end", "if" to "fn _, acc -> {:if, [], [true, [do: acc]]} end")
        val sweep = listOf("in-function" to inFunction, "in-body" to inBody, "two-levels-out" to twoLevelsOut).flatMap { (label, code) ->
            nests.map { (nest, reducer) -> "$label $nest: " + sweepDepths(depths) { ones, version -> readAfterDeepOutput(code(ones, reducer), version) } }
        }.joinToString("\n")

        assertFalse(sweep, sweep.contains("misled") || sweep.contains("unexpected") || sweep.contains("unfinished"))
        assertTrue(sweep, sweep.contains("in-body list: 1.20.4 100=elixir") && sweep.contains("two-levels-out list: 1.20.4 100=elixir"))
    }

    /**
     * What a read in `Two` found at [code] expanded at [version] on [FIXED_STACK], or `unfinished` where the expansion was
     * cancelled at [BOUND_MS].
     */
    private fun readAfterDeepOutput(code: String, version: String): String {
        val indicator = EmptyProgressIndicator()
        val rendered = onAStack(FIXED_STACK, BOUND_MS, indicator::cancel) {
            ProgressManager.getInstance().runProcess(Computable { expandAndRender(code, version) }, indicator)
        } ?: return "unfinished"

        val lines = rendered.getOrThrow().lines()
        val two = lines.indexOfFirst { it.trim().startsWith("module Elixir.") && it.contains(".Two ") }

        if (two < 0) return if (lines.any { it.contains(" stopped `") }) "absent" else "unexpected: no Two in ${lines.filter { it.contains("module ") }}"

        val twoLine = lines[two].trim()
        val twoBody = lines.drop(two + 1).takeWhile { it.startsWith(" ".repeat(lines[two].indexOf("module") + 2)) }

        return when {
            twoBody.any { it.contains("def a/0") } -> "misled: $twoLine"
            twoBody.any { it.contains("def b/0") } -> "elixir"
            twoLine.contains(" stopped `") -> "stopped"
            else -> "unexpected: $twoLine"
        }
    }

    /** [outcome] at each of [depths], on 1.20.4 and 1.11.4, as `depth=outcome` pairs. */
    private fun sweepDepths(depths: List<Int>, outcome: (String, String) -> String): String =
        listOf("1.20.4", "1.11.4").joinToString(" | ") { version ->
            "$version " + depths.joinToString(" ") { depth -> "$depth=" + outcome(List(depth) { "1" }.joinToString(", "), version) }
        }

    override fun expandAndRender(code: String, version: String): String {
        val level = ElixirLanguageLevel.of(version)
        val file = Expander.expandFile(lower(code, level), Env.empty(level, kernel), level, exports, structs, NO_APP_ENV)

        return (listOf("top " + renderUnit(code, file.top, context = true)) + file.modules.flatMap { renderModule(code, it, "") })
            .joinToString("\n")
    }

    private fun renderModule(code: String, result: ExpansionResult, indent: String): List<String> {
        val ended = when (val ended = result.ended) {
            ExpansionResult.Ended.Compiled -> "compiled"
            ExpansionResult.Ended.Tainted -> "tainted"
            is ExpansionResult.Ended.Raised -> "raised ${ended.error.kind} `${source(code, ended.error.at)}`"
            is ExpansionResult.Ended.Crashed ->
                "crashed ${ended.error.kind} `${source(code, ended.error.at)}` ${ended.exception}"
            is ExpansionResult.Ended.Stopped -> "stopped `${source(code, ended.at)}`"
        }
        val table = result.table.entries.map { (nameArity, entry) ->
            "${entry.kind.name.lowercase()} ${nameArity.name}/${nameArity.arity} line ${entry.line} clauses ${entry.clauses}" +
                (if (entry.defaults > 0) " defaults ${entry.defaults}" else "") +
                (if (entry.default) " default" else "") +
                (if (entry.ordered) "" else " unordered")
        } + result.table.unnamed.map { "${it.kind.name.lowercase()} unnamed" }
        val units = result.units.map { unit ->
            val owner = when (val owner = unit.owner) {
                ExpansionResult.Owner.ModuleBody -> "body"
                is ExpansionResult.Owner.Definition ->
                    "${owner.kind.name.lowercase()} " + (owner.name?.let { "$it/${owner.arity}" } ?: "unnamed")
            }

            "$owner${if (unit.ordered) "" else " unordered"}: " +
                renderUnit(code, unit.expansion, context = unit.owner == ExpansionResult.Owner.ModuleBody)
        }
        val errors = result.errors.map { "reported ${it.kind} `${source(code, it.at)}`" }

        return listOf(
            listOf("${indent}module ${result.module} $ended"),
            listOf(table, units, errors).flatten().map { "$indent  $it" },
            result.nested.flatMap { renderModule(code, it, "$indent  ") },
        ).flatten()
    }

    /** [expansion] as [render] gives it, with the env's `context_modules` if [context], and an atom value. */
    private fun renderUnit(code: String, expansion: Expansion, context: Boolean): String {
        val expanded = expansion as? Expansion.Expanded ?: return render(code, expansion)

        return render(code, expansion) +
            (if (context) " context ${expanded.env.contextModules.joinToString(", ", "[", "]")}" else "") +
            ((expanded.value as? Term.Atom)?.let { " value ${it.name}" } ?: "")
    }

    protected fun source(code: String, node: ElixirAst) = node.meta.origin.substring(code)

    private companion object {
        /** How long one attempt at a deep output may take before it is cancelled: a give-up repeated per level takes far longer. */
        const val BOUND_MS = 60_000L
    }
}
