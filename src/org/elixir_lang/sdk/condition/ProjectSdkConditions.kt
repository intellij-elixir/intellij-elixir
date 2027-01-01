package org.elixir_lang.sdk.condition

import com.intellij.facet.Facet
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetManagerListener
import com.intellij.notification.Notification
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.smartReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.ModuleListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.Function
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.isElixirModule
import org.elixir_lang.Facet as ElixirFacet
import org.elixir_lang.mix.DepsCheckerService
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.elixir_lang.mix.project.ProjectModuleSetupValidator.FolderMarkIssue
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.MixEventClassifier
import org.elixir_lang.mix.sync.SyncRequest
import org.elixir_lang.mixContentRoots
import org.elixir_lang.sdk.SdkRegistrar
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.SdkVersionsListener
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.sdk.elixir.SdkRenamesRepair
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.staticIsValidDependency
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.tool_manager.PinDrift
import org.elixir_lang.tool_manager.ToolManagerActions
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.pinned
import org.elixir_lang.util.awaitJpsProjectLoaded
import org.elixir_lang.util.changeAPath
import org.elixir_lang.util.updateEditorBanners
import org.elixir_lang.validContentRoots
import org.elixir_lang.validRoots
import org.jetbrains.annotations.TestOnly
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * One scan's answer: the [SdkCondition] of each module [SdkConditions.covers], by its name; each Elixir SDK
 * that runs whose classpath is broken, by its name; the folders not marked as Mix marks them, unless
 * the user asked not to be told in this project; while a module's condition [isElixirSdkNotValid],
 * [SdkConditions.onlyWorkingElixirSdk]; whom deleting an SDK left without one; [SdkConditions.subjects];
 * [SdkConditions.umbrellaRoots], by name; [SdkConditions.splits]; the [PinDrift] each module is told of, by its name; and
 * the Mix projects [withoutModules] that the user is yet to answer for.
 */
data class ProjectSdkAnswer(
    val modules: Map<String, SdkCondition>,
    val classpaths: Map<String, BrokenClasspath>,
    val folderMarks: List<FolderMarkIssue>,
    val onlyWorkingElixirSdk: String?,
    val deletions: Deletions = Deletions(),
    val subjects: Map<String, String> = emptyMap(),
    val umbrellaRoots: Map<String, String> = emptyMap(),
    val splits: List<UmbrellaSplit>,
    val drift: Map<String, PinDrift>,
    val withoutModules: MixProjectsWithoutModules = MixProjectsWithoutModules(),
)

/**
 * Whom deleting an SDK left without one, until each runs again: by name, each module that ran on a deleted Elixir SDK or
 * was refused naming it, and each Elixir SDK that ran on a deleted Erlang SDK or was refused for it, to the deleted SDK's
 * name.
 */
data class Deletions(val modules: Map<String, String> = emptyMap(), val elixirSdks: Map<String, String> = emptyMap())

/** An Elixir SDK's broken classpath: its [version] as notices name it, and each of its classpath's [issues]. */
data class BrokenClasspath(val version: String, val issues: List<String>)

/**
 * Reads [SdkConditions] over the project's covered modules after each change that can alter one, holds the answer
 * in [latest], and posts its notices through [SdkNotices].
 */
@Service(Service.Level.PROJECT)
class ProjectSdkConditions(private val project: Project, scope: CoroutineScope) : Disposable {
    private val answer = MutableStateFlow<ProjectSdkAnswer?>(null)

    /** The last scan's answer, null until the first scan, which waits for the JPS project load. */
    val latest: StateFlow<ProjectSdkAnswer?> = answer.asStateFlow()

    /** Each request's number; a scan answers every request up to the one it took. */
    private val requested = MutableStateFlow(0L)
    private val answered = MutableStateFlow(0L)

    /** How many [rescan]s wait for an answer; while any does, a scan takes each request at once. */
    private val rescansWaiting = AtomicInteger()

    /** Whom each deletion the service followed left without an SDK, less those that run again. */
    private val deleted = MutableStateFlow(Deletions())

    /** The newest scan's request and answer, whose notices wait to be posted. */
    private val scanned = MutableStateFlow<Pair<Long, ProjectSdkAnswer>?>(null)

    /**
     * The Elixir and Erlang SDK homes in the table at the latest scan, as [installationKey]s; none while the project
     * covers no module.
     */
    @Volatile
    private var homes: Set<String> = emptySet()

