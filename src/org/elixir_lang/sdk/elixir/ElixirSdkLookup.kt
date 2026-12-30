package org.elixir_lang.sdk.elixir

import com.intellij.facet.FacetManager
import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.openapi.diagnostic.trace
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleJdkOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModels
import org.elixir_lang.reference.resolver.moduleOf
import org.elixir_lang.sdk.ProcessOutput.isSmallIde
import org.elixir_lang.sdk.erlang.ElixirPageEdits

/**
 * The result of resolving an Elixir SDK for a module, project, or PSI element.
 *
 * [Ready] carries the Elixir [Sdk]. [MissingElixirSdk] means none is set, or the one named isn't in the table and isn't
 * renamed to one that is.
 *
 * Use the [sdk] extension property to extract the [Sdk] or null without a `when` expression.
 */
sealed class ElixirSdkResolution {
    data class Ready(val sdk: Sdk) : ElixirSdkResolution()
    /** [name] is the name the module or project stores, or empty when it stores none. */
    data class MissingElixirSdk(val name: String) : ElixirSdkResolution()
}

/** Returns the [Sdk] if this is [ElixirSdkResolution.Ready], otherwise null. */
val ElixirSdkResolution.sdk: Sdk? get() = (this as? ElixirSdkResolution.Ready)?.sdk

/**
 * Resolves the most specific Elixir SDK for a given [Module], [Project], or [PsiElement].
 *
 * All overloads require a read lock ([RequiresReadLock]). Callers that are not already inside
 * a platform-provided read action (e.g. background inspection threads) must acquire one
 * explicitly via [com.intellij.openapi.application.ReadAction.nonBlocking].
 *
 * Resolution order for [Module]: module SDK -> project SDK; a small IDE reads only the Facet SDK.
 */
object ElixirSdkLookup {
    private val LOG = com.intellij.openapi.diagnostic.logger<ElixirSdkLookup>()

    @RequiresReadLock
    fun mostSpecificSdk(psiElement: PsiElement): Sdk? = resolve(psiElement).sdk

    @RequiresReadLock
    fun resolve(module: Module): ElixirSdkResolution {
        if (!isSmallIde) return resolve(ModuleRootManager.getInstance(module))

        return ownSdk(module)?.let { resolve(module, it) } ?: ElixirSdkResolution.MissingElixirSdk("")
    }

    /**
     * On IntelliJ IDEA, the Elixir SDK of [rootModel]'s module, over its saved roots or the ones a dialog would save, with
     * the Project SDK and the copies of [dialogSdks] where given.
     */
    @RequiresReadLock
    fun resolve(rootModel: ModuleRootModel, dialogSdks: ProjectSdksModel? = null): ElixirSdkResolution {
        val module = rootModel.module
        ownSdk(rootModel)?.let { own ->
            val saved = resolve(module, own)
            if (dialogSdks == null) return saved
            return saved.sdk?.let { ElixirPageEdits.copyIn(dialogSdks, it) }?.let(ElixirSdkResolution::Ready) ?: saved
        }

        val projResolution = resolve(module.project, dialogSdks)
        LOG.trace {
            "ElixirSdkLookup.resolve(module='${module.name}'): fell through to project SDK -> " +
                "'${projResolution.sdk?.name}'"
        }
        return projResolution
    }

    private fun resolve(module: Module, own: OwnSdk): ElixirSdkResolution {
        LOG.trace { "ElixirSdkLookup.resolve(module='${module.name}'): own SDK '${own.name}' -> '${own.sdk?.name}'" }
        return own.sdk?.let(ElixirSdkResolution::Ready) ?: named(own.name)
    }

    /**
     * The Elixir SDK [module] names for itself, as [resolve] reads it: its facet's on a small IDE, else its own Elixir
     * entry. Null when it names none, and on IntelliJ IDEA it then reads the project SDK.
     */
    @RequiresReadLock
    fun ownSdk(module: Module): OwnSdk? =
        // Each IDE reads only what its settings can change: a small IDE has no module SDK settings, and IntelliJ IDEA
        // none for the facet, which a small IDE sharing the project leaves behind.
        if (isSmallIde) {
            facet(module)?.let { facet ->
                facet.configuration.sdkName?.takeIf { it.isNotEmpty() }?.let { OwnSdk(it, facet.sdk) }
            }
        } else {
            ownSdk(ModuleRootManager.getInstance(module))
        }

    /** The SDK of [rootModel]'s own Elixir entry, saved or pending in a dialog, null when it has none. */
    @RequiresReadLock
    fun ownSdk(rootModel: ModuleRootModel): OwnSdk? = ownElixirEntry(rootModel)?.let { OwnSdk(it.jdkName.orEmpty(), it.jdk) }

    /** As [ownSdk], with the SDK [resolve] answers for it: one renamed since its name was stored is still that name's. */
    @RequiresReadLock
    fun ownSdkResolved(module: Module): OwnSdk? = ownSdk(module)?.let { resolved(module, it) }

    /** As [ownSdkResolved], of [rootModel], as [ownSdk] reads it. */
    @RequiresReadLock
    fun ownSdkResolved(rootModel: ModuleRootModel): OwnSdk? = ownSdk(rootModel)?.let { resolved(rootModel.module, it) }

    private fun resolved(module: Module, own: OwnSdk): OwnSdk = own.copy(sdk = resolve(module, own).sdk)

    /** The SDK name a module stores for itself. */
    data class OwnSdk(val name: String, val sdk: Sdk?)

    /** The Elixir SDK [module]'s facet supplies: the one its name means on a small IDE, and null on IntelliJ IDEA. */
    @RequiresReadLock
    fun facetSdk(module: Module): Sdk? = facetSdkName(module)?.let(SdkRenames.getInstance()::sdkNamed)

