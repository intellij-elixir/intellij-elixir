package org.elixir_lang.sdk.elixir

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.ui.EditorNotifications
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import org.elixir_lang.Facet
import org.elixir_lang.facet.Type as ElixirFacetType
import org.elixir_lang.isElixirModuleType
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.sdk.ProcessOutput.isSmallIde

/** Writes a module's Elixir SDK pick where the running IDE reads it, which [ElixirSdkLookup.resolve] then finds. */
object ElixirSdkAssignment {
    /** Where [assign] writes a module's Elixir SDK pick. */
    enum class Target { FACET, MODULE_SDK, PROJECT_SDK }

    /** On a small IDE, [module]'s Elixir facet; on IntelliJ IDEA, an `ELIXIR_MODULE`'s module SDK, else the project SDK. */
    fun target(module: Module): Target = when {
        isSmallIde -> Target.FACET
        module.isElixirModuleType() -> Target.MODULE_SDK
        else -> Target.PROJECT_SDK
    }

    /**
     * Writes [sdk] at [module]'s [target]. A facet, added as "Elixir facet" when absent, names it. A module or project
     * SDK is the table's SDK of that name, because a pick may be a `ProjectSdksModel` copy. A module given the project SDK
     * gets it through [assignProjectSdk], and has its own Elixir entry, present or dangling, set to inherit.
     */
    @RequiresWriteLock
    fun assign(module: Module, sdk: Sdk) {
        when (target(module)) {
            Target.FACET -> facet(module).sdk = sdk
            Target.MODULE_SDK -> ModuleRootModificationUtil.setModuleSdk(module, tableSdk(sdk))
            Target.PROJECT_SDK -> {
                assignProjectSdk(module.project, sdk)
                inheritOwnElixirEntry(module)
            }
        }

        EditorNotifications.getInstance(module.project).updateAllNotifications()
    }

    /**
     * On IntelliJ IDEA, sets [module] to inherit the project SDK; a module whose [target] is the project SDK only from its
     * own Elixir entry, as [assign] does. A small IDE has no project SDK to inherit.
     */
    @RequiresWriteLock
    fun inherit(module: Module) {
        when (target(module)) {
            Target.FACET -> error("A small IDE reads the Elixir facet, not the project SDK")
            Target.MODULE_SDK -> ModuleRootModificationUtil.setSdkInherited(module)
            Target.PROJECT_SDK -> inheritOwnElixirEntry(module)
        }
        EditorNotifications.getInstance(module.project).updateAllNotifications()
    }

    /**
     * Makes the table's SDK named as [sdk] [project]'s SDK. A project SDK that isn't Elixir's, replaced, stays the SDK of
     * each module that inherited it and whose [target] is the project SDK.
     */
    @RequiresWriteLock
    fun assignProjectSdk(project: Project, sdk: Sdk) {
        val projectRootManager = ProjectRootManager.getInstance(project)
        projectRootManager.projectSdk?.takeIf { it.sdkType !== Type.instance }?.let { keepForInheritors(project, it) }
        projectRootManager.projectSdk = tableSdk(sdk)
        EditorNotifications.getInstance(project).updateAllNotifications()
    }

    /** A module's Elixir SDK entry as [ElixirSdkLookup.resolve] reads it. */
    sealed interface Entry {
        /** What a sentence says the module uses. */
        val said: String

        /** On IntelliJ IDEA, it names no Elixir SDK of its own, so reads the project SDK. */
        data object Inherited : Entry {
            override val said: String get() = "the project SDK"
        }

        /** It names an Elixir SDK of its own, which the table may or may not have. */
        data class Named(val name: String) : Entry {
            override val said: String get() = name
        }

        /** On a small IDE, its facet names no SDK. */
        data object None : Entry {
            override val said: String get() = "no SDK"
        }
    }

    /** [module]'s [Entry]: the Elixir SDK it names for itself ([ElixirSdkLookup.ownSdk]), else what it reads without one. */
    @RequiresReadLock
    fun entry(module: Module): Entry =
        if (isSmallIde) ElixirSdkLookup.ownSdk(module)?.let { Entry.Named(it.name) } ?: Entry.None
        else entry(ModuleRootManager.getInstance(module))

    /** On IntelliJ IDEA, the [Entry] of [rootModel], a module's saved roots or the ones a dialog would save. */
    @RequiresReadLock
    fun entry(rootModel: ModuleRootModel): Entry = ElixirSdkLookup.ownSdk(rootModel)?.let { Entry.Named(it.name) } ?: Entry.Inherited

