package org.elixir_lang.mix

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.package_manager.DepGatherer
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.elements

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
         * element of the list `deps:` calls for may be ([tuples]) has a first atom, the app Mix loads whatever its
         * requirement or options say. [ProjectKeywords.Reading.Unknown] where any part of that can't be read: a `deps:`
         * that isn't a call of a function its module defines, a definer that may return something other than a list, or
         * an element that may be something other than a tuple whose first element is a literal atom. A `mix.exs` with no
         * `deps:` declares none. A definer declares each list it may return; each list `project/0` may return is a reading
         * of its own.
         */
        @RequiresReadLock
        fun declared(mixExs: ElixirFile): ProjectKeywords.Reading<Set<String>> =
            ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Written(emptySet())) { value ->
                names(value)?.let { ProjectKeywords.Reading.Written(it) }
            }

        @RequiresReadLock
        private fun names(value: PsiElement): Set<String>? =
            depsTuples(value)?.mapTo(mutableSetOf()) { tuple -> tuple?.let(Dep::nameAtom)?.let(AtomName::of) ?: return null }
    }
}

/**
 * The tuples ([tuples]) the elements of each list a `deps:` [value] may give may be, each list one its [definers] may
 * return: `null` for an element that may be no tuple, and for a list that isn't a list as written. `null` where [value]
 * is no call of a function the module holding it defines.
 */
@RequiresReadLock
private fun depsTuples(value: PsiElement): List<ElixirTuple?>? =
    (value as? Call)?.let(::calledValues)?.flatMap { list -> (list as? ElixirList)?.elements()?.flatMap(::tuples) ?: listOf(null) }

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
