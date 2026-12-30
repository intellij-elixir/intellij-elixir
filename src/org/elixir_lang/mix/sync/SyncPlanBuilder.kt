package org.elixir_lang.mix.sync

import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleUtil
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.impl.libraries.LibraryEx
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.elixir_lang.mix.Dep
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.library.Kind
import org.elixir_lang.mix.watcher.Resolution
import org.elixir_lang.mix.watcher.TransitiveResolution.transitiveDepRoots
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.takeIfValidRoot
import org.elixir_lang.validContentRoots
import org.elixir_lang.validRoots

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Source directory names that are included as source roots in a Mix dep's [LibraryRootsPlan].
 * Defined once here as the single source of truth; [org.elixir_lang.mix.sync.SyncRequest]
 * classifyByPath uses the same set via [MIX_DEP_SOURCE_DIR_NAMES].
 */
internal val MIX_DEP_SOURCE_DIR_NAMES = setOf("c_src", "lib", "priv", "src")

// ---------------------------------------------------------------------------
// CoalescedRequests - output of coalesceRequests, input to buildSyncPlan
// ---------------------------------------------------------------------------

internal data class CoalescedRequests(
    val deleteAlls: List<SyncRequest.DeleteAll>,
    val deleteOnes: List<SyncRequest.DeleteOne>,
    val hasAll: Boolean,
    val syncRoots: List<SyncRequest.SyncRoot>,
    val depsRoots: List<SyncRequest.DepsRoot>,
    val depRoots: List<SyncRequest.DepRoot>,
    val consolidatedRoots: List<SyncRequest.Consolidated>,
    val syncModuleNames: Set<String>,
)

// ---------------------------------------------------------------------------
// resolvePathShapedRequests - first in drain(); validates under readAction
// ---------------------------------------------------------------------------

/**
 * Validates and resolves listener-produced path-shaped requests under read access.
 *
 * The listener is intentionally limited to string/path-shape checks. This function is the first
 * point where project-model APIs are consulted for candidate content roots or owning modules.
 */
internal suspend fun resolvePathShapedRequests(project: Project, requests: List<SyncRequest>): List<SyncRequest> =
    readAction {
        val contentRoots = project.validContentRoots()
        val contentRootUrls = contentRoots.mapTo(HashSet()) { it.url }
        val depsFolders by lazy { Umbrellas.depsFoldersOf(project, contentRoots) }
        val depsProjectUrlsByDepsFolderKey by lazy {
            depsFolders.depsPaths.entries.associate { (depsPath, depsProjects) ->
                Umbrellas.folderUrlKey(urlOf(depsProjects.first(), depsPath)) to depsProjects.map(VirtualFile::getUrl)
            }
        }
        val leftoverKeys by lazy {
            depsFolders.leftovers.entries.mapTo(HashSet()) { (path, folder) -> Umbrellas.folderUrlKey(urlOf(folder, path)) }
        }
        // One compile raises a request for each dep under its `_build`, all asking of one candidate.
        val buildingInByCandidate = HashMap<VirtualFile, List<VirtualFile>>()
        val buildingIn = { candidate: VirtualFile ->
            buildingInByCandidate.getOrPut(candidate) {
                if (candidate.isValid) Umbrellas.projectsBuildingIn(project, candidate).filter { it.url in contentRootUrls } else emptyList()
            }
        }

        requests.flatMap { request ->
            resolvePathShapedRequest(project, request, buildingIn, { depsProjectUrlsByDepsFolderKey }, { leftoverKeys })
        }
    }

private fun urlOf(near: VirtualFile, path: String): String = VirtualFileManager.constructUrl(near.fileSystem.protocol, path)

/**
 * @param buildingIn the content roots of the projects built in the `_build` beside a folder ([Umbrellas.projectsBuildingIn]),
 *   as an umbrella imported one module per app is no content root.
 * @param ownerUrlsByDepsFolderKey the deps folder of each content root's deps project ([Umbrellas.folderUrlKey]), whether
 *   or not it exists, to the deps projects that keep their deps there, whose libraries its deletion removes.
 * @param leftoverKeys the leftover `deps` of each content root ([Umbrellas.DepsFolders.leftovers], [Umbrellas.folderUrlKey]).
 *   The libraries made from one are scoped as the project's live ones may be, so a deletion in it syncs all, which
 *   removes only what no deps folder gives.
 */
private fun resolvePathShapedRequest(
    project: Project,
    request: SyncRequest,
    buildingIn: (VirtualFile) -> List<VirtualFile>,
    ownerUrlsByDepsFolderKey: () -> Map<String, List<String>>,
    leftoverKeys: () -> Set<String>,
): List<SyncRequest> =
    when (request) {
        is SyncRequest.BuildPath ->
            buildingIn(request.contentRootCandidate).map { SyncRequest.SyncRoot(it.url) }

        is SyncRequest.BuildDep -> {
            val contentRoots = buildingIn(request.contentRootCandidate)
            if (contentRoots.isEmpty()) {
                emptyList()
            } else {
                Umbrellas.depsFolderOf(project, request.contentRootCandidate)?.findChild(request.depName)?.takeIf { it.isDirectory }
                    ?.let { resolveDepRoot(SyncRequest.DepRoot(it), ownerUrlsByDepsFolderKey) }
                    // No such dep: the project's own app, whose build holds a regular project's consolidated protocols,
                    // an umbrella child, or a `path:` dep, whose library the project's modules plan from this build.
                    ?: contentRoots.flatMap { listOf(SyncRequest.SyncRoot(it.url), SyncRequest.Consolidated(it)) }
            }
        }

        is SyncRequest.DepsRoot ->
            listOfNotNull(request.takeIf { request.depsRoot.isValid && Umbrellas.folderUrlKey(request.depsRoot.url) in ownerUrlsByDepsFolderKey() })

        is SyncRequest.DepRoot -> resolveDepRoot(request, ownerUrlsByDepsFolderKey)

        is SyncRequest.DeleteAll ->
            resolveDeletion(request.depsUrl, ownerUrlsByDepsFolderKey, leftoverKeys) { request.copy(contentRootUrl = it) }

        is SyncRequest.DeleteOne ->
            resolveDeletion(request.depsUrl, ownerUrlsByDepsFolderKey, leftoverKeys) { request.copy(contentRootUrl = it) }

        is SyncRequest.MixFile ->
            listOfNotNull(resolveMixFileRequest(project, request.mixFile))

        is SyncRequest.Consolidated ->
            buildingIn(request.contentRootCandidate).map(SyncRequest::Consolidated)

        SyncRequest.All,
        is SyncRequest.SyncRoot,
        is SyncRequest.SyncModule ->
            listOf(request)
    }

