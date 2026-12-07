package org.elixir_lang.sdk

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import org.elixir_lang.util.ElixirProjectDisposable
import org.jetbrains.annotations.TestOnly
import java.util.IdentityHashMap

/**
 * Which Elixir and Erlang homes are wanted: those an open or opening project uses, and those a settings surface reads
 * while it is open. Only a wanted home is watched, and a sweep after each release forgets every stored installation
 * nothing wants. A home read while nothing holds it, as the platform's `SdkType` hooks read one, is recorded but never
 * watched.
 *
 * Nothing under [lock] waits on the read or write lock, the EDT or I/O, so a hold can be taken inside a read action and
 * released inside a write action.
 */
@Service(Service.Level.APP)
internal class SdkHomeHolds {
    private val lock = Any()

    /** Guarded by [lock]. */
    private val holds = IdentityHashMap<Disposable, Hold>()

    /**
     * Canonical homes a fill touched while nothing held them, since the last sweep, guarded by [lock]: the sweep spares
     * them, so the store read that follows such a fill finds what it recorded.
     */
    private val touchedUnheld = HashSet<String>()

    /**
     * Held homes whose stored versions may not be their files', so they are read again: those taken up while stored,
     * which nothing watched until then, and those a read left unanswered, which kept the old versions. An installation
     * is kept by its canonical path, and another spelling of one by its own, which may lead elsewhere now. Guarded by
     * [lock].
     */
    private val stale = HashSet<String>()

    /**
     * Holds [homePaths] until [holder] is disposed, with what it already holds. Holds nothing once [holder] is
     * disposed.
     */
    fun hold(holder: Disposable, homePaths: Collection<String>) {
        // A settings page opened from the welcome screen holds homes before any project starts the watch.
        service<SdkVersionWatchLifetime>()
        take(holder, homePaths, replace = false)
    }

    /** Holds exactly [homePaths] for [project] until it is disposed. */
    fun holdOnly(project: Project, homePaths: Collection<String>) =
        take(ElixirProjectDisposable.getInstance(project), homePaths, replace = true)

    private fun take(holder: Disposable, homePaths: Collection<String>, replace: Boolean) {
        val keys = homePaths.mapNotNullTo(HashSet(), ::installationKey)
        val hold = synchronized(lock) { holds[holder] } ?: register(holder) ?: return
        synchronized(lock) {
            if (holds[holder] !== hold) return
            val unchanged = if (replace) hold.homes == keys else hold.homes.containsAll(keys)
            if (unchanged) return
            val wantedBefore = wantedHomes()
            if (replace) hold.homes.retainAll(keys)
            hold.homes.addAll(keys)
            val wantedNow = wantedHomes()
            val store = SdkVersionsStore.getInstance()
            val homes = store.homes()
            val followedBefore = wantedBefore.followed(homes, store)
            val followedNow = wantedNow.followed(homes, store)
            // A spelling held again is taken up whether or not its old install stayed wanted through another spelling.
            stale += followedNow - followedBefore
            // Requested under the lock, so whoever sees the new holds sees the work they need already requested.
            if (followedNow != followedBefore || !wantedBefore.installations.containsAll(wantedNow.installations)) {
                SdkVersionWatchService.requestRewatch()
            }
            if (!wantedNow.installations.containsAll(wantedBefore.installations)) {
                SdkVersionWatchService.requestSweep()
            }
        }
    }

    /** `tryRegister` outside [lock]: the [Disposer] may be running a release, which takes it. */
    private fun register(holder: Disposable): Hold? {
        val hold = Hold(holder)
        synchronized(lock) { holds.putIfAbsent(holder, hold)?.let { return it } }
        if (Disposer.tryRegister(holder, hold)) return hold

        release(hold)
        return null
    }

    private fun release(hold: Hold) {
        synchronized(lock) {
            if (!holds.remove(hold.holder, hold)) return
            if (hold.homes.isNotEmpty()) SdkVersionWatchService.requestSweep()
        }
    }

