package org.elixir_lang.sdk.elixir

import com.intellij.facet.ProjectFacetManager
import com.intellij.openapi.application.readAndEdtWriteAction
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import com.intellij.util.xmlb.annotations.Tag
import com.intellij.util.xmlb.annotations.XCollection
import kotlinx.coroutines.launch
import org.elixir_lang.Facet
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.util.ElixirCoroutineService
import org.elixir_lang.util.awaitJpsProjectLoaded

/**
 * This machine's Elixir SDK renames, old name to new, so a project that names an SDK by an old name finds it again. A
 * later rename of the same old name replaces the earlier, and removing an SDK forgets every rename that leads to it.
 */
@Service(Service.Level.APP)
@State(name = "ElixirSdkRenames", storages = [Storage(value = "elixirSdkRenames.xml", roamingType = RoamingType.DISABLED)])
class SdkRenames : PersistentStateComponent<SdkRenames.State> {
    class State {
        @XCollection(style = XCollection.Style.v2)
        var renames: MutableList<Rename> = mutableListOf()
    }

    @Tag("rename")
    class Rename(var old: String = "", var new: String = "")

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    @Synchronized
    internal fun record(old: String, new: String) {
        release(old)
        release(new)
        state.renames.add(Rename(old, new))
    }

    /**
     * [name] names an SDK again, so it forwards nowhere; a name that reached it through the SDK that left it now leads to
     * that SDK's last name.
     */
    private fun release(name: String) {
        if (state.renames.none { it.old == name }) return
        val last = follow(name)
        state.renames.removeIf { it.old == name || (it.new == name && last == null) }
        if (last != null) state.renames.filter { it.new == name }.forEach { it.new = last }
    }

    /** The SDK named [name] is gone, so no name leads to it any more, and [name] is released. */
    @Synchronized
    internal fun forget(name: String) {
        state.renames.removeAll(state.renames.filter { follow(it.old) == name })
        release(name)
    }

    @Synchronized
    internal fun isEmpty(): Boolean = state.renames.isEmpty()

    /** The last name [name] was renamed to; null when it was never renamed, or its renames lead back to it. */
    @Synchronized
    fun follow(name: String): String? {
        val newByOld = state.renames.associate { it.old to it.new }
        val seen = mutableSetOf(name)
        var current = name
        while (true) {
            current = newByOld[current] ?: break
            if (!seen.add(current)) return null
        }
        return current.takeIf { it != name }
    }

    /** The Elixir SDK named [name], else the one [name]'s renames lead to. */
    fun sdkNamed(name: String): Sdk? = Facet.sdkNamed(name) ?: follow(name)?.let(Facet::sdkNamed)

    companion object {
        fun getInstance(): SdkRenames = service()
    }
}

/**
 * Points a project's references to an Elixir SDK name the table no longer has at the Elixir SDK [SdkRenames] follows the
 * name to: a module's own Elixir SDK, an Elixir project SDK and an Elixir facet's SDK.
 */
internal object SdkRenamesRepair {
    /** A reference [holder], a module or the project by name, made to the Elixir SDK [old], now pointed at [new]. */
    data class Repair(val holder: String, val old: String, val new: String)

    /** Repairs [project]'s references, giving each repair written. */
    suspend fun repair(project: Project): List<Repair> {
        // With no rename recorded, no name follows, so the walk finds nothing.
        if (SdkRenames.getInstance().isEmpty()) return emptyList()
        // With no modality given, after any dialog has closed; the read is redone if anything was written since.
        return readAndEdtWriteAction {
            val repairs = if (project.isDisposed) emptyList() else repairs(project)
            if (repairs.isEmpty()) {
                value(emptyList())
            } else {
                writeAction { if (project.isDisposed) emptyList() else repairs.map { (repair, write) -> write(); repair } }
            }
        }
    }

    /**
     * Points every Elixir facet of the open [project] that named [sdk] by [previousName] at [sdk]. At the rename the old
     * name can only mean [sdk]; [repair] later can't tell it from a reference to an SDK that took the name since.
     */
    @RequiresReadLock
    @RequiresWriteLock
    fun followRename(project: Project, previousName: String, sdk: Sdk) {
        for (facet in ProjectFacetManager.getInstance(project).getFacets(Facet.ID)) {
            ProgressManager.checkCanceled()
            if (ElixirSdkLookup.facetSdkName(facet.module) == previousName) facet.sdk = sdk
        }
    }

    /** [repair] for the open [project], whose model the platform may still be writing. */
    fun repairLater(project: Project) {
        project.service<ElixirCoroutineService>().scope.launch { repair(project) }
    }

    /** Each reference whose name names no SDK but follows to an Elixir SDK, with its write. */
    @RequiresReadLock
    private fun repairs(project: Project): List<Pair<Repair, () -> Unit>> = buildList {
        fun addRepair(holder: String, name: String?, write: (Sdk) -> Unit) {
            val sdk = name?.let(SdkRenames.getInstance()::sdkNamed) ?: return
            add(Repair(holder, name, sdk.name) to { write(sdk) })
        }

        for (module in ModuleManager.getInstance(project).modules) {
            ProgressManager.checkCanceled()
            ElixirSdkLookup.ownElixirEntry(module)?.takeIf { it.jdk == null }?.let { entry ->
                addRepair(module.name, entry.jdkName) { ModuleRootModificationUtil.setModuleSdk(module, it) }
            }
        }

        val projectRoots = ProjectRootManager.getInstance(project)
        if (projectRoots.projectSdk == null && projectRoots.projectSdkTypeName == Type.instance.name) {
            addRepair(project.name, projectRoots.projectSdkName) { projectRoots.projectSdk = it }
        }

        for (facet in ProjectFacetManager.getInstance(project).getFacets(Facet.ID)) {
            ProgressManager.checkCanceled()
            if (facet.sdk == null) addRepair(facet.module.name, facet.configuration.sdkName) { facet.sdk = it }
        }
    }
}

/**
 * [SdkRenamesRepair] at open, once the JPS model has loaded: the `.iml` state applied over the cached model would discard
 * a write. The project's SDK conditions tell the repairs.
 */
internal class SdkRenamesRepairAtOpen : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        awaitJpsProjectLoaded(project)
        val repairs = SdkRenamesRepair.repair(project)
        if (repairs.isNotEmpty()) project.service<ProjectSdkConditions>().tellRenamed(repairs)
    }
}
