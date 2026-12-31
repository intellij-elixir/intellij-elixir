package org.elixir_lang.model.psi.callback

import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/**
 * Whether a definition implements a `@callback` or `@macrocallback`, decided here and nowhere else.
 *
 * Elixir's rule: a public definition whose name and arity match, a `@callback` implemented by a function (`def`) and a
 * `@macrocallback` by a macro (`defmacro`, `defguard`), in a module that implements the behaviour, as
 * [CandidateSource.behaviours] says.
 */
internal object CallbackImplementation {
    /** The callbacks of its module's behaviours that what [clause] defines implements. */
    @RequiresReadLock
    fun implementedCallbacks(clause: Call): List<Callback> = matched(signatures(listOf(clause)), clause)

    /**
     * The callbacks of the behaviours of [within] that the function [name], which [clauses] define at [arities],
     * implements, each at every `@callback` that declares it. [within] is the call in the module that implements the
     * behaviours.
     */
    @RequiresReadLock
    fun implementedCallbacks(name: String, arities: List<ArityInterval>, clauses: List<Call>, within: Call): List<Callback> =
        matched(signatures(clauses).filter { signature -> signature.name == name && arities.any(signature.arityInterval::overlaps) }, within)

    /** Whether what [clause] itself defines implements [callback]. */
    @RequiresReadLock
    fun implements(clause: Call, callback: Callback): Boolean =
        Signature.of(clause).any { it.matches(callback) } &&
            sourceFor(Feature.BEHAVIOURS).behaviours(clause).any { it.name == callback.moduleName }

    @RequiresReadLock
    private fun signatures(clauses: List<Call>): List<Signature> =
        clauses.flatMapTo(LinkedHashSet(), FunctionSymbol::arityClauses).flatMap(Signature::of)

    /** The callbacks of the behaviours of [within] that one of [signatures] matches. */
    @RequiresReadLock
    private fun matched(signatures: List<Signature>, within: Call): List<Callback> {
        if (signatures.isEmpty()) return emptyList()

        return sourceFor(Feature.BEHAVIOURS).behaviours(within)
            .asSequence()
            .flatMap { ModuleResolver.resolvePreferred(it.from, it.name, incompleteCode = false, inScope = false) }
            .mapNotNull { it.element as? Call }
            .distinct()
            .flatMap(BehaviourCallbacks::written)
            .flatMap(BehaviourCallbacks.Entry::callbacks)
            .filter { callback -> signatures.any { it.matches(callback) } }
            .toList()
    }

    /**
     * Whether the callbacks a definition of [capabilities] may implement are `@macrocallback`s; `null` for a private
     * one, which implements none.
     */
    fun implementsMacros(capabilities: Capabilities): Boolean? = if (capabilities.public) capabilities.compileTime else null

    /** What of a definition a callback is matched on, a `@macrocallback` where [macro]. */
    private class Signature(val name: String, val arityInterval: ArityInterval, private val macro: Boolean) {
        fun matches(callback: Callback): Boolean =
            callback.name == name && callback.arity in arityInterval && callback.macro == macro

        companion object {
            /** One for each function [clause] defines, as a `defdelegate`'s list of heads does: none for a private one, or one with no name and arity. */
            @RequiresReadLock
            fun of(clause: Call): List<Signature> {
                val form = DeclaringForm.syntacticForm(clause)?.takeIf { it == Form.CLAUSE || it == Form.DELEGATION } ?: return emptyList()

                return Declarations.of(form, clause, ResolveState.initial()).mapNotNull { spelled ->
                    val declaration = spelled.declaration ?: return@mapNotNull null
                    val macro = implementsMacros(declaration.capabilities) ?: return@mapNotNull null

                    declaration.arity.arityInterval()?.let { Signature(declaration.name, it, macro) }
                }
            }
        }
    }
}
