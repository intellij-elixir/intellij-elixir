package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.language_level.ElixirLanguageFeature.ALIAS_AS_NIL_REJECTED
import org.elixir_lang.language_level.ElixirLanguageFeature.ALIAS_EXPANDS_ONE_STEP
import org.elixir_lang.language_level.ElixirLanguageFeature.CIRCULAR_MODULE_CHECKED_FIRST
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFMODULE_ALIASES_THROUGH_REQUIRE
import org.elixir_lang.language_level.ElixirLanguageFeature.DIGITS_IN_SIGIL_NAMES
import org.elixir_lang.language_level.ElixirLanguageFeature.DIRECTIVE_WARNS_AT_RUN_TIME
import org.elixir_lang.language_level.ElixirLanguageFeature.ERLANG_IMPORT_DROPS_BEHAVIOUR_INFO
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPLICIT_ALIAS_NEEDS_ELIXIR_MODULE
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_DISCARDS_SPECIAL_FORMS
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_ONLY_MACROS_WITHOUT_INFO
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_OPTION_MISTAKES_WARN
import org.elixir_lang.language_level.ElixirLanguageFeature.INVALID_IMPORT_READS_WHAT_IS_IMPORTED
import org.elixir_lang.language_level.ElixirLanguageFeature.INVALID_MULTI_ALIAS_BASE_RAISES
import org.elixir_lang.language_level.ElixirLanguageFeature.REQUIRE_WARNS_AT_RUN_TIME
import org.elixir_lang.language_level.ElixirLanguageFeature.SIGIL_FILTER_TOLERATES_ANY_NAME
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.lowering.fitsAnAtom
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.Import.Term

/** `alias`, `require` or `import`: `elixir_expand`'s directive clauses. */
internal enum class Directive(val allowed: List<String>) {
    ALIAS(listOf("as", "warn")),
    REQUIRE(listOf("as", "warn")),
    IMPORT(Import.Filter.OPTIONS);

    val atom: String = name.lowercase()

    companion object {
        fun of(name: String): Directive? = entries.firstOrNull { it.atom == name }
    }
}

/** `expand_aliases/4` for the `__aliases__` clause. */
internal fun expandAliasesClause(node: ElixirAst.Alias, state: ExState, env: Env, run: Run): Expansion =
    recordingValue(
        node,
        env,
        run,
        expandAliases(node, state, env, run) { module, s, e ->
            Expansion.Expanded(s, e, Term.Atom(module), run.ast { ElixirAst.Literal.Atom(node.meta, module) })
        },
    )

/** `expand_multi_alias_call/7`. */
internal fun expandMultiAlias(call: ElixirAst.Call, state: ExState, env: Env, run: Run): Expansion {
    val directive = Directive.of((call.callee as ElixirAst.Literal.Atom).name)!!
    val arguments = call.arguments!!
    val multi = arguments.first() as ElixirAst.Call
    val base = multiAliasBase(multi)
    val opts = arguments.getOrNull(1)

    // `case Rest` has no clause for more arguments.
    if (arguments.size > 2) return Expansion.noClauseFor(call)

    when (multiAliasOptionsRaise(opts)) {
        MultiAliasOptionsRaise.NOT_A_LIST -> return Expansion.noClauseFor(opts!!, at = call)
        MultiAliasOptionsRaise.AS -> return Expansion.Error("as_in_multi_alias_call", call)
        null -> {}
    }

    return expandWithoutAliasesReport(base, state, env, run) { baseRef, sb, eb ->
        unknownStop(baseRef, base)?.let { return@expandWithoutAliasesReport it }

        when {
            baseRef is Term.Atom ->
                mapfold(multi.arguments!!, sb, eb, run) { ref, s, e ->
                    val segments = multiAliasSegments(ref) { return@mapfold it }
                        ?: return@mapfold Expansion.Error("expected_compile_time_module", call)
                    val module = multiAliasMember(baseRef.name, segments) ?: return@mapfold Expansion.Unported(ref)

                    expandDirective(directive, call, ElixirAst.Literal.Atom(ref.meta, module), opts, s, e, run)
                }
            INVALID_MULTI_ALIAS_BASE_RAISES.isSufficient(run.level) -> Expansion.Error("invalid_alias", call)
            // `elixir_aliases:concat/1` joins a member to a binary, and crashes on any other base.
            else -> Expansion.Unported(call, raised = baseRef !is Term.Binary && multi.arguments!!.isNotEmpty())
        }
    }
}

/**
 * The segments a ref of a multi-alias appends to its base, as written: `null` for a ref that is neither an alias nor an
 * atom. [stopped] takes the stop at the first segment that isn't an atom: `elixir_aliases:concat/1` joins a binary, which
 * isn't ported, and crashes on anything else.
 */