/** [request] for each deps project keeping its deps in the folder holding its dep. */
private fun resolveDepRoot(request: SyncRequest.DepRoot, ownerUrlsByDepsFolderKey: () -> Map<String, List<String>>): List<SyncRequest> =
    request.depRoot.takeIf(VirtualFile::isValid)?.parent
        ?.let { ownerUrlsByDepsFolderKey()[Umbrellas.folderUrlKey(it.url)] }
        ?.map { request.copy(contentRootUrl = it) }
        .orEmpty()

/** A deletion in the folder at [depsUrl]: [forOwner] of each project keeping its deps there, or a whole sync in a leftover. */
private fun resolveDeletion(
    depsUrl: String,
    ownerUrlsByDepsFolderKey: () -> Map<String, List<String>>,
    leftoverKeys: () -> Set<String>,
    forOwner: (String) -> SyncRequest,
): List<SyncRequest> =
    Umbrellas.folderUrlKey(depsUrl).let { key ->
        ownerUrlsByDepsFolderKey()[key]?.map(forOwner) ?: listOfNotNull(SyncRequest.All.takeIf { key in leftoverKeys() })
    }

private fun resolveMixFileRequest(project: Project, mixFile: VirtualFile): SyncRequest.SyncModule? {
    if (!mixFile.isValid || mixFile.name != MixProject.MIX_EXS) return null
    val module = ModuleUtil.findModuleForFile(mixFile, project) ?: return null
    val mixRoot = mixFile.parent ?: return null
    val contentRoots = module.validContentRoots()
    val inContentRoot = contentRoots.any { contentRoot -> contentRoot == mixRoot }
    // An umbrella app's mix.exs in a single-module umbrella: the app dir is not a content root of
    // its own, but one of the module's entries holds it as an app.  Resolve to that module so that
    // dep edits in app mix.exs files still trigger a module sync.  App dirs carved out as their own
    // content roots (multi-module umbrella layout) already match the direct check above via their
    // own module.
    val inUmbrellaApp = !inContentRoot && contentRoots.any { mixRoot in Umbrellas.appFoldersInEntry(project, it) }
    return if (inContentRoot || inUmbrellaApp) SyncRequest.SyncModule(module) else null
}

// ---------------------------------------------------------------------------
// coalesceRequests
// ---------------------------------------------------------------------------

internal fun coalesceRequests(requests: List<SyncRequest>): CoalescedRequests {
    val deleteAlls = requests.filterIsInstance<SyncRequest.DeleteAll>()
    val deleteOnes = requests.filterIsInstance<SyncRequest.DeleteOne>()
    val hasAll = requests.any { it is SyncRequest.All }
    // By key, so a deletion spelt as the scan had the folder supersedes a request spelt as the VFS has it.
    val deleteAllKeys = deleteAlls.mapTo(HashSet()) { Umbrellas.folderUrlKey(it.depsUrl) }
    val deleteAllContentRootUrls = deleteAlls.mapNotNullTo(HashSet()) { it.contentRootUrl }

    // SyncRoot requests are filtered the same way as DepsRoot: suppressed by All and by
    // DeleteAll for the same content root.
    val syncRoots = if (hasAll) emptyList() else {
        requests.filterIsInstance<SyncRequest.SyncRoot>()
            .distinctBy { it.contentRootUrl }
            .filter { syncRoot -> syncRoot.contentRootUrl !in deleteAllContentRootUrls }
    }

    val depsRoots = if (hasAll) emptyList() else {
        requests.filterIsInstance<SyncRequest.DepsRoot>()
            .filter { depsRoot -> Umbrellas.folderUrlKey(depsRoot.depsRoot.url) !in deleteAllKeys }
    }

    val depRoots = if (hasAll) emptyList() else {
        val depsRootUrls = depsRoots.map { it.depsRoot.url }.toSet()
        val syncRootContentUrls = syncRoots.map { it.contentRootUrl }.toSet()
        requests.asSequence()
            .filterIsInstance<SyncRequest.DepRoot>()
            .filter { depRoot -> depsRootUrls.none { url -> depRoot.depRoot.parent?.url == url } }
            .filter { depRoot -> depRoot.depRoot.parent?.let { Umbrellas.folderUrlKey(it.url) in deleteAllKeys } != true }
            // Also suppress DepRoot when a SyncRoot covers the same content root (the SyncRoot
            // will enumerate all deps under that root anyway).
            .filter { depRoot -> depRoot.contentRootUrl !in syncRootContentUrls }
            // One per deps project sharing the dep's folder.
            .distinctBy { it.depRoot }
            .toList()
    }

    val syncModuleNames = requests.filterIsInstance<SyncRequest.SyncModule>()
        .mapTo(LinkedHashSet()) { it.moduleName }

    // Consolidated requests are superseded by hasAll (which already triggers consolidated sync).
    val consolidatedRoots = if (hasAll) emptyList() else {
        requests.filterIsInstance<SyncRequest.Consolidated>()
    }

    return CoalescedRequests(
        deleteAlls = deleteAlls,
        deleteOnes = deleteOnes,
        hasAll = hasAll,
        syncRoots = syncRoots,
        depsRoots = depsRoots,
        depRoots = depRoots,
        consolidatedRoots = consolidatedRoots,
        syncModuleNames = syncModuleNames,
    )
}

// ---------------------------------------------------------------------------
// buildSyncPlan - main read-phase orchestrator
// ---------------------------------------------------------------------------

