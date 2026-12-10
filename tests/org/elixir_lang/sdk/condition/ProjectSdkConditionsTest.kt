package org.elixir_lang.sdk.condition

import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.ui.EditorNotificationProvider
import com.intellij.ui.EditorNotifications
import com.intellij.workspaceModel.ide.JpsProjectLoadingManager
import kotlinx.coroutines.cancel
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.FilesGone
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.NotFound
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.Unpaired
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** IntelliJ IDEA, the status bar widget off: the service re-reads the conditions after each change that can alter one. */
class ProjectSdkConditionsTest : HeavyTestCase() {
    private val conditions: ProjectSdkConditions get() = project.service()

    private fun modules(): Map<String, SdkCondition>? = conditions.latest.value?.modules

    /**
     * Waits, with no [rescan], until a scan a change source requested answers [expected] for [module], then rescans, so
     * that scan's notices are posted before the project closes.
     */
    private fun awaitScanned(source: String, module: String, expected: SdkCondition) {
        awaitAnswer(project, "$source re-scans: $module is $expected, latest ${modules()}") { it.modules[module] == expected }
        rescan()
    }

    fun testRescanAnswersEachCoveredModuleAndNoPlainOne() {
        elixirModule("hub")

        rescan()

        assertEquals(mapOf("hub" to Refused(NoElixirSdk("hub"))), modules())
    }

    fun testAModuleAddedReScans() {
        rescan()
        assertEquals("precondition: the plain module isn't covered", emptyMap<String, SdkCondition>(), modules())

        elixirModule("hub")

        awaitScanned("a module added", "hub", Refused(NoElixirSdk("hub")))
    }

    fun testAModuleRenamedReScans() {
        val hub = elixirModule("hub")
        rescan()

        WriteAction.runAndWait<Throwable> {
            ModuleManager.getInstance(project).getModifiableModel().apply { renameModule(hub, "renamed") }.commit()
        }

        awaitScanned("a module renamed", "renamed", Refused(NoElixirSdk("renamed")))
    }

    fun testAnElixirFacetAddedReScans() {
        rescan()
        assertEquals("precondition: the plain module isn't covered", emptyMap<String, SdkCondition>(), modules())

        FacetModelFixtures.facet(module)

        awaitScanned("an Elixir facet added", module.name, Refused(NoElixirSdk(module.name)))
    }

    fun testAnElixirFacetRemovedReScans() {
        val facet = FacetModelFixtures.facet(module)
        rescan()
        assertEquals(Refused(NoElixirSdk(module.name)), modules()!![module.name])

        WriteAction.runAndWait<Throwable> { FacetUtil.deleteFacet(facet) }

        SdkFixtures.waitUntil("an Elixir facet removed re-scans: latest ${modules()}") { modules()?.containsKey(module.name) == false }
    }

    fun testAModuleSdkSetReScans() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Set")
        rescan()

        on(hub, elixir)

