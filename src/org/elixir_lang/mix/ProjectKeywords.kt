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
import org.elixir_lang.NameArity
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.declaration.branchCandidates
import org.elixir_lang.expander.LexicalAliases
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
import org.elixir_lang.psi.operation.Two
import org.elixir_lang.psi.scope.variable.ArgumentPattern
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
        val elements = (value as? ElixirList)?.completeElements() ?: return null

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
            ?.let { module ->
                modularChildCalls(module.definition).filter { isProject(it) && it.body() != null }.reached { runs(it, emptyList(), env = null) }
            }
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
 * return, and `a ++ b`, or `[a | b]`, the lists of each side ([joined]). `null` where [value] is none of these. A
 * clause that reaches itself gives none. A clause is read once for each [Known] it may run with and each set of the
 * clauses running that its reading meets, as only those decide its lists, however many calls reach it. Mix calls
 * `project` with no argument, so its parameters hold their defaults.
 */
@RequiresReadLock
internal fun lists(value: PsiElement): List<Listed?>? {
    val defaults = enclosingDefinition(value)?.let { project -> parameterValues(project, emptyList(), env = null) }.orEmpty()

    return lists(value, emptySet(), Known(env = null, defaults), ClauseReads())
}

/** The [env] a clause runs in, `null` for any, and what each of its parameters that is a variable holds, where that is known. */
private data class Known(val env: String?, val parameters: Map<String, Given>)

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

/** A list's [elements], whether it is read only where the env is `:test`, and the list [written] where it is not joined to another. */
internal data class Listed(val elements: List<PsiElement>, val testOnly: Boolean, val written: ElixirList?)

/**
 * The lists [value] may be made of, read with what is [known] in the clause holding it: a clause a call chose for
 * `Mix.env()` by an atom pattern runs only in that env, and so does every call it makes.
 */
