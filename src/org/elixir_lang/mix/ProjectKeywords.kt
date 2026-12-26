package org.elixir_lang.mix

import com.ericsson.otp.erlang.*
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.descendants
import com.intellij.psi.util.descendantsOfType
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Macro
import org.elixir_lang.NameArity
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.declaration.branchCandidates
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.specialForm
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.lowering.content
import org.elixir_lang.lowering.pieces
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.*
import org.elixir_lang.psi.CallDefinitionClause.capabilities
import org.elixir_lang.psi.CallDefinitionClause.modularChildCalls
import org.elixir_lang.psi.CallDefinitionClause.nameArityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.FOR
import org.elixir_lang.psi.call.name.Function.WITH
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.*
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.bodyIsOwnScope
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.runsInOwnScope
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Two
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.structure_view.element.CallDefinitionHead

/** What a `mix.exs` file's `project/0` returns, read from its source. */
object ProjectKeywords {
    /**
     * The project's `app:`: [Reading.Absent] where the list `project/0` returns is `[]` or pairs without one, as an
     * umbrella root's is; [Reading.Unknown] where the app is not a literal atom or the list is not a literal one.
     */
    @RequiresReadLock
    fun app(mixExs: ElixirFile): Reading<String> =
        keyword(mixExs, "app", Reading.Absent) { (it as? ElixirAtom)?.let(AtomName::of)?.let { app -> Reading.Written(app) } }

    /**
     * The project's `config_path:`, Mix's default when the list `project/0` returns is `[]` or pairs without one;
     * [Reading.Unknown] for any other list. Never [Reading.Absent]: Mix's default is the answer. `Config.Reader` raises
     * on a charlist, so one names no file.
     */
    @RequiresReadLock
    fun configPath(mixExs: ElixirFile): Reading<String> =
        keyword(mixExs, "config_path", Reading.Written(DEFAULT_CONFIG_PATH)) { value ->
            stringText(value)?.let { Reading.Written(it) }
        }

    /**
     * The folders `mix test` reads its tests from in any env, as the project's `test_paths:` writes them, in the order
     * first written: Mix's default `["test"]` where the list `project/0` returns is `[]` or pairs without one, or gives
     * `nil`; [Reading.Unknown] where a list it may be made of ([lists]) can't be read or holds anything but a string.
     * Never [Reading.Absent]: Mix's default is the answer.
     */
    @RequiresReadLock
    fun testPaths(mixExs: ElixirFile): Reading<List<String>> =
        keyword(mixExs, "test_paths", DEFAULT_TEST_PATHS) { value ->
            if (value is ElixirAtomKeyword && AtomName.of(value) == "nil") {
                DEFAULT_TEST_PATHS
            } else {
                lists(value)
                    ?.flatMap { listed -> listed?.elements?.map { element -> stringText(element) ?: return@keyword null } ?: return@keyword null }
                    ?.distinct()
                    ?.let { Reading.Written(it) }
            }
        }

    /**
     * The umbrella's `apps_path:`, relative to its folder: [Reading.Absent] where the project is no umbrella;
     * [Reading.Unknown] where it is no literal string or charlist, as `apps_path: false`, which names no folder.
     */
    @RequiresReadLock
    fun appsPath(mixExs: ElixirFile): Reading<String> =
        keyword(mixExs, "apps_path", Reading.Absent) { value -> literalText(value)?.let { Reading.Written(it) } }

    /**
     * The project's `deps_path:`, relative to its folder: [Reading.Absent] where it gives none, Mix's default `deps`;
     * [Reading.Unknown] where it is no literal string or charlist.
     */
    @RequiresReadLock
    fun depsPath(mixExs: ElixirFile): Reading<String> =
        keyword(mixExs, "deps_path", Reading.Absent) { value -> literalText(value)?.let { Reading.Written(it) } }

    /**
     * The names of the umbrella's `apps:`, which limit its apps to those folders: [Reading.Absent] where it gives none
     * or `nil`, Mix's default; [Reading.Unknown] where it is no literal list of atoms, on which Mix raises.
     */
    @RequiresReadLock
    fun apps(mixExs: ElixirFile): Reading<List<String>> =
        keyword(mixExs, "apps", Reading.Absent) { value ->
            literalList(value, Reading.Absent) { element -> (element as? ElixirAtom)?.let(AtomName::of) }
        }

    /** [value] as a literal list, each element as [read] gives it: [nil] where it is `nil`, `null` where it is neither. */
    private fun <T> literalList(
        value: PsiElement,
        nil: Reading<List<T>>,
        read: (PsiElement) -> T?
    ): Reading<List<T>>? {
        if (value is ElixirAtomKeyword && AtomName.of(value) == "nil") return nil
        val elements = (value as? ElixirList)?.elements() ?: return null

        return Reading.Written(elements.map { element -> read(element) ?: return null })
    }

