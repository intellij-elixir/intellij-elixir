package org.elixir_lang.psi

import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.REQUIRE
import org.elixir_lang.psi.call.name.Module.KERNEL

object Require {
    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean = call.isCalling(KERNEL, REQUIRE)
}
