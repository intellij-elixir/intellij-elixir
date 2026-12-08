package org.elixir_lang.psi.operation

import org.elixir_lang.psi.ElixirDecimalWholeNumber
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized

/**
 * `<expression> multiplicationInfixOperator <expression>`
 */
interface Multiplication : Infix

/** Whether [this] writes an arity, as `name/1` does: its operator is `/` and its right operand an integer. */
fun Multiplication.writesArity(): Boolean =
    Normalized.operator(this).node.findChildByType(ElixirTypes.DIVISION_OPERATOR) != null &&
        InfixNormalized.rightOperand(this)?.stripAccessExpression() is ElixirDecimalWholeNumber