@RequiresReadLock
private fun lists(value: PsiElement?, running: Set<Call>, known: Known, reads: ClauseReads): List<Listed?>? {
    ProgressManager.checkCanceled()

    return when (val stripped = value?.stripAccessExpressionAndParentheses()) {
        is ElixirList -> {
            val written = stripped.written()
            val listed = Listed(written.elements.map { it.stripAccessExpressionAndParentheses() }, known.env == "test", stripped)

            // `[a | b]` is `[a] ++ b`.
            if (written.cons == null) listOf(listed) else joined(listOf(listed), lists(written.cons.rightOperand(), running, known, reads))
        }
        is Two ->
            if (stripped.functionName() == "++" && confirms(stripped, "Kernel", "++", 2)) {
                joined(lists(stripped.leftOperand(), running, known, reads), lists(stripped.rightOperand(), running, known, reads))
            } else {
                null
            }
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
 * What `a ++ b` may be, given what [left] and [right] may be, read as its two sides' lists rather than every pair of
 * them, which grows as the product of each side's: an element of each list either side may be, compiled outside the test
 * env where both a list holding it and one the other side may be are, and `null` where either side may be something other
 * than a list. No reader asks for a whole joined list.
 */
private fun joined(left: List<Listed?>?, right: List<Listed?>?): List<Listed?> {
    val leftLists = left ?: listOf(null)
    val rightLists = right ?: listOf(null)
    if (leftLists.isEmpty() || rightLists.isEmpty()) return emptyList()

    return (beside(leftLists, rightLists) + beside(rightLists, leftLists)).distinct()
}

/** Each of [lists] as joined to one of [others]: test-only where only those are. */
private fun beside(lists: List<Listed?>, others: List<Listed?>): List<Listed?> {
    val outsideTest = others.any { it == null || !it.testOnly }

    return lists.map { listed -> listed?.let { Listed(it.elements, it.testOnly || !outsideTest, written = null) } }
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
private fun chosenEnv(clause: Call, arguments: List<Given>): String? =
    given(clause, arguments, env = null)
        ?.let { given -> envs(given).singleOrNull() as? OtpErlangAtom }
        ?.atomValue()

/** What each parameter of [clause] that is a variable holds where it is called with [arguments] in [env], where that is known. */
@RequiresReadLock
private fun parameterValues(clause: Call, arguments: List<Given>, env: String?): Map<String, Given> =
    Destructure.byVariable(given(clause, arguments, env).orEmpty())
        .mapNotNull { (variable, held) -> held.lastOrNull { it != Given.Unknown }?.let { variable to it } }
        .toMap()

/**
 * Each parameter of [clause] with what it is given where it is called with [arguments] in [env], `null` for one not known:
 * its argument, or its default where the call leaves it out. `null` where the defaults don't cover the call.
 */
@RequiresReadLock
private fun given(clause: Call, arguments: List<Given>, env: String?): List<Pair<PsiElement, Given>>? {
    val parameters = parameters(CallDefinitionClause.head(clause))
    if (parameters.size == arguments.size) return parameters.zip(arguments)

    val declared = FunctionSymbol.defaultsClauses(clause).singleOrNull()
        ?.let(CallDefinitionClause::head)
        ?.let(CallDefinitionHead::writtenParameters)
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
private fun definers(call: Call, arguments: List<Given>, env: String?): List<Call> {
    val nameArity = calledFunction(call) ?: return emptyList()

    return Module.enclosing(call.parent)?.let(::modularChildCalls).orEmpty()
        .onEach { ProgressManager.checkCanceled() }
        .filter { isDefining(it, nameArity) && it.body() != null }
        .reached { clause -> runs(clause, arguments, env) }
}

/**
 * [call]'s arguments, read with what is [known] in the clause holding it: `Mix.env()` is the atom of its env, or an atom
 * of a name not known, and a parameter is what it holds, unless the clause's body binds its name again.
 */
@RequiresReadLock
private fun arguments(call: Call, known: Known): List<Given> =
    call.finalArguments().orEmpty().map { argument(it, known) }

@RequiresReadLock
private fun argument(element: PsiElement, known: Known): Given {
    val literal = Destructure.literal(element)
    val argument = when {
        literal != null -> Given.Literal(literal)
        isMixEnv(element) -> Given.AnAtom
        else -> held(element, known) ?: Given.Unknown
    }

    return if (argument == Given.AnAtom && known.env != null) Given.atom(known.env) else argument
}

/** What [element] holds, where it reads a parameter whose value is [known] in the clause holding it. */
@RequiresReadLock
private fun held(element: PsiElement, known: Known): Given? {
    val name = element.stripAccessExpressionAndParentheses() as? UnqualifiedNoArgumentsCall<*> ?: return null
    val definition = enclosingDefinition(name) ?: return null

    return Destructure.variableName(name)
        ?.let(known.parameters::get)
        ?.takeUnless { isBoundInBody(name, definition) }
}

/**
 * Whether [clause] runs for a call with [arguments] in [env], read from what each of its parameters is [given]. `Mix.env()`
 * given to several is one env, so none runs where they say two ([envs]).
 */
@RequiresReadLock
private fun runs(clause: Call, arguments: List<Given>, env: String?): Takes {
    val given = given(clause, arguments, env) ?: return Takes.MAY

    return if (envs(given).size > 1) {
        Takes.CANT
    } else {
        Destructure.runs(clause, given, ::areOneTerm)
    }
}

/**
 * What the parameters [given] say a `Mix.env()` whose env isn't known is: each literal it is given to, and each value
 * given to a variable it is given to as well.
 */
@RequiresReadLock
private fun envs(given: List<Pair<PsiElement, Given>>): List<OtpErlangObject> =
    (given.filter { (_, argument) -> argument == Given.AnAtom }
        .flatMap { (parameter, _) -> Destructure.matched(parameter).mapNotNull(Destructure::literal) } +
        Destructure.byVariable(given).values.filter { Given.AnAtom in it }.flatten().mapNotNull { (it as? Given.Literal)?.value }).distinct()

/** Whether [given] are equal, as two `Mix.env()`s are. */
private fun areOneTerm(given: List<Given>): Takes = when {
    given.all { it == Given.AnAtom } -> Takes.SURELY
    given.any { it !is Given.Literal } -> Takes.MAY
    given.distinct().size == 1 -> Takes.SURELY
    else -> Takes.CANT
}

/** The patterns of the parameters of a definition's [head], its guard and any default value (`env \\ :prod`) aside. */
@RequiresReadLock
private fun parameters(head: PsiElement?): List<PsiElement> =
    head?.let(CallDefinitionHead::writtenParameters).orEmpty().map(Destructure::withoutDefault)

/** The default value of [parameter], as written, `null` where it has none. */
private fun default(parameter: PsiElement): PsiElement? = parameter.takeIf { it.isDefaultArgument() }?.let { (it as InMatch).rightOperand() }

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
 * parameters, by the head of a clause that holds it, as `else deps -> [deps: deps]` binds it, or by a match, or a
 * macro's argument that reaches it ([ArgumentPattern]), that every clause or scope holding it also holds
 * ([isClauseOrScope]), a `with` or `for` clause's `<-` binding as a match does, and never in the `else` of a `with`
 * whose clauses hold it ([withOfElse]) or in another element of a list ([isInOneList]). A pattern binds at any depth
 * (`{deps, _} = ...`, `a = deps = ...`). A name read, as a `cond` clause's condition, a guard or a `^` pin reads it,
 * binds nothing ([BindingPattern.binds]). [parameters] are all the head binds in the body: Elixir expands a parameter's
 * default value apart from it.
 */
@RequiresReadLock
private fun isBoundBefore(name: Call): Boolean {
    val definition = enclosingDefinition(name) ?: return false

    return parameters(CallDefinitionClause.head(definition))
        .flatMap { PsiTreeUtil.collectElementsOfType(it, UnqualifiedNoArgumentsCall::class.java) }
        .any { binds(it, name.functionName()) } || isBoundInBody(name, definition)
}

private fun enclosingDefinition(element: PsiElement): Call? =
    element.parents(withSelf = false).filterIsInstance<Call>().firstOrNull { CallDefinitionClause.`is`(it) }

/** Whether [element] is [variable], written where that binds it. */
@RequiresReadLock
private fun binds(element: PsiElement, variable: String?): Boolean =
    element is UnqualifiedNoArgumentsCall<*> && element.functionName() == variable && BindingPattern.binds(element)

/** [isBoundBefore] in the body of [definition], whatever its parameters bind. */
@RequiresReadLock
private fun isBoundInBody(name: Call, definition: Call): Boolean {
    val variable = name.functionName()
    val enclosing = { element: PsiElement -> element.parents(withSelf = false).takeWhile { it !== definition } }
    val level = ElixirLanguageLevelResolver.languageLevelFor(definition)
    val holdingName = enclosing(name).toSet()
    val nameOffset = name.textOffset
    val head = CallDefinitionClause.head(definition)

    return definition.descendants { it !== head }
        .takeWhile { it.textRange.startOffset < nameOffset }
        .filter { binds(it, variable) }
        .any { bound ->
            reaches(enclosing(bound).toSet(), holdingName, level) &&
                enclosing(bound).filterIsInstance<Call>()
                    .mapNotNull { ArgumentPattern.holding(it, bound) }
                    .all { it.reaches(name) }
        }
}

/**
 * Whether what [holdingMatch] holds binds a name held by [holdingName]: no clause or scope holds the one but not the
 * other ([isClauseOrScope]), no `else` of a `with` holding the match holds the name ([withOfElse]), and the two aren't
 * in one list ([isInOneList]).
 */
private fun reaches(holdingMatch: Set<PsiElement>, holdingName: Set<PsiElement>, level: ElixirLanguageLevel): Boolean {
    val common = holdingName.firstOrNull { it in holdingMatch }

    return holdingMatch.takeWhile { it !== common }.none { isClauseOrScope(it, level) } &&
        holdingName.takeWhile { it !== common }.none { withOfElse(it)?.let(holdingMatch::contains) == true } &&
        common?.let(::isInOneList) != true
}

/**
 * Whether [common], the innermost element holding a match and a name, is in a list, with no call, clause or block
 * between them. Elixir expands each element of a list from the variables before the list, so no element's match binds
 * another's name (`[{:b, a_dep = "~> 1.0"}, a_dep]`).
 */
private fun isInOneList(common: PsiElement): Boolean =
    PsiTreeUtil.getParentOfType(
        common, ElixirList::class.java, false, Call::class.java, ElixirStabOperation::class.java, ElixirStabBody::class.java
    ) != null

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
 * as a definition's is. A match in the `do` block or `do:` of a call known to call a function, which it is given as
 * values, binds outside it.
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
