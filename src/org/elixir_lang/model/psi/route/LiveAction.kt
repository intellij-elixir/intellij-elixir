package org.elixir_lang.model.psi.route

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.config.Read
import org.elixir_lang.model.psi.generic_server.ClauseTarget
import org.elixir_lang.model.psi.generic_server.GenServerDispatch
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/** Where a LiveView's code, as it is written, reads the action of the route that mounted it. */
internal object LiveAction {
    private const val ASSIGNS = "assigns"
    private const val LIVE_ACTION = "live_action"

    /** Each place [liveView] reads [action] in. */
    @RequiresReadLock
    fun reads(liveView: Call, action: String): List<ClauseTarget> =
        Modular.callDefinitionClauseCallSequence(liveView)
            .flatMap { PsiTreeUtil.collectElementsOfType(it, Call::class.java) }
            .flatMap { call -> clausesTaking(call, liveView, action) }
            .toList()

    /** The clauses [liveView] writes for [action] of the function [call] passes the live action to. */
    @RequiresReadLock
    private fun clausesTaking(call: Call, liveView: Call, action: String): List<ClauseTarget> {
        ProgressManager.checkCanceled()
        val name = call.takeUnless { it is Qualified }?.functionName() ?: return emptyList()

        return Read.arguments(call).withIndex()
            .filter { (_, argument) -> isRead(argument) }
            .flatMap { (index) -> GenServerDispatch.clausesWriting(action, liveView, name, call.resolvedFinalArity(), index) }
    }

    /** Whether [element] is `socket.assigns.live_action` or `assigns.live_action`. */
    @RequiresReadLock
    private fun isRead(element: PsiElement): Boolean =
        element is Qualified && element.functionName() == LIVE_ACTION && element.resolvedFinalArity() == 0 &&
            (element.qualifier().stripAccessExpressionAndParentheses() as? Call)?.functionName() == ASSIGNS
}