    /** The content roots of the Elixir modules at the latest scan that reads folder marks; none while those are not asked. */
    @Volatile
    private var contentRoots: Set<String> = emptySet()

    /**
     * The umbrellas' app folders at the latest scan that reads folder marks, less [contentRoots], which the listener tests
     * already.
     */
    @Volatile
    private var appFolders: Set<String> = emptySet()

    /**
     * The [Umbrellas.folderKey]s of the paths the latest scan that reads folder marks decided a mark for, whatever is
     * there; none while those are not asked.
     */
    @Volatile
    private var decidedFolders: Set<String> = emptySet()

    /** The paths of the folders of the Mix projects with no module at the latest scan. */
    @Volatile
    private var foldersWithoutModules: Set<String> = emptySet()

    /** The folders Mix reads for every content root's Mix project at the latest scan; null before the first. */
    @Volatile
    internal var mixFolders: Umbrellas.MixFolders? = null
        private set

    /** What the deps check reads a change to each deps project against at the latest scan; null before the first. */
    @Volatile
    internal var depsChecked: List<MixEventClassifier.DepsChecked>? = null
        private set

    /**
     * [mixFolders] and [depsChecked] as the latest scan that got as far as publishing them left them, which the next scan
     * compares against: a scan a cancellation ended after reading them published nothing, so what it read moves nothing yet.
     */
    private var publishedMixFolders: Umbrellas.MixFolders? = null
    private var publishedDepsChecked: List<MixEventClassifier.DepsChecked>? = null

    private val notices = SdkNotices(project)

