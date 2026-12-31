package org.elixir_lang.psi

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.reference.CaptureNameArity

/** Whether this bare name is called: something is piped into it, it is given a `do` block, or it is captured, `&name/1`. */
@RequiresReadLock
fun UnqualifiedNoArgumentsCall<*>.isCalled(): Boolean = resolvedFinalArity() != 0 || CaptureNameArity.of(this) != null
