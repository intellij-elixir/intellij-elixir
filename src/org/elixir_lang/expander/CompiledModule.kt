package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.CompiledIdentity
import org.elixir_lang.beam.MacroNameArity
import org.elixir_lang.beam.ReadResult
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.V1
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.AbstractCodeCompileOptions
import org.elixir_lang.expander.DefinitionTable.Entry
import org.elixir_lang.expander.DefinitionTable.Kind
import org.elixir_lang.expander.erl.ErlClauses
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.toOtpErlangList

/**
 * A module read from its `.beam`'s debug info, as [ExpansionResult] is one compiled from source: what it defines, its
 * definitions' clauses and its deprecations. Elixir's compiler stores `elixir_erl` debug info, which holds each
 * definition's clauses. Erlang's stores `erl_abstract_code`, the module's forms, which [ErlClauses] translates: a function
 * the `.beam` exports is a `def`, any other a `defp`.
 *
 * @property module the module's name as atom text
 * @property table what it defines
 * @property clauses each definition's debug info clauses, in order, by its kind, name and arity: each as Elixir quotes
 *   an `fn` clause, `{:->, meta, [args, body]}`, with guards joined into the arguments by `when`, and every node's origin
 *   [TextRange.EMPTY_RANGE]
 * @property deprecations what its `__info__(:deprecated)` lists, as its exports read it
 * @property unread each function of an Erlang module that has no clauses, a stub, one holding a form with no rule or
 *   one whose clauses can't be read, to its kind
 * @property source the debug info its clauses are read from: [ModuleClauses.Source.DBGI], or
 *   [ModuleClauses.Source.ERL] for an Erlang module's
 */
internal data class CompiledModule(
    val module: String,
    val table: DefinitionTable,
    val clauses: Map<MacroNameArity, List<ElixirAst>>,
    val deprecations: Deprecations,
    val unread: Map<NameArity, Kind> = emptyMap(),
    val source: ModuleClauses.Source = ModuleClauses.Source.DBGI,
) {
    companion object {
        /**
         * The module [beam], read from [path], its table at [level], with the [deprecations] its exports'
         * `ModuleExports.Present.deprecated` read; null where the `.beam` can't be read or holds neither debug info.
         */
        fun of(beam: ByteArray, path: String, level: ElixirLanguageLevel, deprecations: Deprecations): CompiledModule? =
            (BeamReader.readResult(beam, path) { fromDebugInfo(it, level, deprecations) } as? ReadResult.Present)?.value
    }
}

/** Each definition's clauses in [modular], a mirror's module, by the kind each stores, name and arity, in source order. */
@RequiresReadLock
internal fun mirroredClauses(modular: Call): Map<MacroNameArity, List<Call>> =
    Modular.callDefinitionClauseCallSequence(modular).mapNotNull { call ->
        ProgressManager.checkCanceled()

        mirroredKey(call)?.let { it to call }
    }.groupBy({ it.first }, { it.second })

/** Each definition's clauses' ranges in [modular], a mirror's module, as [mirroredClauses] gives them. */
@RequiresReadLock
internal fun mirroredRanges(modular: Call): Map<MacroNameArity, List<TextRange>> =
    mirroredClauses(modular).mapValues { (_, calls) -> calls.map { it.textRange } }

/**
 * Where [clause] is in the mirror whose module is [modular] and whose [mirroredRanges] are [ranges]: its clause, or the
 * module where the mirror has no such clause.
 */
@RequiresReadLock
internal fun mirroredRange(clause: CompiledClause, modular: Call, ranges: Map<MacroNameArity, List<TextRange>>): TextRange =
    ranges[clause.key]?.getOrNull(clause.index) ?: modular.textRange

/** The definition a mirror's clause [call] is one of: the kind it stores, its name and arity; `null` for no clause. */
@RequiresReadLock
private fun mirroredKey(call: Call): MacroNameArity? {
    val kind = CallDefinitionClause.definer(call)?.let { storedKind(it.keyword) } ?: return null
    val (name, arities) = CallDefinitionClause.nameArityInterval(call, ResolveState.initial()) ?: return null

    return MacroNameArity(kind.keyword, name, arities.maximum ?: arities.minimum)
}

/** [reader]'s [CompiledModule], its table at [level]; null where a definition can't be read. */
private fun fromDebugInfo(reader: BeamReader, level: ElixirLanguageLevel, deprecations: Deprecations): CompiledModule? {
    val module = reader.atomsResult.valueOrNull?.moduleName() ?: return null
    val debugInfo = reader.debugInfoResult.valueOrNull
    if (debugInfo is AbstractCodeCompileOptions) return fromAbstractCode(reader, module, debugInfo.abstractCode ?: return null, level, deprecations)
    val definitions = (debugInfo as? V1)?.definitions?.definitionList ?: return null
    val table = DefinitionTable(level)
    val bodies = mutableMapOf<MacroNameArity, List<ElixirAst>>()

    for (definition in definitions) {
        ProgressManager.checkCanceled()

        val key = definition.macroNameArity ?: return null
        val clauses = (definition.clausesTerm as? OtpErlangList)?.elements()?.map { it as? OtpErlangTuple ?: return null }
            ?: return null

        if (!put(table, bodies, key, clauses, definition.defaults, CompiledIdentity.generated(definition))) return null
    }

    return CompiledModule(module, table, bodies, deprecations)
}

