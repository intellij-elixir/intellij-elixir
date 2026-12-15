package org.elixir_lang.mix

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.descendantsOfType
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.branchCandidates
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.lowering.content
import org.elixir_lang.lowering.pieces
import org.elixir_lang.psi.CallDefinitionClause.capabilities
import org.elixir_lang.psi.CallDefinitionClause.modularChildCalls
import org.elixir_lang.psi.CallDefinitionClause.nameArityInterval
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirLine
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.completeKeywordEntries
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.valueOf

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
     * The folders `mix test` reads its tests from, as the project's `test_paths:` writes them: Mix's default `["test"]`
     * where the list `project/0` returns is `[]` or pairs without one, or gives `nil`; [Reading.Unknown] where it is no
     * literal list of strings. Never [Reading.Absent]: Mix's default is the answer.
     */
    @RequiresReadLock
    fun testPaths(mixExs: ElixirFile): Reading<List<String>> =
        keyword(mixExs, "test_paths", DEFAULT_TEST_PATHS) { value -> literalList(value, DEFAULT_TEST_PATHS, ::stringText) }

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
     * What `project/0` says of [name]: the reading of each value it may return ([returnedValues]), one of them where they
     * differ ([Reading.of]).
     */
    @RequiresReadLock
    internal fun <T> keyword(mixExs: ElixirFile, name: String, absent: Reading.Single<T>, read: (PsiElement) -> Reading<T>?): Reading<T> {
        val definition = project(mixExs) ?: return Reading.Unknown

        return Reading.of(returnedValues(definition).map { value -> keyword(value as? ElixirList, name, absent, read) })
    }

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
     * The first `project/0` definition of the module Mix reads the project of, the clause Mix calls as it takes no
     * argument: the first of [projectModules] that uses `Mix.Project`. `null` where there is none, where it defines no
     * `project/0`, as Mix raises, or where a module before it may use `Mix.Project`.
     */
    @RequiresReadLock
    private fun project(mixExs: ElixirFile): Call? =
        projectModules(mixExs)
            .firstOrNull { it.usesMixProject != UsesMixProject.NO }
            ?.takeIf { it.usesMixProject == UsesMixProject.YES }
            ?.let { modularChildCalls(it.definition).firstOrNull(::isProject) }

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
        capabilities(call)?.remoteCallable == true &&
            nameArityInterval(call, ResolveState.initial())?.let { (name, arityInterval) ->
                name == "project" && arityInterval.contains(0)
            } == true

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
