package org.elixir_lang.declaration

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveResult
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.Delegation

/**
 * What a reference resolves to: the step's survivors at its use, of which the valid ones may be its target. The others
 * stay candidates, offered by `multiResolve` to explain why a use does not compile, but are never its target.
 */
object Resolved {
    /**
     * The step's answer at [use] from [feature]'s source: each candidate with what it delegates to. Only the candidates
     * the use [reaches] and [among] keeps are preferred, so one it cannot reach does not displace the arity it can.
     * Each is where it is written as far as [locates] says; a caller that reads only whether one is valid needs no place.
     */
    @RequiresReadLock
    fun step(
        use: Use,
        incompleteCode: Boolean,
        bound: Boolean = false,
        feature: Feature = Feature.SYMBOL_REFERENCES,
        locates: Location = feature.readsLocation,
        among: (Found) -> Boolean = { true }
    ): List<Preferred> = answer(use, incompleteCode, bound, feature, locates, among).preferred

    /**
     * [step] at [use] from [feature]'s source, and why its holding nothing valid may not prove the use reaches nothing,
     * the source's [Answer.absence].
     */
    @RequiresReadLock
    fun answer(
        use: Use,
        incompleteCode: Boolean,
        bound: Boolean = false,
        feature: Feature = Feature.SYMBOL_REFERENCES,
        locates: Location = feature.readsLocation,
        among: (Found) -> Boolean = { true },
    ): Step {
        if (namesVariable(incompleteCode, bound)) return Step(emptyList(), absence = null)

        val read = read(use, incompleteCode, bound, feature, locates, among, sourceFor(feature))

        return Step(preferred(use, read.found, incompleteCode, bound), read.absence)
    }

    /** What [step] prefers among at [use], read as [answer] reads it, unpreferred. */
    @RequiresReadLock
    fun candidates(
        use: Use,
        incompleteCode: Boolean,
        feature: Feature,
        locates: Location = feature.readsLocation,
        among: (Found) -> Boolean,
        source: CandidateSource = sourceFor(feature)
    ): List<Found> = read(use, incompleteCode, bound = false, feature, locates, among, source).found

    /**
     * [source]'s answer at [use], its finds those the use [reaches], [feature] takes and [among] keeps, where each is
     * written ([CandidateSource.located]) as far as [locates] says.
     */
    @RequiresReadLock
    private fun read(
        use: Use,
        incompleteCode: Boolean,
        bound: Boolean,
        feature: Feature,
        locates: Location,
        among: (Found) -> Boolean,
        source: CandidateSource,
    ): Answer {
        val answer = source.answer(use, incompleteCode)
        val taken = answer.found.filter { reaches(use, it) && takes(feature, it.uncertain, bound) && among(it) }

        return Answer(if (locates == Location.NONE) taken else located(use, source, taken, locates), answer.absence)
    }

    /** A use's [preferred] candidates, and why their holding nothing valid may not prove it reaches nothing, [absence]. */
    data class Step(val preferred: List<Preferred>, val absence: Uncertain?)

    /**
     * [taken] where [source] finds each written, read in [place]. A clause that writes several of a `.beam`'s exports, as
     * one with defaults does, is one find, valid where any of them is.
     */
    @RequiresReadLock
    private fun located(use: Use, source: CandidateSource, taken: List<Found>, place: Location): List<Found> =
        taken.flatMap { source.located(use, it, place) }
            .groupBy { it.copy(candidate = it.candidate.copy(applicability = Applicability.VALID)) }
            .values
            .map { same -> same.firstOrNull { it.candidate.applicability == Applicability.VALID } ?: same.first() }

    /** [sourceFor]([feature])'s written names of [call] that [feature] takes, by [step]'s rule: a name is no variable's use. */
    @RequiresReadLock
    fun writtenNames(call: Call, feature: Feature): List<WrittenName> =
        sourceFor(feature).writtenNames(call).filter { takes(feature, it.uncertain, bound = false) }

    /**
     * [sourceFor]([feature])'s visible at [position] that [feature] takes, by [step]'s rule: a position offers names, so
     * no variable binds the one used.
     */
    @RequiresReadLock
    fun visible(position: CompletionPosition, feature: Feature): List<Visible> =
        sourceFor(feature).visible(position).filter { takes(feature, it.uncertain, bound = false) }

    /**
     * Whether [feature] takes what is marked [uncertain]: a definition that may not be Elixir's only where its rule takes
     * one, and an index find, only a definition of the name somewhere, not where a variable binds the name ([bound]);
     * anything else.
     */
    internal fun takes(feature: Feature, uncertain: Uncertain?, bound: Boolean): Boolean =
        when (uncertain) {
            null, Uncertain.STOP, Uncertain.OPAQUE, Uncertain.UNREACHED -> true
            Uncertain.SEVERAL, Uncertain.UNCHOSEN -> feature.takesUncertain
            Uncertain.INDEX -> feature.takesUncertain && !bound
            // An absence's marks, which no find or written name carries.
            Uncertain.MODULE, Uncertain.NO_EXPANSION, Uncertain.UNPLACED, Uncertain.ASSUMED -> true
        }