internal inline fun multiAliasSegments(ref: ElixirAst, stopped: (Expansion.Unported) -> Nothing): List<String>? =
    when (ref) {
        is ElixirAst.Alias -> ref.segments.map {
            (it as? ElixirAst.Literal.Atom)?.name
                ?: stopped(if (it is ElixirAst.Literal.Binary) Expansion.Unported(ref) else Expansion.noClauseFor(it, at = ref))
        }
        is ElixirAst.Literal.Atom -> listOf(ref.name)
        else -> null
    }

/** The module that a ref of [segments] ([multiAliasSegments]) names under [base]; `null` past an atom's length. */
internal fun multiAliasMember(base: String, segments: List<String>): String? = concat(listOf(base) + segments)

/** Whether the options [opts] hold `as:`. */
internal fun hasAs(opts: ElixirAst?): Boolean = (opts as? ElixirAst.ListNode)?.elements?.any { keyOf(it) == "as" } == true

/** Why `expand_multi_alias_call/7` raises on a multi alias's options before it expands a member. */
internal enum class MultiAliasOptionsRaise {
    /** `lists:keymember/3` crashes on options that aren't a list. */
    NOT_A_LIST,

    /** `as_in_multi_alias_call`. */
    AS,
}

/** Why `expand_multi_alias_call/7` raises on the options [opts]; `null` where it doesn't, or there are none. */
internal fun multiAliasOptionsRaise(opts: ElixirAst?): MultiAliasOptionsRaise? =
    when {
        opts == null -> null
        opts !is ElixirAst.ListNode -> MultiAliasOptionsRaise.NOT_A_LIST
        hasAs(opts) -> MultiAliasOptionsRaise.AS
        else -> null
    }

/** Whether `should_warn/3` crashes on [opts]: a `warn:` other than `true` or `false`. */
internal fun crashesShouldWarn(opts: Term): Boolean = opts.keyfind("warn").let { it != null && it != TRUE && it != FALSE }

/** The `alias/1,2`, `require/1,2` and `import/1,2` clauses, with [opts] `null` for the arity-1 head. */
internal fun expandDirective(
    directive: Directive,
    call: ElixirAst.Call,
    ref: ElixirAst,
    opts: ElixirAst?,
    state: ExState,
    env: Env,
    run: Run,
): Expansion {
    noMatchOrGuardScope(call, state, env)?.let { return it }

    val defined = when (val value = metaValue(call.meta, "defined")) {
        null -> null
        is Meta.Value.Atom -> value.name
        else -> return Expansion.Unported(call)
    }

    return expandWithoutAliasesReport(ref, state, env, run) { eRef, sr, er ->
        expandOpts(directive, call, opts, sr, er, run) { eOpts, st, et ->
            unknownStop(eRef, call)?.let { return@expandOpts it }

            when {
                eRef !is Term.Atom -> Expansion.Error("expected_compile_time_module", call)
                // Elixir asks `should_warn/3` only of some directives, such as an `alias` that aliases something.
                crashesShouldWarn(eOpts) -> Expansion.Unported(call)
                else -> {
                    val module = eRef.name
                    val level = run.level

                    val warns = warnsAtRunTime(call, eOpts, et)
                    val directiveWarns = warns && DIRECTIVE_WARNS_AT_RUN_TIME.isSufficient(level)
                    val requireWarns = warns && REQUIRE_WARNS_AT_RUN_TIME.isSufficient(level)

                    // The tracker's call a directive that warns expands to returns the module when it runs.
                    when (directive) {
                        Directive.ALIAS ->
                            alias(call, module, true, eOpts, st, et, defined, run) { aliased ->
                                directiveValue(module, aliased && directiveWarns)
                            }
                        // `defmodule` records the module it defines; nothing is required or loaded.
                        Directive.REQUIRE if defined != null && DEFMODULE_ALIASES_THROUGH_REQUIRE.isSufficient(level) ->
                            alias(call, module, false, eOpts, st, defining(et, defined), null, run) {
                                Term.Atom(module)
                            }
                        Directive.REQUIRE ->
                            ensureLoaded(call, module, et, run)
                                ?: expandRequire(call, module, eOpts, st, et, defined, run) {
                                    directiveValue(module, requireWarns)
                                }
                        Directive.IMPORT ->
                            ensureLoaded(call, module, et, run)
                                ?: import(call, module, eOpts, st, et, defined, run) { imported ->
                                    directiveValue(module, imported && directiveWarns)
                                }
                    }.also { recordingValue(call, env, run, it.withValue(Term.Atom(module))) }
                }
            }
        }
    }
}

/**
 * `should_warn/3` where the lexical tracker is present, and only in a module body, where a directive that warns
 * expands to the tracker's call: unless [opts] say `warn: false`, or say nothing and [call] came from a quote with a
 * `context`.
 */
private fun warnsAtRunTime(call: ElixirAst.Call, opts: Term, env: Env): Boolean =
    env.function == null &&
        when (opts.keyfind("warn")) {
            TRUE -> true
            FALSE -> false
            else -> !hasMetaKey(call.meta, "context")
        }

/** What a directive of [module] expands to: the module, or with [warns] the lexical tracker's call. */
private fun directiveValue(module: String, warns: Boolean): Term = if (warns) NODE else Term.Atom(module)

