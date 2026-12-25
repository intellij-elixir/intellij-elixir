package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.concurrency.annotations.RequiresWriteLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.sdk.SdkEbinPaths
import org.elixir_lang.sdk.Type.documentationRootType
import org.elixir_lang.sdk.Type.readCodeRoots
import org.elixir_lang.sdk.Type.setCodeRoots
import org.elixir_lang.sdk.erlang.keepRootEdits
import org.elixir_lang.sdk.erlang.rootsOf
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.ERLANG_SDK_KEY
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.util.ReadActions
import org.elixir_lang.util.WriteActions
import org.elixir_lang.util.runWithEdtGuard
import org.jetbrains.annotations.TestOnly
import java.util.IdentityHashMap

object ElixirSdkPathConfigurator {
    /** Sets up [sdk]'s paths before it returns. */
    fun configure(sdk: Sdk, sdkModel: SdkModel? = null) {
        val inputs = { ElixirSdkPathInputs.of(sdk, sdkModel = sdkModel) }
        do {
            val readFrom = ReadActions.compute(inputs)
            val paths = ElixirSdkPaths.readNow(listOf(readFrom))
            var unchanged = false
            // Off the EDT, its Erlang SDK can move while the disk is read.
            WriteActions.runWriteAction {
                unchanged = inputs() == readFrom
                if (unchanged) paths.forEach(ElixirSdkPaths::commit)
            }
        } while (!unchanged)
    }

    /**
     * Sets up again, in the background, the code paths of those of [elixirSdks] still in the table: an Elixir SDK's code
     * paths include its Erlang SDK's.
     */
    fun followErlangHome(elixirSdks: Collection<Sdk>) {
        if (elixirSdks.isEmpty()) return
        service<ElixirSdkPathFlow>().emit(
            ModalityState.nonModal(),
            inputs = {
                val table = ProjectJdkTable.getInstance().allJdks
                elixirSdks.filter { sdk -> table.any { it === sdk } }.map { ElixirSdkPathInputs.of(it) }.ifEmpty { null }
            },
        )
    }

    /** Each `lib` beside an `ebin` under [homePath], as an Elixir SDK's SOURCES roots. */
    internal fun sourceRoots(homePath: String): List<VirtualFile> = buildList {
        SdkEbinPaths.eachEbinPath(homePath) { ebinPath ->
            val lib = ebinPath.resolveSibling("lib").toFile()
            if (lib.exists()) VfsUtil.findFileByIoFile(lib, true)?.let(::add)
        }
    }
}

/** Sets up Elixir SDKs' paths in the background, for callers that don't wait for them. */
@Service
internal class ElixirSdkPathFlow(private val scope: CoroutineScope) {
    val savedMeanwhile = RootsSavedMeanwhile()

    /**
     * Reads the paths for [inputs] with no lock, then commits them in one write action, after [write], and runs [then] in
     * the same EDT event. [inputs] is asked again before the commit, and paths read from others are read again; `null` is
     * nothing left to set up, which runs only [then]. [inputs] and [then] run on the EDT, all of it in [modality].
     */
    fun emit(
        modality: ModalityState,
        inputs: () -> List<ElixirSdkPathInputs>?,
        write: () -> Unit = {},
        then: () -> Unit = {},
    ): Job {
        savedMeanwhile.begin()
        return scope.launch(Dispatchers.IO + modality.asContextElement()) {
            do {
                val done = setUp(inputs, write, then)
            } while (!done)
        }.also { it.invokeOnCompletion { savedMeanwhile.end() } }
    }

    /** Whether it is done, rather than its inputs changed while the disk was read. */
    private suspend fun setUp(inputs: () -> List<ElixirSdkPathInputs>?, write: () -> Unit, then: () -> Unit): Boolean {
        // On the EDT, where an open SDK model's copies change with no lock.
        val readFrom = withContext(Dispatchers.EDT) {
            inputs().also { read ->
                read?.forEach { savedMeanwhile.follow(it.sdk) }
                if (read == null) then()
            }
        } ?: return true
        val paths = readFrom.map(ElixirSdkPaths::read)

        return withContext(Dispatchers.EDT) {
            (inputs() == readFrom).also { unchanged ->
                if (unchanged) {
                    edtWriteAction {
                        write()
                        paths.forEach(ElixirSdkPaths::commit)
                    }
                    then()
                }
            }
        }
    }

    /** What has been emitted and hasn't ended. */
    @TestOnly
    fun jobs(): List<Job> = scope.coroutineContext[Job]!!.children.toList()
}

/**
 * Keeps the roots a user saves to an Elixir SDK, or removes from it, while its paths are read in the background, whichever
 * set-up is committed next, until no such read is left.
 */
internal class RootsSavedMeanwhile {
    private val lock = Any()
    private var reads = 0

    /** Each SDK's roots without what the user saved since its first read: those it had then, or its last set-up's. */
    private val unedited = IdentityHashMap<Sdk, Map<OrderRootType, List<VirtualFile>>>()

    /** Each SDK set up meanwhile, with the roots it was given. */
    private val setUps = mutableListOf<Pair<Sdk, Map<OrderRootType, List<VirtualFile>>>>()

    fun begin() = synchronized(lock) { reads++ }

    fun end() = synchronized(lock) {
        if (--reads == 0) {
            unedited.clear()
            setUps.clear()
        }
    }