        awaitScanned("a module's SDK set", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testAnSdkAddedToTheTableReScans() {
        val hub = elixirModule("hub")
        namingMissing(hub, "Added Elixir")
        rescan()
        assertEquals(Refused(ElixirSdkNotFound("hub", "Added Elixir")), modules()!!["hub"])

        val (elixir, erlang) = paired("Added")

        awaitScanned("an SDK added", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testAPairingCommittedReScans() {
        val hub = elixirModule("hub")
        val elixir = unpaired("Unpaired")
        val erlang = erlang("Erlang", SdkFixtures.erlangHome("27", "27.3.4"))
        on(hub, elixir)
        rescan()
        assertEquals(Refused(NoErlangSdk("Unpaired", Unpaired)), modules()!!["hub"])

        SdkFixtures.commitPairing(elixir, erlang)

        awaitScanned("a pairing committed", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testThePairedErlangSdkRemovedFromTheTableReScans() {
        val hub = elixirModule("hub")
        val erlang = SdkFixtures.register(SdkFixtures.erlangSdk("Removed Erlang", SdkFixtures.erlangHome("27", "27.3.4")))
        val elixir = elixirPairedBy("Paired") { SdkFixtures.commitPairing(it, erlang) }
        on(hub, elixir)
        rescan()
        assertEquals(Runs(elixir, erlang, emptyList()), modules()!!["hub"])

        WriteAction.runAndWait<Throwable> { ProjectJdkTable.getInstance().removeJdk(erlang) }

        awaitScanned("the paired Erlang SDK removed", "hub", Refused(NoErlangSdk(elixir.name, NotFound(erlang.name))))
    }

    /** The Erlang SDK is no module's dependency, and a rename moves no home, so only the table tells of it. */
    fun testAnErlangSdkRenamedToThePairedNameReScans() {
        val hub = elixirModule("hub")
        val elixir = elixirPairedBy("Paired by name") { SdkFixtures.commitPairing(it, "Wanted Erlang") }
        val erlang = erlang("Other Erlang", SdkFixtures.erlangHome("27", "27.3.4"))
        val erlangHome = erlang.homePath!!
        // Held and read already, as by another project, so the rename's re-ask reads nothing new and the store tells of nothing.
        SdkHomeHolds.getInstance().hold(testRootDisposable, listOf(erlangHome))
        MixSyncTestHelpers.runSuspendOnPooledThread { SdkVersionsFiller.fill(erlangHome) }
        assertEquals("precondition: the Erlang home is read", "27.3.4", SdkVersionsStore.getInstance().otpVersion(erlangHome))
        on(hub, elixir)
        rescan()
        assertEquals(Refused(NoErlangSdk(elixir.name, NotFound("Wanted Erlang"))), modules()!!["hub"])
        // Setting the module's SDK reads the Elixir home on the project's scope, which the watch's idleness doesn't count.
        SdkFixtures.waitUntil("precondition: the Elixir home is read") { SdkVersionsFiller.isRead(elixir.homePath!!, touches = false) }
        SdkFixtures.watchSettles("precondition: the watch settles before the rename")

        SdkFixtures.commit(erlang) { name = "Wanted Erlang" }

        awaitScanned("the paired Erlang SDK's name given", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testAVersionReadReScans() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Versions")
        on(hub, elixir)
        rescan()
        assertEquals(Runs(elixir, erlang, emptyList()), modules()!!["hub"])

        SdkVersionsStore.getInstance().setElixirVersions(elixir.homePath!!, ElixirVersions("1.18.4", OtpMajor.Known("26")))

        awaitScanned(
            "a version read",
            "hub",
            Runs(elixir, erlang, listOf(OtpMismatch(elixir.name, "1.18.4", "26", "27.3.4"))),
        )
    }

    fun testAnElixirHomeDeletedOnDiskAndRestoredReScans() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Gone")
        on(hub, elixir)
        rescan()
        val home = elixir.homePath!!

        deleteOnDisk(home)
        awaitScanned("the home deleted", "hub", Refused(ElixirSdkHomeGone("hub", elixir.name, home, null)))

        restoreOnDisk(home, "lib/elixir/ebin/elixir.app", "{application,elixir,\n [{description,\"elixir\"},\n  {vsn,\"1.18.4\"}]}.\n")
        awaitScanned("the home restored", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testAnErlangHomeDeletedOnDiskAndRestoredReScans() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Erlang gone")
        on(hub, elixir)
        rescan()
        val home = erlang.homePath!!

        deleteOnDisk(home)
        awaitScanned(
            "the Erlang home deleted",
            "hub",
            Refused(NoErlangSdk(elixir.name, FilesGone(erlang.name, home, null))),
        )

        restoreOnDisk(home, "releases/27/OTP_VERSION", "27.3.4\n")
        awaitScanned("the Erlang home restored", "hub", Runs(elixir, erlang, emptyList()))
    }

    fun testAnErlangHomeDeletedAfterItsElixirHomeReScans() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Both gone")
        on(hub, elixir)
        rescan()

        deleteOnDisk(elixir.homePath!!)
        awaitScanned("the Elixir home deleted", "hub", Refused(ElixirSdkHomeGone("hub", elixir.name, elixir.homePath!!, null)))
        deleteOnDisk(erlang.homePath!!)

        awaitScanned(
            "the Erlang home deleted next",
            "hub",
            Refused(NoErlangSdk(elixir.name, FilesGone(erlang.name, erlang.homePath!!, null))),
        )
    }

    fun testABrokenClasspathOfAnSdkThatRunsIsInLatest() {
        val broken = pairedWithABrokenClasspath("Broken")
        on(elixirModule("hub"), broken)
        on(elixirModule("alpha"), paired("Working").first)

        rescan()

        assertEquals(
            mapOf(
                broken.name to BrokenClasspath(
                    "1.18.4",
                    listOf("Missing Elixir ebin paths or classpath entries", "Erlang SDK classpath entries missing - reopen SDK settings to fix"),
                ),
            ),
            conditions.latest.value?.classpaths,
        )
    }

    fun testAClasspathKeepingOnlyItsErlangRootsIsBrokenInLatest() {
        val (elixir, erlang) = paired("Erlang only")
        val home = elixir.homePath!!
        SdkFixtures.commit(elixir) {
            versionString = "1.18.4"
            val elixirRoots = getRoots(OrderRootType.CLASSES).filter { FileUtil.isAncestor(home, it.path, false) }
            assertFalse("precondition: the SDK has class roots under its home", elixirRoots.isEmpty())
            elixirRoots.forEach { removeRoot(it, OrderRootType.CLASSES) }
        }
        assertTrue(
            "precondition: the Erlang SDK's roots stay",
            SdkFixtures.hasErlangClasspath(elixir, erlang),
        )
        on(elixirModule("hub"), elixir)

        rescan()

        assertEquals(
            mapOf(elixir.name to BrokenClasspath("1.18.4", listOf("Missing Elixir ebin paths or classpath entries"))),
            conditions.latest.value?.classpaths,
        )
    }

    fun testTheFirstScanWaitsForTheJpsLoad() {
        elixirModule("hub")
        val jps = HeldJpsLoad()
        project.registerOrReplaceServiceInstance(JpsProjectLoadingManager::class.java, jps, testRootDisposable)
        val scope = project.service<ElixirCoroutineService>().supervisedChildScope("ProjectSdkConditionsTest")
        Disposer.register(testRootDisposable) { scope.cancel() }
        val held = ProjectSdkConditions(project, scope).also { Disposer.register(testRootDisposable, it) }

        dispatchForAWhile(millis = 1_500)
        assertNull("no scan before the JPS load", held.latest.value)

        jps.release()

        SdkFixtures.waitUntil("a scan once the JPS project loads") { held.latest.value != null }
        assertEquals(mapOf("hub" to Refused(NoElixirSdk("hub"))), held.latest.value!!.modules)
    }

    fun testRescanReturnsOnceTheBannersAreUpdated() {
        val updates = RecordedUpdates(EditorNotifications.getInstance(project)) { modules() }
        project.registerOrReplaceServiceInstance(EditorNotifications::class.java, updates, testRootDisposable)
        rescan()
        elixirModule("hub")

        rescan()

        assertTrue(
            "the banners were updated for the answer naming hub: ${updates.seen}",
            updates.seen.any { it?.containsKey("hub") == true },
        )
    }

    /** Puts back a home [deleteOnDisk] removed, with [file] holding [text] in it, and refreshes its folder. */
    private fun restoreOnDisk(home: String, file: String, text: String) {
        File(home, file).apply {
            check(parentFile.mkdirs()) { "Failed to create $parentFile" }
            writeText(text)
        }
        writtenFolder(File(home).parentFile)
        assertNotNull("the VFS has $home again", LocalFileSystem.getInstance().findFileByPath(home))
    }
}

/** A JPS project load that has not finished until [release]; an action registered after it runs at once. */
private class HeldJpsLoad : JpsProjectLoadingManager {
    private val held = mutableListOf<Runnable>()
    private var released = false

    override fun jpsProjectLoaded(action: Runnable) {
        val now = synchronized(this) { released.also { if (!it) held += action } }
        if (now) action.run()
    }

    fun release() = synchronized(this) { released = true; held.toList() }.forEach(Runnable::run)
}

/** [EditorNotifications] recording what [latest] held at each update of every banner. */
private class RecordedUpdates(
    private val real: EditorNotifications,
    private val latest: () -> Map<String, SdkCondition>?,
) : EditorNotifications() {
    val seen = CopyOnWriteArrayList<Map<String, SdkCondition>?>()

    override fun updateNotifications(file: VirtualFile) = real.updateNotifications(file)

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun updateNotifications(provider: EditorNotificationProvider) = real.updateNotifications(provider)

    override fun updateAllNotifications() {
        // Long enough that a rescan returning before the update would find nothing recorded.
        Thread.sleep(2_000)
        real.updateAllNotifications()
        seen += latest()
    }
}