    init {
        val connection = project.messageBus.connect(scope)
        connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) = request()
        })
        connection.subscribe(ModuleListener.TOPIC, object : ModuleListener {
            override fun modulesAdded(project: Project, modules: List<Module>) = request()

            override fun moduleRemoved(project: Project, module: Module) = request()

            override fun modulesRenamed(project: Project, modules: List<Module>, oldNameProvider: Function<in Module, String>) =
                request()
        })
        // A facet naming no SDK changes no roots, yet makes its module covered.
        connection.subscribe(FacetManager.FACETS_TOPIC, object : FacetManagerListener {
            override fun facetAdded(facet: Facet<*>) = request()

            override fun facetRemoved(facet: Facet<*>) = request()

            override fun facetConfigurationChanged(facet: Facet<*>) = request()
        })
        connection.subscribe(SdkVersionsListener.TOPIC, SdkVersionsListener { _, _ -> request() })
        SdkTableChanges.follow(this, Sdk::isElixirOrItsErlang) { sdk, kind ->
            if (kind == SdkTableChanges.Kind.REMOVED && sdk !in takenBackOut) recordDeletion(sdk)
            request()
        }
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                val foldersWithoutModules = foldersWithoutModules
                if (foldersWithoutModules.isNotEmpty() && events.changeAPath { touchesAMixProject(foldersWithoutModules, it) }) request()
                val homes = homes
                val contentRoots = contentRoots
                val appFolders = appFolders
                val decidedFolders = decidedFolders
                val mixFolders = mixFolders ?: return
                if ((homes.isNotEmpty() || mixFolders.mixExsFolders.isNotEmpty()) &&
                    (
                        events.changeAPath {
                            touchesAHome(homes, it) || readsFolderMarks(contentRoots, appFolders, decidedFolders, mixFolders, it) ||
                                changesApps(mixFolders.appsPaths, it)
                        } ||
                            // An edit of a `mix.exs` changes which folders are apps, hold deps or are marked.
                            events.any { it is VFileContentChangeEvent && Umbrellas.isMixExsOf(mixFolders.mixExsFolders, it.path) }
                        )
                ) {
                    request()
                }
            }
        })

        // A tool manager's analysis changes the "Elixir SDK not valid" notice's links and what the tool manager's notices tell.
        ToolManagerSdkAnalyser.getInstanceIfRegistered(project)?.subscribeWithLatest(this) { request() }

        scope.launch { scans() }
        scope.launch { posts() }
    }

    /** Whether [path] is one of [folders], or above one, or the `mix.exs` of one. */
    private fun touchesAMixProject(folders: Set<String>, path: String): Boolean =
        folders.any { Umbrellas.isAtOrUnder(it, path) } || Umbrellas.isMixExsOf(folders, path)

    /**
     * Whether [path] is one that [ProjectModuleSetupValidator.detectFolderMarkIssues] reads under one of [contentRoots]
     * or [appFolders] (any `mix.exs`, which says what its project marks, the `deps` beside it, or one of [decidedFolders]),
     * or one of the folders holding deps in [mixFolders], which it excludes, or a folder above one, which can change the
     * folders a Mix project marks without changing the module's roots.
     */
    private fun readsFolderMarks(
        contentRoots: Set<String>,
        appFolders: Set<String>,
        decidedFolders: Set<String>,
        mixFolders: Umbrellas.MixFolders,
        path: String,
    ): Boolean {
        // VFS paths are canonical already, so no `FileUtil.isAncestor`, which canonicalises both sides for every root.
        val under = (contentRoots.asSequence() + appFolders).filter { Umbrellas.isAtOrUnder(path, it, strict = true) }.toList()

        return under.isNotEmpty() &&
            (
                Umbrellas.folderKey(path).substringAfterLast('/') == MixProject.MIX_EXS ||
                    under.any { Umbrellas.isAtOrUnder("$it/${Umbrellas.DEPS}", path) } ||
                    decidedFolders.any { Umbrellas.isAtOrUnder(it, path) }
                ) ||
            contentRoots.isNotEmpty() &&
            (mixFolders.depsPaths.keys.asSequence() + mixFolders.leftovers.keys).any { Umbrellas.isAtOrUnder(it, path) }
    }

    /**
     * Whether [path] is a folder in or above one of [appsPaths], or the `mix.exs` of a folder in one, which changes an
     * umbrella's apps, and so the folders its apps mark and the folders Mix reads for it.
     */
    private fun changesApps(appsPaths: Set<String>, path: String): Boolean =
        // A folder moved or copied in, or removed, raises one event, naming it, and none for the folders inside. An app
        // is directly in its umbrella's apps folder, so this also covers an app and the folders above it, and a folder
        // there becomes an app once its `mix.exs` is made.
        appsPaths.any { apps ->
            val folder = path.substringBeforeLast('/')
            Umbrellas.isAtOrUnder(apps, path) || Umbrellas.folderKey(folder) == Umbrellas.folderKey(apps) ||
                Umbrellas.isMixExsOf(listOf(folder), path) && Umbrellas.folderKey(folder.substringBeforeLast('/')) == Umbrellas.folderKey(apps)
        }

    /**
     * Scans again at once, and returns when no request is left to answer: the newest scan's answer is in [latest], the
     * editors' banners are updated if it moved, and its notices are posted, those a deletion holds too unless a modal
     * dialog is open.
     */
    @TestOnly
    suspend fun rescan() {
        // Before the request, which ends a delay already begun.
        rescansWaiting.incrementAndGet()
        try {
            request()
            answered.first { it >= requested.value }
        } finally {
            rescansWaiting.decrementAndGet()
        }
    }

    /** Asks for a scan, as a change can. */
    internal fun request() = requested.update { it + 1 }

    /**
     * Records whom deleting [removed] leaves without an SDK, from the latest answer. Called inside the table's write
     * action.
     */
    private fun recordDeletion(removed: Sdk) {
        val modules = answer.value?.modules ?: return
        deleted.update { was ->
            if (removed.sdkType === ElixirSdkType.instance) {
                was.copy(modules = was.modules + modules.filterValues { ranOn(it, removed) }.mapValues { removed.name })
            } else {
                was.copy(elixirSdks = was.elixirSdks + modules.values.mapNotNull { elixirSdkOn(it, removed) }.associateWith { removed.name })
            }
        }
    }

    /** Tells [cause] no more in this project for this user, and scans again. Called on the EDT. */
    internal fun dontAskAgain(cause: NoticeCause) {
        notices.dontAskAgain(cause)
        request()
    }

    /** Tells [repairs], the references to renamed Elixir SDKs updated as the project opened, in one notice. */
    internal fun tellRenamed(repairs: List<SdkRenamesRepair.Repair>) = notices.tellRenamed(repairs)

    /**
     * Scans again, telling the cause of [notification], one of the notices posted, afresh with its links now. Called on
     * the EDT.
     */
    internal fun tellAgain(notification: Notification?) {
        notification?.let(notices::forget)
        request()
    }

    @OptIn(FlowPreview::class)
    private suspend fun scans() {
        // Before the JPS sync, a scan would read the model the sync then overwrites.
        awaitJpsProjectLoaded(project)
        requested.debounce { if (rescansWaiting.get() > 0) Duration.ZERO else DEBOUNCE }.collect { asked ->
            try {
                scan(asked)
            } catch (
                @Suppress("IncorrectCancellationExceptionHandling")
                _: CancellationException
            ) {
                // The platform ends a read of a module disposed meanwhile with one of its own, which must not end every
                // later scan: a file the deps sync held for the first scan would stay held, and no notice would follow.
                currentCoroutineContext().ensureActive()
                request()
            }
        }
    }

    /** One scan, answering the requests up to [request]. */
    private suspend fun scan(request: Long) {
        val foldersAsked = !notices.isSilenced(NoticeCause.ProjectStructureSuboptimal)
        // Watched sets are set before the reads they guard, so a change during a scan asks for another.
        val mixRoots =
            if (foldersAsked) {
                readAction {
                    val elixirModules = ModuleManager.getInstance(project).modules.filter { it.isElixirModule() }
                    contentRoots = elixirModules.flatMap { ModuleRootManager.getInstance(it).contentRoots.map(VirtualFile::getPath) }.toSet()
                    elixirModules.flatMap { it.mixContentRoots() }.map { it.root }
                }
            } else {
                contentRoots = emptySet()
                appFolders = emptySet()
                decidedFolders = emptySet()
                emptyList()
            }
        // `mix new` writes umbrella apps outside the VFS.
        withContext(Dispatchers.IO) { MixProject.refreshUmbrellaApps(project, mixRoots) }
        val previousMixFolders = publishedMixFolders
        val previousDepsChecked = publishedDepsChecked
        val (modules, folderMarks, onlyWorkingElixirSdk, deletions, subjects, umbrellaRoots, splits, drift, withoutModules) = readAction {
            // Whatever folder marks are asked: the deps sync reads it.
            mixFolders = Umbrellas.mixFoldersOf(project, project.validContentRoots())
            depsChecked = MixEventClassifier.depsCheckedOf(project)
            if (foldersAsked) {
                val umbrellas = mixRoots.validRoots().flatMap { Umbrellas.umbrellasOf(project, it).keys }
                appFolders = umbrellas.flatMapTo(HashSet()) { umbrella -> Umbrellas.appFolders(project, umbrella).map(VirtualFile::getPath) } -
                    contentRoots
            }
            val roots = SdkConditions.umbrellaRoots(project)
            val modules = conditions(roots)
            val subjects = SdkConditions.subjects(project, roots)
            val splits = SdkConditions.splits(roots)
            val deletions = deleted.updateAndGet { it.whileRefused(modules) }
            // No home can change the answer of a project that covers no module.
            homes = if (modules.isEmpty()) emptySet() else tableHomes()
            Scanned(
                modules,
                if (foldersAsked) {
                    // Known only once read, so set by the read: a change during it runs the read again.
                    val decided = HashSet<String>()
                    ProjectModuleSetupValidator.detectFolderMarkIssues(project) { decided += Umbrellas.folderKey(it) }
                        .also { decidedFolders = decided }
                } else {
                    emptyList()
                },
                // Only the notice that offers it reads it, so no other answer moves with the table.
                if (modules.values.none(SdkCondition::isElixirSdkNotValid)) null
                else SdkConditions.onlyWorkingElixirSdk(project),
                deletions,
                subjects,
                roots.entries.associate { (app, root) -> app.name to root.name },
                splits,
                drift(modules, subjects, splits),
                MixProjectsWithoutModules.of(project).also { foldersWithoutModules = it.folders.mapTo(HashSet(), VirtualFile::getPath) },
            )
        }
        val now = ProjectSdkAnswer(
            modules,
            brokenClasspaths(modules.values.filterIsInstance<SdkCondition.Runs>()),
            folderMarks,
            onlyWorkingElixirSdk,
            deletions,
            subjects,
            umbrellaRoots,
            splits,
            drift,
            withoutModules,
        )
        if (project.isDisposed) return
        // A folder both scans read keeps its deps, or its leftover, somewhere else: a whole sync takes the libraries
        // from where the deps are now. Open's own sync decides whether the first scan's folders need one.
        val nowMixFolders = mixFolders
        if (nowMixFolders != null) {
            val sync = project.service<MixDepsSyncService>()
            // The files changed before the first scan, which the deps sync's listener held for it.
            sync.published(nowMixFolders)
            if (previousMixFolders != null && nowMixFolders.depsMovedSince(previousMixFolders)) sync.enqueue(SyncRequest.All)
            publishedMixFolders = nowMixFolders
        }
        depsChecked?.let {
            project.serviceIfCreated<DepsCheckerService>()?.published(it, previousDepsChecked)
            publishedDepsChecked = it
        }
        val changed = answer.value != now
        answer.value = now
        // The banners read the reader, so they are already right when its answer hasn't moved.
        if (changed) updateEditorBanners(project)
        scanned.value = request to now
    }

    /**
     * The notices [answer] calls for, with what the tool managers say now, but for those the user silenced; and the modules
     * whose pins a tool manager can't read for a mistake in their config.
     */
    private fun noticesNow(answer: ProjectSdkAnswer): Pair<List<Notice>, Set<String>> {
        val analysis = toolManagerAnalysis(project)
        val toolManagers = analysis?.let {
            listOfNotNull(
                toolManagerNotice(answer, it),
                toolManagerOffer(project, answer, it),
                refusedConfigNotice(project, answer, it),
                unreadableConfigNotice(project, answer, it),
            )
        }
        val now = (noticesOf(answer, analysis) + toolManagers.orEmpty()).filterNot { notices.isSilenced(it.cause) }
        return now to ToolManagerActions.of(analysis, answer.modules.keys).unreadable.keys
    }

    /**
     * Posts the notices of each scan's answer, the newest if several wait; until one has been posted, once indexing ends.
     * A notice telling a deletion waits for any modal dialog, as the one that deleted the SDK, to close.
     */
    private suspend fun posts() = coroutineScope {
        var posted = false
        var heldPost: Job? = null
        scanned.filterNotNull().collect {
            var indexed = posted
            while (true) {
                val (request, answer) = scanned.value!!
                val (now, unreadable) = noticesNow(answer)
                heldPost?.cancel()
                // Posted off the EDT, a notice waits for any modal dialog to close, and meanwhile reads as dismissed.
                // Posted from it at any modality, it shows at once.
                val held = withContext(Dispatchers.UI + ModalityState.any().asContextElement()) {
                    val held =
                        if (ModalityState.current() == ModalityState.nonModal() && requested.value == request) emptySet()
                        else now.filter(Notice::tellsADeletion).mapTo(mutableSetOf(), Notice::cause)
                    if (indexed || now.all { it.cause in held }) held.also { notices.post(now, unreadable, it) } else null
                }
                if (held == null) {
                    // The first scan can end before the project's modules load, and indexing start again with them. An
                    // open modal dialog holds this up until it closes.
                    smartReadAction(project) {}
                    indexed = true
                    continue
                }
                posted = posted || now.any { it.cause !in held }
                heldPost = if (held.isEmpty()) {
                    null
                } else {
                    this@coroutineScope.launch(Dispatchers.UI + ModalityState.nonModal().asContextElement()) {
                        if (!indexed) smartReadAction(project) {}
                        // A change asked for since, such as the OK that closed the dialog adding the SDK back, leaves
                        // the post to the scan it asked for.
                        if (requested.value == request) notices.post(now, unreadable)
                    }
                }
                answered.value = request
                break
            }
        }
    }

    /** The condition of each module [SdkConditions.covers], by its name, an umbrella's apps in [roots] to their root. */
    @RequiresReadLock
    private fun conditions(roots: Map<Module, Module>): Map<String, SdkCondition> =
        ModuleManager.getInstance(project).modules
            .filter(SdkConditions::covers)
            .associate { module ->
                ProgressManager.checkCanceled()
                module.name to SdkConditions.of(module, roots)
            }

    /**
     * How the tool manager's latest analysis finds each module that runs, by [modules], to differ from its pins. An
     * umbrella's app that isn't split from its root, its subject in [subjects], has its root's difference, or none; one in
     * [splits] with a difference of its own has its root's instead, where a link can end both and the user hasn't quieted
     * it. One the user quieted is left out.
     */
    private fun drift(
        modules: Map<String, SdkCondition>,
        subjects: Map<String, String>,
        splits: List<UmbrellaSplit>,
    ): Map<String, PinDrift> {
        val analysis = toolManagerAnalysis(project) ?: return emptyMap()
        val drift = analysis.drift.filterKeys { modules[it] is SdkCondition.Runs }
        if (drift.isEmpty()) return drift

        val quieted = project.service<QuietedDifferences>()
        val linked = drift.filterValues { it.pins.isConfigurable && it.difference !in quieted }.keys
        val roots = splits.roots.filterKeys { analysis.pins[it].orEmpty().pinned.isNotEmpty() }
        return subjects
            .mapNotNull { (module, subject) ->
                drift[subject]?.let { own -> module to (SdkConditions.rootGiven(subject, roots, linked)?.let(drift::get) ?: own) }
            }
            .toMap()
            .filterValues { it.difference !in quieted }
    }

    /** The homes of every Elixir SDK in the table, and every SDK one may take as its Erlang SDK, as [installationKey]s. */
    @RequiresReadLock
    private fun tableHomes(): Set<String> =
        ProjectJdkTable.getInstance().allJdks
            .filter(Sdk::isElixirOrItsErlang)
            .mapNotNullTo(mutableSetOf()) { sdk -> installationKey(sdk.homePath) }

    override fun dispose() = Unit

    companion object {
        private val DEBOUNCE = 500.milliseconds

        /** SDKs being taken back out of the table as never added, whose removal no project records as a deletion. */
        private val takenBackOut: MutableSet<Sdk> = Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))

        /** Runs [remove], which takes [sdk] back out of the table as an SDK only a dialog's open added. */
        internal fun takingBackOut(sdk: Sdk, remove: () -> Unit) {
            takenBackOut += sdk
            try {
                remove()
            } finally {
                takenBackOut -= sdk
            }
        }
    }
}

