package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.PsiSearchScopeUtil
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock

@Suppress("UnstableApiUsage")
internal object UsageScope {
    /** Whether [scope] holds [file], or something in it. */
    @RequiresReadLock
    fun holds(scope: SearchScope, file: PsiFile): Boolean =
        when (scope) {
            is LocalSearchScope -> scope.scope.any { isIn(it, file) }
            else -> PsiSearchScopeUtil.isInScope(scope, file)
        }

    @RequiresReadLock
    fun holds(scope: SearchScope, usage: PsiUsage): Boolean =
        when (scope) {
            is LocalSearchScope -> holdsLocally(scope, usage.file, usage.range)
            else -> holds(scope, usage.file)
        }

    private fun holdsLocally(scope: LocalSearchScope, file: PsiFile, range: TextRange): Boolean =
        // A usage is on its host file, so each scope element's range is read there too.
        scope.scope.any { isIn(it, file) && onHost(it.containingFile, it.textRange).second.contains(range) }

    /**
     * Whether [element] is in [file], a host file. A template file's roots share one view provider and one text, and a
     * scope over decompiled mirror elements covers the compiled file, the mirror's original file.
     */
    private fun isIn(element: PsiElement, file: PsiFile): Boolean =
        InjectedLanguageManager.getInstance(file.project).getTopLevelFile(element)?.originalFile?.viewProvider == file.viewProvider
}
