package org.elixir_lang.mix.sync

import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.platform.workspace.jps.entities.LibraryDependency
import com.intellij.platform.workspace.jps.entities.LibraryEntity
import com.intellij.platform.workspace.jps.entities.LibraryId
import com.intellij.platform.workspace.jps.entities.LibraryTableId
import com.intellij.platform.workspace.jps.entities.ModuleDependency
import com.intellij.platform.workspace.jps.entities.ModuleEntity
import com.intellij.platform.workspace.jps.entities.ModuleId
import com.intellij.platform.workspace.storage.EntityChange
import com.intellij.platform.workspace.storage.SymbolicEntityId
import com.intellij.platform.workspace.storage.VersionedStorageChange
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.mix.library.Kind
import org.elixir_lang.mix.project.readSettingsFile
import org.elixir_lang.mix.project.settingsFolder
import java.nio.file.Path

/**
 * Whether [change] is the platform reading the project's files again, and takes from a module a dependency on a module or
 * a project library, or takes a Mix library, that a sync may have given.
 *
 * Nothing public says who made a change of the model. What a user or a sync removes is still named in the file on disk
 * until the next save, and what a reading takes is not.
 */
internal fun losesToReading(project: Project, change: VersionedStorageChange): Boolean =
    change.getChanges(ModuleEntity::class.java).any { it is EntityChange.Replaced && losesEntries(project, it) } ||
        losesLibrary(project, change)

private fun losesEntries(project: Project, change: EntityChange.Replaced<ModuleEntity>): Boolean {
    val lost = entries(change.oldEntity) - entries(change.newEntity)
    if (lost.isEmpty()) return false
    val module = ModuleManager.getInstance(project).findModuleByName(change.newEntity.name) ?: return false
    // Null where there is no file, as in a project never saved: there is nothing to read again.
    val file = readSettingsFile(Path.of(moduleFilePath(module))) ?: return false
    val named = file.getChildren("component").flatMap { it.getChildren("orderEntry") }
        .mapNotNullTo(HashSet()) { entry ->
            entry.getAttributeValue("module-name")?.let { ModuleId(it) }
                ?: entry.getAttributeValue("name")?.takeIf { entry.getAttributeValue("level") == LibraryTableId.ProjectLibraryTableId.level }?.let { LibraryId(it, LibraryTableId.ProjectLibraryTableId) }
        }
    return lost.any { it !in named }
}

/** The modules and project libraries [module] depends on. */
private fun entries(module: ModuleEntity): Set<SymbolicEntityId<*>> = module.dependencies.mapNotNullTo(HashSet()) { dependency ->
    when (dependency) {
        is ModuleDependency -> dependency.module
        is LibraryDependency -> dependency.library.takeIf { it.tableId == LibraryTableId.ProjectLibraryTableId }
        else -> null
    }
}

private fun losesLibrary(project: Project, change: VersionedStorageChange): Boolean {
    val lost = change.getChanges(LibraryEntity::class.java).filterIsInstance<EntityChange.Removed<LibraryEntity>>()
        .map { it.oldEntity }
        .filter { it.tableId == LibraryTableId.ProjectLibraryTableId && it.typeId?.name == Kind.kindId }
        .mapTo(HashSet()) { it.name }
    if (lost.isEmpty()) return false
    val files = (project.settingsFolder() ?: return false).resolve("libraries").toFile().listFiles { file -> file.extension == "xml" }.orEmpty()
    files.forEach { file -> readSettingsFile(file.toPath())?.getChild("library")?.getAttributeValue("name")?.let(lost::remove) }
    return lost.isNotEmpty()
}
