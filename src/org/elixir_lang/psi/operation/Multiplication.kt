package org.elixir_lang.psi.operation

import com.intellij.psi.PsiElement
import com.intellij.psi.util.elementType
import org.elixir_lang.annotator.CLOSING_BRACKETS
import org.elixir_lang.annotator.hasNewlineBetween
import org.elixir_lang.annotator.nextCodeLeaf
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.WholeNumber
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized

/**
 * `<expression> multiplicationInfixOperator <expression>`
 */
interface Multiplication : Infix

/**
 * Whether [this] writes an arity, as `name/1` does: its operator is `/` and its right operand an integer, in any base;
 * or, where [unfinished] counts, no right operand yet, as `name/` while its arity is being typed, or only one on a
 * later line whose [statement] no closing bracket follows, which is the next statement the parser joins to the `/`.
 */
fun Multiplication.writesArity(unfinished: Boolean = false): Boolean {
    val slash = Normalized.operator(this).node.findChildByType(ElixirTypes.DIVISION_OPERATOR) ?: return false
    val right = InfixNormalized.rightOperand(this) ?: return unfinished
    if (right.stripAccessExpressionAndParentheses() is WholeNumber) return true

    return unfinished && hasNewlineBetween(slash.psi, right) && nextCodeLeaf(statement()).elementType !in CLOSING_BRACKETS
}

/**
 * The outermost operation holding [this] as its leftmost operand, or [this], as `&name/` above `_ = x` is
 * `&((name / _) = x)`, where `(name / _) = x` holds `name / _`.
 */
fun Multiplication.statement(): PsiElement =
    generateSequence<PsiElement>(this) { held ->
        (held.parent as? Infix)?.takeIf { InfixNormalized.leftOperand(it) == held }
    }.last()