internal suspend fun buildSyncPlan(project: Project, requests: CoalescedRequests): SyncPlan {
    // The checkouts a scoped sync plans.
    val scopedDepRoots = when {
        requests.hasAll -> emptyList()
        requests.syncRoots.isNotEmpty() || requests.depsRoots.isNotEmpty() || requests.depRoots.isNotEmpty() ->
            readAction {
                // SyncRoot: enumerate all deps of the specified content root's deps project (identified by URL).
                // SyncRoot is only produced from BuildPath or BuildDep after the URL is verified as a registered
                // module content root (see resolvePathShapedRequest), so the firstOrNull lookup
                // always succeeds in production.
                val contentRoots = project.validContentRoots()
                val fromSyncRoots = depRootsOf(
                    project,
                    requests.syncRoots.mapNotNull { syncRoot -> contentRoots.firstOrNull { it.url == syncRoot.contentRootUrl } },
                )
                val fromDepsRoots = requests.depsRoots.flatMap { depsRoot ->
                    if (depsRoot.depsRoot.isValid) depsRoot.depsRoot.children.toList() else emptyList()
                }
                val fromDepRoots = requests.depRoots.mapNotNull { depRoot ->
                    depRoot.depRoot.takeIf { it.isValid }
                }
                buildList {
                    addAll(fromSyncRoots)
                    addAll(fromDepsRoots)
                    addAll(fromDepRoots)
                }
            }
        requests.syncModuleNames.isNotEmpty() ->
            readAction {
                val moduleManager = ModuleManager.getInstance(project)
                depRootsOf(
                    project,
                    requests.syncModuleNames.flatMap { moduleName ->
                        moduleManager.findModuleByName(moduleName)
                            ?.takeIf { !it.isDisposed }
                            ?.validContentRoots()
                            .orEmpty()
                    },
                )
            }
        else -> emptyList()
    }
    val planner = LibraryRootsPlanner(project)
    val checkouts = if (requests.hasAll) allDepRoots(project) else scopedDepRoots
    // Each checkout with the deps projects whose deps folder holds it, as each builds its own copy.
    val holdersByCheckout = readAction {
        checkouts.filter { it.isValid && it.isDirectory }
            .associateWith { planner.depsProjectsHolding(it).orEmpty() }
            .filterValues { it.isNotEmpty() }
    }

    val staleDepsOwners = if (requests.hasAll) leftoverDepsOwnerUrls(project) + strandedDepsOwnerUrls(project) else emptyList()

    val moduleNames = LinkedHashSet(requests.syncModuleNames)
    // A whole sync plans every module, fetched deps or not, so each takes the library a dep it declares names before that
    // dep's checkout exists, and the fetch that makes it re-plans the module through that library.
    // A scoped sync plans only the modules that take the checkouts' deps, and a build its project's modules, which plan
    // the libraries of `path:` deps no deps folder of theirs holds.
    val allModuleNames = if (requests.hasAll) allModuleNames(project) else emptyList()
    if (requests.hasAll) {
        moduleNames += allModuleNames
    } else if (holdersByCheckout.isNotEmpty() || requests.syncRoots.isNotEmpty()) {
        moduleNames += affectedModuleNamesForLibraryPlans(
            project,
            holdersByCheckout.values.flatten().map { it.url } + requests.syncRoots.map { it.contentRootUrl },
            scopedDepRoots,
        )
    }

    val (modulePlans, fetchedDeps) = buildModuleDepsPlans(project, moduleNames, planner)
    val declaredApps = declaredAppsAt(
        project,
        holdersByCheckout.values.flatMapTo(LinkedHashSet()) { depsProjects -> depsProjects.map { it.url } } +
            requests.deleteOnes.mapNotNull { it.contentRootUrl },
    )
    // A checkout gives the library of the fetched dep resolved at or under it, read from where Mix reads it, as a `subdir:`
    // one is; a checkout no module plan reaches keeps the library its folder, named for its app, gives.
    val requestedLibraryPlans = readAction {
        val psiManager = PsiManager.getInstance(project)
        val fetchedByCheckout = fetchedByCheckout(fetchedDeps, planner)
        // Deleted since they were read, as by `mix deps.clean`.
        holdersByCheckout.filterKeys(VirtualFile::isValid).flatMap { (checkout, depsProjects) ->
            val fetched = fetchedByCheckout[checkout].orEmpty()
            depsProjects.validRoots().map { depsProject ->
                val (folder, app) = checkoutLibrary(psiManager, checkout, depsProject, fetched, declaredApps[depsProject.url].orEmpty())
                planner.plan(folder, depsProject, app)
            }
        }
    }
    val externalLibraryPlans = modulePlans.flatMap { it.externalLibraryPlans }
    val libraryPlans = deduplicateLibraryPlans(requestedLibraryPlans + externalLibraryPlans)

    val consolidatedPlans = buildConsolidatedLibraryPlans(project, requests)

    val basePath = project.basePath?.let(FileUtil::toSystemIndependentName)

    return SyncPlan(
        deleteAlls = (requests.deleteAlls.mapNotNull { it.contentRootUrl } + staleDepsOwners)
            .distinct()
            .map(::DeleteAllPlan),
        deleteOnes = readAction { requests.deleteOnes.flatMap { deleteOnePlansOf(project, basePath, it, declaredApps) } },
        libraryPlans = libraryPlans,
        modulePlans = modulePlans,
        consolidatedPlans = consolidatedPlans,
        plansEveryModule = requests.hasAll && !hasUnloadedModules(project),
        takesBack = allModuleNames.isNotEmpty() && !project.service<MixDepsSyncService>().tookBackModuleDeps,
    )
}

private suspend fun allDepRoots(project: Project): List<VirtualFile> =
    readAction { depRootsOf(project, project.validContentRoots()) }

/** The deps in the deps folder of [contentRoots]' deps projects, each project's once however many of its apps are named. */
@RequiresReadLock
private fun depRootsOf(project: Project, contentRoots: List<VirtualFile>): List<VirtualFile> =
    Umbrellas.depsProjectsByDepsFolder(project, contentRoots).keys.flatMap { it.children.toList() }

private suspend fun leftoverDepsOwnerUrls(project: Project): List<String> =
    readAction {
        Umbrellas.depsFoldersOf(project, project.validContentRoots()).leftovers.values.map { it.url }
    }

/**
 * A deps project whose Mix libraries hold [roots] none of the folders its deps come from now holds, or whose [buildOnlyApps]
 * only its `_build` holds, and what names those apps: the other deps projects [sharing] its deps folder, and the
 * [checkouts] in that folder.
 */
private class StrandedCandidate(
    val depsProject: VirtualFile,
    val roots: List<VirtualFile>,
    val buildOnlyApps: List<String>,
    val sharing: List<VirtualFile>,
    val checkouts: List<VirtualFile>,
)

/**
 * The URLs of the deps projects of the content roots that hold a Mix library, under their token, with a root outside all
 * of: their deps folder, the folders of the `path:` deps their project folders declare, transitively, and their
 * `_build`; or one whose roots all sit in their `_build`, for an app no dep they reach declares and no checkout of their
 * deps folder is named so by a sync. A consolidated library is no dep's, and roots that are gone are left to [danglingRootUrls].
 *
 * The `path:` deps are resolved only for a project that holds such a library, so one whose libraries all sit in its deps
 * and build folders and are fetched costs no resolution.
 */
