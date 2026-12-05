package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.resolvesToModularName

open class ModuleWalker(val name: String, vararg nameArityRangeWalkers: NameArityRangeWalker) {
    private val nameArityRangeWalkerByName = nameArityRangeWalkers.associateBy { it.nameArityRange.name }

    /** Whether [call] has [walker]'s name and arity, and dispatches to this module's. */
    @RequiresReadLock
    fun hasNameArity(walker: NameArityRangeWalker, call: Call): Boolean {
        val walkerName = walker.nameArityRange.name

        return call.functionName() == walkerName && walker.hasArity(call) && confirms(call, name, walkerName)
    }

    fun isChild(call: Call, state: ResolveState): Boolean =
            hasChildNameArityRange(call) && resolvesTo(call, state)

    private fun hasChildNameArityRange(call: Call): Boolean =
            walkerWithName(call)?.hasArity(call) ?: false

    protected fun resolvesTo(call: Call, state: ResolveState) =
        if (state.hasBeenVisited(call)) {
            false
        } else {
            val updatedState = state.putVisitedElement(call)
            resolvesToModularName(call, updatedState, name)
        }

    open fun walkChild(call: Call, state: ResolveState, keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean): Boolean =
            walkerWithName(call)?.let { nameArityRangeWalkerByName ->
                if (nameArityRangeWalkerByName.hasArity(call)) {
                    nameArityRangeWalkerByName.walk(call, state, keepProcessing)
                } else {
                    true
                }
            } ?: true

    private fun walkerWithName(call: Call): NameArityRangeWalker? =
            call.functionName()?.let {
                nameArityRangeWalkerByName[it]
            }
}
