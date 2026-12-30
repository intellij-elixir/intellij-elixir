package org.elixir_lang.code_insight

import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.keptUntilChanged
import org.elixir_lang.beam.chunk.beam_documentation.Docs
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.beam.decompiler.signatureParameters
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.definition
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.documentation.Documented
import org.elixir_lang.documentation.BeamDocsHelper
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import java.util.TreeSet

/**
 * Given a list of [CallDefinitionClause] calls (potentially multiple clause heads for the same function),
 * groups them by name and selects one representative per function - preferring **bare function heads**
 * (those without a `do` block or keyword) over implementation clauses.
 *
 * A bare function head like `def map_every(enumerable, nth, fun)` has canonical parameter names,
 * while implementation clauses like `def map_every([], nth, _fun) when is_integer(nth) and nth > 1, do: []`
 * have pattern-matched literals and guards that are implementation details.
 *
 * Groups by name, collapsing different arities into one entry, or with [byArity] by name and definition
 * ([ArityInterval.definition]), as a capture offers each arity of a name.
 *
 * @return a map from each group's [Offered] to the best representative clause
 */
fun preferFunctionHeads(clauses: Iterable<Call>, byArity: Boolean = false): Map<Offered, Call> =
    clauses
        .mapNotNull { call -> CallDefinitionClause.nameArityInterval(call, ResolveState.initial())?.let { call to it } }
        .groupBy { (_, nameArityInterval) -> Offered.of(nameArityInterval.name, nameArityInterval.arityInterval, byArity) }
        .mapValues { (_, group) ->
            preferHead(
                group,
                call = { (call, _) -> call },
                definitionOf = { (_, nameArityInterval) -> nameArityInterval.arityInterval.definition() },
                defaultsOf = { (_, nameArityInterval) -> nameArityInterval.arityInterval.defaults() }
            ).first
        }

/** What one completion entry stands for: a function's [name], and with `byArity` its [definition] too. */
data class Offered(val name: String, val definition: Pair<Int, Boolean>?) {
    companion object {
        fun of(name: String, arities: ArityInterval?, byArity: Boolean): Offered =
            Offered(name, arities?.takeIf { byArity }?.definition())
    }
}

/** An entry offered beside a module's clauses, [named] with the [arities] it covers, where those are known. */
class Beside<T>(val named: String, val arities: ArityInterval?, val entry: T)

/**
 * One entry per function name of a module, as completion offers them, or with [byArity] per name and definition: [head]
 * of each [preferFunctionHeads] pick of [clauses], then, for each name, or name and definition, no clause has, the
 * first of [besides].
 */
fun <T> eachNameOnce(
    clauses: Iterable<Call>,
    besides: Iterable<Beside<T>>,
    byArity: Boolean,
    head: (String, Call) -> T
): List<T> {
    val heads = preferFunctionHeads(clauses, byArity)

    return heads.map { (offered, clause) -> head(offered.name, clause) } +
        besides
            .map { Offered.of(it.named, it.arities, byArity) to it.entry }
            .filter { (offered, _) -> offered !in heads }
            .distinctBy { (offered, _) -> offered }
            .map { (_, entry) -> entry }
}

/**
 * One [Signature] per definition among [preferred], in the order found. A definition is a module's name and the
 * function Elixir keys, so a bodiless head with default arguments and the clauses below it are one, as are a head's
 * defaults and an override of the arity they key, and `foo/1` and `foo/2`, or the `foo/2` of two modules, are two. A
 * declaration of no known identity, as one of an open arity, is a definition alone. A definition is named by the
 * signature Elixir records for it; where none is recorded, it is shown by its bare function head, else by the clause
 * that declares the most defaults, else by the first. A head that several modules inject, showing the same parameters
 * in each, is shown once, with the arities of each.
 */
@RequiresReadLock
fun signatures(preferred: List<Preferred>): List<Signature> {
    // Each arity of a name is its own definition, and each asks its module for the same replaced finds.
    val replacedByModule = mutableMapOf<Triple<PsiElement, String?, String>, List<Found>>()
    val replacedOf = { found: Found ->
        val name = found.candidate.declaration.name

        Documented.modular(found)
            ?.let { modular ->
                val module = found.declaringModuleName()

                replacedByModule.getOrPut(Triple(modular, module, name)) {
                    sourceFor(Feature.PARAMETER_INFO).replaced(modular, module, name).orEmpty()
                }
            }
            .orEmpty()
    }

    return preferred
        // The clauses a macro's loop injects are equal finds, each with every clause stored at its place.
        .distinctBy { it.found }
        .mapNotNull { Signature.of(it.found)?.let { signature -> signature to it.found } }
        .groupBy { (_, found) -> found.definition() }
        .map { (definition, group) ->
            val recorded = recordedSignature(group, definition.identity, replacedOf)
                ?: return@map preferHead(group, call = { it.second.element as? Call }, defaultsOf = { it.first.defaults }).first to group
            // Elixir's merge keeps only the first clause's defaults, so a call binds by the clause that declares them.
            val (declaring) = group.maxBy { it.first.defaults }

            declaring.copy(
                parameters = recorded.parameters,
                namesRecorded = recorded.namesRecorded,
                binding = declaring.parameters,
                // An arity its defaults add stays the function's where a clause that declares none replaces the largest.
                arities = group.flatMap { it.first.arities }.distinct(),
                beamLanguage = recorded.beamLanguage,
            ) to group
        }
        .groupSharing { (signature, group) -> group.map { (_, found) -> signature.parameters to found.element } }
        .map { same -> same.first().first.copy(arities = same.flatMap { it.first.arities }.distinct()) }
}