internal suspend fun strandedDepsOwnerUrls(project: Project): List<String> {
    val psiManager = PsiManager.getInstance(project)
    val planner = LibraryRootsPlanner(project)
    val (all, candidates) = readAction {
        if (project.isDisposed) return@readAction null
        val basePath = project.basePath?.let(FileUtil::toSystemIndependentName)
        val librariesByToken = LibraryTablesRegistrar.getInstance().getLibraryTable(project).libraries
            .filterIsInstance<LibraryEx>()
            .filter { it.kind == Kind && !it.isDisposed && !isConsolidatedLibraryName(it.name.orEmpty()) }
            .groupBy { scopedLibraryNameToken(it.name.orEmpty()) }
        val contentRoots = project.validContentRoots()
        val all = resolutionRoots(project, contentRoots)
        // Each deps project's deps folder with the deps projects keeping their deps there, as the sync groups them.
        val depsFolders = Umbrellas.depsProjectsByDepsFolder(project, contentRoots).entries
            .flatMap { entry -> entry.value.map { it to entry } }
            .toMap()
        all to all.keys.mapNotNull { depsProject ->
            ProgressManager.checkCanceled()
            val token = contentRootToken(basePath, depsProject.url)
            val libraries = librariesByToken[token].orEmpty().map { it to (it.getFiles(OrderRootType.CLASSES) + it.getFiles(OrderRootType.SOURCES)).toList() }
            val depsFolder = depsFolders[depsProject]?.key
            val buildFolder = Umbrellas.buildFolderOf(project, depsProject)
            val roots = libraries.flatMap { it.second }.filterNot { root -> listOfNotNull(depsFolder, buildFolder).any { root.isAtOrUnder(it) } }
            val buildOnlyApps = libraries
                .filter { (_, files) -> files.isNotEmpty() && buildFolder != null && files.all { it.isAtOrUnder(buildFolder) } }
                .mapNotNull { (library, _) -> library.name?.let { scopedLibraryNameDep(it, token) } }
            if (roots.isEmpty() && buildOnlyApps.isEmpty()) return@mapNotNull null
            val sharing = if (buildOnlyApps.isEmpty()) emptyList() else depsFolders[depsProject]?.value.orEmpty().filter { it != depsProject }
            val checkouts = if (buildOnlyApps.isEmpty()) emptyList() else depsFolder?.children.orEmpty().filter { it.isDirectory }
            StrandedCandidate(depsProject, roots, buildOnlyApps, sharing, checkouts)
        }
    } ?: return emptyList()
    if (candidates.isEmpty()) return emptyList()

    val indicator = EmptyProgressIndicator()
    // Each deps project's, resolved once however many candidates share its deps folder.
    val resolved = HashMap<VirtualFile, Map<Dep, VirtualFile?>>()
    val depsOf: suspend (VirtualFile) -> Map<Dep, VirtualFile?> = { depsProject ->
        resolved.getOrPut(depsProject) { transitiveDepRoots(psiManager, indicator, *all[depsProject].orEmpty().toTypedArray()) }
    }
    return candidates.filter { candidate ->
        val deps = depsOf(candidate.depsProject)
        val depFolders = deps.values.filterNotNull()
        if (candidate.roots.any { root -> depFolders.none(root::isAtOrUnder) }) return@filter true
        // A library is named for its dep's `application`, as the sync that plans it names it.
        val declaredApps = deps.keys.mapTo(HashSet()) { it.application }
        val undeclared = candidate.buildOnlyApps.filter { it !in declaredApps }
        undeclared.isNotEmpty() && !undeclaredCheckoutApps(project, candidate, psiManager, planner, depsOf).containsAll(undeclared)
    }.map { it.depsProject.url }
}

/**
 * The apps a sync names the libraries of [candidate]'s checkouts by ([checkoutLibrary]), from the deps it and the deps
 * projects sharing its deps folder fetched there.
 */
private suspend fun undeclaredCheckoutApps(
    project: Project,
    candidate: StrandedCandidate,
    psiManager: PsiManager,
    planner: LibraryRootsPlanner,
    depsOf: suspend (VirtualFile) -> Map<Dep, VirtualFile?>,
): Set<String> {
    val fetchedDeps = (listOf(candidate.depsProject) + candidate.sharing).flatMap { depsProject ->
        fetchedDepsOf(depsOf(depsProject).map { (dep, folder) -> ResolvedDep(dep, folder, depsProject) })
    }
    val declaredApps = declaredAppsAt(project, setOf(candidate.depsProject.url))[candidate.depsProject.url].orEmpty()
    return readAction {
        val fetchedByCheckout = fetchedByCheckout(fetchedDeps, planner)
        candidate.checkouts.filter(VirtualFile::isValid).mapTo(HashSet()) { checkout ->
            checkoutLibrary(psiManager, checkout, candidate.depsProject, fetchedByCheckout[checkout].orEmpty(), declaredApps).second
        }
    }
}

/** Whether this file is [folder] or in it, by the paths each has as the VFS holds it and as the disk does, as a class root is stored canonical. */
private fun VirtualFile.isAtOrUnder(folder: VirtualFile): Boolean {
    val inFolder = listOfNotNull(folder.path, folder.canonicalPath)
    return listOfNotNull(path, canonicalPath).any { path -> inFolder.any { Umbrellas.isAtOrUnder(path, it) } }
}

/**
 * Builds [ConsolidatedLibraryPlan]s for the affected content roots.
 *
 * Scoping rules:
 * - [CoalescedRequests.hasAll] -> scan all content roots
 * - [CoalescedRequests.syncRoots] / [CoalescedRequests.depsRoots] / [CoalescedRequests.depRoots] -> affected roots only
 * - [CoalescedRequests.consolidatedRoots] -> specified content roots only
 * - [CoalescedRequests.syncModuleNames] -> content roots of named modules
 * - Delete-only requests -> empty list (deletion is handled by [buildWritePlan])
 */
