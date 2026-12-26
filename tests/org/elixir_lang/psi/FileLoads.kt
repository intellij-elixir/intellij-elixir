package org.elixir_lang.psi

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.impl.PsiManagerEx
import com.intellij.psi.impl.source.PsiFileImpl

/** What [block] answers, and each file whose tree it loads. */
internal fun <T> loads(project: Project, block: () -> T): Pair<T, Set<VirtualFile>> {
    val loaded = mutableSetOf<VirtualFile>()
    val recording = Disposer.newDisposable()
    PsiManagerEx.getInstanceEx(project).setAssertOnFileLoadingFilter(
        { file ->
            synchronized(loaded) { loaded += file }
            false
        },
        recording
    )

    return try {
        val answer = block()

        answer to synchronized(loaded) { loaded.toSet() }
    } finally {
        Disposer.dispose(recording)
    }
}

/** Whether [file]'s tree is loaded. */
internal fun isLoaded(project: Project, file: VirtualFile): Boolean =
    (PsiManagerEx.getInstanceEx(project).fileManager.getCachedPsiFile(file) as? PsiFileImpl)?.isContentsLoaded == true