    /** The name [module]'s facet stores for the SDK it supplies, read as [facetSdk] is. */
    @RequiresReadLock
    fun facetSdkName(module: Module): String? = facet(module)?.configuration?.sdkName

    /** [module]'s Elixir facet on a small IDE, the only IDE that reads it. */
    private fun facet(module: Module): Facet? =
        if (isSmallIde) FacetManager.getInstance(module).getFacetByType(Facet.ID) else null

    @RequiresReadLock
    fun resolve(psiElement: PsiElement): ElixirSdkResolution = resolveWithModule(psiElement).second

    /** As [resolve], with the module [psiElement] is in, null when it is resolved from its project. */
    @RequiresReadLock
    fun resolveWithModule(psiElement: PsiElement): Pair<Module?, ElixirSdkResolution> {
        ThreadingAssertions.assertReadAccess()
        val project = psiElement.project
        if (project.isDisposed) return null to ElixirSdkResolution.MissingElixirSdk("")

        val module = moduleFor(psiElement)
        return module to if (module != null) resolve(module) else resolve(project)
    }

    /**
     * [moduleOf], or for a file or directory under the roots of an SDK a facet names,
     * the module the platform would pick from those whose facet names it. Those roots come from no library entity,
     * which the platform maps a library file to its modules by.
     */
    @RequiresReadLock
    private fun moduleFor(element: PsiElement): Module? {
        // A file on disk is asked as its directory: the platform's branch for a file calls its getContext.
        val asked = (element as? PsiFile)?.takeUnless { it.virtualFile == null || it.virtualFile is VirtualFileWindow }
            ?.containingDirectory ?: element
        moduleOf(asked)?.let { return it }
        if (element !is PsiFileSystemItem || (asked is PsiFile && asked.context != null)) return null

        val file = element.virtualFile ?: return null
        val project = element.project

        return FacetModels.getInstance(project).modulesHolding(file)
            .minWithOrNull(ModuleManager.getInstance(project).moduleDependencyComparator())
    }

    @RequiresReadLock
    fun resolve(project: Project): ElixirSdkResolution {
        val rootManager = ProjectRootManager.getInstance(project)
        val sdk = rootManager.projectSdk
        return when {
            sdk?.sdkType === Type.instance -> ElixirSdkResolution.Ready(sdk)
            // An Elixir project SDK the table doesn't hold.
            sdk == null && rootManager.projectSdkTypeName == Type.instance.name ->
                named(rootManager.projectSdkName.orEmpty())
            else -> ElixirSdkResolution.MissingElixirSdk("")
        }
    }

    /** As [resolve] of [project], or, with [dialogSdks], those of its open Project Structure, the one picked there, applied or not. */
    @RequiresReadLock
    fun resolve(project: Project, dialogSdks: ProjectSdksModel?): ElixirSdkResolution =
        if (dialogSdks == null) resolve(project)
        else dialogSdks.projectSdk?.takeIf { it.sdkType === Type.instance }?.let(ElixirSdkResolution::Ready) ?: ElixirSdkResolution.MissingElixirSdk("")

    /** The SDK a stored [name] the table doesn't hold is renamed to, as the repair will write it. */
    private fun named(name: String): ElixirSdkResolution =
        name.takeIf(String::isNotEmpty)?.let(SdkRenames.getInstance()::sdkNamed)?.let(ElixirSdkResolution::Ready)
            ?: ElixirSdkResolution.MissingElixirSdk(name)

    /**
     * Resolves the Elixir SDK for the module that owns [root], falling back to the first module
     * in the project when no module directly owns the file.
     *
     * Returns null when no module exists or no Elixir SDK is configured.
     */
    @RequiresReadLock
    @RequiresBackgroundThread
    fun resolve(project: Project, root: VirtualFile): Sdk? {
        ThreadingAssertions.assertReadAccess()
        ThreadingAssertions.assertBackgroundThread()
        val module = ModuleUtilCore.findModuleForFile(root, project)
            ?: ModuleManager.getInstance(project).modules.firstOrNull()
            ?: return null
        return resolve(module).sdk
    }

    /**
     * The distinct Elixir SDKs [project] uses: each module's, and the project SDK, which a file in no module resolves
     * to.
     */
    @RequiresReadLock
    fun resolveAll(project: Project): Set<Sdk> {
        ThreadingAssertions.assertReadAccess()
        val sdks = mutableSetOf<Sdk>()
        for (module in ModuleManager.getInstance(project).modules) {
            ProgressManager.checkCanceled()
            val sdk = resolve(module).sdk
            if (sdk != null) sdks.add(sdk)
        }
        resolve(project).sdk?.let(sdks::add)
        return sdks
    }

    @RequiresReadLock
    internal fun ownElixirEntry(module: Module): ModuleJdkOrderEntry? = ownElixirEntry(ModuleRootManager.getInstance(module))

    /**
     * [rootModel]'s own SDK entry when it is Elixir's: its SDK is Elixir-typed, or it has none and stores Elixir's type. The
     * stored type alone won't do, because the entry's SDK is the table's first of that name, whatever its type.
     */
    private fun ownElixirEntry(rootModel: ModuleRootModel): ModuleJdkOrderEntry? =
        rootModel.orderEntries.asSequence().filterIsInstance<ModuleJdkOrderEntry>().firstOrNull {
            when (val sdk = it.jdk) {
                null -> it.jdkTypeName == Type.instance.name
                else -> sdk.sdkType === Type.instance
            }
        }
}

@RequiresReadLock
@RequiresBackgroundThread
fun findElixirSdkForRoot(project: Project, root: VirtualFile): Sdk? = ElixirSdkLookup.resolve(project, root)