private suspend fun buildConsolidatedLibraryPlans(
    project: Project,
    requests: CoalescedRequests,
): List<ConsolidatedLibraryPlan> {
    val hasPositiveSync = requests.hasAll ||
        requests.syncRoots.isNotEmpty() ||
        requests.depsRoots.isNotEmpty() ||
        requests.depRoots.isNotEmpty() ||
        requests.consolidatedRoots.isNotEmpty() ||
        requests.syncModuleNames.isNotEmpty()

    if (!hasPositiveSync) return emptyList()

    return readAction {
        val allContentRoots = project.validContentRoots()
        val depsProjectsByDepsFolder by lazy { Umbrellas.depsProjectsByDepsFolder(project, allContentRoots) }

        val contentRoots: List<VirtualFile> = when {
            requests.hasAll -> allContentRoots
            else -> {
                val fromSyncRoots = requests.syncRoots.mapNotNull { syncRoot ->
                    allContentRoots.firstOrNull { it.url == syncRoot.contentRootUrl }
                }
                // The content roots built in each deps project's `_build`, as an umbrella imported one module per app is
                // no content root.
                fun builtIn(depsProjects: List<VirtualFile>?): List<VirtualFile> =
                    depsProjects.orEmpty().flatMap { Umbrellas.projectsBuildingIn(project, it) }.filter { it in allContentRoots }
                val fromDepsRoots = requests.depsRoots.flatMap { builtIn(depsProjectsByDepsFolder[it.depsRoot]) }
                val fromDepRoots = requests.depRoots.flatMap { builtIn(depsProjectsHolding(it.depRoot, depsProjectsByDepsFolder)) }
                val fromConsolidated = requests.consolidatedRoots.map { it.contentRootCandidate }.validRoots()
                val fromModules = requests.syncModuleNames.flatMap { moduleName ->
                    ModuleManager.getInstance(project).findModuleByName(moduleName)
                        ?.takeIf { !it.isDisposed }
                        ?.validContentRoots()
                        .orEmpty()
                }
                buildList {
                    addAll(fromSyncRoots)
                    addAll(fromDepsRoots)
                    addAll(fromDepRoots)
                    addAll(fromConsolidated)
                    addAll(fromModules)
                }.distinctBy { it.url }
            }
        }

        val basePath = project.basePath?.let(FileUtil::toSystemIndependentName)
        val psiManager = PsiManager.getInstance(project)
        contentRoots.map { contentRoot ->
            ProgressManager.checkCanceled()
            val token = contentRootToken(basePath, contentRoot.url)
            // An empty plan, not none, so a library left from before `_build` was deleted is removed.
            val build = Umbrellas.buildFolderOf(project, contentRoot)
                ?: return@map ConsolidatedLibraryPlan(contentRoot.url, token, emptyList(), ownerModuleName = null)

            // An umbrella consolidates into `_build/<env>/consolidated`, any other project into its app's
            // `_build/<env>/lib/<app>/consolidated`. `lib/<app>/consolidated` is used only when
            // `_build/<env>/consolidated` is absent: an umbrella child compiled on its own leaves a copy there too.
            // Deps never consolidate. An app building in another project's `_build` takes only its own app's.
            val apps = if (build.parent == contentRoot) null else listOfNotNull(appOf(psiManager, contentRoot))
            val consolidatedDirs = build.children
                .filter { it.isDirectory }
                .flatMap { env ->
                    env.findChild("consolidated")?.takeIf { it.isDirectory }?.let { listOf(it) }
                        ?: env.findChild("lib")?.let { lib -> apps?.mapNotNull(lib::findChild) ?: lib.children.asList() }.orEmpty()
                            .mapNotNull { it.findChild("consolidated")?.takeIf(VirtualFile::isDirectory) }
                }

            val ownerModuleName = ModuleUtil.findModuleForFile(contentRoot, project)?.name

            ConsolidatedLibraryPlan(
                contentRootUrl = contentRoot.url,
                contentRootToken = token,
                classRootUrls = consolidatedDirs.map { it.url },
                ownerModuleName = ownerModuleName,
            )
        }
    }
}

/**
 * The plans removing the libraries the checkout [request] deleted gave: each of its project's whose roots were in it,
 * named for the app its `mix.exs` wrote, which can no longer be read; and the one named for the app the project holding
 * the deps folder declares for each `path:` dep at or below the checkout, which may have no root in it; and the one named
 * for the checkout's folder, which a checkout whose `mix.exs` writes its `app:` as an attribute is imported under, unless a
 * `path:` dep outside the checkout declares that app. Only a library the project holds is planned.
 */
@RequiresReadLock
private fun deleteOnePlansOf(
    project: Project,
    basePath: String?,
    request: SyncRequest.DeleteOne,
    declaredApps: Map<String, Map<String, String>>,
): List<DeleteOnePlan> {
    val contentRootUrl = request.contentRootUrl ?: return emptyList()
    val token = contentRootToken(basePath, contentRootUrl)
    val checkout = VfsUtilCore.urlToPath("${request.depsUrl}/${request.depName}")
    val (declaredHere, declaredElsewhere) = declaredApps[contentRootUrl].orEmpty().entries.partition { Umbrellas.isAtOrUnder(it.key, checkout) }
    val folderApp = request.depName.takeUnless { app -> declaredElsewhere.any { it.value == app } }
    val apps = (appsWithRootsIn(project, token, checkout) + declaredHere.map { it.value } + listOfNotNull(folderApp)).distinct()
    val libraryTable = LibraryTablesRegistrar.getInstance().getLibraryTable(project)

    return apps
        .map { DeleteOnePlan(it, contentRootUrl, token) }
        .filter { plan -> plan.libraryNames.any { (libraryTable.getLibraryByName(it) as? LibraryEx)?.kind == Kind } }
}

/** The apps of the Mix libraries scoped to [token] with a root at or under [checkout]. */
@RequiresReadLock
private fun appsWithRootsIn(project: Project, token: String, checkout: String): List<String> =
    LibraryTablesRegistrar.getInstance().getLibraryTable(project).libraries
        .filter { library ->
            (library as? LibraryEx)?.kind == Kind &&
                (library.getUrls(OrderRootType.CLASSES) + library.getUrls(OrderRootType.SOURCES)).any { url ->
                    Umbrellas.isAtOrUnder(VfsUtilCore.urlToPath(url), checkout)
                }
        }
        .mapNotNull { library -> library.name?.let { name -> scopedLibraryNameDep(name, token) } }

/**
 * For each deps project among [depsProjectUrls], the app each `path:` dep it, or a dependency it reaches, declares is
 * declared as, by the [Umbrellas.folderKey] of the folder it names: the first the `mix.exs` files Mix reads for it
 * ([Umbrellas.projectFoldersOf]) write, with its `path:` resolved from the folder of the `mix.exs` that wrote it. Each deps
 * project is resolved once, however many of its checkouts a batch names.
 */
