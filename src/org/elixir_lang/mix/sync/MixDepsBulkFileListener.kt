package org.elixir_lang.mix.sync

import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.elixir_lang.sdk.condition.ProjectSdkConditions

/**
 * Canonical VFS listener for Mix dep sync requests.
 *
 * The callback is intentionally bounded: iterate the supplied events, classify cheap path shape against the folders
 * holding deps that the latest scan published ([ProjectSdkConditions.mixFolders]), enqueue into [MixDepsSyncService],
 * and return. Before the first scan publishes them, it holds the path of each file created, deleted, moved or copied for
 * that scan to classify. Module/content-root ownership is resolved later by the service under read access.
 */
class MixDepsBulkFileListener(private val project: Project) : BulkFileListener {
    override fun after(events: MutableList<out VFileEvent>) {
        val service = project.service<MixDepsSyncService>()
        val folders = project.serviceIfCreated<ProjectSdkConditions>()?.mixFolders
        for (event in events) {
            classifyVfsEvent(event, folders)?.let(service::enqueue)
            if (folders == null) {
                val url = heldUrlOf(event) ?: continue
                // Published since this batch read it: the scan classified what it held, and this event is classified now.
                if (!service.hold(url)) {
                    classifyVfsEvent(event, project.service<ProjectSdkConditions>().mixFolders)?.let(service::enqueue)
                }
            }
        }
    }
}
