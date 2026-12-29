package org.elixir_lang.psi

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.isAncestor
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.USE
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.scope.Recording
import org.elixir_lang.psi.scope.reachedThroughInjection

/**
 * A `use` call
 */
object Use {
    /**
     * Calls `keepProcessing` on each element added to the scope from the `quote` block inside the `__using__`
     * macro called by `useCall` while `keepProcessing` returns `true`.  Stops the first time `keepProcessing`
     * returns `false`.
     */
    @RequiresReadLock
    fun treeWalkUp(
        useCall: Call,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean {
        var accumulatedKeepProcessing = true

        if (walks(useCall, resolveState)) {
            val reached: (ResolveState) -> ResolveState = { it.reachedThroughInjection(useCall) }
            val useCallResolveState = Recording
                .enter(
                    resolveState, "USE", useCall, stops = true, absorbs = false,
                    gate = { walks(useCall, it) }, reach = reached
                )
                .putVisitedElement(useCall)
                .let(reached)

            outer@ for (modular in Alias.modularsNamedBy(useCall)) {
                ProgressManager.checkCanceled()

                for (definer in Using.definersReadFor(useCall, modular, useCallResolveState)) {
                    ProgressManager.checkCanceled()
                    val childResolveState = useCallResolveState.putVisitedElement(definer)
                    accumulatedKeepProcessing = Using.treeWalkUp(
                        using = definer,
                        use = useCall,
                        resolveState = childResolveState,
                        keepProcessing = keepProcessing
                    )

                    if (!accumulatedKeepProcessing) {
                        break@outer
                    }
                }
            }
        }

        return accumulatedKeepProcessing
    }

    /** Don't descend back into `use` when the entrance is the alias to the `use` like `MyAlias` in `use MyAlias`. */
    private fun walks(useCall: Call, resolveState: ResolveState): Boolean = !useCall.isAncestor(resolveState.get(ENTRANCE))

    fun elementDescription(@Suppress("UNUSED_PARAMETER") call: Call, location: ElementDescriptionLocation): String? {
        var elementDescription: String? = null

        if (location === UsageViewTypeLocation.INSTANCE) {
            elementDescription = "use"
        }

        return elementDescription
    }

    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    /**
     * Whether `call` is a `use Module` or `use Module, opts` call.
     */
    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean =
        call.isCalling(KERNEL, USE) && call.resolvedFinalArity().let { it in 1..2 && call.confirms(KERNEL, USE, it) }
}