/** `expand_without_aliases_report/3`: [next] gets the term [ref] expands to, with the state and env after it. */
private fun expandWithoutAliasesReport(
    ref: ElixirAst,
    state: ExState,
    env: Env,
    run: Run,
    next: (Term, ExState, Env) -> Expansion,
): Expansion =
    if (ref is ElixirAst.Alias) {
        expandAliases(ref, state, env, run) { module, s, e -> next(Term.Atom(module), s, e) }
    } else {
        Expander.expand(ref, state, env, run).thenValue { s, e, v -> next(v, s, e) }
    }

/** `expand_aliases/4`: [next] gets the module [node] names. */
private fun expandAliases(
    node: ElixirAst.Alias,
    state: ExState,
    env: Env,
    run: Run,
    next: (String, ExState, Env) -> Expansion,
): Expansion {
    val head = node.segments.first()
    val tail = node.tailAtomNames() ?: return Expansion.Unported(node)

    if (head is ElixirAst.Literal.Atom) {
        return aliasesModule(node, env.aliasTable, run.level)?.let { next(it, state, env) } ?: Expansion.Unported(node)
    }

    return Expander.expand(head, state, env, run).thenValue { s, e, value ->
        unknownStop(value, head)?.let { return@thenValue it }

        if (value is Term.Atom) {
            concat(listOf(value.name) + tail)?.let { next(it, s, e) } ?: Expansion.Unported(node)
        } else {
            Expansion.Error("invalid_alias", node)
        }
    }
}

/**
 * `elixir_aliases:expand_or_concat/4` of [node] through [table]: the module it names, or `null` where [aliasExpansion]
 * gives none.
 */
internal fun aliasesModule(node: ElixirAst.Alias, table: AliasTable, level: ElixirLanguageLevel): String? =
    when (val expansion = aliasExpansion(node, table, level)) {
        is AliasExpansion.Aliased -> expansion.module
        is AliasExpansion.Unaliased -> concat(expansion.names)
        null -> null
    }

/**
 * The module [node], an alias or an atom, names through [table], with `__MODULE__`, alone or leading an alias, read as
 * [enclosing] where it is given, as [moduleRelative] reads it; `null` for any other node.
 */
internal fun moduleOf(
    node: ElixirAst,
    table: AliasTable,
    level: ElixirLanguageLevel,
    enclosing: String? = null,
): String? =
    enclosing?.let { moduleRelative(node, it) } ?: when (node) {
        is ElixirAst.Alias -> aliasesModule(node, table, level)
        is ElixirAst.Literal.Atom -> node.name
        else -> null
    }

/** `E.aliases` and `E.macro_aliases`, the aliases `elixir_aliases` expands an alias through. */
internal data class AliasTable(val aliases: List<Env.Alias>, val macroAliases: List<Env.MacroAlias>) {
    companion object {
        val EMPTY = AliasTable(emptyList(), emptyList())
    }
}

internal val Env.aliasTable: AliasTable get() = AliasTable(aliases, macroAliases)

/** The names of [this]'s segments; `null` where one isn't an atom. */
internal fun ElixirAst.Alias.atomNames(): List<String>? =
    segments.map { (it as? ElixirAst.Literal.Atom)?.name ?: return null }

/** The names of [this]'s segments after its head, which may be any expression; `null` where one isn't an atom. */
internal fun ElixirAst.Alias.tailAtomNames(): List<String>? =
    segments.drop(1).map { (it as? ElixirAst.Literal.Atom)?.name ?: return null }

/**
 * The module [node] names where `__MODULE__` is [module]: [module] for `__MODULE__` alone, and the alias it leads
 * concatenated onto it; `null` for any other node, a segment after it that isn't an atom, or a name past an atom's
 * length.
 */
private fun moduleRelative(node: ElixirAst, module: String): String? =
    when {
        isVariableNamed(node, "__MODULE__") -> module
        node is ElixirAst.Alias && isVariableNamed(node.segments.first(), "__MODULE__") ->
            node.tailAtomNames()?.let { concat(listOf(module) + it) }
        else -> null
    }

/** What `elixir_aliases:expand/4` gives for an alias. */
internal sealed class AliasExpansion {
    /** An atom: the module an alias, or the alias's `alias` meta, names. */
    class Aliased(val module: String) : AliasExpansion()

    /** The list of [names], which no alias applies to. */
    class Unaliased(val names: List<String>) : AliasExpansion()
}

/**
 * `elixir_aliases:expand/4` of [node] through [table]'s aliases, or through its macro aliases when `quote` marked it
 * `alias: false`; `null` for an alias whose head isn't an atom, or where Elixir crashes or never returns.
 */