private suspend fun declaredAppsAt(project: Project, depsProjectUrls: Set<String>): Map<String, Map<String, String>> {
    if (depsProjectUrls.isEmpty()) return emptyMap()
    val rootsByDepsProjectUrl = readAction {
        depsProjectUrls.associateWith { url ->
            VirtualFileManager.getInstance().findFileByUrl(url)?.let { Umbrellas.projectFoldersOf(project, it).toList() }.orEmpty()
        }
    }
    val psiManager = PsiManager.getInstance(project)
    val indicator = EmptyProgressIndicator()
    return depsProjectUrls.associateWith { depsProjectUrl ->
        val roots = rootsByDepsProjectUrl[depsProjectUrl].orEmpty()
        // A `path:` is relative to the project that wrote it, which may be a dependency the resolution reached.
        if (roots.isEmpty()) emptyMap() else Resolution.resolution(psiManager, indicator, *roots.toTypedArray()).declaredPathApps
    }
}

/** The `app:` the `mix.exs` in [folder] writes, `null` where it writes none. */
@RequiresReadLock
private fun appOf(psiManager: PsiManager, folder: VirtualFile): String? = folder.findChild(MixProject.MIX_EXS)?.let { appOfMixExs(psiManager, it) }

/** The `app:` [mixExs] writes, `null` where it writes none. */
@RequiresReadLock
private fun appOfMixExs(psiManager: PsiManager, mixExs: VirtualFile): String? =
    (psiManager.findFile(mixExs) as? ElixirFile)?.let { (ProjectKeywords.app(it) as? Reading.Written)?.value }

/**
 * The folder and app of each of [fetchedDeps] by the checkout holding it, then by its deps project, the first each reaches,
 * as each reads its own `subdir:`.
 */
@RequiresReadLock
private fun fetchedByCheckout(
    fetchedDeps: Iterable<FetchedDep>,
    planner: LibraryRootsPlanner,
): Map<VirtualFile, Map<VirtualFile, Pair<VirtualFile, String>>> {
    val fetchedByCheckout = LinkedHashMap<VirtualFile, MutableMap<VirtualFile, Pair<VirtualFile, String>>>()
    for ((folder, depsProject, app) in fetchedDeps) {
        if (folder.isValid) {
            planner.checkoutHolding(folder)?.let { fetchedByCheckout.getOrPut(it, ::LinkedHashMap).putIfAbsent(depsProject, folder to app) }
        }
    }
    return fetchedByCheckout
}

/**
 * The folder and app [depsProject] takes its library at [checkout] from: what it fetched there, else what another holder of
 * the checkout fetched, else the checkout, named as [Dep.builtAppOf] names it, given the app a `path:` dep declares for it
 * ([declaredApps], by [Umbrellas.folderKey]). [fetched] is what each holder fetched there.
 */
@RequiresReadLock
private fun checkoutLibrary(
    psiManager: PsiManager,
    checkout: VirtualFile,
    depsProject: VirtualFile,
    fetched: Map<VirtualFile, Pair<VirtualFile, String>>,
    declaredApps: Map<String, String>,
): Pair<VirtualFile, String> =
    fetched[depsProject] ?: fetched.values.firstOrNull()
        ?: (checkout to depAppOf(psiManager, checkout, declaredApps[Umbrellas.folderKey(checkout.path)]))

/** The app Mix builds the dependency at [folder] as ([Dep.builtAppOf], with [declaredApp] as its fallback). */
@RequiresReadLock
private fun depAppOf(psiManager: PsiManager, folder: VirtualFile, declaredApp: String?): String =
    Dep.builtAppOf(folder, declaredApp = { declaredApp }) { appOfMixExs(psiManager, it) }

@Suppress("UnstableApiUsage") // Nothing stable tells of an unloaded module.
private suspend fun hasUnloadedModules(project: Project): Boolean =
    readAction { ModuleManager.getInstance(project).unloadedModuleDescriptions.isNotEmpty() }

private suspend fun allModuleNames(project: Project): List<String> =
    readAction {
        ModuleManager
            .getInstance(project)
            .modules
            .filter { !it.isDisposed }
            .map { it.name }
    }

/**
 * Used for scoped (non-All) syncs so that a single-root [SyncRequest.DepRoot] does not
 * trigger full module-plan computation for unrelated modules.
 *
 * **Matching rule:** the module's content root URL, or that of the deps project it takes its deps from
 * ([Umbrellas.depsProjectOf]), is one of [contentRootUrls], those of the library plans and of the synced roots; or the
 * module takes a library planned for a `path:` into one of [depRoots] in another project's deps: one with a source root
 * in it, or, while one has none, its deps resolving to a folder at or below one of [depRoots], as a `path:` naming a
 * project below a new checkout, or one its own `path:` dep declares, does.
 */
private suspend fun affectedModuleNamesForLibraryPlans(
    project: Project,
    contentRootUrls: List<String>,
    depRoots: List<VirtualFile>,
): Set<String> {
    val affectedContentRootUrls = contentRootUrls.toHashSet()
    val depRootUrls = depRoots.map { it.url }
    // Each module's name, with its content roots where it holds a library with no sources, and whether it is affected.
    val modules = readAction {
        ModuleManager.getInstance(project)
            .modules
            .filter { !it.isDisposed }
            .map { module ->
                val contentRoots = module.validContentRoots()
                val sourceUrls = ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>()
                    .map { it.library?.getUrls(OrderRootType.SOURCES).orEmpty() }
                // The module's content root IS the deps-owner root, or takes its deps from it, as an umbrella's app does.
                val affected = contentRoots.any { it.url in affectedContentRootUrls } ||
                    contentRoots.any { Umbrellas.depsProjectOf(project, it).url in affectedContentRootUrls } ||
                    sourceUrls.any { urls -> urls.any { url -> depRootUrls.any { VfsUtilCore.isEqualOrAncestor(it, url) } } }
                Triple(module.name, contentRoots.takeIf { sourceUrls.any { it.isEmpty() } }?.toTypedArray(), affected)
            }
    }
    return modules.filter { (_, waiting, affected) ->
        affected || waiting != null && resolvedDeps(project, waiting).mapNotNull { it.folder }.let { folders ->
            readAction { folders.any { folder -> folder.isValid && depRoots.any { VfsUtilCore.isAncestor(it, folder, false) } } }
        }
    }.mapTo(LinkedHashSet()) { it.first }
}

// ---------------------------------------------------------------------------
// Module dep plan building
// ---------------------------------------------------------------------------

/** A fetched dep's [folder], where its resolution found it for the deps project at [depsProject], and its [app]. */
private data class FetchedDep(val folder: VirtualFile, val depsProject: VirtualFile, val app: String)

/** A [dep] that [depsProject] builds, with the [folder] it resolved to, null where none is there yet. */
internal data class ResolvedDep(val dep: Dep, val folder: VirtualFile?, val depsProject: VirtualFile)

