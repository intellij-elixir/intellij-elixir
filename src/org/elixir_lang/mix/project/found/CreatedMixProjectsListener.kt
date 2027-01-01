package org.elixir_lang.mix.project.found

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.Project.isMixProject
import org.elixir_lang.mix.Project.isPartOfAProject

/** Tells [CreatedMixProjects] of the folders that can hold a new Mix project, and [SeenMixProjects] of those renamed or moved. */
internal class CreatedMixProjectsListener(private val project: Project) : BulkFileListener, ModuleRootListener {
    override fun rootsChanged(event: ModuleRootEvent) = project.service<CreatedMixProjects>().rootsChanged()

    override fun after(events: MutableList<out VFileEvent>) {
        for (event in events) {
            when (event) {
                is VFileCreateEvent -> event.file?.let { added(it, FolderChange.CREATED) }
                is VFileCopyEvent -> event.findCreatedFile()?.let { added(it, FolderChange.CREATED) }
                is VFileMoveEvent -> moved(event.file, event.oldPath, event.newPath) { isFromOutside(event) }
                is VFilePropertyChangeEvent -> if (event.isRename) moved(event.file, event.oldPath, event.newPath) { false }
            }
        }
    }

    private fun moved(file: VirtualFile, oldPath: String, newPath: String, isCreated: () -> Boolean) {
        project.service<CreatedMixProjects>().onceStarted {
            if (file.isDirectory) project.service<SeenMixProjects>().move(oldPath, newPath)
            added(file, if (file.isDirectory && isCreated()) FolderChange.CREATED else FolderChange.MOVED)
        }
    }

    /** Tells of [folderChange] where [file] is a folder, and of what the Mix project [file] is in gains by it. */
    private fun added(file: VirtualFile, folderChange: FolderChange) {
        val created = project.service<CreatedMixProjects>()
        val isFolder = file.isDirectory
        if (isFolder) created.folderChanged(file, folderChange)

        // By its name first, as every file added anywhere comes here.
        val gained = when {
            !isFolder && file.name == MIX_EXS -> FolderChange.GAINED_MIX_EXS
            isPartOfAProject(file) -> FolderChange.GAINED_PROJECTS_FILE
            else -> return
        }
        file.parent?.takeIf(::isMixProject)?.let { created.folderChanged(it, gained) }
    }

    /** Whether [event] brings its folder in from outside every content root, and none comes with it. */
    private fun isFromOutside(event: VFileMoveEvent): Boolean =
        ProjectFileIndex.getInstance(project).getContentRootForFile(event.oldParent, false) == null &&
            // By path, old and new, as the content roots below a folder follow it in an event of their own.
            ProjectRootManager.getInstance(project).contentRootUrls.map(VfsUtilCore::urlToPath)
                .none { Umbrellas.isAtOrUnder(it, event.oldPath) || Umbrellas.isAtOrUnder(it, event.newPath) }
}