internal fun aliasExpansion(node: ElixirAst.Alias, table: AliasTable, level: ElixirLanguageLevel): AliasExpansion? {
    val names = node.atomNames() ?: return null
    val head = names.first()

    if (head == "Elixir") return AliasExpansion.Unaliased(names)

    val entries = when (val marked = metaValue(node.meta, "alias")) {
        null -> table.aliases.map { AliasEntry(it.alias, null, it.module) }
        is Meta.Value.Atom ->
            if (marked.name == "false") {
                table.macroAliases.map { AliasEntry(it.alias, it.counter, it.module) }
            } else {
                return AliasExpansion.Aliased(marked.name)
            }
        else -> return null
    }
    // `list_to_atom/1` raises `system_limit` on the name looked up too.
    val lookup = "Elixir.$head".takeIf(::fitsAnAtom) ?: return null
    val module = lookup(lookup, entries, counterOf(node.meta), level) ?: return null

    return when {
        module == lookup -> AliasExpansion.Unaliased(names)
        names.size == 1 -> AliasExpansion.Aliased(module)
        else -> concat(listOf(module) + names.drop(1))?.let(AliasExpansion::Aliased)
    }
}

/**
 * [node], where it is an alias, as `quote` leaves one it can't expand where it is written: marked `alias: false`, with the
 * `quote`'s [counter], so [aliasExpansion] reads it through the aliases that `quote`'s code stores.
 */
internal fun quotedAlias(node: ElixirAst, counter: Env.Counter?): ElixirAst {
    if (node !is ElixirAst.Alias) return node
    val counted = counter?.let { node.meta.ahead(Meta.Key.Entry("counter", counterMetaValue(it))) } ?: node.meta

    return ElixirAst.Alias(counted.ahead(Meta.Key.Entry("alias", Meta.Value.Atom("false"))), node.segments)
}

/** An entry of `E.aliases`, or of `E.macro_aliases`, which only the expansion with [counter] sees. */
private class AliasEntry(val alias: String, val counter: Env.Counter?, val module: String)

/** `elixir_aliases:lookup/3`, or null on a cycle of aliases, where Elixir never returns. */
private tailrec fun lookup(
    name: String,
    entries: List<AliasEntry>,
    counter: Env.Counter?,
    level: ElixirLanguageLevel,
    seen: Set<String> = emptySet(),
): String? {
    ProgressManager.checkCanceled()

    val entry = entries.firstOrNull { it.alias == name } ?: return name

    if (entry.counter != null && entry.counter != counter) return name

    return when {
        !expandsAgain(entry.module, level) -> entry.module
        name in seen -> null
        else -> lookup(entry.module, entries, counter, level, seen + name)
    }
}

/**
 * Whether [lookup] at [level] looks [module], the module an alias gives, up again as a name: below
 * [ALIAS_EXPANDS_ONE_STEP], where it recurses, and only a one-segment module, as an alias's name is one segment.
 */
internal fun expandsAgain(module: String, level: ElixirLanguageLevel): Boolean =
    !ALIAS_EXPANDS_ONE_STEP.isSufficient(level) && module.count { it == '.' } <= 1

/**
 * `elixir_aliases:concat/1` over atom texts: `nil` is skipped, and an `Elixir.` prefix after the first is dropped. The
 * first is a binary when [firstIsBinary], and a binary `"nil"` is a name, not skipped. `null` past an atom's length,
 * where `binary_to_atom/2` raises `system_limit`.
 */
internal fun concat(names: List<String>, firstIsBinary: Boolean = false): String? {
    val first = names.firstOrNull()
    val tail = names.drop(1).filter { it != "nil" }
    val (start, rest) = when {
        first == null -> "Elixir" to emptyList()
        first.startsWith("Elixir.") || first == "Elixir" -> first to tail
        first == "nil" && !firstIsBinary -> "Elixir" to tail
        else -> "Elixir" to listOf(first) + tail
    }

    return (listOf(start) + rest.map(Module::partial)).joinToString(".").takeIf(::fitsAnAtom)
}

/**
 * `expand_opts/6`: expands [opts], then `validate_opts/5`; [next] gets the options' term. `alias` and `require` read
 * `as:` as written (`no_alias_opts/1`).
 */
private fun expandOpts(
    directive: Directive,
    call: ElixirAst.Call,
    opts: ElixirAst?,
    state: ExState,
    env: Env,
    run: Run,
    next: (Term, ExState, Env) -> Expansion,
): Expansion {
    if (opts == null) return next(Term.List(emptyList()), state, env)

    return Expander.expand(opts, state, env, run).thenValue { s, e, value ->
        // `validate_opts/5` can't tell what an unexpanded value holds.
        unknownStop(value, opts)?.let { return@thenValue it }
        if ((value as? Term.List)?.tail != null) return@thenValue Expansion.Unported(opts)

        val eOpts = if (directive == Directive.IMPORT) value else noAliasOpts(opts, value) ?: return@thenValue Expansion.Unported(opts)
        val list = eOpts as? Term.List
        val knownKeys = list?.copy(elements = list.elements.filterNot(Term::hasUnknownKey))

        Import.optionsError(knownKeys ?: eOpts, directive.allowed)?.let { return@thenValue Expansion.Error(it, call) }

        when {
            !eOpts.hasUnknownPart() -> next(eOpts, s, e)
            directive == Directive.IMPORT && list != null && raisesWhateverUnknown(list, run.level) -> next(eOpts, s, e)
            else -> Expansion.Unported(opts)
        }
    }
}

