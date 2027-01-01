package org.elixir_lang.ecto

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ModuleWalker
import org.elixir_lang.psi.NameArityRangeWalker
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.Recording
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.psi.scope.reachedThroughInjection
import org.elixir_lang.reference.followed

object Schema : ModuleWalker(
    "Ecto.Schema",
    NameArityRangeWalker("embedded_schema", 1),
    NameArityRangeWalker("schema", 2)
) {
    override fun walkChild(
        call: Call,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        call
            .reference
            ?.let(::followed)
            ?.filterIsInstance<Call>()
            // don't include the `import`s
            ?.filter { CallDefinitionClause.`is`(it) }
            ?.let { definitions ->
                val reached: (ResolveState) -> ResolveState = { it.reachedThroughInjection(call) }
                // At replay a call that is no longer a child falls through to the dispatcher's later arms.
                val injectedState = Recording
                    .enter(
                        state, "SCHEMA", call, stops = true, absorbs = false,
                        gate = { isChild(call, it) }, reach = reached, fallThrough = true
                    )
                    .let(reached)

                whileIn(definitions) {
                    Using.treeWalkUp(
                        using = it,
                        use = call,
                        resolveState = injectedState,
                        keepProcessing = keepProcessing
                    )
                }
            }
            ?: true
}
