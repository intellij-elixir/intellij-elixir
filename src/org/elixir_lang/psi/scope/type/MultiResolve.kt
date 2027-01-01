package org.elixir_lang.psi.scope.type

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Type as TypeElement

/** @param sought the arity of the type sought: where it may be several, each the nearest module with a [name] defines it at */
class MultiResolve
private constructor(private val name: String, private val sought: ArityInterval) : org.elixir_lang.psi.scope.Type() {
    /** Each element that declares the type sought, with the arity it declares it at. */
    private val arityByDeclaring = LinkedHashMap<PsiElement, Int>()

    override fun executeOnType(definition: AtUnqualifiedNoParenthesesCall<*>): Boolean {
        // The name of a `@spec`, `@callback` or `@macrocallback` is a function's, so `capabilities()` in
        // `@spec capabilities :: capabilities()` is not that one. An unfinished `@type` defines no type.
        if (!TypeElement.`is`(definition) || TypeElement.head(definition) == null) return true

        return CallDefinitionSpecification.head(definition)
            ?.let { CallDefinitionHead.nameArityInterval(it, ResolveState.initial()) }
            ?.let { (name, arityInterval) -> executeOnDeclared(definition, name, arityInterval.minimum) }
            ?: true
    }

    override fun execute(typeDefinition: BeamTypeDefinition): Boolean =
        executeOnDeclared(typeDefinition, typeDefinition.name, typeDefinition.arity)

    override fun executeOnProtocol(protocol: Call): Boolean =
        executeOnDeclared(protocol, Protocol.DEFAULT_TYPE.name, Protocol.DEFAULT_TYPE.arity)

    /** Takes [name]/[arity], which [declaring] declares, where it is sought, and says whether to go on through its module. */
    private fun executeOnDeclared(declaring: PsiElement, name: String, arity: Int): Boolean {
        if (isSought(name, arity)) arityByDeclaring[declaring] = arity

        return sought.singleOrNull() == null || keepProcessing()
    }

    /** Where several arities are sought, the first type of each is. */
    private fun isSought(name: String, arity: Int): Boolean =
        name == this.name && arity in sought && (sought.singleOrNull() != null || arity !in arityByDeclaring.values)

    override fun keepProcessing(): Boolean = arityByDeclaring.isEmpty()

    companion object {
        /**
         * Each element that declares the type [name] at an arity [arity] holds, with the arity it declares it at.
         */
        @RequiresReadLock
        fun arityByDeclaring(name: String, arity: ArityInterval, entrance: PsiElement): Map<PsiElement, Int> {
            val multiResolve = MultiResolve(name, arity)
            val state = ResolveState.initial().put(ElixirPsiImplUtil.ENTRANCE, entrance).putInitialVisitedElement(entrance)

            if (entrance is BeamModule) {
                multiResolve.execute(entrance, state)
            } else {
                PsiTreeUtil.treeWalkUp(multiResolve, entrance, entrance.containingFile, state)
            }

            return multiResolve.arityByDeclaring
        }
    }
}