    /**
     * The text [value], a string or charlist, spells, its escapes decoded as Elixir's tokenizer decodes them; `null` where
     * it is interpolated or no string.
     */
    @RequiresReadLock
    fun literalText(value: PsiElement): String? =
        (value as? ElixirLine)
            ?.let { line -> content(line, line.pieces(), ElixirLanguageLevelResolver.languageLevelFor(line)) }
            ?.let(AtomName::literalText)

    /** The [literalText] of [value] where it is a string, `null` for a charlist, for a reader that raises on one. */
    @RequiresReadLock
    fun stringText(value: PsiElement): String? = (value as? ElixirLine)?.takeUnless { it.isCharList }?.let(::literalText)

    /**
     * What the project's `elixirc_options:` give [option], the [read] of the last that names it, as
     * `Code.compiler_options/1` puts each in turn: [Reading.Absent] where the list `project/0` returns has no
     * `elixirc_options:`, or a literal list of pairs without [option]; [Reading.Unknown] where the options are any other
     * value.
     */
    @RequiresReadLock
    fun <T> elixircOption(mixExs: ElixirFile, option: String, read: (PsiElement) -> Reading.Single<T>): Reading<T> =
        keyword(mixExs, "elixirc_options", Reading.Absent) { value ->
            val entries = value.completeKeywordEntries()
            val written = entries?.lastOrNull { it.name == option }?.value

            when {
                written != null -> read(written)
                entries != null -> Reading.Absent
                else -> null
            }
        }

    /**
     * The folders and files `elixirc_paths:` names in any env, in the order first written: `lib` where the project
     * names none, as Mix does, and [Reading.Unknown] where a list it may be made of ([lists]) can't be read or holds
     * anything but a string. Mix up to 1.19 compiles a charlist path and 1.20 raises on it, so a charlist is Unknown too.
     */
    @RequiresReadLock
    fun elixircPaths(mixExs: ElixirFile): Reading<List<ElixircPath>> =
        keyword(mixExs, "elixirc_paths", Reading.Written(listOf(ElixircPath("lib", testOnly = false)))) { value ->
            lists(value)
                ?.map { listed ->
                    listed?.elements?.map { element -> (stringText(element) ?: return@keyword null) to listed.testOnly }
                        ?: return@keyword null
                }
                ?.flatten()
                ?.groupBy({ it.first }, { it.second })
                ?.map { (path, testOnly) -> ElixircPath(path, testOnly.all { it }) }
                ?.let { Reading.Written(it) }
        }

    /** A [path] `elixirc_paths:` names, as written, and whether it names it only where the env is `:test`. */
    data class ElixircPath(val path: String, val testOnly: Boolean)

    /**
     * What `project/0` says of [name]: the reading of each value it may return ([returnedValues]), one of them where they
     * differ ([Reading.of]).
     */
    @RequiresReadLock
    internal fun <T> keyword(mixExs: ElixirFile, name: String, absent: Reading.Single<T>, read: (PsiElement) -> Reading<T>?): Reading<T> =
        Reading.of(project(mixExs).flatMap(::returnedValues).map { value -> keyword(value as? ElixirList, name, absent, read) })

    /**
     * What [list], one `project/0` may return, says of [name]: [absent] where the list is `[]` or pairs without it, the
     * [read] of its first value where it has one, as Mix keeps a key given twice and reads the first, and
     * [Reading.Unknown] where [read] gives none or the list's pairs can't be read ([completeKeywordEntries]).
     */
    @RequiresReadLock
    private fun <T> keyword(list: ElixirList?, name: String, absent: Reading.Single<T>, read: (PsiElement) -> Reading<T>?): Reading<T> {
        val entries = list?.completeKeywordEntries() ?: return Reading.Unknown
        val value = entries.valueOf(name) ?: return absent

        return read(value) ?: Reading.Unknown
    }

    /** Whether [path], a written `config_path:`, is Mix's default, the only path that may be missing. */
    fun isDefault(path: String): Boolean = path == DEFAULT_CONFIG_PATH

    /**
     * What a `mix.exs` file's `project/0` says of a keyword: a [Single] reading, or [Ambiguous] where the lists it may
     * return read differently.
     */
    sealed interface Reading<out T> {
        /** Each [Single] reading this may be, in the order `project/0` gives them. */
        val candidates: List<Single<T>>

        sealed interface Single<out T> : Reading<T> {
            override val candidates: List<Single<T>> get() = listOf(this)
        }

