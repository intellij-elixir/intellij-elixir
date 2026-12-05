package org.elixir_lang.psi

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.UNLESS
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.call.confirms

object Unless {
    /**
     * Whether `call` is an
     *
     * ```
     * unless ... do
     * ...
     * end
     * ```
     */
    @RequiresReadLock
    fun `is`(call: Call): Boolean = call.isCalling(KERNEL, UNLESS, 2) && confirms(call, KERNEL, UNLESS, 2)
}
