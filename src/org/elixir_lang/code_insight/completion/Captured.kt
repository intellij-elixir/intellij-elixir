package org.elixir_lang.code_insight.completion

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Multiplication
import org.elixir_lang.psi.operation.capture.arityCapture
import org.elixir_lang.psi.operation.capture.capturing

/**
 * Whether [element], the call or the alias completion runs at, as the copy's `Mod.` and a bare dummy make, is the name
 * a capture names: the capture operator's operand, as `name` in `&name`, or the left operand of its `/` before an
 * arity, as in `&name/1`, or before the arity still to be typed, as in `&name/`, in parentheses holding it alone or not.
 * Such a name is written alone, never as a call; a call with its arguments, as in `&name(&1)`, one divided, as in
 * `&(name / &1)`, or one before another expression, as in `&(name; &1)`, is a call's.
 */
@RequiresReadLock
internal fun captured(element: PsiElement): Boolean {
    if ((element as? Call)?.primaryArguments()?.isNotEmpty() == true) return false

    val written = element.withAccessExpressionAndParentheses()
    val slash = (written.parent as? Multiplication)?.takeIf { it.leftOperand() == written }

    return (slash?.arityCapture(unfinished = true) ?: capturing(element)) != null
}
