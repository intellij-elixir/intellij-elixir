package org.elixir_lang.psi

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Arity
import org.elixir_lang.ArityRange
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.written
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Operation

/** The most arguments a function can take: `MAX_ARG` in OTP's `erl_vm.h`. */
internal const val MAX_ARITY: Arity = 255

/**
 * While an arity range for a normal function or macro is represented as an
 * [ArityRange], some special forms have no fixed arity when used because although
 * defined in `Kernel.SpecialForms` as 1-arity, that one argument is effectively a splat of all the arguments, so
 * there needs to be a way to represent that half-open interval.
 *
 * Open intervals are also where `unquote_splicing(args)` is used as the length of `args` is unknown.
 */
data class ArityInterval(val minimum: Arity, val maximum: Arity?) {
    /**
     * The argument is ONLY the minimum and the interval has an infinite maximum.
     *
     * @param minimum minimum arity
     */
    constructor(minimum: Arity): this(minimum, null)

    /** The closed interval of [range]. */
    constructor(range: ArityRange): this(range.first, range.last)

    fun addArguments(arguments: Array<PsiElement>?): ArityInterval =
        arguments?.fold(this) { acc, argument ->
            acc.addArgument(argument)
        } ?: this

    fun addArgument(argument: PsiElement): ArityInterval =
            when {
                argument.isDefaultArgument() -> addDefaultArgument()
                argument.isUnquoteSplicingArgument() -> addUnquoteSplicingArgument()
                else -> addArgument()
            }

    fun addArgument(): ArityInterval =
            if (maximum != null) {
                copy(minimum = minimum + 1, maximum = maximum + 1)
            } else {
                copy(minimum = minimum + 1)
            }

    fun addDefaultArgument(): ArityInterval =
            if (maximum != null) {
                copy(maximum = maximum + 1)
            } else {
                this
            }

    fun addUnquoteSplicingArgument(): ArityInterval = copy(maximum = null)

    fun closed(): ArityRange =
            if (maximum != null) {
                (minimum..maximum)
            } else {
                (minimum..minimum)
            }

    /** The arity of what has this many arguments and [other] more. */
    operator fun plus(other: ArityInterval): ArityInterval =
            ArityInterval(minimum + other.minimum, maximum?.let { mine -> other.maximum?.let(mine::plus) })

    operator fun contains(candidate: Arity): Boolean {
        return minimum <= candidate && (maximum == null || candidate <= maximum)
    }

    fun overlaps(other: ArityInterval): Boolean =
            // https://stackoverflow.com/questions/325933/determine-whether-two-date-ranges-overlap/325964#325964
            (other.maximum == null || this.minimum <= other.maximum) &&
                    (this.maximum == null || this.maximum >= other.minimum)

    /** The arities in both this and [other], `null` where there are none. */
    fun intersect(other: ArityInterval): ArityInterval? =
            if (overlaps(other)) {
                ArityInterval(maxOf(minimum, other.minimum), listOfNotNull(maximum, other.maximum).minOrNull())
            } else {
                null
            }

    fun singleOrNull(): Arity? =
            if (minimum == maximum) {
                minimum
            } else {
                null
            }

    override fun toString(): String {
        val stringBuilder = StringBuilder("ArityInterval(").append(minimum)

        if (maximum != null) {
            stringBuilder.append(", ").append(maximum)
        }

        stringBuilder.append(")")

        return stringBuilder.toString()
    }

    companion object {
        private val EMPTY = ArityInterval(0, 0)

        /** Any arity. */
        val ANY: ArityInterval = ArityInterval(0)

        /** [arity] alone. */
        fun exactly(arity: Arity): ArityInterval = ArityInterval(arity, arity)

        fun empty(): ArityInterval = EMPTY

        fun fromArguments(arguments: Array<PsiElement>?): ArityInterval =
            empty().addArguments(arguments)
    }
}

fun ArityInterval?.orEmpty(): ArityInterval = this ?: ArityInterval.empty()

fun ArityInterval.arityKnowledge(): ArityKnowledge =
    when (maximum) {
        null -> ArityKnowledge.Open(minimum)
        minimum -> ArityKnowledge.Exact(minimum)
        else -> ArityKnowledge.Range(minimum, maximum)
    }

/** The inverse of [arityKnowledge], or `null` for [ArityKnowledge.Unknown], whose arities are not yet knowable. */
fun ArityKnowledge.arityInterval(): ArityInterval? =
    when (this) {
        is ArityKnowledge.Exact -> ArityInterval(arity, arity)
        is ArityKnowledge.Range -> ArityInterval(minimum, maximum)
        is ArityKnowledge.Open -> ArityInterval(minimum)
        ArityKnowledge.Unknown -> null
    }

/**
 * Whether the given element presents a default argument (with `\\` in it.
 *
 * @receiver an argument to a [Call]
 * @return `true` if in match operation with `\\` operator; otherwise, `false`.
 */
internal fun PsiElement.isDefaultArgument(): Boolean {
    var defaultArgument = false

    if (this is InMatch) {
        val operation = this as Operation

        if (operation.operator().text.trim { it <= ' ' } == ElixirPsiImplUtil.DEFAULT_OPERATOR) {
            defaultArgument = true
        }
    }

    return defaultArgument
}

/** Whether the given element is an `unquote_splicing`, which may stand for any number of arguments. */
internal fun PsiElement.isUnquoteSplicingArgument(): Boolean =
        this is Call && isCalling(Module.KERNEL, "unquote_splicing", 1)

/** This list's length: at least what is written, where a tail or an `unquote_splicing` leaves it open. */
@RequiresReadLock
internal fun ElixirList.writtenLength(): ArityInterval = length(this, ArityInterval.empty())

private tailrec fun length(list: ElixirList, before: ArityInterval): ArityInterval {
    ProgressManager.checkCanceled()

    val (elements, cons) = list.written()
    val counted = before.addArguments(elements.toTypedArray())

    if (cons == null) return counted

    return length(cons.rightOperand()?.stripAccessExpressionAndParentheses() as? ElixirList ?: return counted + ArityInterval.ANY, counted)
}
