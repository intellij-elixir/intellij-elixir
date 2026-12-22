package org.elixir_lang.mix
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.coroutineToIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.mix.sync.HeldUntilPublished
import org.elixir_lang.mix.sync.MixEventClassifier
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.package_manager.DepsStatusResult
import org.elixir_lang.package_manager.virtualFile
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.elixir.findElixirSdkForRoot
import org.elixir_lang.sdk.erlang_dependent.ElixirSdkSnapshot
import org.elixir_lang.sdk.isElixirOrErlangSdk
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.takeIfValidRoot
import org.elixir_lang.trust.ProjectProcesses
import org.elixir_lang.trust.onTrustChange
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

/**
 * Overall verdict returned by [DepsCheckerService.checkDepsStatus].
 *
 * `internal` so that tests can assert directly on the type and its fields without reflection.
 */
internal sealed interface DepsCheckResult {
    data object NoSupported : DepsCheckResult
    data class NonOk(val root: VirtualFile) : DepsCheckResult
    data object AllOk : DepsCheckResult
    data class Error(val rootName: String, val message: String) : DepsCheckResult
    /** The project is untrusted, so no root was queried. */
    data object Untrusted : DepsCheckResult
}

internal fun mixDepsCheckOn(): Boolean = ElixirExperimentalSettings.instance.state.enableMixDepsCheck

@Service(Service.Level.PROJECT)
class DepsCheckerService(private val project: Project, private val cs: CoroutineScope) {
    private val checkMutex = Mutex()
    /** Roots whose deps files changed during the current debounce window. */
    private val pendingRoots: AtomicReference<Set<VirtualFile>> = AtomicReference(emptySet())
    /** The paths the listener heard before the SDK conditions scan first published what it reads them against. */
    private val held = HeldUntilPublished<String>()
    /** If set, an empty pending set uses cached-only recompute (plus uncached roots) instead of full re-query. */
    private val useCachedOnlyWhenNoPending = AtomicBoolean()
    private val lastSnapshotByRootUrlRef: AtomicReference<Map<String, ElixirSdkSnapshot?>> = AtomicReference(emptyMap())
    /**
     * Last-known status for each top-level Mix root (keyed by root URL).
     * Mutated only inside [checkMutex]; no additional synchronisation needed.
     */
    private val rootStatusCache = HashMap<String, CachedRootStatus>()
    /**
     * `debounce` holds its pending value out of reach, so [resetState] bumps this and the
     * collector drops a value requested before the bump.
     */
    private val checkGeneration = AtomicLong()
    private val checkFlow = MutableSharedFlow<DebouncedCheck>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private data class DebouncedCheck(val reason: String, val generation: Long)

    // ── Internal accessors (test seam) ────────────────────────────────────────

    /** Snapshot of the URLs currently in the pending-roots set. */
    internal val pendingRootUrls: Set<String>
        get() = pendingRoots.get().mapTo(HashSet()) { it.url }

    /** Atomically replaces the pending-roots set. */
    internal fun setPendingRoots(roots: Set<VirtualFile>) {
        pendingRoots.set(roots)
    }

    /** The "use cached-only when no pending roots" scheduling flag. */
    internal var cachedOnlyMode: Boolean
        get() = useCachedOnlyWhenNoPending.get()
        set(v) { useCachedOnlyWhenNoPending.set(v) }

    internal var lastSnapshotByRootUrl: Map<String, ElixirSdkSnapshot?>
        get() = lastSnapshotByRootUrlRef.get()
        set(v) { lastSnapshotByRootUrlRef.set(v) }

    /** Snapshot of root URLs currently in the status cache. */
    internal val statusCacheKeys: Set<String>
        get() = rootStatusCache.keys.toSet()

    /** Returns the cached status for [url], or `null` if the root has no cached entry. */
    internal fun cachedStatusForUrl(url: String): CachedRootStatus? = rootStatusCache[url]

    /**
     * Resets all mutable scheduling state, and discards a debounced check that is still waiting
     * out its delay without running it.
     *
     * Intended for test `setUp`/`tearDown` only.  **Not** mutex-protected - only safe when no
     * concurrent check is running (which is always the case in test tear-down).
     */
    internal fun resetState() {
        checkGeneration.incrementAndGet()
        pendingRoots.set(emptySet())
        useCachedOnlyWhenNoPending.set(false)
        lastSnapshotByRootUrl = emptyMap()
        rootStatusCache.clear()
    }

    // ── Init: listeners + debounce loop ───────────────────────────────────────

