package org.elixir_lang.snapshot

import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.model.psi.impl.targetSymbols
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.call.Visibility
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.preferred
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.DispatchEvents
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.Tokenization
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.psi.ElixirDotInfixOperator
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.operation.capture.NonNumeric
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.reference.CaptureNameArity
import org.elixir_lang.snapshot.CompilerFacts.Fact
import org.elixir_lang.snapshot.CompilerFacts.Position

/**
 * What the plugin answers at each compiler fact about the files under [root], whose positions [elixirVersion]'s
 * tokenizer counted. The `ref` facts at one position are one group, matched when any of them is. Only the
 * declarations [lists] takes, by module and path, are joined to the `def` facts and listed.
 */
@Suppress("UnstableApiUsage")
class CompilerJoin(
    private val project: Project,
    private val root: VirtualFile,
    private val elixirVersion: String,
    private val lists: (module: String, path: String) -> Boolean = { _, _ -> true },
) {
    /** After [MATCHED], in the order an unmatched group takes the first of. */
    enum class Outcome(val text: String) {
        MATCHED("matched"),
        NO_USE("no use"),
        RESOLVED("resolved"),
        UNKNOWN("unknown"),
        ARITY("arity"),
        DEFINER("definer"),
        OTHER("other"),
        NOTHING("nothing"),
    }

    /**
     * A [kind] of fact, one of [KINDS], its [outcome], the [line] that names it, what it names as its [target], its
     * [position], and the declarations the rule that made it [Outcome.MATCHED] accepted, in the order the join read
     * them. A `declaration` holds its own, whatever its outcome; a fact that matched none holds none.
     */
    data class Joined(
        val kind: String,
        val outcome: Outcome,
        val line: String,
        val target: String,
        val position: String,
        val matched: List<Declared> = emptyList(),
    )

    /** An [outcome] and the declarations the rule that decided it matched, none unless it is [Outcome.MATCHED]. */
    private data class Answer(val outcome: Outcome, val matched: List<Declared> = emptyList())

    private class Listed(val module: String, val declaration: Declaration, val line: String, val position: String)

    private val files = mutableMapOf<String, Pair<ElixirFile, Map<Pair<Int, Int>, Int>>?>()

    @RequiresReadLock
    fun join(facts: List<String>): List<Joined> {
        val parsed = facts.mapNotNull { line -> CompilerFacts.parse(line)?.let { it to line } }
        val undefined = parsed.mapNotNull { (fact, _) ->
            (fact as? Fact.Diag)?.takeIf { it.kind == "undefined_function" }?.let {
                Triple(it.path to it.line, it.subject[0], it.subject[1].toInt())
            }
        }.toSet()
        val positioned = parsed.mapNotNull { (fact, line) ->
            when (fact) {
                is Fact.Ref -> Triple(fact.position, fact, line)
                is Fact.Alias -> Triple(fact.position, fact, line)
                else -> null
            }
        }.groupBy({ (position, fact, _) -> fact.javaClass to position }, { (_, fact, line) -> fact to line })
        val defs = parsed.mapNotNull { (fact, line) -> (fact as? Fact.Def)?.let { it to line } }
        val declarations = declarations()

        return buildList {
            for ((key, group) in positioned) add(group(key.second, group, undefined))
            for ((fact, line) in defs) add(joined(outcome(fact, declarations), fact, line))
            for (listed in declarations) {
                val outcome = if (defs.any { (fact, _) -> listed.matches(fact) }) Outcome.MATCHED else Outcome.NOTHING

                add(
                    Joined(
                        "declaration",
                        outcome,
                        listed.line,
                        listed.module,
                        listed.position,
                        listOf(listed.declaration.declared)
                    )
                )
            }
        }
    }

    private fun group(
        position: Position,
        facts: List<Pair<Fact, String>>,
        undefined: Set<Triple<Pair<String, Int>, String, Int>>,
    ): Joined {
        val alias = facts.first().first is Fact.Alias
        val answers = if (alias) {
            facts.map { (fact, line) -> Triple(Answer(outcome(fact as Fact.Alias)), fact, line) }
        } else {
            val found = found(position)

            facts.map { (fact, line) -> Triple(outcome(fact as Fact.Ref, found, undefined), fact, line) }
        }
        val (answer, fact, line) =
            answers.firstOrNull { it.first.outcome == Outcome.MATCHED } ?: answers.minBy { it.first.outcome.ordinal }

        return joined(answer, fact, line)
    }

    private fun joined(answer: Answer, fact: Fact, line: String): Joined {
        val (outcome, matched) = answer

        return when (fact) {
            is Fact.Ref -> Joined(
                "ref",
                outcome,
                line,
                "${fact.module}\t${fact.name}\t${fact.arity}",
                text(fact.position),
                matched
            )
            is Fact.Alias -> Joined("alias", outcome, line, fact.module, text(fact.position), matched)
            is Fact.Def -> Joined("def", outcome, line, fact.module, "${fact.module}:${fact.line}", matched)
            is Fact.Diag -> error("a diag fact is not joined: $line")
        }
    }

    private fun text(position: Position): String = "${position.path}:${position.line}:${position.column}"

    /** The preferred candidates at the use whose call is at [position], or `null` when there is no use. */
    private fun found(position: Position): List<Found>? {
        val (file, offset) = offset(position) ?: return null
        val call = ancestors(file, offset).filterIsInstance<Call>().firstOrNull { offset in starts(it) } ?: return null
        if (call is NonNumeric || CaptureNameArity.of(call) != null) return null
        val use = Use.of(call) ?: return null

        return preferred(use, sourceFor(Feature.SYMBOL_REFERENCES).candidates(use, false), false).map { it.found }
    }

    private fun starts(call: Call): List<Int> =
        listOfNotNull(
            call.functionNameElement()?.textOffset,
            PsiTreeUtil.getChildOfType(call, ElixirDotInfixOperator::class.java)?.textOffset
        )

    private fun outcome(
        fact: Fact.Ref,
        found: List<Found>?,
        undefined: Set<Triple<Pair<String, Int>, String, Int>>,
    ): Answer {
        found ?: return Answer(Outcome.NO_USE)

        val key = Triple(fact.position.path to fact.position.line, fact.name, fact.arity)

        if (fact.kind in DispatchEvents.LOCAL_KINDS && key in undefined) {
            return Answer(if (found.any { it.candidate.applicability.admitted }) Outcome.RESOLVED else Outcome.MATCHED)
        }

        val named = found.filter {
            it.candidate.declaration.name == fact.name && it.declaringModuleName() == fact.module
        }

        val accepted = named.filter {
            it.candidate.applicability.admitted && it.candidate.declaration.arity.accepts(fact.arity)
        }

        return when {
            accepted.isNotEmpty() -> Answer(Outcome.MATCHED, accepted.map { it.candidate.declaration.declared })
            named.any { it.candidate.declaration.arity == ArityKnowledge.Unknown } -> Answer(Outcome.UNKNOWN)
            named.isNotEmpty() -> Answer(Outcome.ARITY)
            found.isNotEmpty() -> Answer(Outcome.OTHER)
            else -> Answer(Outcome.NOTHING)
        }
    }

    /**
     * What the module reference to the whole alias starting at the fact's position resolves to; for a name an `as:`
     * gives, the module that `as:` names; or, where no reference starts there, the module the IDE's symbol lookup finds
     * there: a declaring name's. Each segment's reference covers only that segment, so the whole alias's is the last to
     * end.
     */
    private fun outcome(fact: Fact.Alias): Outcome {
        val (file, offset) = offset(fact.position) ?: return Outcome.NO_USE
        val references = ancestors(file, offset)
            .filter { it.textOffset == offset }
            .flatMap { PsiSymbolReferenceService.getService().getReferences(it).asSequence() }
            .toList()
        val reference = references.filterIsInstance<ModuleReference>().maxByOrNull { it.absoluteRange.endOffset }
        val symbols = reference?.resolveReference()?.filterIsInstance<ModuleSymbol>()
            ?: references.flatMap { it.resolveReference() }.filterIsInstance<AliasSymbol>().ifEmpty { null }
                ?.flatMap(::modulesNamedBy)
            ?: targetSymbols(file, offset).filterIsInstance<ModuleSymbol>().ifEmpty { return Outcome.NO_USE }
        val modules = symbols.map { it.moduleName }

        return when {
            fact.module in modules -> Outcome.MATCHED
            modules.isNotEmpty() -> Outcome.OTHER
            else -> Outcome.NOTHING
        }
    }

    /** The modules the `as:` that gives [symbol] names, as Quick Documentation and Go to Implementation there read them. */
    private fun modulesNamedBy(symbol: AliasSymbol): List<ModuleSymbol> =
        symbol.file.findElementAt(symbol.range.startOffset)
            ?.let(AliasSymbol::modulesNamedAt)
            .orEmpty()
            .mapNotNull(ModuleReference::symbol)

    private fun outcome(fact: Fact.Def, declarations: List<Listed>): Answer {
        val named = declarations.filter { it.module == fact.module && it.declaration.name == fact.name }
        val matching = named.filter { it.matches(fact) }

        return when {
            matching.isNotEmpty() -> Answer(Outcome.MATCHED, matching.map { it.declaration.declared })
            named.any { it.declaration.arity == ArityKnowledge.Unknown } -> Answer(Outcome.UNKNOWN)
            named.any { it.declaration.arity.accepts(fact.arity) } -> Answer(Outcome.DEFINER)
            named.isNotEmpty() -> Answer(Outcome.ARITY)
            else -> Answer(Outcome.NOTHING)
        }
    }

    private fun Listed.matches(fact: Fact.Def): Boolean =
        module == fact.module &&
            declaration.name == fact.name &&
            declaration.capabilities.defines(fact.kind) &&
            declaration.arity.accepts(fact.arity)

    /** Each declaration [lists] takes in the files under [root], once for each name its module has. */
    private fun declarations(): List<Listed> =
        psiFiles().flatMap { file ->
            PsiTreeUtil.findChildrenOfType(file, Call::class.java).filter { Stub.isModular(it) }.flatMap { modular ->
                val (names, clauses) = definitions(modular)

                names.filter { lists(it, path(file)) }.flatMap { module ->
                    clauses.mapNotNull { (clause, declaration) ->
                        declaration?.let {
                            val line = StringUtil.offsetToLineNumber(file.viewProvider.contents, clause.textOffset) + 1
                            val position = "${path(file)}:$line"
                            val fields = listOf(
                                "declaration",
                                module,
                                definer(it.capabilities),
                                it.name,
                                it.arity.text(),
                                position
                            )

                            Listed(module, it, fields.joinToString("\t"), position)
                        }
                    }
                }
            }
        }

    private fun psiFiles(): List<PsiFile> {
        val files = mutableListOf<VirtualFile>()
        VfsUtilCore.iterateChildrenRecursively(root, null) { file ->
            if (!file.isDirectory) files += file
            true
        }

        return files.sortedBy { VfsUtilCore.getRelativePath(it, root) }
            .mapNotNull { PsiManager.getInstance(project).findFile(it) }
    }

    private fun path(file: PsiFile): String = VfsUtilCore.getRelativePath(file.viewProvider.virtualFile, root)!!

    private fun offset(position: Position): Pair<ElixirFile, Int>? {
        val (file, offsets) = files.getOrPut(position.path) {
            val virtualFile = root.findFileByRelativePath(position.path)

            (virtualFile?.let { PsiManager.getInstance(project).findFile(it) } as? ElixirFile)
                ?.let { it to offsets(it, elixirVersion) }
        } ?: return null

        return offsets[position.line to position.column]?.let { file to it }
    }

    private fun ancestors(file: PsiFile, offset: Int): Sequence<PsiElement> =
        generateSequence(file.findElementAt(offset)) { it.parent }.takeWhile { it !is PsiFile }

    companion object {
        val KINDS = listOf("ref", "alias", "def", "declaration")

        /** A count for each (kind, outcome), then each line not matched, as the facts and declarations came. */
        fun lines(joined: List<Joined>): List<String> =
            counts(joined) + joined.filter { it.outcome != Outcome.MATCHED }.map { "${it.outcome.text}\t${it.line}" }

        /**
         * A count for each (kind, outcome), then, for each target not matched with each outcome, how many lines have
         * it and the position of the first, as the facts and declarations came.
         */
        fun grouped(joined: List<Joined>): List<String> =
            counts(joined) + joined.filter { it.outcome != Outcome.MATCHED }
                .groupBy { Triple(it.outcome, it.kind, it.target) }
                .map { (key, group) ->
                    val (outcome, kind, target) = key

                    "${outcome.text}\t$kind\t$target\t${group.size}\t${group.first().position}"
                }

        /** What names a [grouped] line: a count line's kind and outcome, or a group line's outcome, kind and target. */
        fun groupedKey(line: String): String {
            val columns = line.split('\t')

            return columns.dropLast(if (columns.first() in KINDS) 1 else 2).joinToString("\t")
        }

        private fun counts(joined: List<Joined>): List<String> =
            joined.groupingBy { it.kind to it.outcome }.eachCount().entries
                .sortedWith(compareBy({ KINDS.indexOf(it.key.first) }, { it.key.second.ordinal }))
                .map { (key, count) -> "${key.first}\t${key.second.text}\t$count" }

        /**
         * The offset in [file] at each (line, column) [elixirVersion]'s tokenizer counts: the last. An offset no column
         * starts at (inside a code point or a cluster, or in text the tokenizer does not count, such as heredoc
         * indentation) shares its position with the column that starts after it.
         */
        @RequiresReadLock
        fun offsets(file: ElixirFile, elixirVersion: String): Map<Pair<Int, Int>, Int> {
            val text = file.text
            val lines = Tokenization.lines(file, text, ElixirLanguageLevel.of(elixirVersion))

            return (0..text.length).associateBy { offset ->
                val position = lines.position(offset)
                position.line to position.column
            }
        }

        private fun ArityKnowledge.accepts(arity: Int): Boolean = arityInterval()?.contains(arity) == true

        /** The [Definer]s of the keywords a `def` fact names. */
        private val FACT_DEFINERS = CompilerFacts.DEF_KINDS.mapNotNull(Definer::of)

        /** The fact keyword declaring a function or macro of [capabilities]; `?` marks an undecided visibility. */
        private fun definer(capabilities: Capabilities): String {
            val undecided = capabilities.visibility == Visibility.UNDECIDED
            val visibility = if (undecided) Visibility.PUBLIC else capabilities.visibility
            val definer = FACT_DEFINERS.single {
                it.capabilities.compileTime == capabilities.compileTime && it.capabilities.visibility == visibility
            }

            return if (undecided) "${definer.keyword}?" else definer.keyword
        }

        /** Whether a declaration of these capabilities is one [kind] defines; an undecided visibility is either. */
        private fun Capabilities.defines(kind: String): Boolean {
            val defined = Definer.of(kind)?.capabilities ?: return false

            return compileTime == defined.compileTime &&
                (visibility == Visibility.UNDECIDED || visibility == defined.visibility)
        }
    }
}