/**
 * The roots whose `mix.exs` [contentRoots]' module plans resolve deps from, by the deps project each belongs to.
 *
 * Single-module umbrella: the module's content root is the umbrella root and its apps are plain sub-directories, so the
 * only mix.exs directly at a root is the umbrella's own (usually dep-less) one. `transitiveDepRoots` parses just the
 * mix.exs at each root it is given, so each root is expanded with its umbrella's apps, through umbrellas that are apps.
 * App dirs that are content roots in their own right belong to a child module (multi-module umbrella layout) whose own
 * module plan wires them: they are skipped here so the umbrella module does not claim a child module's deps.
 */
@RequiresReadLock
private fun resolutionRoots(project: Project, contentRoots: Collection<VirtualFile>): Map<VirtualFile, List<VirtualFile>> =
    contentRoots.flatMap { contentRoot -> listOf(contentRoot) + Umbrellas.appFoldersInEntry(project, contentRoot) }
        .groupBy { Umbrellas.depsProjectOf(project, it) }

/** The deps a module with [contentRoots] resolves, in the order reached, once for each deps project that reaches them. */
internal suspend fun resolvedDeps(project: Project, contentRoots: Array<VirtualFile>): List<ResolvedDep> {
    // Mix builds a project's deps, `path:` ones included, in that project's `_build`, so each dep is resolved from the
    // deps project that declares it.
    val rootsByDepsProject = readAction { resolutionRoots(project, contentRoots.asList().validRoots()) }
    val psiManager = PsiManager.getInstance(project)
    val indicator = EmptyProgressIndicator()
    return rootsByDepsProject.flatMap { (depsProject, roots) ->
        transitiveDepRoots(psiManager, indicator, *roots.toTypedArray()).map { (dep, folder) -> ResolvedDep(dep, folder, depsProject) }
    }
}

/**
 * The plans of [moduleNames], with each fetched dep their resolution found. [planner] is shared, so the project's deps
 * folders are read once, not once per module.
 */
private suspend fun buildModuleDepsPlans(
    project: Project,
    moduleNames: Set<String>,
    planner: LibraryRootsPlanner,
): Pair<List<ModuleDepsPlan>, Set<FetchedDep>> {
    val fetchedDeps = LinkedHashSet<FetchedDep>()
    val plans = moduleNames.mapNotNull { moduleName ->
        currentCoroutineContext().ensureActive()
        ProgressManager.checkCanceled()
        buildModuleDepsPlan(project, moduleName, planner)?.let { (plan, fetched) ->
            fetchedDeps += fetched
            plan
        }
    }
    return plans to fetchedDeps
}

/**
 * Builds the dependency plan for one module.
 */
internal suspend fun buildModuleDepsPlan(project: Project, moduleName: String): ModuleDepsPlan? =
    buildModuleDepsPlan(project, moduleName, LibraryRootsPlanner(project))?.first

/** The dependency plan for one module, with each fetched dep its resolution found, or null. */
private suspend fun buildModuleDepsPlan(
    project: Project,
    moduleName: String,
    planner: LibraryRootsPlanner,
): Pair<ModuleDepsPlan, List<FetchedDep>>? {
    val contentRoots = readAction {
        ModuleManager
            .getInstance(project)
            .findModuleByName(moduleName)
            ?.takeIf { !it.isDisposed }
            ?.validContentRoots()
            ?.toTypedArray()
            ?: return@readAction null
    } ?: return null

    val deps = resolvedDeps(project, contentRoots)
    if (deps.isEmpty()) return null

    val folders = readAction { depFoldersOf(project, deps.map { it.folder }, planner) }
    val wirings = deps.associateWith { wiringOf(it, folders[it.folder], moduleName) }
    val ownPlans = buildOwnLibraryPlans(wirings, planner)

    val libraryDeps: Set<String> = readAction {
        val basePath = project.basePath?.let { FileUtil.toSystemIndependentName(it) }
        deps.filter { wirings[it] is Wiring.Library }.mapTo(LinkedHashSet()) { (dep, folder, depsProject) ->
            ownPlans[folder to depsProject]?.libraryName
                ?: scopedDepLibraryName(contentRootToken(basePath, depsProject.url), dep.application)
        }
    }
    val moduleDeps: Set<String> = wirings.values.filterIsInstance<Wiring.OnModule>().mapTo(LinkedHashSet()) { it.name }

    return ModuleDepsPlan(
        moduleName = moduleName,
        moduleDeps = moduleDeps,
        libraryDeps = libraryDeps,
        externalLibraryPlans = ownPlans.values.toList(),
        formerModuleDeps = wirings.values.filterIsInstance<Wiring.Library>().mapNotNullTo(LinkedHashSet()) { it.inModule } - moduleDeps,
    ) to fetchedDepsOf(deps)
}

/** The fetched deps among [deps] whose folder is there. */
private fun fetchedDepsOf(deps: List<ResolvedDep>): List<FetchedDep> =
    deps.mapNotNull { (dep, folder, depsProject) -> folder?.takeIf { dep.fetched }?.let { FetchedDep(it, depsProject, dep.application) } }

/** Where a dep's folder sits. [holders] are the deps projects whose deps folder holds its checkout. */
private class DepFolder(val module: Module?, val inLibrary: Boolean, val holders: List<VirtualFile>?)

/** The [DepFolder] of each of [dirs] that is a directory. */
@RequiresReadLock
private fun depFoldersOf(project: Project, dirs: Collection<VirtualFile?>, planner: LibraryRootsPlanner): Map<VirtualFile, DepFolder> {
    val projectFileIndex = ProjectRootManager.getInstance(project).fileIndex
    return dirs.filterNotNull().filter { it.isValid && it.isDirectory }.distinct().associateWith { dir ->
        ProgressManager.checkCanceled()
        DepFolder(
            projectFileIndex.getModuleForFile(dir),
            projectFileIndex.isInLibrary(dir),
            planner.depsProjectsHolding(dir),
        )
    }
}

/** What a module takes for a dep. */
private sealed interface Wiring {
    /** The dep is the module's own sources. */
    data object Nothing : Wiring

    /** A dependency on the module [name]. */
    data class OnModule(val name: String) : Wiring

    /**
     * The library of the dep's deps project: [planned] by the module itself, or as that project's deps folder gives it.
     * [inModule] is the module whose content holds the folder of a `path:` dep, which 25.0.0-pre-7 depended on instead.
     */
    data class Library(val planned: Boolean, val inModule: String? = null) : Wiring
}