        data class Written<out T>(val value: T) : Single<T>

        /** The list `project/0` returns is readable and has no such keyword. */
        data object Absent : Single<Nothing>

        /** The keyword, or the list `project/0` returns, can't be read. */
        data object Unknown : Single<Nothing>

        /** Two or more distinct [candidates], one of which `project/0` gives when it runs. */
        @ConsistentCopyVisibility
        data class Ambiguous<out T> internal constructor(override val candidates: List<Single<T>>) : Reading<T> {
            override fun toString(): String = "Ambiguous(${candidates.joinToString()})"
        }

        companion object {
            /**
             * One of [candidates]: each [Ambiguous] flattened into its own, and duplicates merged in first-seen order. The
             * one [Single] left where only one is, and [Unknown] where there are none.
             */
            fun <T> of(candidates: List<Reading<T>>): Reading<T> {
                val distinct = candidates.flatMapTo(LinkedHashSet()) { it.candidates }.toList()

                return when (distinct.size) {
                    0 -> Unknown
                    1 -> distinct.single()
                    else -> Ambiguous(distinct)
                }
            }
        }
    }

    /** Whether a module of `mix.exs` uses `Mix.Project`, which makes it a project Mix reads. */
    internal enum class UsesMixProject {
        YES,
        NO,

        UNKNOWN,
    }

    /** A `defmodule` [definition] of `mix.exs` and whether it [usesMixProject]. */
    internal data class ProjectModule(val definition: Call, val usesMixProject: UsesMixProject)

    /**
     * Each module [mixExs] defines, nested ones included, in file order, with whether it uses `Mix.Project`: each `use`
     * names a module through the aliases in scope at it ([LexicalAliases]). A module written under a call other than a
     * module's, such as an `if`, is defined only where that call runs it, which isn't read, so whether one that may use
     * `Mix.Project` does isn't known; one that doesn't never does. Each module is read only when it is reached.
     */
    @RequiresReadLock
    internal fun projectModules(mixExs: ElixirFile): Sequence<ProjectModule> =
        mixExs.descendantsOfType<Call>().filter(Module::isDefmodule).map { module ->
            ProgressManager.checkCanceled()

            ProjectModule(module, usesMixProject(module))
        }

    private const val DEFAULT_CONFIG_PATH = "config/config.exs"
    private val DEFAULT_TEST_PATHS = Reading.Written(listOf("test"))
    private const val MIX_PROJECT = "Elixir.Mix.Project"

    /**
     * The clauses of `project/0` that Mix's call without arguments may run ([reached]), in the module Mix reads the project
     * of: the first of [projectModules] that uses `Mix.Project`. None where there is no such module, where it defines no
     * `project/0`, as Mix raises, or where a module before it may use `Mix.Project`.
     */
    @RequiresReadLock
    private fun project(mixExs: ElixirFile): List<Call> =
        projectModules(mixExs)
            .firstOrNull { it.usesMixProject != UsesMixProject.NO }
            ?.takeIf { it.usesMixProject == UsesMixProject.YES }
            ?.let { module -> reached(modularChildCalls(module.definition).filter { isProject(it) && it.body() != null }, emptyList(), env = null) }
            .orEmpty()

    /**
     * Whether [call] runs wherever the file or module holding it does: no call holds it but a `defmodule`, as no branch
     * is read.
     */
    @RequiresReadLock
    private fun runsWhereWritten(call: Call): Boolean = call.parents(false).filterIsInstance<Call>().all(Module::isDefmodule)

    /**
     * Whether [module] uses `Mix.Project`: [UsesMixProject.YES] where a [runsWhereWritten] `use` names it, each member of
     * `use Mix.{Project}` included, whatever the other `use`s name; else [UsesMixProject.UNKNOWN] where a `use` names a
     * module that can't be read, or names it but isn't [runsWhereWritten].
     */
    @RequiresReadLock
    private fun usesMixProject(module: Call): UsesMixProject {
        var unknown = false

        for (use in modularChildCalls(module).asSequence().filter(Use::`is`)) {
            ProgressManager.checkCanceled()

            when (LexicalAliases.namesModule(use) { it == MIX_PROJECT }) {
                true -> if (runsWhereWritten(use)) return UsesMixProject.YES else unknown = true
                null -> unknown = true
                false -> Unit
            }
        }

        return if (unknown) UsesMixProject.UNKNOWN else UsesMixProject.NO
    }

    /** Whether [call] defines `project/0`. */
    @RequiresReadLock
    private fun isProject(call: Call): Boolean =
        capabilities(call)?.remoteCallable == true && isDefining(call, NameArity("project", 0))

