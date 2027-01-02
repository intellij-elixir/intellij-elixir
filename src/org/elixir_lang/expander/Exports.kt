package org.elixir_lang.expander

import org.elixir_lang.NameArity
import org.elixir_lang.beam.MacroNameArity.MACRO_EXPORT_PREFIX
import org.elixir_lang.language_level.ElixirLanguageFeature.ERLANG_IMPORT_DROPS_BEHAVIOUR_INFO
import org.elixir_lang.language_level.ElixirLanguageLevel

/** What each module exports, as `elixir_aliases:ensure_loaded/3` and `elixir_import` read it. */
fun interface Exports {
    /** [module]'s exports; [module] is atom text, so an Elixir module carries the `Elixir.` prefix. */
    fun of(module: String): ModuleExports
}

sealed class ModuleExports {
    /** Whether the module may export [function], as one whose exports can't be read may. */
    internal fun mayExport(function: NameArity): Boolean =
        when (this) {
            is Present -> function in exported
            Absent -> false
            Unreadable -> true
        }

    /** No such module: `ensure_loaded` raises `unloaded_module`. */
    data object Absent : ModuleExports()

    /** The module exists but its exports can't be read. */
    data object Unreadable : ModuleExports()

    /**
     * @property functions with [hasInfo], what `__info__(:functions)` gives; without, `module_info(exports)`
     *   unfiltered, `module_info/0,1` and `behaviour_info/1` included
     * @property macros what `__info__(:macros)` gives; empty without [hasInfo]
     * @property hasInfo whether the module exports `__info__/1`, as every Elixir module does
     * @property behaviour what `behaviour_info/1` answers, which [functions] leave out where [hasInfo]
     * @property deprecated what `__info__(:deprecated)` answers
     * @property attributes what `__info__(:attributes)` answers
     */
    data class Present(
        val functions: List<NameArity>,
        val macros: List<NameArity>,
        val hasInfo: Boolean,
        val behaviour: Behaviour = Behaviour.Unreadable,
        val deprecated: Deprecations = Deprecations.Unreadable,
        val attributes: ModuleAttributes = ModuleAttributes.Unreadable,
    ) : ModuleExports() {
        /**
         * Every function a remote call reaches: [functions], and with [hasInfo] those of [NOT_IN_INFO] the module
         * exports, `behaviour_info/1` only for a behaviour, and each of [macros] as its [macroExport].
         */
        val exported: List<NameArity>
            get() =
                if (hasInfo) {
                    buildList {
                        addAll(functions)
                        addAll(added(behaviour))
                        macros.mapTo(this, ::macroExport)
                    }
                } else {
                    functions
                }
    }

    /** What a module's `behaviour_info/1` answers. */
    sealed class Behaviour {
        /** The module doesn't export `behaviour_info/1`: it is no behaviour. */
        data object None : Behaviour()

        /**
         * @property callbacks what `behaviour_info(:callbacks)` returns, where a macro callback is `MACRO-<name>` with
         *   one more than its arity
         * @property optional what `behaviour_info(:optional_callbacks)` returns
         */
        data class Callbacks(val callbacks: List<NameArity>, val optional: OptionalCallbacks) : Behaviour() {
            /** Each of [callbacks] as its `@callback` or `@macrocallback` declares it. */
            val declared: List<Callback>
                get() = callbacks.map { listed ->
                    val macro = macroOf(listed)

                    Callback(macro ?: listed, macro != null)
                }
        }

        /** A callback [nameArity], a `@macrocallback` where [macro]. */
        data class Callback(val nameArity: NameArity, val macro: Boolean)

        /** The module may export `behaviour_info/1`, but what it answers can't be read. */
        data object Unreadable : Behaviour()
    }

    /** Which of a behaviour's callbacks are optional. */
    sealed class OptionalCallbacks {
        /** @property callbacks the optional ones, named as [Behaviour.Callbacks.callbacks] names them */
        data class Known(val callbacks: List<NameArity>) : OptionalCallbacks()

        /** Some may be, but which can't be read. */
        data object Unreadable : OptionalCallbacks()
    }

    companion object {
        /** `module_info/0,1`, which the Erlang compiler adds to every module. */
        val MODULE_INFO: Set<NameArity> = setOf(NameArity("module_info", 0), NameArity("module_info", 1))

        /** `behaviour_info/1`, which the Erlang compiler adds to a behaviour. */
        val BEHAVIOUR_INFO = NameArity("behaviour_info", 1)

        private val INTERNALS: Set<NameArity> = MODULE_INFO + BEHAVIOUR_INFO

        /**
         * What `elixir_import:remove_internals/1` removes at [level], by name alone: [MODULE_INFO], and from Elixir 1.15
         * [BEHAVIOUR_INFO], one the module's source writes too.
         */
        fun internals(level: ElixirLanguageLevel): Set<NameArity> =
            if (ERLANG_IMPORT_DROPS_BEHAVIOUR_INFO.isSufficient(level)) INTERNALS else MODULE_INFO

        /** `__info__/1`, which `elixir_erl` adds beside the module's `def`s. */
        val INFO = NameArity("__info__", 1)

        /** The exports `__info__(:functions)` leaves out: [MODULE_INFO], [BEHAVIOUR_INFO] and [INFO]. */
        val NOT_IN_INFO: Set<NameArity> = INTERNALS + INFO

        /** Whether the compilers add [nameArity] beside a module's definitions: [NOT_IN_INFO], [BEHAVIOUR_INFO] only where it may be a [behaviour]. */
        inline fun adds(nameArity: NameArity, behaviour: () -> Behaviour): Boolean =
            nameArity in NOT_IN_INFO && (nameArity != BEHAVIOUR_INFO || behaviour() != Behaviour.None)

        /** What the compilers add beside a module's definitions, as [adds] has it. */
        fun added(behaviour: Behaviour): List<NameArity> = NOT_IN_INFO.filter { adds(it) { behaviour } }

        /** The function Elixir compiles [macro] to and exports: `MACRO-<name>`, taking the caller first. */
        fun macroExport(macro: NameArity): NameArity = NameArity(MACRO_EXPORT_PREFIX + macro.name, macro.arity + 1)

        /** The macro [export] is the [macroExport] of, or `null` where it is a function's. */
        private fun macroOf(export: NameArity): NameArity? =
            if (export.name.startsWith(MACRO_EXPORT_PREFIX)) {
                NameArity(export.name.removePrefix(MACRO_EXPORT_PREFIX), export.arity - 1)
            } else {
                null
            }
    }
}

/** A module's hard deprecations, which `elixir_dispatch:check_deprecated/6` reads once the module is loaded. */
sealed class Deprecations {
    /** @property reasons each `@deprecated` definition's reason */
    data class Known(val reasons: Map<NameArity, String>) : Deprecations()

    /** The module may deprecate definitions, but which, or why, can't be read. */
    data object Unreadable : Deprecations()
}