/** Whether `elixir_import` raises on [options] whatever their unknown parts hold. */
private fun raisesWhateverUnknown(options: Term.List, level: ElixirLanguageLevel): Boolean =
    Import.Filter.of(options, level, null).let { it.decided && it.filter is Import.Filter.Invalid }

/**
 * `no_alias_opts/1`: the first `as:` holding an alias names it as written, not through the aliases; `null` where
 * [concat] gives no name.
 */
private fun noAliasOpts(opts: ElixirAst, value: Term): Term? {
    if (opts !is ElixirAst.ListNode || value !is Term.List) return value

    val index = opts.elements.indexOfFirst { keyOf(it) == "as" }.takeIf { it >= 0 } ?: return value
    val alias = (opts.elements[index] as ElixirAst.Tuple).elements[1] as? ElixirAst.Alias ?: return value
    val names = alias.atomNames() ?: return value

    val asWritten = Term.Pair(Term.Atom("as"), Term.Atom(concat(names) ?: return null))

    return Term.List(value.elements.toMutableList().apply { set(index, asWritten) })
}

/** `elixir_aliases:ensure_loaded/3`, outside the parallel compiler: `null` when [module] is loaded. */
private fun ensureLoaded(call: ElixirAst.Call, module: String, env: Env, run: Run): Expansion? {
    if (module == KERNEL) return null

    val checkedFirst = CIRCULAR_MODULE_CHECKED_FIRST.isSufficient(run.level)

    if (checkedFirst && env.module == module) return Expansion.Error("circular_module", call)

    return when (run.exports.of(module)) {
        is ModuleExports.Present -> null
        ModuleExports.Unreadable -> Expansion.Unported(call)
        ModuleExports.Absent ->
            Expansion.Error(
                when {
                    module !in env.contextModules -> "unloaded_module"
                    !checkedFirst && env.module == module -> "circular_module"
                    else -> "scheduled_module"
                },
                call,
            )
    }
}

/**
 * `elixir_aliases:alias/6` from 1.16, and `expand_alias/5` before it, through [storeAlias]. Before 1.16 the module the
 * call's meta says is [defined] is put first in `context_modules`. [value] is given whether a name was aliased.
 */
private inline fun alias(
    call: ElixirAst.Call,
    module: String,
    includeByDefault: Boolean,
    opts: Term,
    state: ExState,
    env: Env,
    defined: String?,
    run: Run,
    value: (aliased: Boolean) -> Term,
): Expansion {
    val level = run.level

    val (table, aliased) = when (val stored = storeAlias(env.aliasTable, module, includeByDefault, opts, counterOf(call.meta), level)) {
        is AliasStored.Error -> return Expansion.Error(stored.reason, call)
        is AliasStored.Stored -> stored.table to stored.aliased
        AliasStored.Untouched -> env.aliasTable to false
    }
    val definingEnv =
        if (defined != null && !DEFMODULE_ALIASES_THROUGH_REQUIRE.isSufficient(level)) defining(env, defined) else env
    val term = value(aliased)

    return Expansion.Expanded(
        state,
        definingEnv.copy(aliases = table.aliases, macroAliases = table.macroAliases),
        term,
        run.ast { escaped(term, call, run) ?: call },
    )
}

/** What [storeAlias] gives for a call. */
internal sealed interface AliasStored {
    /**
     * The table after the call, which aliased a name, or removed the alias keyed by its module where not [aliased]. [keys]
     * are the names it stored or removed, whatever the table held under them before.
     */
    data class Stored(val table: AliasTable, val aliased: Boolean, val keys: Set<String>) : AliasStored

    /** The call stores nothing: from 1.16, a call without `as:` that doesn't alias by default. */
    data object Untouched : AliasStored

    /** The error Elixir raises. */
    data class Error(val reason: String) : AliasStored
}

/**
 * The store rule of `elixir_aliases:alias/6` from 1.16, and `expand_alias/5` before it, over [table]: the alias [opts]'
 * `as:` names, or with [includeByDefault] the last segment of [module]. An alias of [module] to itself removes the
 * alias. A call whose meta holds a [counter] stores a macro alias too.
 */
