package org.elixir_lang.expander

import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Import.Term

/**
 * Told of each node [Expander] reaches, before any clause runs, and as it is left. A node the expander built
 * ([org.elixir_lang.lowering.Meta.built]) is neither entered nor left, but its env is reported by [builtIn] and its
 * dispatches are reported.
 */
internal fun interface ExpansionObserver {
    fun entering(node: ElixirAst, state: ExState, env: Env)

    /** [node], which the expander built, is reached in [env], which its dispatches are in. */
    fun builtIn(node: ElixirAst, env: Env) {}

    /**
     * [node], a call or an alias of a macro's output its clauses wrote at [place], its file named, is entered in [env],
     * after [entering]; [body] is where they wrote its `do` body, where it has one.
     */
    fun placed(node: ElixirAst, place: Place.Written, body: Place.Written?, env: Env) {}

    /** [node]'s [expansion], as [Expander.expand] returns it. */
    fun left(node: ElixirAst, expansion: Expansion) {}

    /** [construct] comes to [clause], a `->` clause or an option of its, in [env], before anything of it is checked. */
    fun enteringClause(construct: ElixirAst, clause: ElixirAst, env: Env) {}

    /** Elixir raised in [node], or in a clause entered ([Expansion.raised]); [writtenAt] places a node as [placed] does. */
    fun raised(node: ElixirAst, writtenAt: (ElixirAst) -> Place.Written?) {}

    /**
     * [node] dispatches as [dispatch], once its receiver is expanded and before its arguments are: a call of a
     * function, or of a macro whose expansion is modelled. [called] is what it calls, before `elixir_rewrite:inline/3`.
     */
    fun dispatched(node: ElixirAst, dispatch: Dispatch, called: NamedFunction) {}

    /** [qualifier], the receiver of a remote call or a remote capture, expanded to [value], leaving [env]. */
    fun receiver(qualifier: ElixirAst, value: Term, env: Env) {}

    /** [capture], a capture of a named function, dispatches next: the `&`, which a built capture is not entered as. */
    fun capturing(capture: ElixirAst) {}

    /**
     * `quote` traces the import that [node], a quoted call, name or capture, finds for [name] in [module]: at its one
     * arity for [QuotedImportKind.IMPORTED_FUNCTION] and [QuotedImportKind.IMPORTED_MACRO], and at each arity [module]
     * imports it at, ascending, for [QuotedImportKind.IMPORTED_QUOTED]. A function's [module] and [name] are after
     * `elixir_rewrite:inline/3`, as a [Dispatch]'s are.
     */
    fun quotedImport(node: ElixirAst, kind: QuotedImportKind, module: String, name: String, arities: List<Int>) {}

    /** The struct [node] builds, updates or matches expands as [module]'s, with [keys] given as written. */
    fun structExpanded(node: ElixirAst, module: String, keys: List<String>) {}

    /** [result]'s module loaded, with the [exports] and [struct] Elixir gives it. */
    fun loaded(result: ExpansionResult, exports: ModuleExports, struct: ModuleStruct) {}

    /** [module], which another file's follows loaded, reached by the run's `ensure_compiled` of that file's module. */
    fun reached(module: FollowedModule) {}

    /** A source [module] loaded with [clauses], `null` where it loads with none, as one that doesn't compile does. */
    fun clausesLoaded(module: String, clauses: ModuleClauses?) {}

    /** [defmodule]'s module was queued, but the run ended before compiling it, so its [body] was never expanded. */
    fun uncompiled(defmodule: ElixirAst, body: ElixirAst) {}

    companion object {
        val NONE = ExpansionObserver { _, _, _ -> }
    }
}