/**
 * [reader]'s Erlang module [module], with the clauses [ErlClauses] translates its [forms] to, its table at [level], and
 * the functions it gives none, or whose clauses can't be read, [unread][CompiledModule.unread]; null where its exports
 * can't be read.
 */
private fun fromAbstractCode(
    reader: BeamReader,
    module: String,
    forms: OtpErlangList,
    level: ElixirLanguageLevel,
    deprecations: Deprecations,
): CompiledModule? {
    val exported = reader.exportsResult.valueOrNull?.callDefinitionCollection?.mapNotNullTo(HashSet()) { export ->
        export.name?.let { NameArity(it, export.arity.toInt()) }
    } ?: return null
    val table = DefinitionTable(level)
    val bodies = mutableMapOf<MacroNameArity, List<ElixirAst>>()
    val unread = HashMap<NameArity, Kind>()

    for ((nameArity, clauses) in ErlClauses.translate(forms, module, level)) {
        ProgressManager.checkCanceled()

        val kind = if (nameArity in exported) Kind.DEF else Kind.DEFP

        if (clauses == null || !put(table, bodies, MacroNameArity(kind.keyword, nameArity.name, nameArity.arity), clauses, 0, false)) {
            unread[nameArity] = kind
        }
    }

    return CompiledModule(module, table, bodies, deprecations, unread, ModuleClauses.Source.ERL)
}

/**
 * Puts [key] with [defaults], [generated] where the compiler made it, in [table], and its [clauses] in [bodies]; false
 * where a clause can't be read.
 */
private fun put(
    table: DefinitionTable,
    bodies: MutableMap<MacroNameArity, List<ElixirAst>>,
    key: MacroNameArity,
    clauses: List<OtpErlangTuple>,
    defaults: Int,
    generated: Boolean,
): Boolean {
    val at = dbgiHead(key, clauses.firstOrNull() ?: return false) ?: return false
    val arrows = clauses.map { fnClause(it) ?: return false }

    table.put(key.toNameArity(), entry(table, Kind.of(key.macro), at, clauses.size, defaults, generated))
    bodies[key] = arrows

    return true
}

/**
 * An entry of [table] as a compiled module holds it: in source order, its clauses already checked by its compile, and
 * [at], the head it was read with, as its call.
 */
private fun entry(table: DefinitionTable, kind: Kind, at: ElixirAst, clauses: Int, defaults: Int, default: Boolean): Entry =
    Entry(kind, listOf(DefinitionTable.Head(at, table.stored(at), null, null)), clauses, defaults, default, ordered = true, checksClauses = false)

/**
 * The head [key]'s debug info [clause] is written with: a call of [key]'s name, which isn't read as the special form it
 * may name, as an Erlang function's may (`'__aliases__'/0`).
 */
private fun dbgiHead(key: MacroNameArity, clause: OtpErlangTuple): ElixirAst? =
    (ElixirAst.fromOtp(OtpErlangTuple(arrayOf(HEAD, clause.elementAt(0), clause.elementAt(1))), TextRange.EMPTY_RANGE) as? ElixirAst.Call)
        ?.let { ElixirAst.Call(it.meta, ElixirAst.Literal.Atom(it.callee.meta, key.name), it.arguments) }

/**
 * The debug info [clause] `{meta, args, guards, body}` as Elixir quotes an `fn` clause: guards nest as `when`, right to
 * left, after the arguments, as `elixir_utils:extract_splat_guards/1` reads.
 */
private fun fnClause(clause: OtpErlangTuple): ElixirAst? {
    val (meta, arguments, guards, body) = clause.elements()
    val guardList = elementsOf(guards) ?: return null
    val argumentList = elementsOf(arguments) ?: return null
    val head = fnHead(argumentList, guardList)

    return ElixirAst.fromOtp(
        OtpErlangTuple(arrayOf(ARROW, meta, OtpErlangList(arrayOf(OtpErlangList(head.toTypedArray()), body)))),
        TextRange.EMPTY_RANGE,
    )
}

/** An `fn` clause's head: [args], then [guards] nested as `when`, right to left. */
internal fun fnHead(args: List<OtpErlangObject>, guards: List<OtpErlangObject>): List<OtpErlangObject> =
    if (guards.isEmpty()) args else listOf(whenOf(args + guards.reduceRight { guard, nested -> whenOf(listOf(guard, nested)) }))

/** The elements of the list [term], which a list of bytes decodes to an [OtpErlangString] as. */
private fun elementsOf(term: OtpErlangObject): List<OtpErlangObject>? =
    when (term) {
        is OtpErlangList, is OtpErlangString -> term.toOtpErlangList().elements().toList()
        else -> null
    }

private fun whenOf(arguments: List<OtpErlangObject>): OtpErlangTuple =
    OtpErlangTuple(arrayOf(WHEN, OtpErlangList(), OtpErlangList(arguments.toTypedArray())))

private val ARROW = OtpErlangAtom("->")

/** A name no special form has, which [dbgiHead] reads a head's metadata and arguments under. */
private val HEAD = OtpErlangAtom("head")
private val WHEN = OtpErlangAtom("when")
