package org.elixir_lang.documentation

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.isContract
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.stub.type.call.Stub.isModular

/**
 * The one reader of the definitions a plain or `c:` function link names. A `null` module is a link within the
 * context's module; module and name are as written in the link.
 */
internal object FunctionLink {
    /**
     * The step's answer for the link at each module it is read from, by the link's use there; a [callback] link's, only
     * its callbacks. Each find is where it is written where [locates].
     */
    private fun linked(
        context: PsiElement,
        module: String?,
        name: String,
        arity: Int,
        callback: Boolean,
        locates: Boolean = Feature.DOCUMENTATION.readsLocation,
    ): List<Pair<Use.Link, List<Preferred>>> {
        val relative = DocumentationLink.atomName(name, context)

        return entrances(context, module).map { entrance ->
            val use = Use.link(context, entrance, relative, arity)

            use to Resolved.step(use, incompleteCode = false, feature = Feature.DOCUMENTATION, locates = locates) { found ->
                !callback || isContract(found)
            }
        }
    }

    /** The modules the link is read from. */
    private fun entrances(context: PsiElement, module: String?): List<PsiElement> =
        if (module != null) {
            MarkdownFlavourDescriptor.modulars(context, module)
        } else {
            context
                .let { it as? Call }
                ?.let { call -> call.takeIf(::isModular) ?: enclosingModularMacroCall(call) }
                ?.let(::listOf)
                .orEmpty()
        }

    /**
     * The definitions the link names, valid when a call of the name would resolve to them; a [callback] link's, only
     * callbacks. A callback counts, as a link names one. Each is where it is written where [locates].
     */
    @RequiresReadLock
    fun results(
        context: PsiElement,
        module: String?,
        name: String,
        arity: Int,
        callback: Boolean = false,
        locates: Boolean = Feature.DOCUMENTATION.readsLocation,
    ): List<ResolveResult> =
        Resolved.results(
            Resolved.projection(
                linked(context, module, name, arity, callback, locates).flatMap { (_, preferred) -> preferred },
                Feature.DOCUMENTATION,
            ),
            contracts = true,
        )

    /**
     * Whether the link names a definition; a [callback] link names only a callback. Where a find is written leaves it
     * as valid as it was, so none is located.
     */
    @RequiresReadLock
    fun exists(context: PsiElement, module: String?, name: String, arity: Int, callback: Boolean): Boolean =
        results(context, module, name, arity, callback, locates = false).any(ResolveResult::isValidResult)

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
        val results = Resolved.results(Resolved.projection(step, Feature.DOCUMENTATION), contracts = true)

        if (results.none(ResolveResult::isValidResult)) {
            return linked
                .firstNotNullOfOrNull { (use, preferred) ->
                    val remote = UseSymbols.remote(use)

                    Resolved.projection(preferred, Feature.DOCUMENTATION).firstOrNull {
                        it.candidate.applicability == Applicability.WRONG_ARITY && RejectedCall.reaches(it.candidate, remote)
                    }
                }
                ?.let { Documented.choice(step, it.element, use = null) }
        }

        val target = Resolved.target(results) ?: return null
        val preferred = step.firstOrNull { it.found.element == target }
        val delegatedTo = preferred?.admittedDelegatedTo.orEmpty()
        val one = Resolved.target(Resolved.results(delegatedTo, contracts = true))
        val throughOne = delegatedTo.filter { found -> found.element == one || one in found.via }
        val element = preferred?.let { Documented.documented(listOf(it.found) + throughOne) } ?: target

        return Documented.choice(step, element, use = null)
    }
}
