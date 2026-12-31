package org.elixir_lang.junit

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent

/**
 * Logs an error, which fails the test, for a write to a file whose document has unsaved text.
 *
 * The platform fails such a test with "Unexpected memory-disk conflict in tests" only when the event it queues at the
 * write runs before something saves or reloads the document, so by chance.
 */
internal class UnsavedTextOverwrites private constructor() : BulkFileListener {
    override fun before(events: List<VFileEvent>) {
        for (event in events) {
            if (event is VFileContentChangeEvent && overwritesUnsavedText(event)) {
                LOG.error(
                    "${event.file.path} was written while its document had unsaved text. " +
                        "`configureFromExistingVirtualFile` writes the file it opens: open it with `openFileInEditor`, " +
                        "read its document, or save the document first."
                )
            }
        }
    }

    /** The condition `MemoryDiskConflictResolver.beforeContentChange` asks its question on. */
    private fun overwritesUnsavedText(event: VFileContentChangeEvent): Boolean {
        if (event.isFromSave || !event.file.isValid) return false
        val documents = FileDocumentManager.getInstance()
        val document = documents.getCachedDocument(event.file) ?: return false

        return documents.isDocumentUnsaved(document) && document.modificationStamp != event.oldModificationStamp
    }

    companion object {
        private val LOG = logger<UnsavedTextOverwrites>()

        /** Fails the running test for each such write until [parent] is disposed. */
        fun failUntil(parent: Disposable) =
            ApplicationManager.getApplication().messageBus.connect(parent)
                .subscribe(VirtualFileManager.VFS_CHANGES, UnsavedTextOverwrites())
    }
}
