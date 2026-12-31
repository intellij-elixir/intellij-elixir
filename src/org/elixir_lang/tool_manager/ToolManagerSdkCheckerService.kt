package org.elixir_lang.tool_manager

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.openapi.util.Disposer
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.trust.onTrustChange
import org.elixir_lang.util.ElixirCoroutineService
import org.elixir_lang.util.awaitJpsProjectLoaded
import com.intellij.util.messages.Topic
import java.awt.Component
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

private val LOG = logger<ToolManagerSdkCheckerService>()

/**
 * Project service (registered in the base `plugin.xml`, so available in every IDE including
 * small IDEs like RubyMine) that owns the tool-manager scan lifecycle.
 *
 * Responsibilities:
 * - Waits for the JPS project model to be fully loaded before the first scan.
 * - Triggers a (debounced) scan when [ToolManagerSettings], the project's trust or module roots change, and on [requestScan].
 * - Runs [ToolManagerSdkChecker.resolveVersions] on a background IO thread.
 * - Publishes raw scan results on [SCAN_TOPIC] for downstream consumers (e.g. [ToolManagerSdkAnalyser]).
 * - Runs [configure] for the links and buttons UI consumers create.
 */
@Suppress("LightServiceMigrationCode")
internal class ToolManagerSdkCheckerService(private val project: Project) : Disposable {

    private val scope = project.service<ElixirCoroutineService>().supervisedChildScope(javaClass.simpleName)

    internal val checker = ToolManagerSdkChecker(project)

    // replay = 1 so a request emitted before the collector below subscribes is still delivered:
    // MutableSharedFlow discards tryEmit when it has no subscribers.
    private val scanRequests = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * Disposable container for the currently active [ToolManagerRefreshTrigger] installations.
     *
     * Because it is touched from more than one thread, the dispose+recreate+reassign swap is
     * confined to [triggerLock] (see [swapTriggerLifetime]); the lock guards only the cheap swap,
     * never the trigger installation I/O.  [installRefreshTrigger] registers onto the lifetime
     * reference returned by the swap rather than re-reading the field, so a concurrent reset cannot
     * leave it registering onto an already-replaced container.
     */
    private val triggerLock = Any()

    @Volatile
    private var triggerLifetime: CheckedDisposable = newTriggerLifetime()

    /**
     * Each content root's answer that the trigger on [triggerLifetime] was installed for, once there is one; guarded by
     * [triggerLock].
     */
    private var triggerAnswers: Map<Path, ToolManagerResult?>? = null

    /** The calls of [configure] still running, in order; read and written on the EDT alone. */
    private var configuring = emptyList<Configuring>()

