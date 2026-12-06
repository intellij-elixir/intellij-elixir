package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/**
 * What each remote call's or remote capture's receiver a file's expansion reached expanded to, and the env it left,
 * by the receiver's origin. A receiver expanded more than once keeps its last: a qualifier that is a macro call reports after the calls
 * its output makes at its origin.
 */
internal class ReceiverIndex {
    sealed interface Receiver {
        /** [env] is the env the receiver left, which the call's dispatch reads. */
        class Module(val name: String, val env: Env) : Receiver

        /** Reached, and expanded to no atom. */
        data object Unknown : Receiver

        /** Not reached by the expansion. */
        data object Unreached : Receiver
    }

    private val byOrigin = HashMap<TextRange, Receiver>()

    fun expanded(qualifier: ElixirAst, value: Term, env: Env) {
        byOrigin[qualifier.meta.origin] = if (value is Term.Atom) Receiver.Module(value.name, env) else Receiver.Unknown
    }

    /** What [qualifier] expanded to. The expansion records a qualifier inside any parentheses. */
    fun at(qualifier: PsiElement): Receiver =
        byOrigin[qualifier.stripAccessExpressionAndParentheses().textRange] ?: Receiver.Unreached
}
