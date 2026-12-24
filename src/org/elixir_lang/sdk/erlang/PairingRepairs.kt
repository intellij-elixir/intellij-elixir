package org.elixir_lang.sdk.erlang

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.SdkTableChanges.Kind
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirSdkPathFlow
import org.elixir_lang.sdk.elixir.ElixirSdkPathInputs
import org.elixir_lang.sdk.elixir.ElixirSdkPaths
import org.elixir_lang.sdk.erlang_dependent.ErlangPairing
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.staticIsValidDependency
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.jetbrains.annotations.TestOnly
import java.util.IdentityHashMap

/**
 * Pairs the Elixir SDKs that store an Erlang SDK's old name or home with it once a commit to the table renames or moves
 * it, in the table and in every open model's copies, and sets up their code paths again. Those the plugin names after a
 * moved Erlang SDK take its name for the new home ([ErlangMoveRenames]).
 *
 * It runs after the commit's write action: a model's Apply writes each copy over its SDK in table order in one write
 * action, so a repair made at the Erlang SDK's event would be written over by its Elixir SDKs' stale copies.
 */
@Service
internal class PairingRepairs(private val scope: CoroutineScope) : Disposable {
    /** An Erlang SDK's name and home, as its Elixir SDKs store them. */
    data class Pairing(val name: String, val home: String?) {
        constructor(sdk: Sdk) : this(sdk.name, ErlangPairing.storedHome(sdk.homePath))
    }

    private val lock = Any()

    /** The following of the table, once started. */
    private var following: Disposable? = null

    /** Each followed SDK's name and home as last seen. */
    private val known = IdentityHashMap<Sdk, Pairing>()

    /** The first name and home each SDK had since its last repair, which its Elixir SDKs still store. */
    private val pending = IdentityHashMap<Sdk, Pairing>()

    /** Each open model, with how many holders opened it. */
    private val open = IdentityHashMap<ProjectSdksModel, Int>()

    /**
     * Follows the table, if not already. It must start before the first rename it repairs, as the follower hears no
     * previous name, so it only subscribes and snapshots the in-memory table: it may run inside the table's write
     * action, or on a thread whose first call another waits for.
     */
    fun ensureStarted() {
        synchronized(lock) {
            if (following != null) return
            following = Disposer.newDisposable(this, "PairingRepairs").also {
                SdkTableChanges.follow(it, ::staticIsValidDependency, ::touched)
            }
            ProjectJdkTable.getInstance().allJdks.filter(::staticIsValidDependency).forEach { known[it] = Pairing(it) }
        }
    }

    /** Stops following the table and forgets what it knew, as at load, before any [ensureStarted]. */
    @TestOnly
    fun resetForTests() = synchronized(lock) {
        following?.let(Disposer::dispose)
        following = null
        known.clear()
        pending.clear()
        open.clear()
    }

    /** [model]'s copies are repaired too, until as many [release]s. */
    fun open(model: ProjectSdksModel) {
        ensureStarted()
        synchronized(lock) { open.merge(model, 1, Int::plus) }
    }

    fun release(model: ProjectSdksModel) {
        synchronized(lock) { open.computeIfPresent(model) { _, holders -> (holders - 1).takeIf { it > 0 } } }
    }

    private fun touched(sdk: Sdk, kind: Kind) {
        synchronized(lock) {
            when (kind) {
                Kind.ADDED -> {
                    known[sdk] = Pairing(sdk)
                    return
                }

                Kind.REMOVED -> {
                    known.remove(sdk)
                    return
                }

                Kind.RENAMED, Kind.ROOTS_COMMITTED -> {
                    val now = Pairing(sdk)
                    val was = known.put(sdk, now)
                    if (was == null || was == now) return
                    pending.putIfAbsent(sdk, was)
                }
            }
        }
        schedule()
    }

    /**
     * Queues a pass in the modality of the commit, so that a commit from a modal dialog such as Project Structure is
     * repaired, with that dialog's model, while the dialog is still open. One pass per commit, since a pass queued
     * earlier in another modality may not run until the dialog closes; a pass that finds nothing left writes nothing.
     */
    private fun schedule() {
        val application = ApplicationManager.getApplication()
        repairThen(if (application.isDispatchThread) ModalityState.current() else ModalityState.nonModal())
    }

