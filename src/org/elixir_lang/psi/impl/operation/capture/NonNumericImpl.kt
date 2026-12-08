package org.elixir_lang.psi.impl.operation.capture

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager.getCachedValue
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.ElixirDecimalWholeNumber
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.impl.PsiNameIdentifierOwnerImpl
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.toBigInteger
import org.elixir_lang.psi.operation.Multiplication
import org.elixir_lang.psi.operation.capture.NonNumeric
import org.elixir_lang.psi.operation.prefix.Normalized
import org.elixir_lang.psi.operation.writesArity
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized
import org.elixir_lang.reference.Arity
import org.elixir_lang.reference.CaptureNameArity

private fun ElixirDecimalWholeNumber.toArity(): Arity? = toBigInteger()?.toInt()

private fun NonNumeric.computeReference(): PsiReference? {
    val multiplication = (Normalized.operand(this) as? Multiplication)?.takeIf { it.writesArity() } ?: return null
    val arity =
        (InfixNormalized.rightOperand(multiplication)?.stripAccessExpression() as? ElixirDecimalWholeNumber)?.toArity()
            ?: return null
    val nameElement = InfixNormalized.leftOperand(multiplication) as? Call ?: return null

    return CaptureNameArity(element = this, nameElement = nameElement, arity = arity)
}

fun getReference(nonNumeric: NonNumeric): PsiReference? =
        getCachedValue(nonNumeric) {
            CachedValueProvider.Result.create(nonNumeric.computeReference(), nonNumeric)
        }

@RequiresReadLock
fun getNameIdentifier(nonNumeric: NonNumeric): PsiElement? =
        when (nonNumeric.reference) {
            is CaptureNameArity -> Normalized.operand(nonNumeric)
            else -> PsiNameIdentifierOwnerImpl.getNameIdentifier(nonNumeric as Named)
        }
