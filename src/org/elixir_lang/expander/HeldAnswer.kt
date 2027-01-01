package org.elixir_lang.expander

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.textStamp
import java.util.concurrent.atomic.AtomicReference

/**
 * An answer read from the held expansions, kept with an element until [ProjectModules.heldAnswers] moves. A warm-up may
 * end while it is read, so what it is kept in is stamped first: the platform stamps a value once it is computed.
 */
internal class HeldAnswer<T : Any>(name: String) {
    private val key = Key.create<CachedValue<AtomicReference<T?>>>(name)

    /** What [compute] gives for [element], where `null` isn't kept. */
    @RequiresReadLock
    fun of(element: PsiElement, compute: () -> T?): T? {
        val kept = CachedValuesManager.getCachedValue(element, key) {
            CachedValueProvider.Result.create(
                AtomicReference(),
                ProjectModules.getInstance(element.project).heldAnswers,
                // A non-physical file's edits do not move the project's count.
                textStamp(element.containingFile),
            )
        }
        kept.get()?.let { return it }
        val stamp = RecursionManager.markStack()

        return compute()?.also { if (stamp.mayCacheNow()) kept.set(it) }
    }
}
