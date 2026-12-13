package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.PsiSearchScopeUtil
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock

@Suppress("UnstableApiUsage")
internal object UsageScope {
    @RequiresReadLock
    fun holds(scope: SearchScope, usage: PsiUsage): Boolean =
        when (scope) {
            is LocalSearchScope -> holdsLocally(scope, usage.file, usage.range)
            else -> PsiSearchScopeUtil.isInScope(scope, usage.file)
        }

    private fun holdsLocally(scope: LocalSearchScope, file: PsiFile, range: TextRange): Boolean {
        // A template file's roots share one view provider and one text, and a scope over decompiled mirror elements
        // covers the compiled file, the mirror's original file.
        val holdsItself = scope.scope.any {
            it.containingFile?.originalFile?.viewProvider == file.viewProvider && it.textRange.contains(range)
        }
        if (holdsItself) return true

        // A local scope over a host file never reaches into its injected fragments.
        val injectedLanguageManager = InjectedLanguageManager.getInstance(file.project)

        return injectedLanguageManager.isInjectedFragment(file) &&
            scope.containsRange(
                injectedLanguageManager.getTopLevelFile(file),
                injectedLanguageManager.injectedToHost(file, range)
            )
    }
}