    /** As [entry] of [rootModel], an SDK renamed since its name was stored under its new name: a dialog's roots may not have it. */
    @RequiresReadLock
    fun entryResolved(rootModel: ModuleRootModel): Entry =
        ElixirSdkLookup.ownSdkResolved(rootModel)?.let { Entry.Named(it.sdk?.name ?: it.name) } ?: Entry.Inherited

    /** On IntelliJ IDEA, sets [rootModel]'s SDK to [entry]: the one it names, whether or not the table has it, else the project's. */
    fun write(rootModel: ModifiableRootModel, entry: Entry) =
        if (entry is Entry.Named) rootModel.setInvalidSdk(entry.name, Type.instance.name) else rootModel.inheritSdk()

    /**
     * Whether the umbrella app [app] can be given its root's [Entry] by [copyRoot]: not when its [target] is the project
     * SDK, which only the Project SDK row's pick reaches.
     */
    fun takesRootEntry(app: Module): Boolean = target(app) != Target.PROJECT_SDK

    /** Each umbrella app among [modules] that [takesRootEntry], to its root, over each [rootModel] ([Umbrellas.rootsOf]). */
    @RequiresReadLock
    fun appRoots(
        modules: Collection<Module>,
        rootModel: (Module) -> ModuleRootModel = ModuleRootManager::getInstance,
    ): Map<Module, Module> = Umbrellas.rootsOf(modules, rootModel).filterKeys(::takesRootEntry)

    /** Each app of [roots], as [appRoots] answers them, that is [splitFrom] its root, to its [Entry]. */
    @RequiresReadLock
    fun splitsIn(roots: Map<Module, Module>): Map<Module, Entry> =
        roots.mapNotNull { (app, root) -> splitFrom(app, root)?.let { app to it } }.toMap()

    /** The [Entry] of [app], an umbrella app that [takesRootEntry], where it differs from its root [root]'s, each read by [entries]. */
    @RequiresReadLock
    fun splitFrom(app: Module, root: Module, entries: (Module) -> Entry = ::entry): Entry? = splitFrom(entries(app), entries(root))

    /** [app], an umbrella app's [Entry], where it differs from its root's, [root]. */
    fun splitFrom(app: Entry, root: Entry): Entry? = app.takeIf { it != root }

    /**
     * Gives the umbrella app [app], which [takesRootEntry], [entry], its root's [Entry], as the root holds it: an SDK by
     * name, whether or not the table has it, else none of its own.
     */
    @RequiresWriteLock
    fun copyRoot(app: Module, entry: Entry) {
        when (target(app)) {
            Target.FACET -> {
                val facet = facet(app)
                facet.configuration.sdkName = (entry as? Entry.Named)?.name
                FacetManager.getInstance(app).facetConfigurationChanged(facet)
            }
            Target.MODULE_SDK -> ModuleRootModificationUtil.updateModel(app) { model -> write(model, entry) }
            Target.PROJECT_SDK -> error("Only the project SDK reaches '${app.name}', which takes no umbrella root's entry")
        }
        EditorNotifications.getInstance(app.project).updateAllNotifications()
    }

    /** [module]'s Elixir facet, added as "Elixir facet" when absent. */
    @RequiresWriteLock
    private fun facet(module: Module): Facet {
        val facetManager = FacetManager.getInstance(module)
        return facetManager.getFacetByType(Facet.ID)
            ?: facetManager.addFacet(FacetType.findInstance(ElixirFacetType::class.java), "Elixir facet", null)
    }

    @RequiresWriteLock
    private fun keepForInheritors(project: Project, projectSdk: Sdk) {
        for (candidate in ModuleManager.getInstance(project).modules) {
            if (target(candidate) == Target.PROJECT_SDK && ModuleRootManager.getInstance(candidate).isSdkInherited) {
                ModuleRootModificationUtil.setModuleSdk(candidate, projectSdk)
            }
        }
    }

    @RequiresWriteLock
    private fun inheritOwnElixirEntry(module: Module) {
        if (ElixirSdkLookup.ownElixirEntry(module) != null) {
            ModuleRootModificationUtil.setSdkInherited(module)
        }
    }

    private fun tableSdk(sdk: Sdk): Sdk =
        checkNotNull(Facet.sdkNamed(sdk.name)) { "Elixir SDK '${sdk.name}' is not in the SDK table" }
}