internal fun storeAlias(
    table: AliasTable,
    module: String,
    includeByDefault: Boolean,
    opts: Term,
    counter: Env.Counter?,
    level: ElixirLanguageLevel,
): AliasStored {
    val asNilRejected = ALIAS_AS_NIL_REJECTED.isSufficient(level)
    val new = when (val option = opts.keyfind("as")) {
        null ->
            when {
                includeByDefault -> implicitAlias(module, level) ?: return AliasStored.Error("invalid_alias_module")
                asNilRejected -> return AliasStored.Untouched
                else -> module
            }
        TRUE, FALSE -> return AliasStored.Error("invalid_alias_for_as")
        is Term.Atom ->
            when {
                option == NIL && !asNilRejected -> module
                isSimpleAlias(option.name) -> option.name
                else -> return AliasStored.Error("invalid_alias_for_as")
            }
        else -> return AliasStored.Error("invalid_alias_for_as")
    }
    val aliases = if (new == module) {
        keydelete(table.aliases, module) { it.alias }
    } else {
        keystore(table.aliases, Env.Alias(new, module)) { it.alias }
    }
    // `store_macro_alias/4` and `remove_macro_alias/3`.
    val macroAliases = when {
        counter == null -> table.macroAliases
        new == module -> keydelete(table.macroAliases, module) { it.alias }
        else -> keystore(table.macroAliases, Env.MacroAlias(new, counter, module)) { it.alias }
    }

    return AliasStored.Stored(AliasTable(aliases, macroAliases), new != module, setOf(new))
}

/**
 * What the `alias`, `require` or `import` [directive] with [arguments] does to [table], each module it names folded
 * through [storeAlias], with its options read as written: [AliasStored.Stored], aliased where any module was, or
 * [AliasStored.Untouched] where every module stores nothing. A module named through `__MODULE__` is read as [enclosing]
 * where it is given, as [moduleOf] reads it. `null` where a module or an option [directiveOptions] reads isn't a literal,
 * or Elixir raises or crashes on the call.
 */
internal fun storedBy(
    directive: Directive,
    arguments: List<ElixirAst>,
    table: AliasTable,
    level: ElixirLanguageLevel,
    enclosing: String? = null,
): AliasStored? {
    val ref = arguments.firstOrNull() ?: return null
    val written = arguments.getOrNull(1)
    if (multiAliasCall(ref) != null && multiAliasOptionsRaise(written) != null) return null
    val modules = modulesNamed(ref, table, level, enclosing) ?: return null
    // Elixir reads the options as it expands each module, so a group of none reads none.
    if (modules.isEmpty()) return AliasStored.Untouched

    val opts = checkedOptions(directive, written) ?: return null
    var result: AliasStored.Stored? = null

    for (module in modules) {
        ProgressManager.checkCanceled()

        when (val stored = storeAlias(result?.table ?: table, module, directive == Directive.ALIAS, opts, null, level)) {
            is AliasStored.Stored ->
                result = AliasStored.Stored(
                    stored.table,
                    stored.aliased || result?.aliased == true,
                    result?.keys.orEmpty() + stored.keys,
                )
            AliasStored.Untouched -> {}
            is AliasStored.Error -> return null
        }
    }

    return result ?: AliasStored.Untouched
}

/**
 * The modules [ref], a directive's first argument, names through [table] in the module [enclosing]: each member of a
 * multi-alias; `null` where one can't be read.
 */
internal fun modulesNamed(ref: ElixirAst, table: AliasTable, level: ElixirLanguageLevel, enclosing: String?): List<String>? =
    when (val multi = multiAliasCall(ref)) {
        null -> moduleOf(ref, table, level, enclosing)?.let(::listOf)
        else -> multiAliased(multi, table, level, enclosing)
    }

/**
 * What the `require` or `import` [directive] without `as:`, with the options [opts] as written, does whatever module it
 * names: [storeAlias] aliases no module such a call names, so it gives a removal or, from 1.16, [AliasStored.Untouched].
 * `null` where the options can't be read, or Elixir raises or crashes on them.
 */
internal fun storedWithoutAs(directive: Directive, opts: ElixirAst?, level: ElixirLanguageLevel): AliasStored? =
    checkedOptions(directive, opts)?.let { storeAlias(AliasTable.EMPTY, ANY_MODULE, false, it, null, level) }

/** The module [storedWithoutAs] names, as its outcome is the same whatever the module. */
private const val ANY_MODULE = "Elixir.AnyModule"

/**
 * [directiveOptions] of [opts], the options of [directive]; `null` where they can't be read, or Elixir raises or crashes
 * on them.
 */
private fun checkedOptions(directive: Directive, opts: ElixirAst?): Term? =
    directiveOptions(opts)?.takeUnless { Import.optionsError(it, directive.allowed) != null || crashesShouldWarn(it) }

/**
 * `expand_multi_alias_call/7`: each module `Base.{A, B.C}` names, the base through [table], `__MODULE__` read as
 * [enclosing] as [moduleOf] reads it, and each ref as written.
 */
internal fun multiAliased(
    multi: ElixirAst.Call,
    table: AliasTable,
    level: ElixirLanguageLevel,
    enclosing: String?,
): List<String>? {
    val base = moduleOf(multiAliasBase(multi), table, level, enclosing) ?: return null

    return multi.arguments!!.map { ref ->
        val segments = multiAliasSegments(ref) { return null } ?: return null

        multiAliasMember(base, segments) ?: return null
    }
}

