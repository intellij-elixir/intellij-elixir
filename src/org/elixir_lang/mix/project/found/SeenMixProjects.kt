package org.elixir_lang.mix.project.found

import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.xmlb.annotations.Attribute
import org.elixir_lang.mix.Project.MIX_EXS

/**
 * The Mix projects a project has seen, kept in its workspace file. One of them with no module was left out.
 */
@Service(Service.Level.PROJECT)
@State(name = "ElixirSeenMixProjects", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class SeenMixProjects : SerializablePersistentStateComponent<SeenMixProjects.Seen>(Seen()) {
    /** [mixExsPaths] are absolute and system-independent. The file holds them as `$PROJECT_DIR$` paths, so they move with the project. */
    data class Seen(@JvmField @Attribute val seeded: Boolean = false, @JvmField val mixExsPaths: List<String> = emptyList())

    /** Whether a Mix project that isn't in the list is new. */
    val isSeeded: Boolean get() = state.seeded

    /** Those of [folders] whose Mix project is in the list. */
    fun heldAmong(folders: Collection<VirtualFile>): Set<VirtualFile> =
        keys(state).let { keys -> folders.filterTo(HashSet()) { folder -> pathsOf(folder).any { Umbrellas.folderKey(it) in keys } } }

    /** Adds the Mix projects in [folders]. */
    fun record(folders: Collection<VirtualFile>) {
        updateState { withAdded(it, folders) }
    }

    /** Adds the Mix projects in [folders]; from then on, one that isn't in the list is new. */
    fun seed(folders: Collection<VirtualFile>) {
        updateState { withAdded(it, folders).copy(seeded = true) }
    }

    /**
     * Has the Mix projects below the folder that was at [oldPath] follow it to [newPath]. Its own keeps its path, so it is
     * new at the other one.
     */
    fun move(oldPath: String, newPath: String) {
        val own = Umbrellas.folderKey("$oldPath/$MIX_EXS")
        updateState { seen ->
            seen.copy(
                mixExsPaths = seen.mixExsPaths.map { path ->
                    if (Umbrellas.isAtOrUnder(path, oldPath) && Umbrellas.folderKey(path) != own) newPath + path.substring(oldPath.length) else path
                }.sorted(),
            )
        }
    }

    private fun withAdded(seen: Seen, folders: Collection<VirtualFile>): Seen {
        val keys = keys(seen)
        val added = folders.flatMap(::pathsOf).distinct().filter { Umbrellas.folderKey(it) !in keys }
        return seen.copy(mixExsPaths = (seen.mixExsPaths + added).sorted())
    }

    private fun keys(seen: Seen): Set<String> = seen.mixExsPaths.mapTo(HashSet(), Umbrellas::folderKey)

    /** The path of the `mix.exs` in [folder] and, where a link leads there, its real one, as another scan may find it by either. */
    private fun pathsOf(folder: VirtualFile): List<String> = listOfNotNull(folder.path, folder.canonicalPath).distinct().map { "$it/$MIX_EXS" }
}
