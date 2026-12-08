package org.elixir_lang.psi.operation

import com.intellij.psi.util.elementType
import org.elixir_lang.annotator.CLOSING_BRACKETS
import org.elixir_lang.annotator.hasNewlineBetween
import org.elixir_lang.annotator.nextCodeLeaf
import org.elixir_lang.psi.ElixirDecimalWholeNumber
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized

/**
 * `<expression> multiplicationInfixOperator <expression>`
 */
interface Multiplication : Infix

/**
 * Whether [this] writes an arity, as `name/1` does: its operator is `/` and its right operand an integer; or, where
 * [unfinished] counts, no right operand yet, as `name/` while its arity is being typed, or only one on a later line
 * that no closing bracket follows, which is the next statement the parser joins to the `/`.
 */
fun Multiplication.writesArity(unfinished: Boolean = false): Boolean {
    val slash = Normalized.operator(this).node.findChildByType(ElixirTypes.DIVISION_OPERATOR) ?: return false
    val right = InfixNormalized.rightOperand(this)?.stripAccessExpression() ?: return unfinished
    if (right is ElixirDecimalWholeNumber) return true

    return unfinished && hasNewlineBetween(slash.psi, right) && nextCodeLeaf(right).elementType !in CLOSING_BRACKETS
}
