package org.elixir_lang.psi.ex_unit

import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.ModuleWalker
import org.elixir_lang.psi.NameArityRangeWalker
import org.elixir_lang.psi.call.Call

const val EX_UNIT_CASE = "ExUnit.Case"

object Describe: NameArityRangeWalker("describe", 1..2)
object Test: NameArityRangeWalker("test", 1..3)

object Case: ModuleWalker(EX_UNIT_CASE, Describe, Test) {
    @RequiresReadLock
    fun isDescribe(call: Call, state: ResolveState): Boolean =
            hasNameArity(Describe, call) && resolvesTo(call, state)

    @RequiresReadLock
    fun isTest(call: Call, state: ResolveState): Boolean =
            hasNameArity(Test, call) && resolvesTo(call, state)
}