    /**
     * The values [definition] may return, one for each clause that can give one ([branchCandidates]), read through any
     * branch or parentheses its last expression is. `null` stands for a value that isn't written: `nil`, or a `with`'s
     * unmatched value.
     */
    @RequiresReadLock
    internal fun returnedValues(definition: Call): List<PsiElement?> =
        branchCandidates(definition, definition = true).orEmpty().flatMap(::lastValues)

    /** The values the last of [statements] may give, or `null` where there are no statements to give one. */
    @RequiresReadLock
    private fun lastValues(statements: List<PsiElement>?): List<PsiElement?> {
        ProgressManager.checkCanceled()

        val last = statements?.lastOrNull()?.stripAccessExpressionAndParentheses()

        return last?.let(::branchCandidates)?.flatMap(::lastValues) ?: listOf(last)
    }
}

/**
 * The lists [value], which `project/0` gives a key, may be made of, `null` for one that may be something else: a
 * literal list is itself, a call of one of its module's own functions each list the clauses it may run ([definers]) may
 * return, and `a ++ b` the lists of each side ([joined]). `null` where [value] is none of these. A clause that reaches
 * itself gives none. A clause is read once for each [Known] it may run with and each set of the clauses running that
 * its reading meets, as only those decide its lists, however many calls reach it. Mix calls `project` with no argument,
 * so its parameters hold their defaults.
 */
@RequiresReadLock
internal fun lists(value: PsiElement): List<Listed?>? {
    val defaults = enclosingDefinition(value)?.let { project -> parameterValues(project, emptyList(), env = null) }.orEmpty()

    return lists(value, emptySet(), Known(env = null, defaults), ClauseReads())
}

/** The [env] a clause runs in, `null` for any, and what each of its parameters that is a variable holds, where that is known. */
private data class Known(val env: String?, val parameters: Map<String, Argument>)

/** Each clause's readings with what is [Known] in it ([read]), and the clauses the reading in progress has [met]. */
private class ClauseReads {
    val read = mutableMapOf<Pair<Call, Known>, MutableList<ClauseRead>>()
    var met = mutableSetOf<Call>()
}

/**
 * A clause's [lists], read meeting the clauses [met], of which those [running] were running. Read again with the same of
 * [met] running, it meets the same clauses the same way, so it gives the same lists.
 */
private class ClauseRead(val met: Set<Call>, val running: Set<Call>, val lists: List<Listed?>)

/** A list's [elements], whether it is read only where the env is `:test`, and the list [written] where it is no side of a `++`. */
internal data class Listed(val elements: List<PsiElement>, val testOnly: Boolean, val written: ElixirList?)

/**
 * The lists [value] may be made of, read with what is [known] in the clause holding it: a clause a call chose for
 * `Mix.env()` by an atom pattern runs only in that env, and so does every call it makes.
 */
@RequiresReadLock
private fun lists(value: PsiElement?, running: Set<Call>, known: Known, reads: ClauseReads): List<Listed?>? {
    ProgressManager.checkCanceled()

    return when (val stripped = value?.stripAccessExpressionAndParentheses()) {
        is ElixirList -> listOf(Listed(stripped.elements(), known.env == "test", stripped))
        is Two ->
            if (stripped.functionName() == "++" && confirms(stripped, "Kernel", "++", 2)) joined(stripped, running, known, reads) else null
        is Call -> {
            val arguments = arguments(stripped, known)

            definers(stripped, arguments, known.env).ifEmpty { null }?.flatMap { clause ->
                if (clause in running) {
                    reads.met += clause
                    listOf(null)
                } else {
                    val clauseKnown = Known(known.env ?: chosenEnv(clause, arguments), parameterValues(clause, arguments, known.env))
                    val read = reads.read.getOrPut(clause to clauseKnown) { mutableListOf() }
                    val kept = read.firstOrNull { it.met.filterTo(mutableSetOf()) { met -> met in running } == it.running }

                    if (kept != null) {
                        reads.met += kept.met
                        kept.lists
                    } else {
                        val outer = reads.met
                        reads.met = mutableSetOf(clause)
                        val clauseLists =
                            ProjectKeywords.returnedValues(clause).flatMap { lists(it, running + clause, clauseKnown, reads) ?: listOf(null) }
                        val met = reads.met
                        read += ClauseRead(met, met.filterTo(mutableSetOf()) { it in running }, clauseLists)
                        reads.met = outer.apply { addAll(met) }
                        clauseLists
                    }
                }
            }?.distinct()
        }
        else -> null
    }
}

