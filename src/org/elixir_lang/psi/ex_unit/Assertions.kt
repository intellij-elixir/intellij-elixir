package org.elixir_lang.psi.ex_unit

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import org.elixir_lang.Arity
import org.elixir_lang.ArityRange
import org.elixir_lang.psi.ModuleWalker
import org.elixir_lang.psi.NameArityRangeWalker
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall

private abstract class Pattern(name: String, arityRange: ArityRange): NameArityRangeWalker(name, arityRange) {
    override fun walk(call: Call, arguments: Array<PsiElement>, resolvedFinalArity: Arity, state: ResolveState, keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean): Boolean =
        SyntacticCall.firstPrimaryArgument(call)?.let { pattern -> keepProcessing(pattern, state) } ?: true
}

private object AssertReceive: Pattern("assert_receive", 1..3)
private object AssertReceived: Pattern("assert_received", 1..2)

/** The assertions that are given a pattern; `assert` is given a value, whose matches bind as any do. */
object Assertions: ModuleWalker("ExUnit.Assertions", AssertReceive, AssertReceived)
