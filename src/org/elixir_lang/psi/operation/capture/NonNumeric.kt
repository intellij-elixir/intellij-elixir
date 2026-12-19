package org.elixir_lang.psi.operation.capture

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Multiplication
import org.elixir_lang.psi.operation.Prefix
import org.elixir_lang.psi.operation.prefix.Normalized
import org.elixir_lang.psi.operation.statement
import org.elixir_lang.psi.operation.writesArity
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized

/**
 * &non_numeric
 */
interface NonNumeric : Prefix

/** [this]'s operand, past the parentheses around it, as `name/1` in both `&name/1` and `&(name/1)`. */
@RequiresReadLock
fun NonNumeric.strippedOperand(): PsiElement? = Normalized.operand(this)?.stripAccessExpressionAndParentheses()

/** The capture [operand] is the operand of, past the parentheses around it, as `&name` or `&(name/1)` is of `name/1`. */
@RequiresReadLock
fun capturing(operand: PsiElement): NonNumeric? =
    (PsiTreeUtil.skipParentsOfType(
        operand,
        ElixirAccessExpression::class.java,
        ElixirParentheticalStab::class.java,
        ElixirStab::class.java,
        ElixirStabBody::class.java,
    ) as? NonNumeric)?.takeIf { it.strippedOperand() == operand }

/**
 * The capture [this] `/` writes the arity of, as in `&name/1` or `&(name/1)`, or, where [unfinished], an arity still to
 * be typed, as in `&name/`. Such a `/` takes the next line as its right operand, and that line's operators then hold it
 * as their leftmost operand, as `&name/` above `_ = x` is `&((name / _) = x)`, so the capture is past them.
 */
@RequiresReadLock
fun Multiplication.arityCapture(unfinished: Boolean = false): NonNumeric? {
    if (!writesArity(unfinished)) return null
    // As Elixir's `capture`: a local name without parentheses, or a remote one without arguments; anything else is
    // divided, as in `&(name(&1) / 2)`, `&name()/1`, `&(&1 / 2)` and `&(name do ... end / 2)`
    val name = InfixNormalized.leftOperand(this)
    val namesAFunction =
        name is Call && name.doBlock == null && name.secondaryArguments() == null &&
            if (name is Qualified) (name.primaryArity() ?: 0) == 0 else name is UnqualifiedNoArgumentsCall<*>
    if (!namesAFunction) return null

    return capturing(if (!unfinished || writesArity()) this else statement())
}
