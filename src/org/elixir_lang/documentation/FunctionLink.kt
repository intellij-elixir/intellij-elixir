package org.elixir_lang.documentation

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.Candidate
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.Location
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.Reach
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.indexName
import org.elixir_lang.declaration.isContract
import org.elixir_lang.declaration.preferred
import org.elixir_lang.model.psi.callback.BehaviourCallbacks
import org.elixir_lang.model.psi.callback.Callback
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

/**
 * The one reader of the definitions a plain or `c:` function link names. A `null` module is a link within the
 * context's module; module and name are as written in the link.
 */
internal object FunctionLink {
    /**
     * The step's answer for the link at each module it is read from, by the link's use there; a [callback] link's, only
     * its callbacks. Each find is where it is written as far as [locates] says.
     */
    private fun linked(
        context: PsiElement,
        module: String?,
        name: String,
        arity: Int,
        callback: Boolean,
        locates: Location = Feature.DOCUMENTATION.readsLocation,
    ): List<Pair<Use.Link, List<Preferred>>> {
        val relative = DocumentationLink.atomName(name, context)

        return entrances(context, module).map { entrance ->
            val use = Use.link(context, entrance, relative, arity)

            val step = Resolved.step(use, incompleteCode = false, feature = Feature.DOCUMENTATION, locates = locates) { found ->
                !callback || isContract(found)
            }
            // The walk visits none of a `.beam`'s callbacks.
            val unvisited = entrance is BeamModule && step.none { isContract(it.found) } && results(step).none(ResolveResult::isValidResult)
            val preferred = if (unvisited) step + listed(use, entrance) else step

            use to if (locates == Location.DECOMPILED) preferred.map(::atItsCallback) else preferred
        }
    }

    /** The callbacks of [module], in a `.beam`, that [use] names. */
    @RequiresReadLock
    private fun listed(use: Use.Link, module: BeamModule): List<Preferred> {
        val found = BehaviourCallbacks.of(module).mapNotNull { (declaration, element) ->
            Applicability.of(declaration, use.name, named = declaration.name == use.name, use.arity, crossed = emptyList(), UseSymbols.remote(use))?.let {
                val head = Head(element, indexName(module), placedBy = null, declaration.name, declaration.arity)

                Found(Candidate(declaration, Reach.OWN, it), element, via = emptyList(), head, delegatedThrough = null)
            }
        }

        return preferred(use, found, incompleteCode = false)
    }

    /** [preferred], a callback at the `@callback` that declares it, in the decompiled text where only a `.beam` lists it. */
    @RequiresReadLock
    private fun atItsCallback(preferred: Preferred): Preferred {
        val found = preferred.found
        if (!isContract(found)) return preferred
        val attribute = BehaviourCallbacks.Entry(found.candidate.declaration, found.element).attribute ?: return preferred

        return preferred.copy(found = found.copy(element = attribute, head = found.head.copy(written = attribute)))
    }

    /** The modules the link is read from. */
    @RequiresReadLock
    fun entrances(context: PsiElement, module: String?): List<PsiElement> =
        if (module != null) {
            MarkdownFlavourDescriptor.modulars(context, module)
        } else {
            listOfNotNull(UseSymbols.linkModule(context))
        }

    /**
     * The definitions the link names, valid when a call of the name would resolve to them; a [callback] link's, only
     * callbacks. A callback counts, as a link names one. Each is where it is written as far as [locates] says.
     */
    @RequiresReadLock
    fun results(
        context: PsiElement,
        module: String?,
        name: String,
        arity: Int,
        callback: Boolean = false,
        locates: Location = Feature.DOCUMENTATION.readsLocation,
    ): List<ResolveResult> =
        results(linked(context, module, name, arity, callback, locates).flatMap { (_, preferred) -> preferred })

    /** The results of [step], the link's answer at every module it is read from. */
    private fun results(step: List<Preferred>): List<ResolveResult> =
        Resolved.results(Resolved.projection(step, Feature.DOCUMENTATION), contracts = true)

    /**
     * Whether the link names a definition; a [callback] link names only a callback. Where a find is written leaves it
     * as valid as it was, so none is located.
     */
    @RequiresReadLock
    fun exists(context: PsiElement, module: String?, name: String, arity: Int, callback: Boolean): Boolean =
        results(context, module, name, arity, callback, locates = Location.NONE).any(ResolveResult::isValidResult)

    /**
     * What the link opens, seen from outside its module, as a use's [Documented.Choice] is. Among valid results it is the
     * one a call's target is, and past a delegation with no `@doc` the one target that delegation has by the same rule,
     * then each target past that. With no valid result it is the first at another arity that the link's use may name,
     * and nothing where none is.
     */
    @RequiresReadLock
    fun opened(context: PsiElement, module: String?, name: String, arity: Int, callback: Boolean): Documented.Choice? {
        val linked = linked(context, module, name, arity, callback)
        val step = linked.flatMap { (_, preferred) -> preferred }
        val results = results(step)

        if (results.none(ResolveResult::isValidResult)) {
            return linked
                .firstNotNullOfOrNull { (use, preferred) ->
                    val remote = UseSymbols.remote(use)

                    Resolved.projection(preferred, Feature.DOCUMENTATION).firstOrNull {
                        RejectedCall.nearMiss(it.candidate, remote)
                    }
                }
                ?.let { Documented.choice(step, it, use = null) }
        }

        val target = Resolved.target(results)?.let { documentedCallback(it, results) ?: it } ?: return null
        val preferred = step.firstOrNull { it.found.element == target }
        val delegatedTo = preferred?.admittedDelegatedTo.orEmpty()
        val one = Resolved.target(Resolved.results(delegatedTo, contracts = true))
        val throughOne = delegatedTo.filter { found -> found.element == one || one in found.via }
        val documented = preferred?.let { Documented.documented(listOf(it.found) + throughOne) }
            ?: Resolved.projection(step, Feature.DOCUMENTATION).firstOrNull { it.element == target }

        return Documented.choice(step, documented, use = null)
    }

    /**
     * The `@callback` among [results] whose docs are shown for the callback [target] declares; `null` where it declares
     * none, or all are `@doc false`.
     */
    @RequiresReadLock
    private fun documentedCallback(target: PsiElement, results: List<ResolveResult>): PsiElement? {
        val callbacks = callbacks(target).ifEmpty { return null }

        return results
            .mapNotNull(ResolveResult::getElement)
            .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
            .filter { attribute -> callbacks(attribute).any(callbacks::contains) }
            .let(SourceFileDocsHelper::documentedCallback)
            ?.first
    }

    @RequiresReadLock
    private fun callbacks(element: PsiElement): List<Callback> =
        (element as? AtUnqualifiedNoParenthesesCall<*>)?.let(Callback::fromModuleAttribute).orEmpty()
}
