package org.elixir_lang.model.psi.atom

import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager.getCachedValue
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.textStamp
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.Destructure
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.WholeNumber
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.enclosingQuote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.expanderAnswers
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.toBigInteger
import org.elixir_lang.psi.writtenLength

internal data class MfaReferenceContext(
    val moduleElement: PsiElement,
    /** Any arity when it is not a literal, which Elixir does not check, or else what the list of arguments tells of it. */
    val arity: ArityInterval
)

/**
 * Whether an atom is a function name in a module, function and arguments position.
 *
 * [until] is set when the answer depends on another file, because a module lookup decided it: the [expanderAnswers] asked for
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
private fun ElixirAtom.tupleContext(): MfaReferenceDecision =
    PsiTreeUtil.getParentOfType(this, ElixirTuple::class.java)?.let { tupleContext(it, this) } ?: NOT_MFA

private val NOT_MFA = MfaReferenceDecision(null)

/** A tag such as `:error` names no module, so a tuple starting with one is data, not an MFA. */
@RequiresReadLock
private fun tupleContext(tuple: ElixirTuple, atom: ElixirAtom): MfaReferenceDecision {
    val (module, function, arguments) = tuple.elements().takeIf { it.size == 3 } ?: return NOT_MFA

    if (Destructure.matched(function).none { it === atom }) return NOT_MFA

    val moduleElement = moduleElement(module) ?: return NOT_MFA

    val until = expanderAnswers(tuple)
    val namesModule = moduleElement
        .maybeModularNameToModulars(maxScope = tuple.containingFile, useCall = null, incompleteCode = false)
        .isNotEmpty()

    return MfaReferenceDecision(
        context = if (namesModule) {
            MfaReferenceContext(moduleElement, extractArity(arguments))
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

    val moduleElement = moduleElement(finalArguments[0].stripAccessExpressionAndParentheses()) ?: return null

    return MfaReferenceContext(moduleElement, extractArity(finalArguments[2].stripAccessExpressionAndParentheses()))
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

private fun extractArity(element: PsiElement): ArityInterval =
    when (element) {
        is WholeNumber -> element.toBigInteger()?.toInt()?.let(ArityInterval::exactly)
        is ElixirList -> element.writtenLength()
        is QuotableKeywordList -> ArityInterval.exactly(element.quotableKeywordPairList().size)
        else -> null
    } ?: ArityInterval.ANY
