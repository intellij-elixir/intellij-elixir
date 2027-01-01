package org.elixir_lang.sdk

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.annotations.TestOnly
import org.elixir_lang.util.ElixirAppCoroutineService
import org.elixir_lang.sdk.wsl.wslCompat

private val LOG = logger<SdkVersionWatchService>()

/** Keeps [SdkVersionFileWatcher] watching every installation [SdkVersionsStore] holds that [SdkHomeHolds] wants. */
internal object SdkVersionWatchService {
    /**
     * Only homes already read, or read without an answer: watching loads version files into the VFS, which boots a
     * stopped `\\wsl.localhost` distro, and a home that was read had its distro running at some point in this session.
     * A stored home is watched as [SdkHomeHolds.WantedHomes.watches] says; an unanswered one by its canonical path
     * and as configured, a symlink maybe.
     */
    fun homesToWatch(): Set<String> {
        val store = SdkVersionsStore.getInstance()
        val wanted = SdkHomeHolds.getInstance().wantedHomes()

        return wanted.followed(store.homes(), store) +
            wanted.held.flatMap { home -> unanswered[home]?.let { canonical -> listOf(home, canonical) }.orEmpty() }
    }

    /**
     * A home whose version files answered nothing, such as an `OTP_VERSION` read while an install was still writing
     * it, is watched too while it is held, so the write that completes it is read.
     */
    fun watchUnanswered(canonicalHomePath: String, homePath: String) {
        val canonicalKey = installationKey(canonicalHomePath) ?: return
        val key = installationKey(homePath) ?: return
        val changed = synchronized(unanswered) { unanswered.put(key, canonicalKey) != canonicalKey }
        if (changed) requestRewatch()
    }

    /** Canonical home by configured home: a holder names its home as configured, a symlink maybe. */
    private val unanswered = ConcurrentHashMap<String, String>()

    fun install(parentDisposable: Disposable) {
        val scope = service<ElixirAppCoroutineService>().supervisedChildScope("SdkVersionWatchService")
        val disposable = Disposer.newDisposable(parentDisposable, "SdkVersionWatchService installation")
        val installation = Installation(scope, disposable)
        Disposer.register(disposable) {
            scope.cancel()
            // Cleared only while this installation is still the live one: otherwise disposing the first of two installs
            // disables the second, and every later rewatch returns silently.
            if (installed === installation) installed = null
        }
        // The previous installation's subscriptions and watch are held by its own disposable, so it would go on driving
        // rewatch unless torn down here.
        val previous = installed
        installed = installation
        previous?.disposable?.let(Disposer::dispose)

        scope.launch { rewatch() }

        ApplicationManager.getApplication().messageBus.connect(disposable)
            .subscribe(SdkVersionsListener.TOPIC, SdkVersionsListener { _, _ -> requestRewatch() })
        // A paired Erlang SDK is no module's dependency, so its commit fires no `rootsChanged` in the projects using
        // it.
        SdkTableChanges.follow(disposable, Sdk::isElixirOrErlangSdk) { _, _ -> requestReask() }
    }

    /** Asks each open project again which homes it uses. */
    private fun requestReask() = collapsed(Installation::reaskPending) {
        // Each on its own: one disposed meanwhile answers nothing, and the pass goes on.
        for (project in ProjectManager.getInstance().openProjects) SdkVersionsFiller.fillUsedBy(project)
    }

    /** Forgets what a release left unwanted. */
    fun requestSweep() = collapsed(Installation::sweepPending) {
        SdkHomeHolds.getInstance().sweep { held -> synchronized(unanswered) { unanswered.keys.retainAll(held) } }
        requestRewatch()
    }

    /**
     * Drops the homes the store has answered for, as configured, since they were recorded: a read through the canonical
     * path answers that path only.
     */
    private fun pruneUnanswered() {
        if (unanswered.isEmpty()) return
        // Read under the lock, so a home forgotten and then recorded unanswered again meanwhile is not dropped.
        synchronized(unanswered) { unanswered.keys.removeAll(SdkVersionsStore.getInstance().homes()) }
    }

    fun requestRewatch() = collapsed(Installation::rewatchPending) { rewatch() }

