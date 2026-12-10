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
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.ui.EditorNotifications
import com.intellij.util.Function
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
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
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.mix.project.ProjectModuleSetupValidator
import org.elixir_lang.mix.project.ProjectModuleSetupValidator.FolderMarkIssue
import org.elixir_lang.mixContentRoots
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.SdkVersionsListener
import org.elixir_lang.sdk.foldsCase
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.sdk.isElixirOrErlangSdk
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener
import org.elixir_lang.status_bar_widget.statusBarWidgetOn
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.util.awaitJpsProjectLoaded
import kotlin.time.Duration.Companion.milliseconds

/**
 * One scan's answer: the [SdkCondition] of each module [SdkConditions.covers], by its name; each Elixir SDK
 * that runs whose classpath is broken, by its name; and the folders not marked as Mix marks them, unless
 * the user asked not to be told in this project.
 */
data class ProjectSdkAnswer(
    val modules: Map<String, SdkCondition>,
    val classpaths: Map<String, BrokenClasspath>,
    val folderMarks: List<FolderMarkIssue>,
)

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
        SdkTableChanges.follow(this, Sdk::isElixirOrErlangSdk) { _, _ -> request() }
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                val homes = homes
                val contentRoots = contentRoots
                if (homes.isNotEmpty() && events.any { touchesAHome(homes, it) } ||
                    contentRoots.isNotEmpty() && events.any { reshapesAContentRoot(contentRoots, it) }
                ) {
                    request()
                }
            }
        })

        // Turning the SDK status widget's setting on or off tells or expires the tool manager's notice.
        connection.subscribe(ElixirExperimentalSettings.SETTINGS_CHANGED_TOPIC, object : ElixirExperimentalSettingsListener {
            override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
                if (oldState.enableStatusBarWidget != newState.enableStatusBarWidget) request()
            }
        })
        // A tool manager's analysis changes the "Elixir SDK not valid" notice's links and the tool manager's notice.
        ToolManagerSdkAnalyser.getInstanceIfRegistered(project)?.subscribeWithLatest(this) { request() }

        scope.launch { scans() }
        scope.launch { posts() }
    }

    private fun touchesAHome(homes: Set<String>, event: VFileEvent): Boolean =
        when (event) {
            is VFileDeleteEvent, is VFileCreateEvent -> touchesAHome(homes, event.path)
            is VFileMoveEvent -> touchesAHome(homes, event.oldPath) || touchesAHome(homes, event.newPath)
            is VFilePropertyChangeEvent -> event.isRename && (touchesAHome(homes, event.oldPath) || touchesAHome(homes, event.newPath))
            else -> false
        }

    private fun touchesAHome(homes: Set<String>, path: String): Boolean {
        val key = installationKey(path) ?: return false

        return homes.any { home -> FileUtil.startsWith(key, home, true) || FileUtil.startsWith(home, key, true) }
    }

    /**
     * Whether [event] creates, deletes, moves, copies or renames a file at a path that
     * [ProjectModuleSetupValidator.detectFolderMarkIssues] reads under one of [contentRoots], or a folder above one, which
     * can change the folders a Mix project marks without changing the module's roots.
     */
    private fun reshapesAContentRoot(contentRoots: Set<String>, event: VFileEvent): Boolean =
        when (event) {
            is VFileCreateEvent, is VFileDeleteEvent, is VFileCopyEvent -> readsFolderMarks(contentRoots, event.path)
            is VFileMoveEvent -> readsFolderMarks(contentRoots, event.oldPath) || readsFolderMarks(contentRoots, event.newPath)
            is VFilePropertyChangeEvent ->
                event.isRename && (readsFolderMarks(contentRoots, event.oldPath) || readsFolderMarks(contentRoots, event.newPath))
            else -> false
        }

    // VFS paths are canonical already, so no `FileUtil.isAncestor`, which canonicalises both sides for every root.
    private fun readsFolderMarks(contentRoots: Set<String>, path: String): Boolean =
        contentRoots.any { root ->
            val caseSensitive = !foldsCase(root)
            FileUtil.startsWith(path, root, caseSensitive, true) &&
                ProjectModuleSetupValidator.readsAt(path.substring(root.length).trimStart('/'), caseSensitive)
        }

    /**
     * Scans again, and returns once that scan's answer is in [latest], the editors' banners are updated if it moved, and
     * its notices are posted.
     */
    suspend fun rescan() {
        val request = requested.updateAndGet { it + 1 }
        answered.first { it >= request }
    }

    /** Asks for a scan, as a change can. */
    internal fun request() = requested.update { it + 1 }

    /**
     * Holds the folders not marked as Mix marks them back in this project for this user, and scans again. Called on the
     * EDT.
     */
    internal fun dontAskAgain() {
        notices.dontAskAgain()
        request()
    }

    @OptIn(FlowPreview::class)
    @Suppress("UnstableApiUsage") // `Notification.isDoNotAskFor` is `@Experimental`
    private suspend fun scans() {
        // Before the JPS sync, a scan would read the model the sync then overwrites.
        awaitJpsProjectLoaded(project)
        requested.debounce(DEBOUNCE).collect { request ->
            val foldersAsked = !Notification.isDoNotAskFor(project, NoticeCause.ProjectStructureSuboptimal.title)
            // Watched sets are set before the reads they guard, so a change during a scan asks for another.
            val mixRoots =
                if (foldersAsked) {
                    readAction {
                        val elixirModules = ModuleManager.getInstance(project).modules.filter { it.isElixirModule() }
                        contentRoots = elixirModules.flatMap { ModuleRootManager.getInstance(it).contentRoots.map(VirtualFile::getPath) }.toSet()
                        elixirModules.flatMap { it.mixContentRoots() }
                    }
                } else {
                    contentRoots = emptySet()
                    emptyList()
                }
            // `mix new` writes umbrella apps outside the VFS.
            withContext(Dispatchers.IO) { mixRoots.forEach { MixProject.refreshUmbrellaSubApps(it.root, async = false) } }
            val (modules, folderMarks) = readAction {
                val modules = conditions()
                // No home can change the answer of a project that covers no module.
                homes = if (modules.isEmpty()) emptySet() else tableHomes()
                modules to if (foldersAsked) ProjectModuleSetupValidator.detectFolderMarkIssues(project) else emptyList()
            }
            val now = ProjectSdkAnswer(modules, brokenClasspaths(modules.values.filterIsInstance<SdkCondition.Runs>()), folderMarks)
            // A project disposed meanwhile, as a light test's is between tests, has no editors to update.
            if (project.isDisposed) return@collect
            val changed = answer.value != now
            answer.value = now
            // The banners read the reader, so they are already right when its answer hasn't moved.
            if (changed) EditorNotifications.getInstance(project).updateAllNotifications()
            scanned.value = request to now
        }
    }

    /** Posts the notices of each scan's answer, the newest if several wait; the first scan's once indexing ends. */
    private suspend fun posts() {
        val answers = scanned.filterNotNull()
        answers.first()
        smartReadAction(project) {}
        answers.collect { (request, answer) ->
            val analysis = ToolManagerSdkAnalyser.getInstanceIfRegistered(project)?.latestAnalysisResult
            // The tool manager's notice is told only while the SDK status widget's setting is on.
            val toolManager = analysis?.takeIf { statusBarWidgetOn() }?.let { toolManagerNotice(answer, it) }
            val now = noticesOf(answer, analysis?.tmAssignments.orEmpty()) + listOfNotNull(toolManager)
            // Posted off the EDT, a notice waits for any modal dialog to close, and meanwhile reads as dismissed. Posted
            // from it at any modality, it shows at once.
            withContext(Dispatchers.UI + ModalityState.any().asContextElement()) { notices.post(now) }
            answered.value = request
        }
    }

    /** The condition of each module [SdkConditions.covers], by its name. */
    @RequiresReadLock
    private fun conditions(): Map<String, SdkCondition> =
        ModuleManager.getInstance(project).modules
            .filter(SdkConditions::covers)
            .associate { module ->
                ProgressManager.checkCanceled()
                module.name to SdkConditions.of(module)
            }

    /** The homes of every Elixir and Erlang SDK in the table, as [installationKey]s. */
    @RequiresReadLock
    private fun tableHomes(): Set<String> =
        ProjectJdkTable.getInstance().allJdks
            .filter(Sdk::isElixirOrErlangSdk)
            .mapNotNullTo(mutableSetOf()) { sdk -> installationKey(sdk.homePath) }

    override fun dispose() = Unit

    private companion object {
        val DEBOUNCE = 500.milliseconds
    }
}

/** Starts the project's [ProjectSdkConditions]. */
internal class ProjectSdkConditionsStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        project.service<ProjectSdkConditions>()
    }
}