    /**
     * Repairs what the commits since the last pass left, with the code paths read in the background, and then runs [then]
     * in the EDT event that wrote the repair. Nothing leaves [pending] before that event, so a [flush] meanwhile repairs
     * it instead, and what was read for it is dropped.
     */
    fun repairThen(modality: ModalityState, then: () -> Unit = {}): Job {
        var repair: Repair? = null
        return service<ElixirSdkPathFlow>().emit(
            modality,
            inputs = { pendingRepair().also { repair = it }?.pathInputs() },
            write = { repair?.write() },
            then = {
                repair?.tell()
                then()
            },
        )
    }

    /**
     * Repairs now what the commits since the last pass left, before a reader shows a copy they leave stale. It leaves
     * [pending] only as it is written, so the queued pass still makes a repair whose read ends early.
     */
    @RequiresEdt
    fun flush() {
        val repair = pendingRepair() ?: return
        val paths = repair.pathInputs().map(ElixirSdkPaths::read)
        WriteAction.run<Throwable> {
            repair.write()
            paths.forEach(ElixirSdkPaths::commit)
        }
        repair.tell()
    }

    @RequiresEdt
    private fun pendingRepair(): Repair? {
        val (changed, models) = synchronized(lock) { IdentityHashMap(pending) to open.keys.toList() }
        return if (changed.isEmpty()) null else Repair(changed, models)
    }

    /** What the Erlang SDKs [changed], each with its name and home from before, leave to write in the table and [models]. */
    private inner class Repair(private val changed: Map<Sdk, Pairing>, private val models: List<ProjectSdksModel>) {
        private val table = ProjectJdkTable.getInstance().allJdks.asList()
        private val moves = ErlangMoveRenames.before(changed, table, models)

        /** Each Elixir SDK whose pairing is written, with the Erlang SDK it names. */
        private val pairings = changed.flatMap { (erlangSdk, was) -> stale(erlangSdk, was).map { it to erlangSdk } }
            .distinctBy { (elixirSdk) -> elixirSdk }
        private val rehomed =
            pairings.filter { (elixirSdk, erlangSdk) -> ElixirSdkMutation.rehomes(elixirSdk.elixirAdditionalData, erlangSdk) }

        /** The SDKs in [table] and [models] that store [erlangSdk]'s pairing as it [was]. */
        private fun stale(erlangSdk: Sdk, was: Pairing): List<Sdk> {
            if (table.none { it === erlangSdk }) return emptyList()
            val copies = models.map { model ->
                // Its own copy of the Erlang SDK may still be stale, and would read as another SDK holding the old pairing.
                val own = model.projectSdks[erlangSdk]
                model.projectSdks.values.filter { it !== own }
            }
            return (listOf(table) + copies).flatMap { sdks ->
                sdks.filter { sdk ->
                    sdk.elixirAdditionalData
                        ?.let { ElixirSdkMutation.storesPairingBefore(it, sdks, erlangSdk, was.name, was.home) } == true
                }
            }
        }

        /** Against the table, which holds what was committed: a model's copy of the Erlang SDK may not yet. */
        fun pathInputs() = rehomed.map { (elixirSdk, erlangSdk) -> ElixirSdkPathInputs.of(elixirSdk, erlangSdk) }

        @RequiresWriteLock
        fun write() {
            synchronized(lock) { pending.keys.removeAll(changed.keys) }
            pairings.forEach { (elixirSdk, erlangSdk) -> ElixirSdkMutation.applyDependencySelection(elixirSdk, erlangSdk) }
        }

        @RequiresEdt
        fun tell() {
            // An open editor over a copy holds the roots it last read, which its next Apply would write back.
            for (model in models) {
                val copies = model.projectSdks.values
                rehomed.map { it.first }.filter { sdk -> copies.any { it === sdk } }
                    .forEach { model.multicaster.sdkChanged(it, it.name) }
            }
            ErlangMoveRenames.rename(moves, models, scope, this@PairingRepairs)
        }
    }

    override fun dispose() {}

    companion object {
        fun getInstance(): PairingRepairs = service()
    }
}