    init {
        val connection = project.messageBus.connect(cs)

        connection.subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    if (!mixDepsCheckOn() || project.isDisposed) return
                    val paths = events.map { FileUtil.toSystemIndependentName(it.path) }
                    // Before the first scan, the paths wait for it: the listener runs under the write lock, where reading
                    // each project's `mix.exs` for its folders would hold up every write.
                    val checked = project.serviceIfCreated<ProjectSdkConditions>()?.depsChecked
                    if (checked != null) {
                        heard(checked, paths)
                    } else if (!paths.all(held::hold)) {
                        project.serviceIfCreated<ProjectSdkConditions>()?.depsChecked?.let { heard(it, paths) }
                    }
                }
            }
        )

        connection.subscribe(ProjectJdkTable.JDK_TABLE_TOPIC, object : ProjectJdkTable.Listener {
            override fun jdkAdded(jdk: Sdk) {
                if (jdk.isElixirOrErlangSdk()) {
                    scheduleTopologyAwareCheck("sdk added")
                }
            }

            override fun jdkRemoved(jdk: Sdk) {
                if (jdk.isElixirOrErlangSdk()) {
                    scheduleTopologyAwareCheck("sdk removed")
                }
            }

            override fun jdkNameChanged(jdk: Sdk, previousName: String) {
                if (jdk.isElixirOrErlangSdk()) {
                    scheduleTopologyAwareCheck("sdk renamed")
                }
            }
        })

        connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) {
                scheduleTopologyAwareCheck("module roots changed")
            }
        })

        // Untrusted, every check answers `Untrusted` and queries nothing, so trusting checks every root.
        onTrustChange(project, cs) { trusted ->
            if (trusted) checkAllRoots("trusted")
        }

        @OptIn(FlowPreview::class)
        cs.launch {
            checkFlow
                .debounce(DEPS_CHECK_DEBOUNCE_MS.milliseconds)
                .collect { (reason, generation) ->
                    if (generation != checkGeneration.get()) return@collect
                    supervisorScope {
                        val checkAttempt = async { runCheck(reason) }

                        try {
                            checkAttempt.await()
                        } catch (
                            @Suppress("IncorrectCancellationExceptionHandling")
                            _: CancellationException
                        ) {
                            currentCoroutineContext().ensureActive()
                            LOG.debug("DepsCheckerService: check cancelled, will retry on next trigger")
                        } catch (e: Throwable) {
                            LOG.error("DepsCheckerService: check failed, will retry on next trigger", e)
                        }
                    }
                }
        }
    }

    fun scheduleInitialCheck() {
        launchCheck("startup")
    }

    /** Checks every root at once, whatever was pending or cached. */
    internal fun checkAllRoots(reason: String): Job = launchCheck(reason, full = true)

    // skips the debounce to run the check immediately, i.e. the user requested the check, so don't wait.
    fun scheduleCheckNow(reason: String) {
        launchCheck(reason)
    }

    private fun launchCheck(reason: String, full: Boolean = false): Job = cs.launch { runCheck(reason, full) }

    /** Asks for a check of the deps projects of [checked] that [paths], system-independent, change. */
    private fun heard(checked: List<MixEventClassifier.DepsChecked>, paths: List<String>) {
        val touched = MixEventClassifier.touched(checked, paths)
        if (touched.isNotEmpty()) {
            pendingRoots.getAndUpdate { it + touched }
            requestDebouncedCheck("deps change")
        } else if (paths.any { it.endsWith("/$MIX_EXS") }) {
            // An umbrella's `mix.exs`, one inside another's included, can change which apps it has, and so
            // which projects are deps projects, without being one of theirs. The debounce lets the edit reach
            // its PSI before the check reads which projects there are.
            requestDebouncedCheck("deps change", cachedOnlyWhenNoPending = true)
        }
    }

    /**
     * Reads the paths heard before the first scan against [now], what a scan published, and checks again each deps
     * project whose folders moved since [previous]: a change heard in between was read against the old ones.
     */
    internal fun published(now: List<MixEventClassifier.DepsChecked>, previous: List<MixEventClassifier.DepsChecked>?) {
        val heldPaths = held.take()
        if (!mixDepsCheckOn()) return
        heldPaths?.let { heard(now, it) }
        if (previous == null) return
        val previousFolders = previous.mapTo(HashSet(), ::foldersOf)
        val moved = now.filterNot { foldersOf(it) in previousFolders }.map { it.depsProject }
        if (moved.isNotEmpty()) {
            pendingRoots.getAndUpdate { it + moved }
            requestDebouncedCheck("deps change")
        }
    }

    /** [checked] with its deps path's [Umbrellas.folderKey], equal for every spelling of the folders it reads. */
    private fun foldersOf(checked: MixEventClassifier.DepsChecked) = checked.copy(depsPath = checked.depsPath?.let(Umbrellas::folderKey))

    private fun requestDebouncedCheck(reason: String, cachedOnlyWhenNoPending: Boolean = false) {
        if (cachedOnlyWhenNoPending) {
            useCachedOnlyWhenNoPending.set(true)
        }
        checkFlow.tryEmit(DebouncedCheck(reason, checkGeneration.get()))
    }

    /**
     * Finds roots affected by SDK/root topology changes and schedules a targeted re-check.
     *
     * Uses [DepsCheckPlanner.computeSdkDelta] to diff the current SDK assignment against the
     * last-known snapshot, adding only the changed roots to [pendingRoots].
     */
    private fun scheduleTopologyAwareCheck(reason: String) {
        if (!mixDepsCheckOn()) return
        cs.launch(Dispatchers.Default) {
            if (project.isDisposed) return@launch

            SdkVersionsFiller.fillUsedBy(project)
            val (changedRoots, removedRootExists) = readAction {
                val sdkRootByTopLevelRoot = MixEventClassifier.sdkRootByDepsProject(project)
                val allTopLevelRoots = sdkRootByTopLevelRoot.keys.toList()
                val currentSnapshotByRootUrl = LinkedHashMap<String, ElixirSdkSnapshot?>(allTopLevelRoots.size)
                for ((root, sdkRoot) in sdkRootByTopLevelRoot) {
                    currentSnapshotByRootUrl[root.url] = snapshotOf(sdkRoot)
                }
                val delta = DepsCheckPlanner.computeSdkDelta(
                    allTopLevelRoots.map { it.url },
                    currentSnapshotByRootUrl,
                    lastSnapshotByRootUrl,
                )
                val changedRoots = allTopLevelRoots.filter { it.url in delta.changedRootUrls }
                Pair(changedRoots, delta.removedRootExists)
            }

            if (changedRoots.isNotEmpty()) {
                pendingRoots.getAndUpdate { it + changedRoots }
            }
            if (changedRoots.isNotEmpty() || removedRootExists) {
                requestDebouncedCheck(reason, cachedOnlyWhenNoPending = true)
            }
        }
    }

    /**
     * Evaluates settings, runs [checkDepsStatus], and dispatches the appropriate [Notifier]
     * call on the EDT.
     *
     * `internal` so tests can call it directly to assert notification side-effects without
     * going through the debounced flow.
     */
    internal suspend fun runCheck(reason: String, full: Boolean = false) {
        if (!mixDepsCheckOn()) {
            LOG.debug("DepsCheckerService: Mix deps check disabled in settings")
            return
        }

        val result = checkDepsStatus(reason, full) ?: return

        withContext(Dispatchers.UI) {
            // The setting may have gone off while the check ran.
            if (project.isDisposed || !mixDepsCheckOn()) return@withContext
            when (result) {
                is DepsCheckResult.Error -> Notifier.mixDepsCheckFailed(project, result.rootName, result.message)
                is DepsCheckResult.NonOk -> Notifier.mixDepsOutdated(project, result.root)
                DepsCheckResult.AllOk -> Notifier.clearMixDepsOutdated(project)
                DepsCheckResult.NoSupported, DepsCheckResult.Untrusted -> Unit
            }
        }
    }

    /**
     * Runs the deps status check under [checkMutex], returning the result for notification.
     * Returns `null` if the project is disposed (caller should bail out).
     *
     * Only the roots in [pendingRoots] (plus any root not yet in [rootStatusCache]) are
     * actually re-queried via [depsStatusResult]; all other roots reuse their cached status.
     * This keeps event-triggered checks O(|changed roots|) rather than O(|all roots|).
     * A [full] check discards what was pending and re-queries every root.
     *
     * Root selection is delegated to [DepsCheckPlanner.selectRootsToCheck].
     *
     * `internal` so tests can await the verdict directly without going through the debounced
     * flow or using reflection.
     */
    internal suspend fun checkDepsStatus(reason: String, full: Boolean = false): DepsCheckResult? = checkMutex.withLock {
        if (project.isDisposed) return@withLock null
        if (!ProjectProcesses.mayStart(project)) return@withLock DepsCheckResult.Untrusted

        val pendingSet = pendingRoots.getAndSet(emptySet()).takeUnless { full }.orEmpty()
        val cachedOnlyWhenNoPending = useCachedOnlyWhenNoPending.getAndSet(false) && !full
        val sdkRootByTopLevelRoot = readAction { MixEventClassifier.sdkRootByDepsProject(project) }
        val allTopLevelRoots = sdkRootByTopLevelRoot.keys.toList()

        // Evict cache entries for roots that no longer exist in the project.
        val currentRootUrls = allTopLevelRoots.mapTo(HashSet()) { it.url }
        rootStatusCache.keys.retainAll(currentRootUrls)

        // Determine which roots to actually call depsStatus on.
        val rootUrlsToCheck = DepsCheckPlanner.selectRootsToCheck(
            allTopLevelRoots.map { it.url },
            pendingSet.mapTo(HashSet()) { it.url },
            cachedOnlyWhenNoPending,
            rootStatusCache.keys.toHashSet(),
        )
        val rootByUrl = allTopLevelRoots.associateBy { it.url }
        val rootsToCheck = rootUrlsToCheck.mapNotNull { rootByUrl[it] }

        LOG.debug(
            "DepsCheckerService: Checking Mix deps ($reason) for " +
                "${rootsToCheck.size}/${allTopLevelRoots.size} root(s)"
        )

        val nextSnapshotByRootUrl = lastSnapshotByRootUrl.toMutableMap()
        nextSnapshotByRootUrl.keys.retainAll(currentRootUrls)

        // Re-check and cache only the selected roots.
        for (root in rootsToCheck) {
            val sdkRoot = sdkRootByTopLevelRoot.getValue(root)
            readAction { sdkRoot.takeIfValidRoot()?.let { findElixirSdkForRoot(project, it) }?.homePath }
                ?.let { SdkVersionsFiller.fillIfUnread(it) }
            val snapshot = readAction { sdkRoot.takeIfValidRoot()?.let(::snapshotOf) }
            nextSnapshotByRootUrl[root.url] = snapshot
            rootStatusCache[root.url] = when (
                // `coroutineToIndicator`, so the blocking wait on `mix deps` ends when this coroutine is cancelled.
                val statusResult = withContext(Dispatchers.IO) {
                    coroutineToIndicator { depsStatusResult(project, root, snapshot) }
                }
            ) {
                is DepsStatusResult.Available ->
                    if (statusResult.status.hasNonOk) CachedRootStatus.NonOk else CachedRootStatus.Ok
                is DepsStatusResult.Error -> CachedRootStatus.Error(statusResult.message)
                DepsStatusResult.Unsupported -> CachedRootStatus.Unsupported
            }
        }
        lastSnapshotByRootUrl = nextSnapshotByRootUrl

        // Derive the overall verdict from the full (now-updated) cache.
        var sawSupported = false
        var firstNonOkRoot: VirtualFile? = null
        for (root in allTopLevelRoots) {
            when (val entry = rootStatusCache[root.url] ?: CachedRootStatus.Unsupported) {
                CachedRootStatus.Ok -> sawSupported = true
                CachedRootStatus.NonOk -> {
                    sawSupported = true
                    if (firstNonOkRoot == null) firstNonOkRoot = root
                }
                is CachedRootStatus.Error ->
                    return@withLock DepsCheckResult.Error(root.name, entry.message)
                CachedRootStatus.Unsupported -> Unit
            }
        }

        when {
            !sawSupported -> DepsCheckResult.NoSupported
            firstNonOkRoot != null -> DepsCheckResult.NonOk(firstNonOkRoot)
            else -> DepsCheckResult.AllOk
        }
    }

    @RequiresReadLock
    private fun snapshotOf(root: VirtualFile): ElixirSdkSnapshot? = findElixirSdkForRoot(project, root)?.let(ElixirSdkSnapshot::of)

    private fun depsStatusResult(project: Project, projectRoot: VirtualFile, snapshot: ElixirSdkSnapshot?): DepsStatusResult {
        val packageManagerVirtualFile = virtualFile(projectRoot)
            ?: return DepsStatusResult.Unsupported
        val (packageManager, packageVirtualFile) = packageManagerVirtualFile
        return packageManager.depsStatus(project, packageVirtualFile, snapshot)
    }

    companion object {
        private const val DEPS_CHECK_DEBOUNCE_MS: Long = 1500
        private val LOG = logger<DepsCheckerService>()
    }
}
