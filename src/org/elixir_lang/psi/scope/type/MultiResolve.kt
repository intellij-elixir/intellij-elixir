package org.elixir_lang.psi.scope.type

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.scope.ResolveResultOrderedSet
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Type as TypeElement

class MultiResolve
private constructor(private val name: String,
                    private val arity: Int,
                    private val incompleteCode: Boolean) : org.elixir_lang.psi.scope.Type() {
    override fun executeOnType(definition: AtUnqualifiedNoParenthesesCall<*>, state: ResolveState): Boolean {
        // The name of a `@spec`, `@callback` or `@macrocallback` is a function's, so `capabilities()` in
        // `@spec capabilities :: capabilities()` is not that one. An unfinished `@type` defines no type.
        if (!TypeElement.`is`(definition) || TypeElement.head(definition) == null) return true

        return CallDefinitionSpecification.head(definition)?.let { executeOnTypeHeadName(definition, it, state) } ?: true
    }

    private fun executeOnTypeHeadName(definition: Call, typeHead: Call, state: ResolveState): Boolean =
            CallDefinitionHead.nameArityInterval(typeHead, ResolveState.initial())?.let { (name, arityInterval) ->
                if (name.startsWith(this.name)) {
                    val validResult = name == this.name && arityInterval.minimum == this.arity

                    resolveResultOrderedSet.add(definition, typeHead.text, validResult, state.visitedElementSet())

                    keepProcessing()
                } else {
                    null
                }
            } ?: true

    override fun execute(typeDefinition: BeamTypeDefinition, state: ResolveState): Boolean {
        val name = typeDefinition.name

        return if (name.startsWith(this.name)) {
            val arity = typeDefinition.arity
            val validResult = name == this.name && arity == this.arity

            resolveResultOrderedSet.add(typeDefinition, "$name/$arity", validResult, state.visitedElementSet())

            keepProcessing()
        } else {
            true
        }
    }

    override fun executeOnProtocol(protocol: Call, state: ResolveState): Boolean =
        if (Protocol.DEFAULT_TYPE.name.startsWith(name)) {
            val validResult = name == Protocol.DEFAULT_TYPE.name && arity == Protocol.DEFAULT_TYPE.arity

            resolveResultOrderedSet.add(protocol, Protocol.DEFAULT_TYPE.name, validResult, state.visitedElementSet())

            keepProcessing()
        } else {
            true
        }

    override fun keepProcessing(): Boolean = resolveResultOrderedSet.keepProcessing(incompleteCode)

    private fun resolveResults(): List<ResolveResult> = resolveResultOrderedSet.toList()
    private val resolveResultOrderedSet = ResolveResultOrderedSet()

    companion object {
        fun resolveResults(name: String, resolvedFinalArity: Int, incompleteCode: Boolean, entrance: PsiElement, resolveState: ResolveState = ResolveState.initial()): List<ResolveResult> {
            val multiResolve = MultiResolve(name, resolvedFinalArity, incompleteCode)
            val maxScope = entrance.containingFile
            val entranceResolveState = resolveState.put(ElixirPsiImplUtil.ENTRANCE, entrance).putInitialVisitedElement(entrance)

            if (entrance is BeamModule) {
                multiResolve.execute(entrance, entranceResolveState)
            } else {
                PsiTreeUtil.treeWalkUp(multiResolve, entrance, maxScope, entranceResolveState)
            }

            return multiResolve.resolveResults()
        }
    }
}
