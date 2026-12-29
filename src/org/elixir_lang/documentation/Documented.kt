package org.elixir_lang.documentation

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code_insight.Signature
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.DelegationPrecedence
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.atItsHead
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.isDelegation
import org.elixir_lang.declaration.modularPlacedIn
import org.elixir_lang.declaration.passed
import org.elixir_lang.declaration.placedIn
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.call.Call

/** The one site that chooses what a use documents, from the candidates the documentation source gives it. */
internal object Documented {
    /**
     * The [found] a use documents, the delegation it reached that through when it did, whether each is [inside]: held by
     * the module the use is in, which can then call every function it defines, and where the use reached [found] in one
     * of a module's several copies, what each other copy documents, [copies].
     */
    class Choice(
        val found: Found?,
        val delegation: Found?,
        val inside: Boolean = false,
        val insideDelegation: Boolean = false,
        val copies: List<Found> = emptyList(),
    ) {
        val element: PsiElement? get() = found?.element

        /**
         * Whether the expander could not confirm that [found] is the definition the use reaches. A module's several
         * copies, each shown as its own entry where [everyCopyShown], leave none unconfirmed.
         */
        fun unconfirmed(everyCopyShown: Boolean): Boolean =
            when (found?.uncertain) {
                Uncertain.STOP, Uncertain.OPAQUE, Uncertain.UNREACHED, Uncertain.INDEX, Uncertain.UNCHOSEN -> true
                Uncertain.SEVERAL -> copies.isEmpty() || !everyCopyShown
                // An absence's marks, which no find carries.
                Uncertain.MODULE, Uncertain.NO_EXPANSION, Uncertain.UNPLACED, Uncertain.ASSUMED, null -> false
            }
    }

    /** What [use] documents; [bound] is whether a valid variable binds its name. A use of an unknown name documents nothing. */
    @RequiresReadLock
    fun of(use: Use, bound: Boolean = false): Choice {
        if (use is Use.AnyName) return Choice(found = null, delegation = null)

        val step = Resolved.step(use, incompleteCode = false, bound, Feature.DOCUMENTATION)
            // The name at a `@spec` is the name a delegation's head writes, so a delegation comes with its targets.
            .map { preferred -> if (use is Use.Specified) withTargets(preferred) else preferred }
        val projection = Resolved.projection(step, Feature.DOCUMENTATION)
        val documented = documentedValid(projection)
        if (documented != null) return choice(step, documented, use)

        val nearMiss = nearMiss(use, projection)

        return choice(nearMiss, documented(Resolved.projection(nearMiss, Feature.DOCUMENTATION)), use)
    }

    /**
     * [found], one of [step]'s finds, as what it documents at [use], `null` for a link, which is seen from outside its
     * module: with the delegation reaching it, and its other copies.
     */
    @RequiresReadLock
    fun choice(step: List<Preferred>, found: Found?, use: Use?): Choice {
        val delegation = step.firstOrNull { reaches(it, found?.element) }?.found

        return Choice(
            found,
            delegation,
            inside = held(use, found),
            insideDelegation = held(use, delegation),
            copies = copies(step, found),
        )
    }

    /** What a step's [projection] documents among its valid finds; `null` where it has none. */
    @RequiresReadLock
    private fun documentedValid(projection: List<Found>): Found? {
        val valid = Resolved.results(projection).filter { it.isValidResult }.mapNotNull { it.element }.toSet()

        return documented(projection.filter { it.element in valid })
    }

    /**
     * Where [step] reached [found] in one of a module's several copies, what each other copy documents of its name:
     * what [documentedValid] gives in that copy, else what [documented] gives.
     */
    @RequiresReadLock
    private fun copies(step: List<Preferred>, found: Found?): List<Found> {
        val reached = step.firstOrNull { it.found === found || reaches(it, found?.element) }?.found
            ?.takeIf { it.uncertain == Uncertain.SEVERAL }
            ?: return emptyList()
        val own = copy(reached)

        return step
            .filter {
                it.found.uncertain == Uncertain.SEVERAL &&
                    it.found.declaringModuleName() == reached.declaringModuleName() &&
                    it.found.candidate.declaration.name == reached.candidate.declaration.name
            }
            .groupBy { copy(it.found) }
            .filterKeys { it != own }
            .values
            .mapNotNull { inCopy ->
                val shown = Resolved.projection(inCopy, Feature.DOCUMENTATION)

                documentedValid(shown) ?: documented(shown)
            }
    }

    /** Those of [candidates] declared in [found]'s module, in the copy of it that [found] is in. */
    @RequiresReadLock
    fun inCopyOf(found: Found, candidates: List<Found>): List<Found> {
        val module = found.declaringModuleName()
        val copy = copy(found)

        return candidates.filter { it.declaringModuleName() == module && copy(it) == copy }
    }

