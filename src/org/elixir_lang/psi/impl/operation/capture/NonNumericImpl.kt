package org.elixir_lang.psi.impl.operation.capture

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager.getCachedValue
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.WholeNumber
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.impl.PsiNameIdentifierOwnerImpl
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.toBigInteger
import org.elixir_lang.psi.operation.Multiplication
import org.elixir_lang.psi.operation.capture.NonNumeric
import org.elixir_lang.psi.operation.capture.arityCapture
import org.elixir_lang.psi.operation.capture.strippedOperand
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized
import org.elixir_lang.reference.Arity
import org.elixir_lang.reference.CaptureNameArity

private fun WholeNumber.toArity(): Arity? = toBigInteger()?.toInt()

private fun NonNumeric.computeReference(): PsiReference? {
    val multiplication = (strippedOperand() as? Multiplication)?.takeIf { it.arityCapture() == this } ?: return null
    val arity =
        (InfixNormalized.rightOperand(multiplication)?.stripAccessExpressionAndParentheses() as? WholeNumber)?.toArity()
            ?: return null
    val nameElement = InfixNormalized.leftOperand(multiplication)?.stripAccessExpressionAndParentheses() as? Call ?: return null

    return CaptureNameArity(element = this, nameElement = nameElement, arity = arity)
}

fun getReference(nonNumeric: NonNumeric): PsiReference? =
        getCachedValue(nonNumeric) {
            CachedValueProvider.Result.create(nonNumeric.computeReference(), nonNumeric)
        }

@RequiresReadLock
fun getNameIdentifier(nonNumeric: NonNumeric): PsiElement? =
        when (nonNumeric.reference) {
            is CaptureNameArity -> nonNumeric.strippedOperand()
            else -> PsiNameIdentifierOwnerImpl.getNameIdentifier(nonNumeric as Named)
        }
