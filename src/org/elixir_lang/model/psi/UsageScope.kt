package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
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
        // A usage is on its host file, so each scope element is read there too. A template file's roots share one view
        // provider and one text, and a scope over decompiled mirror elements covers the compiled file, the mirror's
        // original file.
        return scope.scope.any {
            val (hostFile, hostRange) = onHost(it.containingFile ?: return@any false, it.textRange)

            hostFile.originalFile.viewProvider == file.viewProvider && hostRange.contains(range)
        }
    }
}