/**
 * What `a ++ b` may be, read as its two sides' lists rather than every pair of them, which grows as the product of each
 * side's: an element of each list either side may be, compiled outside the test env where both a list holding it and
 * one the other side may be are, and `null` where either side may be something other than a list. Each side's lists
 * are its elements wherever the other side has a list to join, as no reader asks for a whole joined list.
 */
@RequiresReadLock
private fun joined(join: Two, running: Set<Call>, known: Known, reads: ClauseReads): List<Listed?> {
    val left = lists(join.leftOperand(), running, known, reads) ?: return listOf(null)
    val right = lists(join.rightOperand(), running, known, reads) ?: return listOf(null)
    if (left.isEmpty() || right.isEmpty()) return emptyList()

    return (beside(left, right) + beside(right, left)).distinct()
}

/** Each of [lists] as joined to one of [others]: `null` where there is none to join it to, test-only where only those are. */
private fun beside(lists: List<Listed?>, others: List<Listed?>): List<Listed?> {
    val joinable = others.any { it != null }
    val outsideTest = others.any { it != null && !it.testOnly }

    return lists.map { listed -> listed?.takeIf { joinable }?.let { Listed(it.elements, it.testOnly || !outsideTest, written = null) } }
}

/** Whether [argument] is `Mix.env()`. */
@RequiresReadLock
private fun isMixEnv(argument: PsiElement): Boolean =
    (argument.stripAccessExpressionAndParentheses() as? Call)?.let { call ->
        call.isCalling("Mix", "env", 0) && confirms(call, "Mix", "env", 0)
    } == true

/**
 * The env [clause] runs in where it was chosen for a `Mix.env()` of [arguments] whose env isn't known: the atom its
 * patterns say it is ([envs]), as for `defp paths(:dev)`. `null`, any env, where they say none.
 */
@RequiresReadLock
private fun chosenEnv(clause: Call, arguments: List<Argument>): String? =
    given(clause, arguments, env = null)
        ?.let { given -> envs(given, ElixirLanguageLevelResolver.languageLevelFor(clause)).singleOrNull() as? OtpErlangAtom }
        ?.atomValue()

/** What each parameter of [clause] that is a variable holds where it is called with [arguments] in [env], where that is known. */
@RequiresReadLock
private fun parameterValues(clause: Call, arguments: List<Argument>, env: String?): Map<String, Argument> {
    val level = ElixirLanguageLevelResolver.languageLevelFor(clause)

    return given(clause, arguments, env).orEmpty()
        .filter { (_, argument) -> argument.atom || argument.value != null }
        .mapNotNull { (parameter, argument) -> variableName(parameter, level)?.let { it to argument } }
        .toMap()
}

/**
 * Each parameter of [clause] with what it is given where it is called with [arguments] in [env], `null` for one not known:
 * its argument, or its default where the call leaves it out. `null` where the defaults don't cover the call.
 */
@RequiresReadLock
private fun given(clause: Call, arguments: List<Argument>, env: String?): List<Pair<PsiElement, Argument>>? {
    val parameters = parameters(CallDefinitionClause.head(clause))
    if (parameters.size == arguments.size) return parameters.zip(arguments)

    val declared = FunctionSymbol.defaultsClauses(clause).singleOrNull()
        ?.let { declaring -> writtenParameters(CallDefinitionClause.head(declaring)) }
        .orEmpty()
    val binding = declared.map(PsiElement::getText)
    if (declared.size != parameters.size || arguments.size !in ParameterText.arities(binding)) return null

    val passed = ParameterText.positionsReaching(binding, arguments.size).zip(arguments).toMap()

    return parameters.mapIndexed { index, parameter ->
        parameter to (passed[index] ?: argument(default(declared[index]) ?: return null, Known(env, emptyMap())))
    }
}

/** The values [call] may give: each that the clauses it reaches ([definers]) may return, `null` where it reaches none. */
@RequiresReadLock
internal fun calledValues(call: Call): List<PsiElement?>? =
    definers(call, arguments(call, Known(env = null, emptyMap())), env = null).ifEmpty { null }?.flatMap(ProjectKeywords::returnedValues)

/**
 * The clauses of the function [call] calls ([calledFunction]), in the innermost module that holds it, that it may run in
 * [env], `null` for one not known. A head with no body, as default arguments need beside several clauses, runs none.
 */
@RequiresReadLock
private fun definers(call: Call, arguments: List<Argument>, env: String?): List<Call> {
    val nameArity = calledFunction(call) ?: return emptyList()

    return reached(
        Module.enclosing(call.parent)?.let(::modularChildCalls).orEmpty()
            .onEach { ProgressManager.checkCanceled() }
            .filter { isDefining(it, nameArity) && it.body() != null },
        arguments,
        env,
    )
}

