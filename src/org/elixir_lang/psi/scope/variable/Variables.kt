package org.elixir_lang.psi.scope.variable

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import java.util.concurrent.atomic.AtomicReference

/** The variables a call may name, read from the variable walk alone. */
object Variables {
    private val VARIABLES =
        Key<CachedValue<AtomicReference<List<VisitedElementSetResolveResult>>>>("${Variables::class.java.name}.VARIABLES")
    private val INCOMPLETE_CODE_VARIABLES =
        Key<CachedValue<AtomicReference<List<VisitedElementSetResolveResult>>>>(
            "${Variables::class.java.name}.INCOMPLETE_CODE_VARIABLES"
        )

    @RequiresReadLock
    fun of(call: Call, incompleteCode: Boolean): List<VisitedElementSetResolveResult> {
        ThreadingAssertions.assertReadAccess()

        // `foo()` and `|> foo` call a function
        if (call !is UnqualifiedNoArgumentsCall<*> || Unquote.arity(call) != 0) return emptyList()

        val cached = CachedValuesManager.getManager(call.project).getCachedValue(
            call,
            if (incompleteCode) INCOMPLETE_CODE_VARIABLES else VARIABLES,
            {
                // The file as well: a non-physical file's edits do not move MODIFICATION_COUNT.
                CachedValueProvider.Result.create(
                    AtomicReference(),
                    PsiModificationTracker.MODIFICATION_COUNT,
                    call.containingFile
                )
            },
            false
        )

        return cached.get() ?: run {
            // The walk runs outside the cached value's provider, so its recursion guard does not see a walk that
            // recursion prevention cut short.
            val stamp = RecursionManager.markStack()
            val variables = RecursionManager.doPreventingRecursion(call, true) {
                call.functionName()?.let { MultiResolve.resolveResultList(it, incompleteCode, call) }
            }.orEmpty()

            if (stamp.mayCacheNow()) cached.compareAndSet(null, variables)

            variables
        }
    }
}