    init {
        val connection = project.messageBus.connect(this)

        // Re-scan when the tool manager choice changes.  Also immediately dispose any active
        // refresh triggers so we stop watching files for a manager no longer chosen.
        connection.subscribe(
            ToolManagerSettings.SETTINGS_CHANGED_TOPIC,
            ToolManagerSettingsListener { rescan("Tool manager settings changed") }
        )

        // Untrusted, the project's triggers go and the scan runs no tool manager; trusted, it scans.
        onTrustChange(project, this) { rescan("Trust changed") }

        // Re-scan when module roots change - new modules may introduce new content roots.
        connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: com.intellij.openapi.roots.ModuleRootEvent) {
                scanRequests.tryEmit(Unit)
            }
        })

        // Wait for JPS project model sync before the initial scan so that module content roots and SDK
        // assignments reflect the on-disk state rather than the workspace-model cache.
        // See [awaitJpsProjectLoaded] for why this uses the deprecated/internal API and the migration tickets.
        scope.launch {
            awaitJpsProjectLoaded(project)
            LOG.debug("JPS model loaded, emitting initial scan request for '${project.name}'")
            scanRequests.tryEmit(Unit)
        }

        // Scan collector - debounced to avoid redundant work during bulk rootsChanged events.
        @OptIn(FlowPreview::class)
        scope.launch {
            var previous: ToolManagerScan? = null
            var watched = emptySet<Path>()
            var blockingWatch: Disposable? = null
            scanRequests
                .debounce(500.milliseconds)
                .collect {
                    LOG.debug("Running tool manager scan for '${project.name}'")
                    val contentRoots: List<Path> = readAction { checker.collectContentRoots() }
                    if (contentRoots.isEmpty()) {
                        LOG.trace("No Elixir content roots found, skipping scan")
                        return@collect
                    }
                    val scan = withContext(Dispatchers.IO) {
                        checker.resolveVersions(contentRoots, previous)
                    }
                    previous = scan
                    LOG.debug("Scan complete for '${project.name}', publishing ${scan.answers.size} result(s)")
                    project.messageBus.syncPublisher(SCAN_TOPIC).scanCompleted(scan)

                    withContext(Dispatchers.IO) {
                        val blocking = blockingFiles(scan)
                        // First, as installing a trigger runs the tool manager for each content root.
                        blockingWatch = watchBlocking(blocking, blockingWatch)
                        // One found by this scan may have changed since it was read, with nothing listening.
                        if (!watched.containsAll(blocking)) requestScan()
                        watched = blocking
                        installRefreshTrigger(contentRoots, scan)
                    }
                }
        }
    }

    /**
     * Installs the [ToolManagerRefreshTrigger] of the project's tool manager, for what [scan] found in [contentRoots].
     *
     * Disposes any previously installed triggers first.  The one installed for the same content roots and answers stays
     * while a failure's answer was kept, since a tool manager that fails can't say which files to watch.  Must be
     * called on a background IO thread (trigger implementations may run CLI commands to discover watched files).
     */
    private fun installRefreshTrigger(contentRoots: List<Path>, scan: ToolManagerScan) {
        if (scan.keptAnswer && synchronized(triggerLock) { triggerAnswers } == scan.chosenAnswers) return

        // Swap is atomic and returns the fresh lifetime; register onto that reference (not the
        // field) so a concurrent settings-change reset cannot redirect our registrations.
        val newLifetime = swapTriggerLifetime()

        val manager = ToolManagerUse.of(project).chosen ?: return
        val trigger = manager.createRefreshTrigger() ?: return
        LOG.debug("Installing refresh trigger for '${manager.name}' in '${project.name}'")
        val triggerDisposable = trigger.install(project, contentRoots, scan.chosenAnswers, newLifetime) {
            LOG.debug("Refresh trigger fired for '${manager.name}', requesting scan of '${project.name}'")
            requestScan()
        }
        // tryRegister returns false (instead of throwing) if the lifetime was disposed by a
        // concurrent settings or trust change; in that case drop the just-installed trigger.
        if (!Disposer.tryRegister(newLifetime, triggerDisposable)) {
            LOG.debug("Trigger lifetime disposed during install for '${manager.name}', disposing trigger")
            Disposer.dispose(triggerDisposable)
            return
        }
        synchronized(triggerLock) { if (triggerLifetime === newLifetime) triggerAnswers = scan.chosenAnswers }
    }

    /**
     * Scans again once one of [files], a scan's [blockingFiles], changes or goes, whether its tool manager is chosen
     * or not, and stops doing so for [old], the last scan's; gives what stops this one's. The refresh trigger can't:
     * there is none before a choice, and a tool manager lists no files to watch while it can't read one.
     */
    private fun watchBlocking(files: Set<Path>, old: Disposable?): Disposable? {
        val watch = if (files.isEmpty()) null else Disposer.newDisposable("ToolManagerSdkCheckerService.blocking")
        if (watch != null) {
            if (Disposer.tryRegister(this, watch)) watchFiles(files, watch, ::requestScan) else Disposer.dispose(watch)
        }
        old?.let(Disposer::dispose)
        return watch
    }

    /** The configs that keep [scan] from its pins ([BlockingConfig]). */
    private fun blockingFiles(scan: ToolManagerScan): Set<Path> =
        scan.answers.values.flatten().filterIsInstance<ToolManagerResult.Error>()
            .mapNotNullTo(mutableSetOf()) { (it.unreadableConfig ?: it.untrustedConfig)?.file }

    /** Stops watching for the tool manager that ran until now, and scans again, after [reason]. */
    private fun rescan(reason: String) {
        LOG.debug("$reason, disposing triggers and scheduling scan for '${project.name}'")
        swapTriggerLifetime()
        requestScan()
    }

    /**
     * Atomically disposes the current trigger lifetime, creates a fresh empty one registered as a
     * child of this service, stores it in [triggerLifetime], and returns it.
     *
     * The lock spans only this cheap swap (never trigger-install I/O), so the EDT settings listener
     * is never blocked on background work.
     */
    private fun swapTriggerLifetime(): CheckedDisposable = synchronized(triggerLock) {
        Disposer.dispose(triggerLifetime)
        triggerAnswers = null
        newTriggerLifetime().also { triggerLifetime = it }
    }

    /** A trigger lifetime that goes when this service does, at the latest: disposed already where the service is. */
    private fun newTriggerLifetime(): CheckedDisposable =
        Disposer.newCheckedDisposable("ToolManagerSdkCheckerService.triggers").also {
            if (!Disposer.tryRegister(this, it)) Disposer.dispose(it)
        }

    /**
     * Requests an immediate (debounced) scan.  Safe to call from any thread.
     */
    fun requestScan() {
        scanRequests.tryEmit(Unit)
    }

    /**
     * Has [manager] trust [config], refused in [folder], says why the link [clicked] can't run if that fails, and scans
     * again; does none of it where the project, no longer trusted or now on another tool manager, doesn't ask [manager]
     * for its pins.
     */
    fun trust(manager: ElixirToolManager, folder: Path, config: UntrustedConfig, clicked: String): Job = scope.launch(Dispatchers.IO) {
        if (manager !in ToolManagerUse.of(project).pinReaders) return@launch
        manager.trust(folder, config.path)?.let { SdkRefusals.report(project, clicked, emptyList(), listOf(it)) }
        requestScan()
    }

    /**
     * Starts giving each of [targets] the Elixir SDK its pins name, in the background, and returns at once. A dialog it
     * needs opens over [acting], where the user clicked. A target a call still running holds, with no SDK picked for it
     * or page cancelled since, is left out, and the rest follow the last of those calls; with none left, that last call's
     * job is returned. What can't be done is told as [clicked]'s, the link's name.
     */
    @RequiresEdt
    fun configure(targets: List<PinsTarget>, acting: Component, clicked: String): Job {
        configuring = configuring.filter { it.job.isActive }
        val last = configuring.lastOrNull()?.job
        val running = clicks()
        val held = ReadAction.computeBlocking<List<ClickedTarget>, Throwable> { running.filter { it.isWanted(running) } }
        val left = ReadAction.computeBlocking<List<ClickedTarget>, Throwable> { targets.map { ClickedTarget(project, it) } }
            .filterNot { held.any(it::sameAs) }
        if (last != null && left.isEmpty()) return last
        val toolName = targets.firstOrNull()?.pins?.displayName ?: "tool manager"
        val job = scope.launch(ModalityState.stateForComponent(acting).asContextElement()) {
            last?.join()
            withBackgroundProgress(project, "Configuring Elixir SDK from $toolName") {
                ConfigureFromPins(project, acting, ::clicks).configure(clicked, toolName, left, held + left)
            }
        }
        configuring += Configuring(job, left)
        return job
    }

    /** A call of [configure]: its [job], and the [targets] it is giving their SDK. */
    private class Configuring(val job: Job, val targets: List<ClickedTarget>)

    /** What the calls of [configure] still running are giving their SDK, in the order of the clicks. */
    @RequiresEdt
    private fun clicks(): List<ClickedTarget> = configuring.flatMap { it.targets }

    override fun dispose() {
        scope.cancel()
        // triggerLifetime is registered as a child of `this`, so Disposer handles it.
    }

    companion object {
        @JvmField
        val SCAN_TOPIC: Topic<ToolManagerScanListener> = Topic.create(
            "ToolManagerSdkCheckerService.scanCompleted",
            ToolManagerScanListener::class.java,
        )

        fun getInstance(project: Project): ToolManagerSdkCheckerService =
            project.getService(ToolManagerSdkCheckerService::class.java)
                ?: error("ToolManagerSdkCheckerService not registered")
    }
}