/** What the clause reading knows of an argument: its [value] where it is a literal, and whether it is surely an [atom]. */
private data class Argument(val value: OtpErlangObject?, val atom: Boolean) {
    /** Whether this is `Mix.env()` where the env isn't known. */
    val isMixEnv: Boolean get() = atom && value == null
}

/**
 * [call]'s arguments, read with what is [known] in the clause holding it: `Mix.env()` is the atom of its env, or an atom
 * of a name not known, and a parameter is what it holds, unless the clause's body binds its name again.
 */
@RequiresReadLock
private fun arguments(call: Call, known: Known): List<Argument> =
    call.finalArguments().orEmpty().map { argument(it, known) }

@RequiresReadLock
private fun argument(element: PsiElement, known: Known): Argument {
    val value = literal(element)
    val argument = when {
        value != null -> Argument(value, value is OtpErlangAtom)
        isMixEnv(element) -> Argument(null, true)
        else -> held(element, known) ?: Argument(null, false)
    }

    return if (argument.isMixEnv) Argument(known.env?.let(::OtpErlangAtom), true) else argument
}

/** What [element] holds, where it reads a parameter whose value is [known] in the clause holding it. */
@RequiresReadLock
private fun held(element: PsiElement, known: Known): Argument? {
    val name = element.stripAccessExpressionAndParentheses() as? UnqualifiedNoArgumentsCall<*> ?: return null
    val definition = enclosingDefinition(name) ?: return null

    return variableName(name, ElixirLanguageLevelResolver.languageLevelFor(definition))
        ?.let(known.parameters::get)
        ?.takeUnless { isBoundInBody(name, definition) }
}

/**
 * The [clauses] a call with [arguments] in [env] may run, in order, as Elixir runs the first whose patterns all match:
 * a clause one of whose patterns surely fails its argument ([matches]) is skipped, and one whose patterns all surely
 * match ends the search unless it has a guard. A guarded clause, or one any of whose patterns isn't read here, may run,
 * so it is kept and the search goes on.
 */
@RequiresReadLock
private fun reached(clauses: List<Call>, arguments: List<Argument>, env: String?): List<Call> {
    val reached = mutableListOf<Call>()

    for (clause in clauses) {
        ProgressManager.checkCanceled()
        val matched = matches(clause, arguments, env)

        if (matched != false) reached += clause
        if (matched == true && CallDefinitionClause.head(clause)?.stripAccessExpressionAndParentheses() !is When) break
    }

    return reached
}

/**
 * Whether the patterns of [clause] match what it is [given]: `false` where one surely fails, `true` where all surely
 * match, and `null` where that depends on what they are bound to, or where what it is given isn't known. A
 * variable named by several patterns binds one term, so it matches only arguments that are equal ([areOneTerm]), and
 * `Mix.env()` given to several patterns is one env, so it fails where they say two ([envs]).
 */
@RequiresReadLock
private fun matches(clause: Call, arguments: List<Argument>, env: String?): Boolean? {
    val given = given(clause, arguments, env) ?: return null
    val level = ElixirLanguageLevelResolver.languageLevelFor(clause)
    val matched = given.map { (parameter, argument) -> matches(parameter, argument, level) } +
        byVariable(given, level).filter { it.size > 1 }.map(::areOneTerm)

    return when {
        false in matched || envs(given, level).size > 1 -> false
        null in matched -> null
        else -> true
    }
}

/** The arguments of [given] each variable is given, `_` aside, which binds nothing. */
@RequiresReadLock
private fun byVariable(given: List<Pair<PsiElement, Argument>>, level: ElixirLanguageLevel): Collection<List<Argument>> =
    given.groupBy({ (parameter, _) -> variableName(parameter, level) }, { (_, argument) -> argument })
        .filterKeys { it != null && it != "_" }
        .values

/**
 * What the parameters [given] say a `Mix.env()` whose env isn't known is: each literal it is given to, and each value
 * given to a variable it is given to as well.
 */
@RequiresReadLock
private fun envs(given: List<Pair<PsiElement, Argument>>, level: ElixirLanguageLevel): List<OtpErlangObject> =
    (given.mapNotNull { (parameter, argument) -> literal(parameter)?.takeIf { argument.isMixEnv } } +
        byVariable(given, level).filter { held -> held.any { it.isMixEnv } }.flatten().mapNotNull { it.value }).distinct()

/** Whether [arguments] are equal, as two `Mix.env()`s are; `null` where that depends on one whose value isn't known. */
private fun areOneTerm(arguments: List<Argument>): Boolean? = when {
    arguments.all { it.isMixEnv } -> true
    arguments.any { it.value == null } -> null
    else -> arguments.distinct().size == 1
}