/**
 * A directive's options as [storeAlias] and [crashesShouldWarn] read them: a literal `as:` or `warn:` as `expand_opts`
 * gives it, an alias in `as:` through [noAliasOpts], and any other value [Term.Unexpanded], which both reject for `as:`
 * and `warn:` and never read for another key. `null` where the options aren't a literal list.
 */
private fun directiveOptions(opts: ElixirAst?): Term? {
    if (opts == null) return Term.List(emptyList())
    if (opts !is ElixirAst.ListNode) return null

    val value = Term.List(
        opts.elements.map { option ->
            val key = keyOf(option) ?: return null
            val written = (option as ElixirAst.Tuple).elements[1]

            Term.Pair(
                Term.Atom(key),
                if (key in READ_OPTIONS && written is ElixirAst.Literal.Atom) Term.Atom(written.name) else Term.Unexpanded,
            )
        },
    )

    return noAliasOpts(opts, value)
}

/** The options [storeAlias] and [crashesShouldWarn] read the values of. */
private val READ_OPTIONS = setOf("as", "warn")

/** [env] with [module], which `defmodule` is defining, first in its `context_modules`. */
private fun defining(env: Env, module: String): Env = env.copy(contextModules = listOf(module) + env.contextModules)

/** `elixir_aliases:last/1`: the name an `alias` of [module] with no `as:` binds, `Elixir.` and its last segment. */
internal fun implicitAlias(module: String, level: ElixirLanguageLevel): String? =
    if (IMPLICIT_ALIAS_NEEDS_ELIXIR_MODULE.isSufficient(level) && !isElixirAlias(module)) {
        null
    } else {
        "Elixir." + module.substringAfterLast('.')
    }

private fun isElixirAlias(name: String): Boolean =
    name.startsWith("Elixir.") && name.removePrefix("Elixir.").firstOrNull()?.let { it in 'A'..'Z' } == true

/** An alias of one segment, as `expand_as` splits it with `string:tokens/2`. */
internal fun isSimpleAlias(name: String): Boolean =
    isElixirAlias(name) && name.removePrefix("Elixir.").split('.').count { it.isNotEmpty() } == 1

/** `expand_require/5`: [module] added to the requires, then aliased only as [opts]' `as:` says. */
private inline fun expandRequire(
    call: ElixirAst.Call,
    module: String,
    opts: Term,
    state: ExState,
    env: Env,
    defined: String?,
    run: Run,
    value: () -> Term,
): Expansion =
    alias(call, module, false, opts, state, env.copy(requires = require(module, env)), defined, run) { value() }

/** `ordsets:add_element/2`. */
private fun require(module: String, env: Env): List<String> =
    if (module in env.requires) env.requires else (env.requires + module).sortedWith(ATOM_ORDER)

/**
 * `elixir_import:import` and the `require` it implies: [module]'s entries in `E.functions` and `E.macros` as the
 * level's `elixir_import` computes them. [value] is given whether anything was imported.
 */
