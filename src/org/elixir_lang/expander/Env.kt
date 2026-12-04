package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.NameArity
import org.elixir_lang.language_level.ElixirLanguageFeature.KERNEL_TYPESPEC_REQUIRED_BY_DEFAULT
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst

/**
 * Elixir's expansion environment `E`, less `lexical_tracker`, `tracers` and the variables, less `line` but where [line]
 * holds it, and less `file` but where [file] holds it. Every name is the text of the atom it quotes to; modules and
 * aliases carry the `Elixir.` prefix. Each list is in the order `E` holds it.
 */
data class Env(
    val aliases: List<Alias>,
    /** An ordset, as `E` keeps it. */
    val requires: List<String>,
    val functions: List<Imports>,
    val macros: List<Imports>,
    val macroAliases: List<MacroAlias>,
    val context: Context,
    val contextModules: List<String>,
    /** `null` where `E`'s `module` is `nil`: outside any module. */
    val module: String?,
    /** `null` where `E`'s `function` is `nil`: outside any function. */
    val function: NameArity?,
    /**
     * `E`'s `line` where a macro runs at it rather than at its call's: set only on an env given to `Macro.expand/2`
     * (from 1.17).
     */
    val line: Int? = null,
    /** `E`'s `file`: set only on the env `Module.create/3` gives the module it compiles. */
    val file: String? = null,
) {
    /** The imports this env holds: its [functions]', then its [macros]'. */
    val imports: List<Imports> get() = functions + macros

    /** `{alias, module}`: [alias] names [module]. */
    data class Alias(val alias: String, val module: String)

    /**
     * `{module, [{name, arity}]}`: the names imported from [module].
     *
     * @property origin the origin of the `import` call that made this entry, or `null` for the empty env's
     */
    data class Imports(
        val module: String,
        val nameArities: List<NameArity>,
        val origin: TextRange? = null,
        val injectedBy: ElixirAst.Call? = null,
    )

    /** `{alias, {counter, module}}`: an alias defined inside the macro expansion that took [counter]. */
    data class MacroAlias(val alias: String, val counter: Counter, val module: String)

    /** The counter a macro expansion takes (`elixir_module:next_counter/1`). */
    sealed class Counter {
        /** `{module, n}`: the [n]th counter taken in [module] while it is being defined. */
        data class InModule(val module: String, val n: Long) : Counter()

        /** `erlang:unique_integer()`: taken outside a module being defined. */
        data class Unique(val n: Long) : Counter()

        companion object {
            /** The [n]th counter taken in [module], or outside one where it is `null`. */
            fun of(module: String?, n: Long): Counter = if (module == null) Unique(n) else InModule(module, n)
        }
    }

    enum class Context { NONE, MATCH, GUARD }

    companion object {
        /**
         * The env at the start of an empty module body, before `defmodule` sets [module] and [contextModules]: the
         * default `requires` for [level], and [kernel]'s functions and macros imported.
         */
        fun empty(level: ElixirLanguageLevel, kernel: KernelImports): Env =
            Env(
                aliases = emptyList(),
                requires = defaultRequires(level),
                functions = listOf(Imports(KERNEL, kernel.functions)),
                macros = listOf(Imports(KERNEL, kernel.macros)),
                macroAliases = emptyList(),
                context = Context.NONE,
                contextModules = emptyList(),
                module = null,
                function = null,
            )

        /** The modules every module body requires, at [level], without a `require`. */
        fun defaultRequires(level: ElixirLanguageLevel): List<String> =
            if (KERNEL_TYPESPEC_REQUIRED_BY_DEFAULT.isSufficient(level)) WITH_KERNEL_TYPESPEC else WITHOUT_KERNEL_TYPESPEC

        private val WITH_KERNEL_TYPESPEC = listOf(APPLICATION, KERNEL, KERNEL_TYPESPEC)
        private val WITHOUT_KERNEL_TYPESPEC = listOf(APPLICATION, KERNEL)
    }
}

internal const val APPLICATION = "Elixir.Application"