/**
 * Whether [parameter] matches [argument], read at [level]: a literal compares by value, an atom fails a pattern that
 * can't be one ([Destructure.canMatchAnAtom]), and a variable matches anything; `null` where that depends on what the
 * pattern or the argument is bound to.
 */
@RequiresReadLock
private fun matches(parameter: PsiElement, argument: Argument, level: ElixirLanguageLevel): Boolean? {
    if (argument.atom && !Destructure.canMatchAnAtom(parameter)) return false
    val pattern = quoted(parameter) ?: return null

    return when {
        isLiteral(pattern) -> argument.value?.let { it == pattern }
        isVariable(pattern, level) -> true
        else -> null
    }
}

/** The name of the variable [parameter] is, read at [level]; `null` where it is no variable. */
@RequiresReadLock
private fun variableName(parameter: PsiElement, level: ElixirLanguageLevel): String? =
    quoted(parameter)?.takeIf { isVariable(it, level) }?.let { ((it as OtpErlangTuple).elementAt(0) as OtpErlangAtom).atomValue() }

/** The patterns of the parameters of a definition's [head], its guard and any default value (`env \\ :prod`) aside. */
@RequiresReadLock
private fun parameters(head: PsiElement?): List<PsiElement> =
    writtenParameters(head).map { if (it.isDefaultArgument()) (it as InMatch).leftOperand() ?: it else it }

@RequiresReadLock
private fun writtenParameters(head: PsiElement?): List<PsiElement> =
    (head?.let(CallDefinitionHead::strip) as? Call)?.let(CallDefinitionHead::parameters)?.toList().orEmpty()

/** The default value of [parameter], as written, `null` where it has none. */
private fun default(parameter: PsiElement): PsiElement? = parameter.takeIf { it.isDefaultArgument() }?.let { (it as InMatch).rightOperand() }

/** `_` and any other variable, but not `__MODULE__` or another special form written so, which is replaced by its value. */
private fun isVariable(quoted: OtpErlangObject, level: ElixirLanguageLevel): Boolean =
    Macro.isVariable(quoted) && !specialForm(((quoted as OtpErlangTuple).elementAt(0) as OtpErlangAtom).atomValue(), 0, level)

/** [element] quoted, where it is a literal this compares by value: an atom, an integer or a string. */
@RequiresReadLock
private fun literal(element: PsiElement): OtpErlangObject? = quoted(element)?.takeIf(::isLiteral)

/** A charlist quotes as a list, so it isn't one. */
private fun isLiteral(quoted: OtpErlangObject): Boolean =
    quoted is OtpErlangAtom || quoted is OtpErlangLong || quoted is OtpErlangBinary

@RequiresReadLock
private fun quoted(element: PsiElement): OtpErlangObject? = (element.stripAccessExpressionAndParentheses() as? Quotable)?.quote()

private fun isDefining(call: Call, nameArity: NameArity): Boolean =
    capabilities(call)?.runtimeFunction == true &&
        nameArityInterval(call, ResolveState.initial())?.name == nameArity.name &&
        FunctionSymbol.takes(call, nameArity.arity)

/**
 * The function of its own module [call] calls: `null` for a remote call, which names another module's, and for a bare
 * name its definition binds first, which is a variable, as in Elixir, whose value is never read.
 */
@RequiresReadLock
private fun calledFunction(call: Call): NameArity? =
    call.takeUnless { it is Qualified || it is UnqualifiedNoArgumentsCall<*> && isBoundBefore(it) }?.nameArity()

/**
 * Whether the bare [name], in the function definition that holds it, is bound before it: by the definition's
 * parameters, by the head of a clause that holds it, as `else deps -> [deps: deps]` binds it, or by a match that every
 * clause or scope holding it also holds ([isClauseOrScope]), a `with` or `for` clause's `<-` binding as a match does,
 * and never in the `else` of a `with` whose clauses hold it ([withOfElse]) or in another element of a list
 * ([isInOneList]). A pattern binds at any depth (`{deps, _} = ...`, `a = deps = ...`). A name read, as a `cond`
 * clause's condition, a guard or a `^` pin reads it, binds nothing ([BindingPattern.binds]). [parameters] are all the
 * head binds in the body: Elixir expands a parameter's default value apart from it.
 */
@RequiresReadLock
private fun isBoundBefore(name: Call): Boolean {
    val definition = enclosingDefinition(name) ?: return false

    return parameters(CallDefinitionClause.head(definition)).any { binds(it, name.functionName()) } || isBoundInBody(name, definition)
}