private inline fun import(
    call: ElixirAst.Call,
    module: String,
    opts: Term,
    state: ExState,
    env: Env,
    defined: String?,
    run: Run,
    value: (imported: Boolean) -> Term,
): Expansion {
    val level = run.level
    val exports = run.exports.of(module) as? ModuleExports.Present ?: return Expansion.Unported(call)
    val legacy = !IMPORT_OPTION_MISTAKES_WARN.isSufficient(level)
    val readsImported = INVALID_IMPORT_READS_WHAT_IS_IMPORTED.isSufficient(level)
    val priorFunctions = env.functions.firstOrNull { it.module == module }
    val priorMacros = env.macros.firstOrNull { it.module == module }
    val options = Import.Filter.of(
        opts as? Term.List ?: return Expansion.Unported(call),
        level,
        Import.Imports(priorFunctions?.nameArities.orEmpty().toSet(), priorMacros?.nameArities.orEmpty().toSet()),
    )
    val filter = options.filter
    val selector = options.selector
    val internalsFirst = ERLANG_IMPORT_DROPS_BEHAVIOUR_INFO.isSufficient(level)
    val internals = ModuleExports.internals(level)
    val functions = if (exports.hasInfo || !internalsFirst) exports.functions else exports.functions - internals
    // Before 1.15 `remove_internals` runs on what the options leave instead.
    val removedAfter = if (internalsFirst) emptySet() else internals

    when {
        legacy && options.only.hasDuplicate() -> return Expansion.Error("duplicated_import", call)
        filter is Import.Filter.Invalid -> return Expansion.Error(filter.error.atom, call)
        legacy && options.except.hasDuplicate() -> return Expansion.Error("duplicated_import", call)
        // From 1.17 `filter_sigils(InfoCallback(functions))` crashes; the legs before aren't ported.
        selector == Import.Filter.Selector.SIGILS && !exports.hasInfo ->
            return Expansion.Unported(call, raised = IMPORT_ONLY_MACROS_WITHOUT_INFO.isSufficient(level))
        // `calculate_except` reads the exports, and so crashes on such a name, only without `except:` or a prior entry.
        selector == Import.Filter.Selector.SIGILS &&
            DIGITS_IN_SIGIL_NAMES.isSufficient(level) &&
            !SIGIL_FILTER_TOLERATES_ANY_NAME.isSufficient(level) &&
            listOf(priorFunctions to exports.functions, priorMacros to exports.macros).any { (prior, exported) ->
                (options.except == null || prior == null) && exported.any(::isUnclassifiedSigil)
            } -> return Expansion.Unported(call, raised = true)
    }

    val exported = Import.Imports(functions.toSet(), exports.macros.toSet())

    if (!readsImported) {
        val unexported = options.only.orEmpty().filter { it !in exported.functions && it !in exported.macros }.distinct()

        if (legacy) {
            unexported.firstOrNull()?.let {
                return Expansion.Error("invalid_import", call).apply {
                    invalidImport = Warning.InvalidImport(call, module, it)
                }
            }
        } else {
            unexported.forEach { run.warn(Warning.InvalidImport(call, module, it)) }
        }
    }

    val imported = filter.imports(exported)
    val exceptGiven = options.except != null
    val injectedBy = run.injecting?.takeIf { builtBy(call, it) }
    val newFunctions = if (selector == Import.Filter.Selector.MACROS) {
        env.functions.filter { it.module != module }
    } else {
        calculateKey(module, env.functions, imported.functions, exceptGiven, removedAfter, level, call.meta.origin, injectedBy) {
            return Expansion.Error("special_form_conflict", call)
        }
    }
    val noMacros = !exports.hasInfo && !IMPORT_ONLY_MACROS_WITHOUT_INFO.isSufficient(level)
    val newMacros = when (selector) {
        Import.Filter.Selector.FUNCTIONS -> env.macros.filter { it.module != module }
        Import.Filter.Selector.MACROS if noMacros -> return Expansion.Error("no_macros", call)
        else ->
            calculateKey(module, env.macros, imported.macros, exceptGiven, removedAfter, level, call.meta.origin, injectedBy) {
                return Expansion.Error("special_form_conflict", call)
            }
    }
    val moduleEntries = (newFunctions + newMacros).filter { it.module == module }
    val added = moduleEntries.isNotEmpty()

    if (readsImported && options.only != null) {
        val used = moduleEntries.flatMap { it.nameArities }.toSet()

        options.only.distinct().filterNot { it in used }.forEach { run.warn(Warning.InvalidImport(call, module, it)) }
    }

    val importing = env.copy(functions = newFunctions, macros = newMacros)

    return expandRequire(call, module, opts, state, importing, defined, run) { value(added) }
}

/** An arity-2 `sigil_` name `is_sigil/1` has no clause for from 1.17 until 1.20.0-rc.5. */
private fun isUnclassifiedSigil(nameArity: NameArity): Boolean {
    val letters = nameArity.name.removePrefix("sigil_")

    return nameArity.arity == 2 &&
        letters != nameArity.name &&
        letters.isNotEmpty() &&
        !(letters.length == 1 && letters[0] in 'a'..'z') &&
        letters[0] !in 'A'..'Z'
}

/**
 * `calculate_key/6`, and before 1.17 the end of `calculate/6`: [module]'s entry of [new] less [removed], made by the
 * `import` at [origin], which [injectedBy] injected if it did, put first in [old], or none when that is empty.
 * [conflict] is called for a special form the level raises on.
 */
private inline fun calculateKey(
    module: String,
    old: List<Env.Imports>,
    new: Set<NameArity>,
    exceptGiven: Boolean,
    removed: Set<NameArity>,
    level: ElixirLanguageLevel,
    origin: TextRange,
    injectedBy: ElixirAst.Call?,
    conflict: () -> Nothing,
): List<Env.Imports> {
    val others = old.filter { it.module != module }
    // `calculate_except` subtracts from an entry left empty, which the filter's prior reads as none.
    val leftEmpty = exceptGiven && old.any { it.module == module && it.nameArities.isEmpty() }
    var set = (if (leftEmpty) emptySet() else new).sortedWith(NAME_ARITY_ORDER)

    set = set - removed
    if (set.isEmpty()) return others

    if (IMPORT_DISCARDS_SPECIAL_FORMS.isSufficient(level)) {
        set = set.filterNot { specialForm(it.name, it.arity, level) }
    } else if (set.any { specialForm(it.name, it.arity, level) }) {
        conflict()
    }

    return listOf(Env.Imports(module, set, origin, injectedBy)) + others
}

private fun List<NameArity>?.hasDuplicate(): Boolean = this != null && toSet().size != size

internal fun hasMetaKey(meta: Meta, name: String): Boolean = meta.keys.any { it is Meta.Key.Entry && it.name == name }

/** `lists:keyfind/3`: the value of [meta]'s first entry named [name]. */
internal fun metaValue(meta: Meta, name: String): Meta.Value? =
    meta.keys.firstNotNullOfOrNull { key -> (key as? Meta.Key.Entry)?.takeIf { it.name == name }?.value }