/** What the module [moduleName] takes for [resolved], whose folder, where it is there, is [folder]. */
private fun wiringOf(resolved: ResolvedDep, folder: DepFolder?, moduleName: String): Wiring = when {
    folder == null -> Wiring.Library(planned = false)
    folder.holders != null -> Wiring.Library(planned = resolved.depsProject !in folder.holders || !resolved.dep.fetched)
    folder.module == null -> Wiring.Library(planned = !folder.inLibrary)
    folder.module.name == moduleName -> Wiring.Nothing
    resolved.dep.type == Dep.Type.MODULE -> Wiring.OnModule(folder.module.name)
    resolved.dep.fetched -> Wiring.Library(planned = false)
    else -> Wiring.Library(planned = true, inModule = folder.module.name)
}

/**
 * The plans this module builds itself, by the dep's folder and its deps project: Mix builds a folder two projects reach in
 * each one's `_build`.
 */
private suspend fun buildOwnLibraryPlans(
    wirings: Map<ResolvedDep, Wiring>,
    planner: LibraryRootsPlanner,
): Map<Pair<VirtualFile, VirtualFile>, LibraryRootsPlan> = readAction {
    val plans = LinkedHashMap<Pair<VirtualFile, VirtualFile>, LibraryRootsPlan>()
    for ((resolved, wiring) in wirings) {
        ProgressManager.checkCanceled()
        val (dep, folder, depsProject) = resolved
        if (folder == null || (wiring as? Wiring.Library)?.planned != true || folder to depsProject in plans || !folder.isValid) continue
        if (depsProject.takeIfValidRoot() == null) continue
        plans[folder to depsProject] = planner.plan(folder, depsProject, dep.application)
    }
    plans
}

/**
 * The deps projects of [ownersByDepsFolder] whose deps folder holds the checkout of the dep resolved at [depRoot]. Mix
 * checks a dep out into `<deps>/<app>` and reads a `sparse:` or `subdir:` one from below that, so the checkout is
 * [depRoot] or one of its ancestors.
 */
private fun depsProjectsHolding(depRoot: VirtualFile, ownersByDepsFolder: Map<VirtualFile, List<VirtualFile>>): List<VirtualFile>? =
    Umbrellas.dependencyHolding(depRoot, ownersByDepsFolder::get)?.depsProjects

// ---------------------------------------------------------------------------
// Library roots plan building
// ---------------------------------------------------------------------------

/** Builds each dep directory's [LibraryRootsPlan], reading what every plan shares once. */
private class LibraryRootsPlanner(private val project: Project) {
    private val basePath = project.basePath?.let { FileUtil.toSystemIndependentName(it) }

    private val depsProjectsByDepsFolder by lazy {
        Umbrellas.depsProjectsByDepsFolder(project, project.validContentRoots())
    }

    // Each deps project's, read once for all its deps.
    private val buildFolders = HashMap<VirtualFile, VirtualFile?>()

    /** The deps projects of any content root whose deps folder holds the checkout of the dep resolved at [depRoot]. */
    @RequiresReadLock
    fun depsProjectsHolding(depRoot: VirtualFile): List<VirtualFile>? = depsProjectsHolding(depRoot, depsProjectsByDepsFolder)

    /** The checkout, in any content root's deps folder, holding the dep resolved at [depRoot]. */
    @RequiresReadLock
    fun checkoutHolding(depRoot: VirtualFile): VirtualFile? = Umbrellas.dependencyHolding(depRoot, depsProjectsByDepsFolder::get)?.folder

    /** The plan of [app], whose sources are in [dep], as the deps project at [contentRoot] builds it. */
    @RequiresReadLock
    fun plan(dep: VirtualFile, contentRoot: VirtualFile, app: String): LibraryRootsPlan {
        ProgressManager.checkCanceled()
        // Scope the _build scan to the deps project to prevent cross-contamination
        // between content roots that share a dep name.
        val contentRootUrl = contentRoot.url
        val build = if (contentRoot in buildFolders) buildFolders[contentRoot] else Umbrellas.buildFolderOf(project, contentRoot).also { buildFolders[contentRoot] = it }
        val buildRootsToScan = listOfNotNull(build?.takeIf(VirtualFile::isValid))

        val classRoots = ArrayList<VirtualFile>()
        val excludeFolders = ArrayList<ExcludeFolderPlan>()

        for (build in buildRootsToScan) {
            ProgressManager.checkCanceled()
            for (environment in build.children.filter { it.isDirectory }) {
                ProgressManager.checkCanceled()
                for (environmentChild in environment.children.filter { it.isDirectory }) {
                    ProgressManager.checkCanceled()
                    // Consolidated roots are NOT added to per-dep libraries;
                    // they belong in a separate shared library managed by
                    // syncConsolidatedLibrary().
                    if (environmentChild.name == "lib") {
                        environmentChild.findChild(app)?.let { depEnvLib ->
                            depEnvLib.findChild("ebin")?.let { ebin ->
                                if (ebin.isDirectory) {
                                    ModuleUtil.findModuleForFile(depEnvLib, project)?.let { module ->
                                        excludeFolders += ExcludeFolderPlan(module.name, depEnvLib.url)
                                    }
                                    // Resolve symlinks via VFS before registering: Erlang deps
                                    // have _build/{env}/lib/{dep}/ebin -> deps/{dep}/ebin, so
                                    // without canonicalization the same physical directory is
                                    // added once per build environment.
                                    val canonicalEbin = ebin.canonicalFile ?: ebin
                                    classRoots += canonicalEbin
                                }
                            }
                        }
                    }
                }
            }
        }

        return LibraryRootsPlan(
            contentRootUrl = contentRootUrl,
            contentRootToken = contentRootToken(basePath, contentRootUrl),
            depName = app,
            classRootUrls = classRoots.map { it.url }.distinct(),
            sourceRootUrls = dep.children
                .filter { child -> child.isDirectory && child.name in MIX_DEP_SOURCE_DIR_NAMES }
                .map { child -> child.url }
                .distinct(),
            excludeFolders = excludeFolders.distinctBy { it.moduleName to it.folderUrl },
            oldPathDepNames = dep.parent?.parent?.url?.let { url ->
                val token = contentRootToken(basePath, url)
                OldPathDepNames(token, libraryNameScopes(token, url).map { scopedDepLibraryName(it, dep.name) })
            },
        )
    }
}

internal fun deduplicateLibraryPlans(plans: List<LibraryRootsPlan>): List<LibraryRootsPlan> =
    plans.associateBy { it.libraryName }.values.toList()