    /** Whether [found] is a definition the module holds, or one the name index finds, not what it imports. */
    fun inModule(found: Found): Boolean = found.candidate.reach.held || found.candidate.reach == Reach.INDEXED

    /**
     * An MFA is called at runtime from another module, so it reaches only a function that module exports. So does a link
     * that is [applied][Use.Link.applied], and only one that takes its arguments: another arity isn't what it calls.
     */
    private fun reaches(use: Use, found: Found): Boolean =
        when (use) {
            is Use.Remote -> isExported(found)
            is Use.Link -> !use.applied || isExported(found) && !isContract(found) && found.candidate.applicability.admitted
            is Use.OfCall, is Use.Specified, is Use.Tag -> true
        }

    private fun isExported(found: Found): Boolean =
        found.candidate.reach.remotelyReaches(found.candidate.declaration.capabilities, runtime = true)

    /** [step] as one list: each [Preferred]'s found, then those of its admittedDelegatedTo [feature] follows. */
    @RequiresReadLock
    fun projection(step: List<Preferred>, feature: Feature): List<Found> =
        step.flatMap { preferred ->
            listOf(preferred.found) + preferred.admittedDelegatedTo.filter { follows(feature, it) }
        }

    /**
     * Whether [feature] follows a use to [target], reached through the delegations in its `via`. Find Usages and rename
     * follow only delegations whose head calls the target by its own name: through `as:`, a use names the delegation
     * alone.
     */
    @RequiresReadLock
    private fun follows(feature: Feature, target: Found): Boolean =
        when (feature) {
            Feature.FIND_USAGES_AND_RENAME ->
                target.via.filter { Delegation.`is`(it) }.all(Delegation::headKeepsTargetName)
            Feature.SYMBOL_REFERENCES,
            Feature.DOCUMENTATION,
            Feature.PARAMETER_INFO,
            Feature.HIGHLIGHTING,
            Feature.REFERENCES_INSPECTION,
            Feature.IMPORT_INSPECTION,
            Feature.COMPLETION,
            Feature.STRUCTURE_VIEW,
            Feature.IMPLEMENTATIONS,
            Feature.EX_UNIT_TESTS,
            Feature.BEHAVIOURS,
            Feature.INLAY_HINTS -> true
        }

    /** [step] at [use] from [feature]'s source as one list, each find where it is written as far as [locates] says. */
    @RequiresReadLock
    fun projection(
        use: Use,
        incompleteCode: Boolean,
        bound: Boolean = false,
        feature: Feature = Feature.SYMBOL_REFERENCES,
        locates: Location = feature.readsLocation
    ): List<Found> = projection(step(use, incompleteCode, bound, feature, locates), feature)

    /**
     * [projection] as `multiResolve` gives it: a result per element, valid when one of its candidates is admitted and
     * no contract, unless [contracts] counts them, and [Opaque] when each such candidate is `OPAQUE`. An element that
     * writes a head comes before one of the same definition where a macro only placed it.
     */
    @RequiresReadLock
    fun results(projection: List<Found>, contracts: Boolean = false): List<ResolveResult> =
        writtenFirst(projection.groupBy { it.element }.toList())
            .map { (element, found) ->
                result(element, found.filter { it.candidate.applicability.admitted && (contracts || !isContract(it)) })
            }

    /** [elements] with, among those of one definition, each a written head stands for ([placedBesideWritten]) after it. */
    private fun writtenFirst(elements: List<Pair<PsiElement, List<Found>>>): List<Pair<PsiElement, List<Found>>> {
        val stoodFor = placedBesideWritten(elements.flatMap { (_, found) -> found })
        if (stoodFor.isEmpty()) return elements

        val ordered = elements.toMutableList()
        for (places in elements.indices.groupBy { elements[it].second.first().definition() }.values) {
            places.sortedBy { elements[it].second.all(stoodFor::contains) }.zip(places) { from, to -> ordered[to] = elements[from] }
        }

        return ordered
    }

    /** [element]'s result from its [admitted] candidates: valid when one is `VALID`, [Opaque] when each is `OPAQUE`. */
    private fun result(element: PsiElement, admitted: List<Found>): ResolveResult =
        when {
            admitted.any { it.candidate.applicability == Applicability.VALID } -> PsiElementResolveResult(element, true)
            admitted.isNotEmpty() -> Opaque(element)
            else -> PsiElementResolveResult(element, false)
        }

    /**
     * [reference]'s target: the first valid of its results that is not [Opaque], a delegation the use names before what
     * it delegates to; else its only valid result.
     */
    @JvmStatic
    fun target(reference: PsiPolyVariantReference): PsiElement? = target(reference.multiResolve(false).asList())

    /** The target [results] give, by the rule [target] applies to a reference's. */
    @JvmStatic
    fun target(results: List<ResolveResult>): PsiElement? {
        val valid = results.filter(ResolveResult::isValidResult)

        return (valid.firstOrNull { it !is Opaque } ?: valid.singleOrNull())?.element
    }

    /** A valid result only because its name or arity is unknown at the use, so one of several is no target. */
    private class Opaque(element: PsiElement) : PsiElementResolveResult(element, true)
}