/** What one scan reads under the read lock. */
private data class Scanned(
    val modules: Map<String, SdkCondition>,
    val folderMarks: List<FolderMarkIssue>,
    val onlyWorkingElixirSdk: String?,
    val deletions: Deletions,
    val subjects: Map<String, String>,
    val umbrellaRoots: Map<String, String>,
    val splits: List<UmbrellaSplit>,
    val drift: Map<String, PinDrift>,
    val withoutModules: MixProjectsWithoutModules,
)

/** Whether [condition] ran on the Elixir SDK [removed], or was refused naming it. */
private fun ranOn(condition: SdkCondition, removed: Sdk): Boolean =
    when (condition) {
        is SdkCondition.Runs -> condition.elixir === removed
        is SdkCondition.Refused -> when (val refusal = condition.refusal) {
            is NoErlangSdk -> refusal.elixirSdk == removed.name
            is ElixirSdkHomeGone -> refusal.sdk == removed.name
            is NoElixirSdk, is ElixirSdkNotFound -> false
        }
    }

/** The Elixir SDK whose [condition] ran on the Erlang SDK [removed], or was refused for it; null for none. */
private fun elixirSdkOn(condition: SdkCondition, removed: Sdk): String? =
    when (condition) {
        is SdkCondition.Runs -> condition.elixir.name.takeIf { condition.erlang === removed }
        is SdkCondition.Refused -> when (val refusal = condition.refusal) {
            is NoErlangSdk -> refusal.elixirSdk.takeIf { (refusal.reason as? NoErlangSdk.Reason.FilesGone)?.erlang == removed.name }
            // Refused for its own home, an Elixir SDK still names its Erlang SDK.
            is ElixirSdkHomeGone -> refusal.sdk.takeIf { ElixirFacet.sdkNamed(it)?.let { sdk -> SdkRegistrar.sameErlangHome(sdk, removed) } == true }
            is NoElixirSdk, is ElixirSdkNotFound -> null
        }
    }

/** These deletions less each holder that runs again: a module by its condition in [modules], an Elixir SDK by its own. */
@RequiresReadLock
private fun Deletions.whileRefused(modules: Map<String, SdkCondition>): Deletions =
    Deletions(
        this.modules.filterKeys { modules[it] is SdkCondition.Refused },
        elixirSdks.filterKeys { name -> ElixirFacet.sdkNamed(name)?.let(SdkConditions::of) is SdkCondition.Refused },
    )

/** Starts the project's [ProjectSdkConditions]. */
internal class ProjectSdkConditionsStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        project.service<ProjectSdkConditions>()
    }
}

/** Whether [this] is an Elixir SDK, or one an Elixir SDK may take as its Erlang SDK, whichever plugin's type it is. */
internal fun Sdk.isElixirOrItsErlang(): Boolean = sdkType === ElixirSdkType.instance || staticIsValidDependency(this)