    /**
     * Runs [pass] on the installation's scope unless one is already pending: filling a project's homes records one
     * after another. The [pending] flag is cleared before the pass, so a change landing while it runs still schedules
     * the next.
     */
    private fun collapsed(pending: (Installation) -> AtomicBoolean, pass: suspend () -> Unit) {
        val installation = installed ?: return
        if (!pending(installation).compareAndSet(false, true)) return

        installation.scope.launch {
            pending(installation).set(false)
            pass()
        }
    }

    /** @return whether the watch was rebuilt. */
    suspend fun rewatch(): Boolean {
        val installation = installed ?: return false

        return installation.rewatches.withLock {
            pruneUnanswered()
            val homes = homesToWatch()
            // Checked on every rewatch, so a home skipped because its distro was not installed is retried then.
            val unreachable = withContext(Dispatchers.IO) { homes.filterNotTo(HashSet(), wslCompat::isReachable) }
            // A value re-read changes the store without changing its homes, and every rebuild does I/O per home.
            if (homes == installation.lastWatched.get() && unreachable == installation.lastUnreachable) {
                traceForTests { "rewatch skipped: already watching $homes" }
                return@withLock false
            }
            val lifetime = homes.takeIf { it.isNotEmpty() }?.let { Disposer.newDisposable("SdkVersionFileWatcher") }
            // `tryRegister`: the parent may already be disposed, and parenting on a disposed parent throws.
            if (lifetime != null && !Disposer.tryRegister(installation.disposable, lifetime)) {
                Disposer.dispose(lifetime)
                return@withLock false
            }
            val previouslyWatched = installation.watched()
            // Cleared first because `lastUnreachable` is overwritten below: a throw must not leave the two describing
            // different watches.
            installation.lastWatched.set(null)
            installation.lastUnreachable = unreachable
            val reachable = homes - unreachable
            if (lifetime == null) {
                installation.watching.getAndSet(null)?.let(Disposer::dispose)
                installation.watchedPaths = emptySet()
                traceForTests { "rewatch disposed the previous watch; nothing to watch" }
                installation.lastWatched.set(homes)
                return@withLock true
            }

            LOG.debug("Watching the version files of ${homes.size} installation(s)")
            traceForTests { "rewatch building a watch for $homes" }
            // The previous watch stays subscribed until this one is: a version file changed through the VFS in between
            // is published once, and a refresh afterwards finds nothing changed.
            val watched = try {
                withContext(Dispatchers.IO) {
                    beforeWatchRebuiltForTests?.invoke()
                    // Only the reachable homes, so what is recorded as unreachable is what this watch left out.
                    SdkVersionFileWatcher.watch(reachable, lifetime) { homePath ->
                        traceForTests { "a version file or symlink of $homePath changed" }
                        installation.scope.launch {
                            val changed = fillUnderEachSpelling(homePath, clearWhenUnreadable = true)
                            traceForTests {
                                val otp = SdkVersionsStore.getInstance().otpVersion(homePath)
                                "re-read $homePath: changed $changed, OTP $otp"
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                Disposer.dispose(lifetime)
                throw e
            }
            installation.watching.getAndSet(lifetime)?.let(Disposer::dispose)
            installation.watchedPaths = watched
            traceForTests { "rewatch built: ${watched.size} path(s) watched, and disposed the previous watch" }
            // A write that completed a version file before this watch loaded it fires no event, so a home it has just
            // started watching is read once while it is unread. It looks for a completed write, not a removal, so a
            // read that finds nothing keeps what is stored. Asked again: a sweep since the watch was chosen may have
            // forgotten a home, which then reads as unread, and reading it would record it again.
            val stillWanted = homesToWatch()
            reachable
                .filter { it !in previouslyWatched && it in stillWanted }
                .filterNot { SdkVersionsFiller.isRead(it, touches = false) }
                .forEach { installation.scope.launch { fillUnderEachSpelling(it, clearWhenUnreadable = false) } }
            // Only after `watch` returns: it throws for a distro that stopped answering, and a recorded set is skipped.
            installation.lastWatched.set(homes)
            true
        }
    }

    /**
     * Reads [home] under each other spelling it is stored or waited on by: a reader asks the store with the spelling it
     * holds, and a held spelling wants [home] through it only once it is stored.
     */
    private suspend fun fillUnderEachSpelling(home: String, clearWhenUnreadable: Boolean): Boolean {
        val store = SdkVersionsStore.getInstance()
        val canonicalKey = installationKey(home)
        val stored = store.homes().filterTo(HashSet()) { it != canonicalKey && store.canonicalHome(it) == canonicalKey }
        val spellings = stored + unanswered.filterValues { it == canonicalKey }.keys
        if (spellings.isEmpty()) return SdkVersionsFiller.fill(home, clearWhenUnreadable)

        return SdkVersionsFiller.fillSpellings(home, spellings, clearWhenUnreadable)
    }

    @Volatile
    private var installed: Installation? = null

    /** Runs as a rebuild starts, for a test that changes a version file while the watch is being replaced. */
    @Volatile
    @set:TestOnly
    var beforeWatchRebuiltForTests: (() -> Unit)? = null

    /**
     * Whether the fills and rewatches the live installation launched have finished, for a test that must see the store
     * settled. A replaced installation's fills are not counted, nor fills started outside the installation's scope.
     */
    @TestOnly
    fun isIdleForTests(): Boolean = installed?.scope?.coroutineContext?.job?.children?.none() ?: true

    /** The homes the last rebuild watched. */
    @TestOnly
    fun watchedForTests(): Set<String> = installed?.watched().orEmpty()

    /** The paths the last rebuild asked the platform to watch. */
    @TestOnly
    fun watchedPathsForTests(): Set<String> = installed?.watchedPaths.orEmpty()

    /** Stops watching what [SdkVersionsStore.clearForTests] emptied, which it does without telling anyone. */
    @TestOnly
    fun stopWatchingForTests() {
        unanswered.clear()
        trace.clear()
        val installation = installed ?: return
        installation.watching.getAndSet(null)?.let(Disposer::dispose)
        installation.lastWatched.set(emptySet())
        installation.watchedPaths = emptySet()
    }

    /** Where the watch stands, for a test that timed out waiting on it. */
    @TestOnly
    fun describeForTests(): String {
        val installation = installed ?: return "not installed"
        val store = SdkVersionsStore.getInstance()

        return "installed, scope active: ${installation.scope.isActive}; watching: ${installation.lastWatched.get()}; " +
            "rewatch pending: ${installation.rewatchPending.get()}, running: ${installation.rewatches.isLocked}; " +
            "store: ${store.homes().associateWith { "${store.elixirVersions(it)}, OTP ${store.otpVersion(it)}" }}; unanswered: ${unanswered.values}; " +
            "recent: ${trace.joinToString(" | ")}"
    }

    // Exists only to track down flaky SDK-watch tests, which see a changed version file go unread; remove it if those
    // flakes have not shown up in a while.
    private val trace = ConcurrentLinkedDeque<String>()

    /** [event] is only built in unit-test mode, and a null one records nothing. */
    internal fun traceForTests(event: () -> String?) {
        if (!ApplicationManager.getApplication().isUnitTestMode) return
        trace.addLast("${LocalTime.now()} ${event() ?: return}")
        while (trace.size > TRACE_LIMIT) trace.pollFirst()
    }

    private const val TRACE_LIMIT = 40

    /**
     * [rewatches] serialises rewatches: interleaved, the one that read the older homes could finish last and install
     * them over the newer set, leaving a home unwatched.
     */
    private class Installation(val scope: CoroutineScope, val disposable: Disposable) {
        val watching = AtomicReference<Disposable?>()
        val lastWatched = AtomicReference<Set<String>?>()
        val rewatches = Mutex()
        val rewatchPending = AtomicBoolean(false)
        val sweepPending = AtomicBoolean(false)
        val reaskPending = AtomicBoolean(false)

        /** The homes the last rebuild skipped as unreachable, guarded by [rewatches]. */
        var lastUnreachable: Set<String> = emptySet()

        /** What [watchedPathsForTests] answers. */
        @Volatile
        var watchedPaths: Set<String> = emptySet()

        /** The homes the last rebuild watched: those it was given, less the unreachable ones it left out. */
        fun watched(): Set<String> = lastWatched.get().orEmpty() - lastUnreachable
    }
}