    /** The modular that declares [found], in the copy of its module that [found] is in, else its file. */
    @RequiresReadLock
    fun modular(found: Found): PsiElement? = modular(found.element, found.head) ?: found.element.containingFile

    /**
     * The modular that declares [element], a definition found under [head], in the copy of its module that it is in.
     */
    @RequiresReadLock
    fun modular(element: PsiElement, head: Head?): PsiElement? =
        if (element is BeamCallDefinition) element.parent else placedIn(head?.placedBy, element)

    /** The [copyOf] its module [found] is in. */
    @RequiresReadLock
    fun copy(found: Found): PsiElement? = copyOf(found.element, found.head)

    /**
     * What tells the copy of its module that [element], a definition found under [head], is in from the others: the
     * modular that the call placing it is written in, which may inject the whole module, else its file.
     */
    @RequiresReadLock
    fun copyOf(element: PsiElement, head: Head?): PsiElement? =
        (head?.placedBy ?: element as? Call)?.let(::modularPlacedIn) ?: element.containingFile

    /** As `RejectedCall` decides whether a private function is callable: an unqualified use of what the module holds. */
    private fun held(use: Use?, found: Found?): Boolean =
        use != null && !UseSymbols.remote(use) && found?.candidate?.reach?.held == true

    /** Whether [preferred] is a delegation that [element] is one of the targets of. */
    @RequiresReadLock
    private fun reaches(preferred: Preferred, element: PsiElement?): Boolean =
        element != null && preferred.found.isDelegation() && preferred.admittedDelegatedTo.any { it.element == element }

    /** With no valid target, what [use] is a near miss for: each head [RejectedCall.named] gives, a delegation with its targets. */
    @RequiresReadLock
    private fun nearMiss(use: Use, projection: List<Found>): List<Preferred> {
        return RejectedCall.named(projection, Found::candidate, UseSymbols.remote(use), UseSymbols::admits)
            ?.map { withTargets(Preferred(it.candidate, emptyList())) }
            .orEmpty()
    }

    /** The delegation [preferred] is, with what it delegates to; any other as it is. */
    @RequiresReadLock
    private fun withTargets(preferred: Preferred): Preferred =
        preferred.found.takeIf(Found::isDelegation)?.let(::delegating) ?: preferred

    /**
     * The delegation [found] is, with what it delegates to in the module that [found] is in: a `quote` writes one head for
     * every module that uses it. Where that module isn't found to hold it, as at a stop, it is asked at its head.
     */
    @RequiresReadLock
    fun delegating(found: Found): Preferred? {
        val written = found.head.written ?: return null

        return inItsModule(found)?.filter { it.found.head.written == written }
            ?.let { heads -> heads.firstOrNull { copy(it.found) == copy(found) } ?: heads.firstOrNull() }
            ?: headed(written)
    }

    /** The step at a use of [found]'s name, at the arity it passes on, from inside its module. */
    @RequiresReadLock
    private fun inItsModule(found: Found): List<Preferred>? {
        val modular = modular(found) ?: return null
        val declaration = found.candidate.declaration
        val arity = declaration.arity.passed() ?: return null

        return Resolved.step(Use.link(modular, modular, declaration.name, arity, found.declaringModuleName()), incompleteCode = false, feature = Feature.DOCUMENTATION)
    }

    /** The delegation [written] heads, as the step prefers it at the use [written] is, for documentation. */
    @RequiresReadLock
    fun headed(written: PsiElement?): Preferred? =
        UseSymbols.headUse(written)?.let { (head, use) -> atItsHead(head, use, Feature.DOCUMENTATION) }

    /**
     * Past a delegation that has an `@doc` of its own, the first source declaration that defines the function, else the
     * first compiled one, else the first delegation, which then has no target to show. A `@callback` defines nothing in
     * its own module.
     */
    @RequiresReadLock
    fun documented(found: List<Found>): Found? =
        DelegationPrecedence.documented(found, Found::isDelegation, ::writesDoc) {
            found.firstOrNull(::defines)
                ?: found.firstOrNull { it.candidate.declaration.declared is Declared.Compiled }
                ?: found.firstOrNull { it.isDelegation() }
        }

    /** Whether [found] is a source declaration that defines its function: `defexception`'s where Elixir records one. */
    @RequiresReadLock
    private fun defines(found: Found): Boolean {
        val declaration = found.candidate.declaration
        val declared = declaration.declared as? Declared.Source ?: return false

        return when (declared.form) {
            Form.CLAUSE, Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED -> true
            Form.EXCEPTION -> (found.element as? Call)?.let { Signature.declaredBy(it, declaration) } != null
            Form.CALLBACK, Form.DELEGATION -> false
        }
    }
}