private fun enclosingDefinition(element: PsiElement): Call? =
    element.parents(withSelf = false).filterIsInstance<Call>().firstOrNull { CallDefinitionClause.`is`(it) }

/** Whether [pattern] binds [variable], at any depth. */
@RequiresReadLock
private fun binds(pattern: PsiElement?, variable: String?): Boolean =
    PsiTreeUtil.collectElementsOfType(pattern, UnqualifiedNoArgumentsCall::class.java)
        .any { it.functionName() == variable && BindingPattern.binds(it) }

/** [isBoundBefore] in the body of [definition], whatever its parameters bind. */
@RequiresReadLock
private fun isBoundInBody(name: Call, definition: Call): Boolean {
    val variable = name.functionName()
    val enclosing = { element: PsiElement -> element.parents(withSelf = false).takeWhile { it !== definition } }
    val level = ElixirLanguageLevelResolver.languageLevelFor(definition)
    val holdingName = enclosing(name).toSet()
    val nameOffset = name.textOffset
    val head = CallDefinitionClause.head(definition)

    return holdingName.filterIsInstance<ElixirStabOperation>().any { binds(it.leftOperand(), variable) } ||
        definition.descendants { it !== head }
            .filter { it is Match || it is InMatch }
            .takeWhile { it.textOffset < nameOffset }
            .any { match -> binds((match as Infix).leftOperand(), variable) && reaches(enclosing(match).toSet(), holdingName, level) }
}

/**
 * Whether a match held by [holdingMatch] binds a name held by [holdingName]: no clause or scope holds the match but not
 * the name ([isClauseOrScope]), no `else` of a `with` holding the match holds the name ([withOfElse]), and the two
 * aren't in one list ([isInOneList]).
 */
private fun reaches(holdingMatch: Set<PsiElement>, holdingName: Set<PsiElement>, level: ElixirLanguageLevel): Boolean {
    val common = holdingName.firstOrNull { it in holdingMatch }

    return holdingMatch.takeWhile { it !== common }.none { isClauseOrScope(it, level) } &&
        holdingName.takeWhile { it !== common }.none { withOfElse(it)?.let(holdingMatch::contains) == true } &&
        common?.let(::isInOneList) != true
}

/**
 * Whether [common], the innermost element holding a match and a name, is in a list, with no call or block between them.
 * Elixir expands each element of a list from the variables before the list, so no element's match binds another's
 * name (`[{:b, a_dep = "~> 1.0"}, a_dep]`).
 */
private fun isInOneList(common: PsiElement): Boolean =
    PsiTreeUtil.getParentOfType(common, ElixirList::class.java, false, Call::class.java, ElixirStabBody::class.java) != null

/**
 * The `with` whose `else` [element] is. Elixir runs that `else` where one of the `with`'s clauses failed to match, so
 * none of them binds there.
 */
private fun withOfElse(element: PsiElement): Call? =
    when (element) {
        is ElixirBlockItem -> element.blockIdentifier.text
        is QuotableKeywordPair -> element.keywordAtom()
        else -> null
    }
        ?.takeIf { it == "else" }
        ?.let { element.selfOrEnclosingMacroCall() }
        ?.takeIf { it !is Qualified && it.functionName() == WITH }

/**
 * Whether variables bound under [element] stay there: an element that [runsInOwnScope], a `with` or `for` clause, or a
 * block keyword, or the body or a block after it, of a call whose body is its own scope at [level] ([bodyIsOwnScope]),
 * as a definition's is. A match in the arguments of a call that opens a body, as in `case deps = x do`, binds outside
 * it, as does one in the `do` block or `do:` of a call known to call a function, which it is given as values.
 */
private fun isClauseOrScope(element: PsiElement, level: ElixirLanguageLevel): Boolean =
    runsInOwnScope(element) || when (element) {
        is QuotableKeywordPair -> opensClauses(element, level)
        is ElixirStab -> (element.parent is ElixirDoBlock || element.parent is ElixirBlockItem) && opensClauses(element, level)
        is Call -> element !is Qualified && element.functionName() in CLAUSE_SCOPES
        else -> false
    }

/** Whether the call whose block holds [element] has a body that is its own scope at [level]. */
private fun opensClauses(element: PsiElement, level: ElixirLanguageLevel): Boolean =
    element.selfOrEnclosingMacroCall()?.let { call -> bodyIsOwnScope(call, level) } == true

private val CLAUSE_SCOPES = setOf(WITH, FOR)

/** The name and arity this call calls. */
private fun Call.nameArity(): NameArity? = functionName()?.let { NameArity(it, resolvedFinalArity()) }
