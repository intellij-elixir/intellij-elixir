package org.elixir_lang.code_insight.completion

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.code_insight.Beside
import org.elixir_lang.code_insight.eachNameOnce
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Visible
import org.elixir_lang.psi.call.Call
import com.intellij.psi.ResolveState
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.psi.CallDefinitionClause as CallDefinitionClausePsi

/**
 * The functions a set of [modulars] offers when completing a **remote** reference, each entry with what it declares:
 * one entry per public function name, or with [byArity] per name and definition, as at a capture, preferring bare
 * function heads. Only public (exported) functions are offered because a remote / MFA dispatch (`Mod.fun(...)`,
 * `apply(Mod, :fun, args)`, `{Mod, :fun, arity}`) can never reach a private function, which is callable only through a
 * local unqualified call inside its own module; [withPrivate] offers a source module's private ones too, for a list of its
 * own definitions. Source modules ([Call]) and BEAM-decompiled modules ([BeamModule]) are handled; any other element
 * type yields nothing.
 */
@RequiresReadLock
fun callDefinitionClauseVisible(modulars: Collection<PsiElement>, byArity: Boolean, withPrivate: Boolean = false): List<Visible> {
    ThreadingAssertions.assertReadAccess()

    return modulars.flatMap { offers(it, byArity, withPrivate) }.map(Offer::visible)
}

/** One function name a modular offers, from the [element] that declares it: [form] is `null` for a `.beam` export. */
private class Offer(val name: String, val element: PsiElement, val form: Form?) {
    @RequiresReadLock
    fun visible(): Visible {
        ThreadingAssertions.assertReadAccess()

        val declaration: Declaration? = when (form) {
            null -> (element as BeamCallDefinition).declaration()
            else -> Declarations.named(form, element as Call, name)
        }

        return Visible(name, declaration?.name, declaration, element, null)
    }
}

private fun offers(scope: PsiElement, byArity: Boolean, withPrivate: Boolean): List<Offer> = when (scope) {
    is Call -> offers(scope, byArity, withPrivate)
    is BeamModule -> offers(scope)
    else -> emptyList()
}

private fun offers(scope: Call, byArity: Boolean, withPrivate: Boolean): List<Offer> {
    val childCalls = CallDefinitionClausePsi.modularChildCalls(scope)

    val clauses = childCalls
        .filter { CallDefinitionClausePsi.`is`(it) }
        .filter { withPrivate || CallDefinitionClausePsi.capabilities(it)?.let(Applicability::remotelyCallable) == true }

    return eachNameOnce(clauses, delegationOffers(childCalls), byArity) { name, clause -> Offer(name, clause, Form.CLAUSE) }
}

/**
 * The functions this module declares with `defdelegate`, each by its name.
 *
 * `Delegation.is` and `CallDefinitionClause.is` are disjoint, so delegates need their own pass or they
 * are never offered. Visibility is not filtered because there is no `defdelegatep`.
 */
private fun delegationOffers(childCalls: List<Call>): List<Beside<Offer>> =
    childCalls
        .filter { Delegation.`is`(it) }
        .mapNotNull { delegation ->
            delegation
                .finalArguments()
                ?.takeIf { it.size == 2 }
                ?.let { arguments -> CallDefinitionHead.nameArityInterval(arguments[0], ResolveState.initial()) }
                ?.let { (name, arities) -> Beside(name, arities, Offer(name, delegation, Form.DELEGATION)) }
        }

private fun offers(moduleImpl: BeamModule): List<Offer> =
    moduleImpl.callDefinitions()
        .filter { it.isExported }
        .mapNotNull { callDefinition ->
            callDefinition.exportedName()?.let { Offer(it, callDefinition, null) }
        }
