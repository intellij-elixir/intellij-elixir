package org.elixir_lang.psi.scope.variable

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.expanderAnswers
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import java.util.concurrent.atomic.AtomicReference

/** The variables a call may name, read from the variable walk alone. */
object Variables {
    private val VARIABLES = keptKey<VisitedElementSetResolveResult>("${Variables::class.java.name}.VARIABLES")
    private val INCOMPLETE_CODE_VARIABLES =
        keptKey<VisitedElementSetResolveResult>("${Variables::class.java.name}.INCOMPLETE_CODE_VARIABLES")

    @RequiresReadLock
    fun of(call: Call, incompleteCode: Boolean): List<VisitedElementSetResolveResult> {
        ThreadingAssertions.assertReadAccess()

        if (!VariableSymbol.isOccurrence(call)) return emptyList()

        return kept(call, if (incompleteCode) INCOMPLETE_CODE_VARIABLES else VARIABLES) {
            call.functionName()?.let { MultiResolve.resolveResultList(it, incompleteCode, call) }.orEmpty()
        }
    }

    internal fun <T> keptKey(name: String): Key<CachedValue<AtomicReference<List<T>>>> = Key(name)

    /** What [compute], which runs the variable walk from [element], gives, kept with [element] under [key]. */
    @RequiresReadLock
    internal fun <T> kept(
        element: PsiElement,
        key: Key<CachedValue<AtomicReference<List<T>>>>,
        compute: () -> List<T>
    ): List<T> {
        val cached = CachedValuesManager.getManager(element.project).getCachedValue(
            element,
            key,
            {
                // The file as well: a non-physical file's edits do not move the PSI count.
                CachedValueProvider.Result.create(
                    AtomicReference(),
                    expanderAnswers(element),
                    element.containingFile
                )
            },
            false
        )

        return cached.get() ?: run {
            // The walk runs outside the cached value's provider, so its recursion guard does not see a walk that
            // recursion prevention cut short.
            val stamp = RecursionManager.markStack()
            val answer = RecursionManager.doPreventingRecursion(Pair(key, element), true) { compute() }.orEmpty()

            if (stamp.mayCacheNow()) cached.compareAndSet(null, answer)

            answer
        }
    }
}
