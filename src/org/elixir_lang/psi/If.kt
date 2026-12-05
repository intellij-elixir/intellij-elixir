package org.elixir_lang.psi

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.IF
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.call.confirms

object If {
    /**
     * Whether `call` is an
     *
     * ```
     * if ... do
     * ...
     * end
     * ```
     */
    @RequiresReadLock
    fun `is`(call: Call): Boolean = call.isCalling(KERNEL, IF, 2) && confirms(call, KERNEL, IF, 2)
}
