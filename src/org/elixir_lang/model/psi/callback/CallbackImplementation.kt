package org.elixir_lang.model.psi.callback

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.Callback as CallbackElement
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl

/**
 * Whether a definition clause implements a `@callback` or `@macrocallback`, decided here and nowhere else.
 *
 * Elixir's rule: a public clause whose name and arity match, a `@callback` implemented by a function (`def`) and a
 * `@macrocallback` by a macro (`defmacro`, `defguard`), in a module that implements the behaviour, or in the
 * behaviour's `__using__` quote.
 */
internal object CallbackImplementation {
    /**
     * The callbacks of the behaviours of [within] that [clause]'s definition implements. [within] is the call in the
     * module that implements the behaviours, [clause] itself unless it is injected into that module by a `use`.
     */
    @RequiresReadLock
    fun implementedCallbacks(clause: Call, within: Call = clause): List<Callback> {
        val signatures = FunctionSymbol.arityClauses(clause).mapNotNull(Signature::of)
        if (signatures.isEmpty()) return emptyList()
        val callbacks = mutableListOf<Callback>()

        for (name in behaviourNames(within)) {
            for (behaviourModule in ModuleResolver.resolvePreferred(within, name, incompleteCode = false, inScope = false).map { it.element }) {
                ProgressManager.checkCanceled()
                if (behaviourModule !is Call) continue
                CallDefinitionClause.modularChildCalls(behaviourModule)
                    .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
                    .filter { CallbackElement.`is`(it) }
                    .forEach { attribute ->
                        ProgressManager.checkCanceled()
                        Callback.fromModuleAttribute(attribute)
                            .filterTo(callbacks) { callback -> signatures.any { it.matches(callback) } }
                    }
            }
        }

        return callbacks
    }

    /** Whether [clause] itself implements [callback]. */
    @RequiresReadLock
    fun implements(clause: Call, callback: Callback): Boolean {
        val signature = Signature.of(clause) ?: return false

        return signature.matches(callback) && callback.moduleName in behaviourNames(clause)
    }

    /**
     * The behaviours whose callbacks [call], a definition, may implement: those the module or quote around it
     * implements, and, inside a `__using__` quote, the behaviour that module defines and those the quote injects.
     */
    @RequiresReadLock
    private fun behaviourNames(call: Call): Set<String> {
        val names = linkedSetOf<String>()

        val enclosing = CallDefinitionClause.enclosingModularMacroCall(call) ?: return names

        names += BehaviourMembership.namesImplementedBy(enclosing)
        enclosingUsingDefiner(call)
            ?.takeIf { BehaviourMembership.injects(it, enclosing) }
            ?.let { definer ->
                CallDefinitionClause.enclosingModularMacroCall(definer)?.let { definingModule ->
                    names += BehaviourMembership.namesInjectedByDefiner(definer, definingModule)
                    CanonicallyNamedImpl.identityOrName(definingModule)?.let { names += it }
                }
            }

        return names
    }

    /**
     * Nearest `use` definer around [call] within its own module: a module nested in the quote implements only the
     * behaviours it declares itself.
     */
    @RequiresReadLock
    private fun enclosingUsingDefiner(call: Call): Call? =
        generateSequence(call.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<Call>()
            .takeWhile { !Stub.isModular(it) }
            .firstOrNull { Using.isDefiner(it) }

    /** What of a public clause a callback is matched on. */
    private class Signature(private val name: String, private val arityInterval: ArityInterval, private val capabilities: Capabilities) {
        fun matches(callback: Callback): Boolean =
            callback.name == name && callback.arity in arityInterval && callback.macro == capabilities.compileTime

        companion object {
            /** `null` for a definition that implements nothing: a private one, or one with no name and arity. */
            @RequiresReadLock
            fun of(clause: Call): Signature? {
                val declaration = DefinitionDeclaration.of(clause, ResolveState.initial()) ?: return null
                val capabilities = declaration.capabilities.takeIf { it.public } ?: return null
                val arityInterval = declaration.arity.arityInterval() ?: return null

                return Signature(declaration.name, arityInterval, capabilities)
            }
        }
    }
}
