package org.elixir_lang.psi

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.impl.PsiManagerEx
import com.intellij.psi.impl.source.PsiFileImpl
import org.elixir_lang.beam.FileType as BeamFileType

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

/**
 * Each `.beam` that is decompiled while [block] runs, where [under] is on the stack if it is given. A `.beam` whose text
 * is still in memory isn't decompiled again.
 */
internal fun decompiles(under: Class<*>? = null, block: () -> Unit): List<VirtualFile> {
    val decompiled = mutableListOf<VirtualFile>()
    val recording = Disposer.newDisposable()
    // The platform tells it on the thread that asked for the text.
    ApplicationManager.getApplication().messageBus.connect(recording).subscribe(
        FileDocumentManagerListener.TOPIC,
        object : FileDocumentManagerListener {
            override fun fileContentLoaded(file: VirtualFile, document: Document) {
                if (file.fileType == BeamFileType.INSTANCE && (under == null || isOnTheStack(under))) {
                    synchronized(decompiled) { decompiled += file }
                }
            }
        }
    )

    return try {
        block()

        synchronized(decompiled) { decompiled.toList() }
    } finally {
        Disposer.dispose(recording)
    }
}

private fun isOnTheStack(type: Class<*>): Boolean = Throwable().stackTrace.any { it.className == type.name }

/** Whether [file]'s tree is loaded. */
internal fun isLoaded(project: Project, file: VirtualFile): Boolean =
    (PsiManagerEx.getInstanceEx(project).fileManager.getCachedPsiFile(file) as? PsiFileImpl)?.isContentsLoaded == true