    @RequiresEdt
    fun follow(sdk: Sdk) {
        val roots = rootsOf(sdk)
        synchronized(lock) { unedited.putIfAbsent(sdk, roots) }
    }

    /** Puts back in [rebuilt], which holds only what [sdk] is set up with, what the user saved. */
    @RequiresWriteLock
    fun keep(sdk: Sdk, rebuilt: SdkModificator) {
        val saved = rootsOf(sdk)
        val given = saved.mapValues { (type, _) -> rebuilt.getRoots(type).toList() }
        val others = ProjectJdkTable.getInstance().allJdks.filter { it !== sdk }
        synchronized(lock) {
            if (reads == 0) return
            setUps += sdk to given
            val before = unedited.replace(sdk, given) ?: return
            // A settings page sets up its copy, which isn't in the table, and saves the copy's roots to the SDK.
            val setUp = setUps.filter { (of) -> others.none { it === of } }.map { (_, roots) -> roots }
            rebuilt.keepRootEdits(
                before,
                saved.mapValues { (type, roots) ->
                    roots.filter { root -> root in before[type].orEmpty() || setUp.none { root in it[type].orEmpty() } }
                },
            )
        }
    }
}

/** What an Elixir SDK's paths are read from: its [home], and its [erlangSdk]'s roots. */
internal data class ElixirSdkPathInputs(
    val sdk: Sdk,
    val home: String?,
    val erlangSdk: Sdk?,
    /** [sdk] stores no pairing that resolves, so setting it up pairs it with [erlangSdk]. */
    val pairs: Boolean,
    val erlangRoots: Map<OrderRootType, List<VirtualFile>>,
) {
    companion object {
        /**
         * With [erlangSdk], which a pairing not yet written names, else the Erlang SDK in [ERLANG_SDK_KEY], else the one
         * [sdk]'s stored pairing resolves to, looked up in [sdkModel] before the table so that one chosen in the same
         * dialog resolves before it is committed. It never picks one itself: an SDK with none is set up unpaired.
         */
        fun of(sdk: Sdk, erlangSdk: Sdk? = null, sdkModel: SdkModel? = null): ElixirSdkPathInputs {
            val stored = if (erlangSdk == null) sdk.elixirAdditionalData?.getErlangSdk(sdkModel) else null
            val paired = erlangSdk ?: sdk.getUserData(ERLANG_SDK_KEY) ?: stored
            return ElixirSdkPathInputs(
                sdk,
                sdk.homePath,
                paired,
                pairs = erlangSdk == null && stored == null && paired != null,
                paired?.let { ElixirErlangClasspath.rootsFor(sdk, it) }.orEmpty(),
            )
        }
    }
}

/** An Elixir SDK's paths, as [read] from [inputs]. */
internal class ElixirSdkPaths private constructor(
    private val inputs: ElixirSdkPathInputs,
    private val codeRoots: List<VirtualFile>?,
    private val sourceRoots: List<VirtualFile>,
    private val erlangRoots: Map<OrderRootType, List<VirtualFile>>,
) {
    /** Replaces the SDK's roots, save what [RootsSavedMeanwhile] keeps. */
    @RequiresWriteLock
    fun commit() {
        val sdk = inputs.sdk
        val modificator = sdk.sdkModificator

        setCodeRoots(modificator, codeRoots)
        modificator.removeRoots(OrderRootType.SOURCES)
        sourceRoots.forEach { modificator.addRoot(it, OrderRootType.SOURCES) }
        documentationRootType()?.let(modificator::removeRoots)
        ElixirErlangClasspath.addNew(erlangRoots, modificator)
        service<ElixirSdkPathFlow>().savedMeanwhile.keep(sdk, modificator)

        if (inputs.pairs) {
            modificator.sdkAdditionalData =
                (modificator.sdkAdditionalData as? SdkAdditionalData)?.clone()?.apply { setErlangSdk(inputs.erlangSdk) }
                    ?: SdkAdditionalData(inputs.erlangSdk, sdk)
        }
        modificator.commitChanges()
        // Left set, it would win over the stored pairing at the next set-up.
        sdk.putUserData(ERLANG_SDK_KEY, null)
        LOG.info("SDK paths configured for ${sdk.name}, with ${inputs.erlangSdk?.name ?: "no Erlang SDK"}")
    }

    companion object {
        private val LOG = Logger.getInstance(ElixirSdkPaths::class.java)

        /**
         * [read] for a caller that waits, behind a progress dialog on the EDT. A write action can't open one, so there the
         * disk is read on the EDT.
         */
        fun readNow(inputs: List<ElixirSdkPathInputs>): List<ElixirSdkPaths> {
            if (inputs.isEmpty()) return emptyList()
            return runWithEdtGuard("Setting Up Elixir SDK Paths...") { inputs.map(::read) }
        }

        /** Reads the disk. */
        fun read(inputs: ElixirSdkPathInputs): ElixirSdkPaths =
            ElixirSdkPaths(
                inputs,
                codeRoots = readCodeRoots(inputs.home),
                sourceRoots = inputs.home?.let(ElixirSdkPathConfigurator::sourceRoots).orEmpty(),
                erlangRoots = ElixirErlangClasspath.expand(inputs.erlangRoots),
            )
    }
}
