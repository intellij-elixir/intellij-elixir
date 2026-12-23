package org.elixir_lang.mix

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.package_manager.DepGatherer
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.call.Call

/**
 * @param isDependency whether the `mix.exs` being visited belongs to a dependency; see [Dep.from].
 */
class DepGatherer(private val isDependency: Boolean = false) : DepGatherer() {
    override fun visitFile(file: PsiFile) {
        // Caller (Resolution.packagePsiFileToDepSet) already holds a read lock via runReadAction { ... }.
        // A nested runReadAction here is redundant. Protect from inadvertent calls with
        // assertion.
        assert(ApplicationManager.getApplication().isReadAccessAllowed) {
            "DepGatherer.visitFile must be called under a read lock"
        }
        if (file is ElixirFile) gather(file)
    }

    @RequiresReadLock
    private fun gather(mixExs: ElixirFile) {
        // Each list `project/0` may return names its own `deps:`, and the watcher fetches what any of them declares.
        ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Absent) { value -> depsTuples(value)?.let { ProjectKeywords.Reading.Written(it) } }
            .candidates
            .filterIsInstance<ProjectKeywords.Reading.Written<List<ElixirTuple?>>>()
            .forEach { (tuples) ->
                ProgressManager.checkCanceled()
                tuples.filterNotNull().mapNotNullTo(depSet) { Dep.from(it, isDependency) }
            }
    }

    companion object {
        /**
         * The names of the dependencies [mixExs] declares, read from its source alone, as an index must: each tuple an
         * element of the list `deps:` is or calls for may be ([tuples]) has a first atom, the app Mix loads whatever its
         * requirement or options say. [ProjectKeywords.Reading.Unknown] where any part of that can't be read: a `deps:`
         * that is neither a list nor a call of a function its module defines, a definer that may return something other
         * than a list, or an element that may be something other than a tuple whose first element is a literal atom. A
         * `mix.exs` with no `deps:` declares none. A definer declares each list it may return; each list `project/0` may
         * return is a reading of its own.
         */
        @RequiresReadLock
        fun declared(mixExs: ElixirFile): ProjectKeywords.Reading<Set<String>> =
            ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Written(emptySet())) { value ->
                names(value)?.let { ProjectKeywords.Reading.Written(it) }
            }

        /**
         * Where the deps [mixExs] declares that Mix doesn't fetch are, as written, from its folder: each `path:` dep's
         * path and each `in_umbrella:` dep's folder beside the project, read as for a project the IDE builds whoever's
         * `mix.exs` it is, as Mix reaches them from it. [ProjectKeywords.Reading.Unknown] where `deps:` or one of its tuples
         * can't be read, where a tuple's options or one that places its dep can't be read, and for a `path:` from the home
         * folder, `~`, which the source doesn't say.
         */
        @RequiresReadLock
        fun unfetched(mixExs: ElixirFile): ProjectKeywords.Reading<List<String>> =
            ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Written(emptyList())) { value ->
                depsTuples(value)
                    ?.mapNotNull { tuple ->
                        if (tuple == null) return@keyword null
                        // Read as for no dependency, a tuple gives no dep only where it has no name.
                        val (dep, placementUnknown) = Dep.read(tuple, isDependency = false)
                        if (dep == null || placementUnknown) return@keyword null

                        dep.takeUnless(Dep::fetched)?.path?.also { if (it.startsWith("~")) return@keyword null }
                    }
                    ?.distinct()
                    ?.let { ProjectKeywords.Reading.Written(it) }
            }

        @RequiresReadLock
        private fun names(value: PsiElement): Set<String>? =
            depsTuples(value)?.mapTo(mutableSetOf()) { tuple -> tuple?.let(Dep::nameAtom)?.let(AtomName::of) ?: return null }
    }
}

/**
 * The tuples ([tuples]) the elements of each list a `deps:` [value] may be made of ([lists]) may be: `null` for an
 * element that may be no tuple, and for a list that can't be read. `null` where [value] can't be read as lists.
 */
@RequiresReadLock
private fun depsTuples(value: PsiElement): List<ElixirTuple?>? =
    lists(value)?.flatMap { list -> list?.elements?.flatMap(::tuples) ?: listOf(null) }

/**
 * The tuples a deps-list [element] may be: a tuple is itself, and a call each value the clauses it reaches
 * ([calledValues]) may return. `null` for any other value, and for a call that reaches no clause, as a remote call
 * doesn't.
 */
@RequiresReadLock
private fun tuples(element: PsiElement): List<ElixirTuple?> =
    when (element) {
        is ElixirTuple -> listOf(element)
        is Call -> calledValues(element)?.map { it as? ElixirTuple }
        else -> null
    } ?: listOf(null)
