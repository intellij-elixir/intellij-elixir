package org.elixir_lang.model.psi.atom

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceProvider
import com.intellij.model.search.SearchRequest
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.DelegationPrecedence
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.clauseOrder
import org.elixir_lang.declaration.isDelegation
import org.elixir_lang.declaration.moduleCopy
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.generic_server.GenServerDispatch
import org.elixir_lang.psi.ArgumentPlaces
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.structure_view.element.Delegation

/**
 * Attaches a [NamedAtomReference] to an atom paired with a module whose captured function takes it first, as
 * `on_mount {UserAuth, :ensure}` gives `:ensure` to `UserAuth.on_mount/4`, only where that leads somewhere: any Symbol
 * reference hides the atom's own declaration.
 */
@Suppress("UnstableApiUsage")
internal class HookAtomReferenceProvider : PsiSymbolReferenceProvider {
    @RequiresReadLock
    override fun getReferences(element: PsiExternalReferenceHost, hints: PsiSymbolReferenceHints): Collection<PsiSymbolReference> {
        val atom = element as? ElixirAtom ?: return emptyList()
        val targets = targets(atom).ifEmpty { return emptyList() }

        return listOf(NamedAtomReference(atom, targets))
    }

    /** What [atom] reaches of each function captured beside it. */
    @RequiresReadLock
    private fun targets(atom: ElixirAtom): List<Symbol> {
        val given = Given.atom(quotedAtomValue(atom) ?: return emptyList())

        return Use.besideAtom(atom, Feature.SYMBOL_REFERENCES)
            .flatMap { link ->
                val step = Resolved.step(link, incompleteCode = false)

                reached(step.map(Preferred::found), link.arity, ATOM, given) { delegation ->
                    step.filter { it.found == delegation }.flatMap { behind(it, link.arity, ATOM, given) }
                }
            }
            .distinct()
    }

    /**
     * What a call with [arity] arguments, [given] at [index], reaches of the definitions [found]: clauses, and what is
     * [behind] a `defdelegate`.
     */
    @RequiresReadLock
    private fun reached(found: List<Found>, arity: Int, index: Int, given: Given, behind: (Found) -> List<Symbol>): List<Symbol> =
        found
            // Elixir runs one copy of a module written twice.
            .groupBy { it.moduleCopy() to it.candidate.declaration.name }
            .flatMap { (function, definitions) ->
                val clauses = definitions.sortedBy { it.clauseOrder() }.mapNotNull { it.element as? Call }

                GenServerDispatch.clausesReached(clauses.asSequence(), function.second, arity, index, given, onlyWriting = false)
                    .flatMap { clause ->
                        if (Delegation.`is`(clause)) definitions.filter { it.element == clause }.flatMap(behind)
                        else listOfNotNull(GenServerDispatch.targetFor(clause))
                    }
            }

    /**
     * What a call of [delegation] with [arity] arguments, [given] at [index], reaches behind it. Where only delegations are
     * there, or nothing is, that is its own Symbol, so Go To lands as at a call of it.
     */
    @RequiresReadLock
    private fun behind(delegation: Preferred, arity: Int, index: Int, given: Given): List<Symbol> {
        val call = delegation.found.element as? Call ?: return emptyList()

        if (!DelegationPrecedence.standsIn(delegation.admittedDelegatedTo, Found::isDelegation)) {
            return UseSymbols.navigable(listOf(delegation.found to arity))
        }

        val called = delegation.directlyDelegatedTo
        val passed = called.firstNotNullOfOrNull(delegation::arityPassedTo) ?: arity
        val position = ArgumentPlaces.passedOn(call, arity, index)
        val passing = if (position == null) Given.Unknown else given

        return reached(called, passed, position ?: index, passing) { behind(delegation.behind(it), passed, position ?: index, passing) }
    }

    override fun getSearchRequests(project: Project, target: Symbol): Collection<SearchRequest> = emptyList()

    private companion object {
        /** The index of the atom among the captured function's arguments. */
        const val ATOM = 0
    }
}