    /** The held homes as configured, by installation key, and the installations they want, taken in one step. */
    class WantedHomes(val held: Set<String>, val installations: Set<String>) {
        /**
         * Whether the watch follows the stored [home]: a wanted installation by its canonical path, and each spelling
         * held. A spelling nothing holds, such as a symlink, may lead elsewhere later.
         */
        fun watches(home: String, store: SdkVersionsStore): Boolean =
            home in held || home == store.canonicalHome(home) && home in installations

        /** Those of the stored [homes] the watch follows. */
        fun followed(homes: Collection<String>, store: SdkVersionsStore): Set<String> =
            homes.filterTo(HashSet()) { watches(it, store) }
    }

    fun wantedHomes(): WantedHomes = synchronized(lock) {
        val held = holds.values.flatMapTo(HashSet()) { it.homes }
        WantedHomes(held, held.mapNotNullTo(HashSet(), SdkVersionsStore.getInstance()::canonicalHome))
    }

    /**
     * Runs [record], which writes what a fill of [homePath] read to the store, in one step with marking the home
     * touched when nothing holds it, so no sweep lands between the two. A held home a read leaves not [current] is
     * stale, under its canonical path and [homePath], until a current read: a blank read keeps the old versions, which
     * are no reading of the files.
     */
    fun <T> recording(canonicalHomePath: String, homePath: String, current: Boolean, record: () -> T): T =
        synchronized(lock) {
            record().also {
                SdkVersionsStore.getInstance().canonicalHome(canonicalHomePath)?.let { canonical ->
                    if (markIfUnheld(canonical, homePath)) {
                        val keys = setOfNotNull(canonical, installationKey(homePath))
                        if (current) stale -= keys else stale += keys
                    }
                }
            }
        }

    /**
     * Whether [homePath] is read and need not be read again. A fill that skips it as read [touches] it in the same
     * step, as [recording] does; a caller that only asks, reading nothing, does not.
     */
    fun isRead(homePath: String, touches: Boolean, read: () -> Boolean): Boolean = synchronized(lock) {
        val canonical = SdkVersionsStore.getInstance().canonicalHome(homePath)
        val isRead = canonical !in stale && installationKey(homePath) !in stale && read()
        if (isRead && touches) canonical?.let { markIfUnheld(it, homePath) }
        isRead
    }

    /** Marks [canonical] touched when nothing holds it. Guarded by [lock]. @return whether something holds it. */
    private fun markIfUnheld(canonical: String, homePath: String): Boolean {
        val wanted = wantedHomes()
        val isHeld = installationKey(homePath) in wanted.held || canonical in wanted.installations
        if (!isHeld) touchedUnheld += canonical
        return isHeld
    }

    /**
     * Forgets every stored installation nothing wants, except those an unheld fill touched since the last sweep, and
     * hands [retainUnanswered] the wanted homes as configured.
     */
    fun sweep(retainUnanswered: (held: Set<String>) -> Unit) {
        val store = SdkVersionsStore.getInstance()
        synchronized(lock) {
            val wanted = wantedHomes()
            for (home in store.homes()) {
                val canonical = store.canonicalHome(home) ?: continue
                if (canonical !in wanted.installations && canonical !in touchedUnheld) {
                    store.forgetInstallation(canonical, home)
                }
            }
            touchedUnheld.clear()
            retainUnanswered(wanted.held)
            // What the watch follows, including an installation a held spelling waits on unanswered.
            if (stale.isNotEmpty()) stale.retainAll(SdkVersionWatchService.homesToWatch())
        }
    }

    /** Drops what every holder holds, keeping each registered: the light test project outlives the store it held. */
    @TestOnly
    fun clearForTests() = synchronized(lock) {
        holds.values.forEach { it.homes.clear() }
        touchedUnheld.clear()
        stale.clear()
    }

    /** One holder's homes, as installation keys, guarded by [lock]; released with the holder. */
    private inner class Hold(val holder: Disposable) : Disposable {
        val homes = HashSet<String>()

        override fun dispose() = release(this)
    }

    companion object {
        fun getInstance(): SdkHomeHolds = service()
    }
}
