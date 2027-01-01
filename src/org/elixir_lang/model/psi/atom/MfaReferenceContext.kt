package org.elixir_lang.model.psi.atom

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager.getCachedValue
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.textStamp
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.Destructure
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.ElixirUnmatchedExpression
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.WholeNumber
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.enclosingQuote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.contextTracker
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.toBigInteger
import org.elixir_lang.psi.impl.written

internal data class MfaReferenceContext(
    val moduleElement: PsiElement,
    /** `null` when the arity is not a literal, which Elixir does not check, or can't be told from the list of arguments. */
    val arity: Int?
)

/**
 * Whether an atom is a function name in a module, function and arguments position.
 *
 * [until] is set when the answer depends on another file, because a module lookup decided it: the [contextTracker] asked for
 * before the lookup.
 */
internal data class MfaReferenceDecision(val context: MfaReferenceContext?, val until: Any? = null) {
    /** [value], read from this decision for [atom], kept as long as this decision is. */
    fun <T> cachedResult(value: T, atom: ElixirAtom): CachedValueProvider.Result<T> =
        if (until != null) {
            CachedValueProvider.Result.create(value, until, textStamp(atom.containingFile))
        } else {
            CachedValueProvider.Result.create(value, atom)
        }
}

@RequiresReadLock
internal fun ElixirAtom.mfaReferenceDecision(): MfaReferenceDecision =
    getCachedValue(this) {
        val decision = computeMfaReferenceDecision()
        decision.cachedResult(decision, this)
    }

@RequiresReadLock
private fun ElixirAtom.computeMfaReferenceDecision(): MfaReferenceDecision {
    val tuple = tupleContext()
    if (tuple.until != null) return tuple

    return MfaReferenceDecision(applyContext())
}

@RequiresReadLock
private fun ElixirAtom.tupleContext(): MfaReferenceDecision {
    val accessExpression = parent as? ElixirAccessExpression ?: return NOT_MFA

    return when (val grandparent = accessExpression.parent) {
        is ElixirTuple -> tupleContext(grandparent, accessExpression)
        is ElixirUnmatchedExpression -> {
            val tuple = grandparent.parent as? ElixirTuple ?: return NOT_MFA
            tupleContext(tuple, grandparent)
        }
        else -> NOT_MFA
    }
}

private val NOT_MFA = MfaReferenceDecision(null)

/** A tag such as `:error` names no module, so a tuple starting with one is data, not an MFA. */
@RequiresReadLock
private fun tupleContext(tuple: ElixirTuple, atomWrapper: PsiElement): MfaReferenceDecision {
    val tupleChildren = tuple.children.filter { it is ElixirAccessExpression || it is ElixirUnmatchedExpression }

    if (tupleChildren.size != 3 || tupleChildren[1] !== atomWrapper) return NOT_MFA

    val moduleElement = moduleElement(tupleChildren[0].stripAccessExpression()) ?: return NOT_MFA

    val until = contextTracker(tuple)
    val namesModule = moduleElement
        .maybeModularNameToModulars(maxScope = tuple.containingFile, useCall = null, incompleteCode = false)
        .isNotEmpty()

    return MfaReferenceDecision(
        context = if (namesModule) {
            MfaReferenceContext(moduleElement, extractArity(tupleChildren[2].stripAccessExpression()))
        } else {
            null
        },
        until = until
    )
}

@RequiresReadLock
private fun ElixirAtom.applyContext(): MfaReferenceContext? {
    val applyCall = generateSequence(parent) { it.parent }
        .filterIsInstance<Call>()
        .firstOrNull { it.isCalling(KERNEL, Function.APPLY) && confirms(it, KERNEL, Function.APPLY) }
        ?: return null
    val finalArguments = applyCall.finalArguments() ?: return null
    if (finalArguments.size != 3) return null
    if (Destructure.matched(finalArguments[1]).none { it === this }) return null

    val moduleElement = moduleElement(finalArguments[0].stripAccessExpression()) ?: return null

    return MfaReferenceContext(moduleElement, extractArity(finalArguments[2].stripAccessExpression()))
}

/** An atom with no value would resolve as a pattern over module names. A `__MODULE__` in a `quote` is its caller's module. */
@RequiresReadLock
private fun moduleElement(element: PsiElement): PsiElement? =
    when (element) {
        is QualifiableAlias -> element
        is ElixirAtom -> element.takeIf { quotedAtomValue(it) != null }
        is Call -> element.takeIf { __MODULE__.`is`(it) && enclosingQuote(it) == null }
        else -> null
    }

private fun extractArity(element: PsiElement): Int? = when (element) {
    is WholeNumber -> element.toBigInteger()?.toInt()
    is ElixirList -> length(element)
    else -> null
}

/** The length of [list] after the elements [before] counts, or `null` where a tail or an `unquote_splicing` leaves it open. */
private tailrec fun length(list: ElixirList, before: ArityInterval = ArityInterval.empty()): Int? {
    ProgressManager.checkCanceled()

    val (elements, cons) = list.written()
    val counted = before.addArguments(elements.toTypedArray())

    if (cons == null) return counted.singleOrNull()

    return length(cons.rightOperand()?.stripAccessExpressionAndParentheses() as? ElixirList ?: return null, counted)
}