/**
 * These in groups, those that share one of their [keys] being together, as are two that share none but each share one
 * with a third; the groups in the order of their first members.
 */
internal fun <T> Iterable<T>.groupSharing(keys: (T) -> Iterable<Any>): List<List<T>> {
    val groups = mutableListOf<MutableList<T>>()
    val indexOf = HashMap<Any, Int>()

    for (each in this) {
        val own = keys(each).toSet()
        val sharing = own.mapNotNullTo(TreeSet()) { indexOf[it] }
        val index = sharing.pollFirst() ?: groups.size.also { groups.add(mutableListOf()) }

        groups[index].add(each)
        own.associateWithTo(indexOf) { index }
        for (joined in sharing) {
            groups[index].addAll(groups[joined])
            groups[joined].clear()
            indexOf.replaceAll { _, at -> if (at == joined) index else at }
        }
    }

    return groups.filter { it.isNotEmpty() }
}

/**
 * The signature Elixir records for the one definition [group] declares: for source, the one its clauses give in source
 * order, by the same rule for a private function, which Elixir records none for; for a `.beam`, the one its `Docs`
 * chunk holds, as Quick Documentation titles it. `null` where no signature is recorded.
 */
private fun recordedSignature(
    group: List<Pair<Signature, Found>>,
    identity: NameArity?,
    replacedOf: (Found) -> List<Found>
): RecordedSignature? {
    val first = group.first().second
    val (name, full) = identity ?: return null

    return when (first.candidate.declaration.declared) {
        // The `Docs` chunk's signature at the definition's full arity, which is what keys it, read without decompiling.
        is Declared.Compiled ->
            (first.head.written as? BeamCallDefinition)?.let { head ->
                val kept = head.containingFile.virtualFile?.let(::keptDocs)

                kept?.docs
                    ?.let { docs -> BeamDocsHelper.signatures(docs, head, name, full).firstOrNull() }
                    ?.let { text ->
                        RecordedSignature(signatureParameters(text), text, namesRecorded = true, beamLanguage = kept.beamLanguage)
                    }
                    // A signature that is no call, as an operator's `left <~> right`, names no parameters to read.
                    ?.takeIf { full in ParameterText.arities(it.parameters) }
            }
        is Declared.Source -> RecordedSignature.ofOverridden(group.map { it.second }, full, replacedOf(first))
    }
}

/** The `Docs` chunk of [file], a `.beam`, kept on it until it changes: each completion item reads its signature apart. */
private fun keptDocs(file: VirtualFile): KeptDocs =
    file.keptUntilChanged(DOCS) {
        // `docs` and `beamLanguage` decode when read, so a malformed chunk is caught as the reader's other failures are
        BeamReader.read(file) { reader -> reader.documentation?.let { KeptDocs(it.docs, it.beamLanguage) } } ?: KeptDocs(null, null)
    }

/**
 * A `.beam`'s [docs] and the language its `Docs` chunk records as having written them. A `.beam` with no `Docs` chunk
 * is kept as one too, so it is not read again.
 */
private class KeptDocs(val docs: Docs?, val beamLanguage: String?)

private val DOCS = Key.create<Pair<Long, KeptDocs>>("elixir.beam.docs")

/**
 * The clause that speaks for a function: the bare function head (no `do` block or keyword) if there is one, else the
 * clause that declares the most defaults among those of the first clause's [definitionOf], else the first. Completion,
 * whose group is a name, and Parameter Info, whose group is one definition, both choose by this.
 */
private fun <T> preferHead(
    group: List<T>,
    call: (T) -> Call?,
    definitionOf: (T) -> Any? = { null },
    defaultsOf: (T) -> Int
): T =
    group.firstOrNull { call(it)?.hasDoBlockOrKeyword() == false }
        ?: group.filter { definitionOf(it) == definitionOf(group.first()) }.maxBy(defaultsOf)
