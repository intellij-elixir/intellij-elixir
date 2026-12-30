package org.elixir_lang.sdk.condition

import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.ui.EditorNotificationProvider
import com.intellij.ui.EditorNotifications
import com.intellij.workspaceModel.ide.JpsProjectLoadingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.ProjectModuleSetupValidator.FolderMarkIssue
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.disableMixDepsCheck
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
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** IntelliJ IDEA, the status bar widget off: the service re-reads the conditions after each change that can alter one. */
class ProjectSdkConditionsTest : HeavyTestCase() {
    override fun setUp() {
        super.setUp()
        // A fake install's `erl` can't start on Windows, and the deps check isn't these tests' subject.
        disableMixDepsCheck(testRootDisposable)
    }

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

    fun testLatestCarriesTheOnlyWorkingElixirSdkUntilASecondIsAdded() {
        elixirModule("hub")
        val (working, _) = paired("Working")

        rescan()

        assertEquals(working.name, conditions.latest.value?.onlyWorkingElixirSdk)

        paired("Second")
        rescan()

        assertNull("two working SDKs", conditions.latest.value?.onlyWorkingElixirSdk)
    }

    /** An app that can't take its root's entry, read only from the project SDK, is no split. */
    fun testAnAppOnAnotherSdkThanItsUmbrellaIsASplit() {
        val (hubs, _) = paired("Hub")
        val (own, _) = paired("Own")
        val hub = elixirModule("hub").also { on(it, hubs) }
        val apps = listOf(
            elixirModule("alpha").also { on(it, own) },
            elixirModule("beta"),
            elixirModule("gamma").also { on(it, hubs) },
            SdkFixtures.inheritingFacetModule(doCreateRealModule("delta")),
        )
        stageUmbrella(tempDir.createVirtualDir(), hub, apps)

        rescan()

        assertEquals(
            setOf(
                UmbrellaSplit("alpha", "Own Elixir", "hub", "Hub Elixir"),
                UmbrellaSplit("beta", "the project SDK", "hub", "Hub Elixir"),
            ),
            conditions.latest.value?.splits?.toSet(),
        )
    }

    /** An app split from its root is under it too. */
    fun testTheAnswerHoldsEachUmbrellaAppsRoot() {
        val (own, _) = paired("Own")
        val apps = listOf(elixirModule("alpha"), elixirModule("beta").also { on(it, own) })
        stageUmbrella(tempDir.createVirtualDir(), elixirModule("hub"), apps)
        elixirModule("other")

        rescan()

        assertEquals(mapOf("alpha" to "hub", "beta" to "hub"), conditions.latest.value?.umbrellaRoots)
    }

    fun testAnUmbrellaAppIsNamedByItsUmbrellaUnlessItIsSplit() {
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta").also { namingMissing(it, "Elixir 1.19.5") }
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(alpha, beta))

        rescan()

        assertEquals(
            mapOf(
                "hub" to Refused(NoElixirSdk("hub")),
                "alpha" to Refused(NoElixirSdk("hub")),
                "beta" to Refused(ElixirSdkNotFound("beta", "Elixir 1.19.5")),
            ),
            modules(),
        )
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

        SdkFixtures.waitUntil("an Elixir facet removed re-scans") { modules()?.containsKey(module.name) == false }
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
    fun testAnErlangSdkRenamedToThePairedNameReScans() = assertRenamedToThePairedNameReScans { name, home -> erlang(name, home) }

    /** As [testAnErlangSdkRenamedToThePairedNameReScans], for an Erlang SDK of intellij-erlang's type. */
    fun testAnIntellijErlangSdkRenamedToThePairedNameReScans() =
        assertRenamedToThePairedNameReScans { name, home -> intellijErlang(name, home) }

    /** An Erlang SDK made by [erlangOn], renamed to the name an Elixir SDK pairs with, re-scans. */
    private fun assertRenamedToThePairedNameReScans(erlangOn: (name: String, home: String) -> Sdk) {
        val hub = elixirModule("hub")
        val elixir = elixirPairedBy("Paired by name") { SdkFixtures.commitPairing(it, "Wanted Erlang") }
        val erlang = erlangOn("Other Erlang", SdkFixtures.erlangHome("27", "27.3.4"))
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

        restoreOnDisk(home) { SdkFixtures.writeElixirApp(it, "1.18.4") }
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

        restoreOnDisk(home) { SdkFixtures.writeOtpVersion(it, "27", "27.3.4") }
        awaitScanned("the Erlang home restored", "hub", Runs(elixir, erlang, emptyList()))
    }

    /**
     * intellij-erlang's Erlang SDK's home is followed as the plugin's own is. It has no class roots, so no module's roots
     * change when it goes and only the home tells of it.
     */
    fun testAnIntellijErlangHomeDeletedOnDiskReScans() {
        val hub = elixirModule("hub")
        val erlang = intellijErlang("Gone intellij-erlang", SdkFixtures.erlangHome("27", "27.3.4"))
        val elixir = elixirPairedBy("Paired with intellij-erlang") { SdkFixtures.commitPairing(it, erlang) }
        on(hub, elixir)
        rescan()
        assertEquals(Runs(elixir, erlang, emptyList()), modules()!!["hub"])
        val home = erlang.homePath!!

        deleteOnDisk(home)

        awaitScanned(
            "the intellij-erlang home deleted",
            "hub",
            Refused(NoErlangSdk(elixir.name, FilesGone(erlang.name, home, null))),
        )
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

    /** Holds the next scan that reads [home]'s classpath there, until its [HeldClasspathRead.release]. */
    private fun holdingTheClasspathRead(home: String): HeldClasspathRead =
        HeldClasspathRead(wslCompat, home).also {
            ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, it, testRootDisposable)
            Disposer.register(testRootDisposable, it::release)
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

    fun testABrokenClasspathShowsItsHomesVersion() {
        val home = SdkFixtures.elixirHome("1.19.5")
        val broken = paired("Upgraded", elixirHome = home).first
        // As saved before its home was upgraded in place.
        SdkFixtures.commit(broken) { versionString = "1.18.4" }
        breakClasspath(broken)
        SdkVersionsFiller.fillIfUnreadBlocking(home, heldBy = testRootDisposable)
        on(elixirModule("hub"), broken)

        rescan()

        assertEquals("1.19.5", conditions.latest.value?.classpaths?.getValue(broken.name)?.version)
    }

    fun testAClasspathKeepingOnlyItsErlangRootsIsBrokenInLatest() {
        val (elixir, erlang) = paired("Erlang only")
        val home = elixir.homePath!!
        SdkVersionsFiller.fillIfUnreadBlocking(home, heldBy = testRootDisposable)
        SdkFixtures.commit(elixir) {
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

    fun testAnUnmarkedFolderIsInLatestWhateverItsModulesSdk() {
        hubOn(mixProject(createTempDir("hub"), "hub", "test"), listOf(UNMARKED_TEST))
    }

    fun testAFolderMadeInAMixProjectReScans() {
        val root = mixProject(createTempDir("hub"), "hub")
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.createChildDirectory(this, "test") }

        awaitFolderMarks("the folder made", listOf(UNMARKED_TEST))
    }

    fun testAFolderDeletedFromAMixProjectReScans() {
        val root = mixProject(createTempDir("hub"), "hub", "test")
        hubOn(root, listOf(UNMARKED_TEST))

        WriteAction.run<Throwable> { root.findChild("test")!!.delete(this) }

        awaitFolderMarks("the folder deleted", emptyList())
    }

    fun testAFolderRenamedInAMixProjectReScans() {
        val root = mixProject(createTempDir("hub"), "hub", "tests")
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.findChild("tests")!!.rename(this, "test") }

        awaitFolderMarks("the folder renamed", listOf(UNMARKED_TEST))
    }

    fun testAFolderMovedIntoAMixProjectReScans() {
        val root = mixProject(createTempDir("hub"), "hub")
        val elsewhere = elsewhereWithATestFolder()
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { elsewhere.findChild("test")!!.move(this, root) }

        awaitFolderMarks("the folder moved in", listOf(UNMARKED_TEST))
    }

    fun testAFolderCopiedIntoAMixProjectReScans() {
        val root = mixProject(createTempDir("hub"), "hub")
        val elsewhere = elsewhereWithATestFolder()
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { elsewhere.findChild("test")!!.copy(this, root, "test") }

        awaitFolderMarks("the folder copied in", listOf(UNMARKED_TEST))
    }

    fun testADepsPathMadeInAMixProjectReScans() {
        val dir = createTempDir("hub")
        File(dir, "mix.exs").writeText(mixExsReturning("""[app: :hub, deps_path: "vendor"]"""))
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.createChildDirectory(this, "vendor") }

        awaitFolderMarks("the deps path made", listOf(FolderMarkIssue("hub", "vendor", FolderMark.EXCLUDED, "unmarked")))
    }

    fun testAMixFileMadeInAContentRootReScans() {
        val root = writtenFolder(createTempDir("hub").also { File(it, "test").mkdirs() })
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.createChildData(this, "mix.exs") }

        awaitFolderMarks("the mix.exs made", listOf(UNMARKED_TEST))
    }

    fun testAFolderMadeInAnUmbrellaAppReScans() {
        val dir = createTempDir("hub")
        mixProject(File(dir, "apps/web").also(File::mkdirs), "web")
        File(dir, "mix.exs").writeText(UMBRELLA_MIX_EXS)
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.findFileByRelativePath("apps/web")!!.createChildDirectory(this, "test") }

        awaitFolderMarks("the app's folder made", listOf(FolderMarkIssue("hub", "apps/web/test", FolderMark.TEST_SOURCES, "unmarked")))
    }

    fun testAFolderMadeInAnAppOfAnUmbrellaThatIsAnAppReScans() {
        val dir = createTempDir("hub")
        mixProject(File(dir, "apps/inner/apps/web").also(File::mkdirs), "web")
        File(dir, "apps/inner/mix.exs").writeText(mixExsReturning("""[app: :inner, apps_path: "apps"]"""))
        File(dir, "mix.exs").writeText(UMBRELLA_MIX_EXS)
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.findFileByRelativePath("apps/inner/apps/web")!!.createChildDirectory(this, "test") }

        awaitFolderMarks(
            "the inner app's folder made",
            listOf(FolderMarkIssue("hub", "apps/inner/apps/web/test", FolderMark.TEST_SOURCES, "unmarked")),
        )
    }

    fun testAnAppMadeAnUmbrellaReScans() {
        val dir = createTempDir("hub")
        writeMixProject(File(dir, "apps/inner/apps/web"), "web", "test")
        writeMixProject(File(dir, "apps/inner"), "inner")
        File(dir, "mix.exs").writeText(UMBRELLA_MIX_EXS)
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { VfsUtil.saveText(root.findFileByRelativePath("apps/inner/mix.exs")!!, mixExsReturning("""[app: :inner, apps_path: "apps"]""")) }

        awaitFolderMarks(
            "the app made an umbrella",
            listOf(FolderMarkIssue("hub", "apps/inner/apps/web/test", FolderMark.TEST_SOURCES, "unmarked")),
        )
    }

    fun testAFolderMadeInAnAppUnderAnUmbrellasAppsPathReScans() {
        val dir = createTempDir("hub")
        mixProject(File(dir, "packages/web").also(File::mkdirs), "web")
        File(dir, "mix.exs").writeText(mixExsReturning("[apps_path: \"packages\"]"))
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.findFileByRelativePath("packages/web")!!.createChildDirectory(this, "test") }

        awaitFolderMarks("the app's folder made", listOf(FolderMarkIssue("hub", "packages/web/test", FolderMark.TEST_SOURCES, "unmarked")))
    }

    // A folder moved or copied in raises one event, naming it, and none for the `mix.exs` and folders inside.
    fun testAnAppMovedIntoAnUmbrellasAppsPathReScans() = anAppBroughtIntoAnUmbrellasAppsPath { app, apps -> app.move(this, apps) }

    fun testAnAppCopiedIntoAnUmbrellasAppsPathReScans() = anAppBroughtIntoAnUmbrellasAppsPath { app, apps -> app.copy(this, apps, app.name) }

    fun testAnUmbrellasAppsPathMovedInReScans() {
        val dir = createTempDir("hub")
        File(dir, "mix.exs").writeText(mixExsReturning("[apps_path: \"packages\"]"))
        val root = writtenFolder(dir)
        val elsewhere = createTempDir("elsewhere")
        mixProject(File(elsewhere, "packages/web"), "web", "test")
        val packages = writtenFolder(elsewhere).findChild("packages")!!
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { packages.move(this, root) }

        awaitFolderMarks("the apps moved in", listOf(FolderMarkIssue("hub", "packages/web/test", FolderMark.TEST_SOURCES, "unmarked")))
    }

    fun testAnUmbrellasAppsPathEditedReScans() {
        val dir = createTempDir("hub")
        mixProject(File(dir, "packages/web").also(File::mkdirs), "web", "test")
        File(dir, "mix.exs").writeText(mixExsReturning("[apps_path: \"apps\"]"))
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { VfsUtil.saveText(root.findChild("mix.exs")!!, mixExsReturning("[apps_path: \"packages\"]")) }

        awaitFolderMarks("the apps path edited", listOf(FolderMarkIssue("hub", "packages/web/test", FolderMark.TEST_SOURCES, "unmarked")))
    }

    private fun anAppBroughtIntoAnUmbrellasAppsPath(bring: (app: VirtualFile, apps: VirtualFile) -> Unit) {
        val dir = createTempDir("hub")
        File(dir, "packages").mkdirs()
        File(dir, "mix.exs").writeText(mixExsReturning("[apps_path: \"packages\"]"))
        val root = writtenFolder(dir)
        val app = mixProject(File(createTempDir("elsewhere"), "web"), "web", "test")
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { bring(app, root.findChild("packages")!!) }

        awaitFolderMarks("the app brought in", listOf(FolderMarkIssue("hub", "packages/web/test", FolderMark.TEST_SOURCES, "unmarked")))
    }

    fun testAnUmbrellaAppRemovedReScans() {
        // `alpha` names no marked folder, so only its being an app wakes the scan.
        val dir = createTempDir("hub")
        mixProject(File(dir, "packages/alpha").also(File::mkdirs), "alpha", "test")
        File(dir, "mix.exs").writeText(mixExsReturning("[apps_path: \"packages\"]"))
        val root = writtenFolder(dir)
        hubOn(root, listOf(FolderMarkIssue("hub", "packages/alpha/test", FolderMark.TEST_SOURCES, "unmarked")))

        WriteAction.run<Throwable> { root.findFileByRelativePath("packages/alpha")!!.delete(this) }

        awaitFolderMarks("the app removed", emptyList())
    }

    fun testAFolderMadeWhereNoFolderIsMarkedAsksForNoScan() {
        val root = mixProject(createTempDir("hub"), "hub", "test", "_build", "deps", "assets/node_modules", "lib")
        val marked = listOf(UNMARKED_LIB, UNMARKED_TEST, FolderMarkIssue("hub", "deps", FolderMark.EXCLUDED, "unmarked"))
        hubOn(root, marked)
        // Only a scan reads this: its answer then holds no folder marks.
        SdkNotices(project).dontAskAgain(NoticeCause.ProjectStructureSuboptimal)

        WriteAction.run<Throwable> {
            // A marked folder's name, deeper in a folder no mark reaches, as `mix compile`, `mix deps.get` and `npm install`
            // write them.
            root.findChild("_build")!!.createChildDirectory(this, "dev").createChildDirectory(this, "lib")
            root.findChild("deps")!!.createChildDirectory(this, "jason").createChildDirectory(this, "lib")
            root.findFileByRelativePath("assets/node_modules")!!.createChildDirectory(this, "esbuild").createChildDirectory(this, "test")
            root.findChild("lib")!!.createChildDirectory(this, "hub")
        }
        dispatchForAWhile(millis = 2_000)

        assertEquals("no scan", marked, conditions.latest.value?.folderMarks)
        // A folder a scan reads still asks for one.
        WriteAction.run<Throwable> { root.createChildDirectory(this, "cover") }
        awaitFolderMarks("the folder made", emptyList())
    }

    /** `dev` is a folder the scan reads before it exists, as `elixirc_paths:` names it. */
    fun testAFolderOnlyElixircPathsNamesMadeReScans() {
        val dir = createTempDir("hub")
        File(dir, "mix.exs").writeText(mixExsReturning("""[app: :hub, elixirc_paths: ["lib", "dev"]]"""))
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> { root.createChildDirectory(this, "dev") }

        awaitFolderMarks("the folder made", listOf(FolderMarkIssue("hub", "dev", FolderMark.SOURCES, "unmarked")))
    }

    /** `dev` is a file at the first scan, so it gets no mark until a folder takes its place. */
    fun testAFolderReplacingAFileElixircPathsNamesReScans() {
        val dir = createTempDir("hub")
        File(dir, "mix.exs").writeText(mixExsReturning("""[app: :hub, elixirc_paths: ["lib", "dev"]]"""))
        File(dir, "dev").writeText("")
        val root = writtenFolder(dir)
        hubOn(root, emptyList())

        WriteAction.run<Throwable> {
            root.findChild("dev")!!.delete(this)
            root.createChildDirectory(this, "dev")
        }

        awaitFolderMarks("the folder made", listOf(FolderMarkIssue("hub", "dev", FolderMark.SOURCES, "unmarked")))
    }

    /** `src/gen` is a folder the scan reads, as `elixirc_paths:` names it, so deleting `src` above it re-scans. */
    fun testAFolderAboveOneElixircPathsNamesDeletedReScans() {
        val dir = createTempDir("hub")
        File(dir, "mix.exs").writeText(mixExsReturning("""[app: :hub, elixirc_paths: ["src/gen"]]"""))
        File(dir, "src/gen").mkdirs()
        val root = writtenFolder(dir)
        hubOn(root, listOf(FolderMarkIssue("hub", "src/gen", FolderMark.SOURCES, "unmarked")))

        WriteAction.run<Throwable> { root.findChild("src")!!.delete(this) }

        awaitFolderMarks("the folder deleted", emptyList())
    }

    /** With `hub`'s paths read, `web` is a folder like any other, which no scan reads. */
    fun testAFolderNoReadingNamesMadeAsksForNoScan() = madeAsksForNoScan("[app: :hub]", listOf(UNMARKED_TEST, UNMARKED_COVER), "web")

    // `i` and the folders in it are none that Mix reads for `hub`: those are in `İ`, which NTFS keeps apart.

    fun testAFolderIAboveNoDepsPathInDottedCapitalIAsksForNoScan() =
        madeAsksForNoScan("""[app: :hub, deps_path: "\u0130/deps"]""", listOf(UNMARKED_TEST, UNMARKED_COVER), "i")

    fun testAFolderIAboveNoAppsPathInDottedCapitalIAsksForNoScan() = madeAsksForNoScan("""[apps_path: "\u0130"]""", listOf(UNMARKED_COVER), "i")

    fun testAFolderInIBesideAnAppsPathInDottedCapitalIAsksForNoScan() =
        madeAsksForNoScan("""[apps_path: "\u0130"]""", listOf(UNMARKED_COVER), "i/alpha", "i")

    /**
     * Making the folder [made] in `hub`, whose `mix.exs` returns [keywords], with the folders [existing] in it, asks for no
     * scan. The scan before it answers [expected].
     */
    private fun madeAsksForNoScan(keywords: String, expected: List<FolderMarkIssue>, made: String, vararg existing: String) {
        val dir = createTempDir("hub")
        File(dir, "test").mkdirs()
        File(dir, "cover").mkdirs()
        File(dir, "mix.exs").writeText(mixExsReturning(keywords))
        for (folder in existing) File(dir, folder).mkdirs()
        val hub = writtenFolder(dir)
        hubOn(hub, expected)
        // Only a scan reads this: its answer then holds no folder marks.
        SdkNotices(project).dontAskAgain(NoticeCause.ProjectStructureSuboptimal)

        WriteAction.run<Throwable> { VfsUtil.createDirectoryIfMissing(hub, made) }
        dispatchForAWhile(millis = 2_000)

        assertEquals("no scan", expected, conditions.latest.value?.folderMarks)
    }

    fun testAFolderMadeWhileTheFirstScanOfItsRootRunsReScans() {
        val (elixir, _) = paired("Held")
        val root = mixProject(createTempDir("hub"), "hub")
        val held = holdingTheClasspathRead(elixir.homePath!!)
        val hub = elixirModule("hub")
        PsiTestUtil.addContentRoot(hub, root)
        on(hub, elixir)

        held.awaitEntered()
        WriteAction.run<Throwable> { root.createChildDirectory(this, "test") }
        held.release()

        awaitFolderMarks("the folder made while the scan ran", listOf(UNMARKED_TEST))
    }

    /** The Elixir module `hub` with the content root [root], scanned, and its folder marks [expected]. */
    private fun hubOn(root: VirtualFile, expected: List<FolderMarkIssue>) {
        PsiTestUtil.addContentRoot(elixirModule("hub"), root)
        rescan()
        assertEquals(expected, conditions.latest.value?.folderMarks)
    }

    /** A folder outside every content root holding a `test` folder. */
    private fun elsewhereWithATestFolder(): VirtualFile = writtenFolder(createTempDir("elsewhere").also { File(it, "test").mkdirs() })

    /** Waits, with no [rescan], until a scan a change source requested answers [expected] folder marks, then rescans. */
    private fun awaitFolderMarks(source: String, expected: List<FolderMarkIssue>) {
        awaitAnswer(project, "$source re-scans: the folder marks are $expected") { it.folderMarks == expected }
        rescan()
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

    /**
     * A file the deps sync's listener held for the first scan is published by the scan that follows one a module disposed
     * meanwhile ended, which the platform ends with a [CancellationException] of its own.
     */
    fun testAFirstScanEndedByADisposedModuleLeavesTheNextToPublishWhatWasHeld() {
        val (elixir, _) = paired("Disposed")
        on(elixirModule("hub"), elixir)
        rescan()
        val scope = project.service<ElixirCoroutineService>().supervisedChildScope("ProjectSdkConditionsTest")
        Disposer.register(testRootDisposable) { scope.cancel() }
        val sync = MixDepsSyncService(project, scope).apply { start() }
        project.registerOrReplaceServiceInstance(MixDepsSyncService::class.java, sync, testRootDisposable)
        assertTrue("held before the first scan", sync.hold("file:///held/mix.exs"))
        val disposed = DisposedMidScan(wslCompat, elixir.homePath!!)
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, disposed, testRootDisposable)

        ProjectSdkConditions(project, scope).also { Disposer.register(testRootDisposable, it) }

        SdkFixtures.waitUntil("the first scan's classpath read ended it") { disposed.thrown.get() }
        SdkFixtures.waitUntil("the held file was published by a later scan", 30_000) { sync.isIdle }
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
}

/** A small IDE: an umbrella app whose facet names no SDK is split from an umbrella whose facet names one. */
class ProjectSdkConditionsSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    override fun setUp() {
        super.setUp()
        // A fake install's `erl` can't start on Windows, and the deps check isn't these tests' subject.
        disableMixDepsCheck(testRootDisposable)
    }

    fun testAnAppWithNoSdkIsSplit() {
        val hub = elixirModule("hub")
        FacetModelFixtures.assign(hub, paired("Hub").first)
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(elixirModule("alpha")))

        rescan()

        val answer = project.service<ProjectSdkConditions>().latest.value!!
        assertEquals(listOf(UmbrellaSplit("alpha", "no SDK", "hub", "Hub Elixir")), answer.splits)
        assertEquals("named itself", Refused(NoElixirSdk("alpha")), answer.modules["alpha"])
    }
}

/** A JPS project load that has not finished until [release]; an action registered after it runs at once. */
internal class HeldJpsLoad : JpsProjectLoadingManager {
    private val held = mutableListOf<Runnable>()
    private var released = false

    override fun jpsProjectLoaded(action: Runnable) {
        val now = synchronized(this) { released.also { if (!it) held += action } }
        if (now) action.run()
    }

    fun release() = synchronized(this) { released = true; held.toList() }.forEach(Runnable::run)
}

/**
 * The test's project as at open: its own conditions have published by now, so, once those have nothing left to publish,
 * new ones stand in for them, whose first scan waits for the JPS load returned. [replaceReaders] first replaces the
 * services that read them, in the new ones' scope.
 */
internal fun HeavyTestCase.beforeTheFirstScan(replaceReaders: (CoroutineScope) -> Unit = {}): HeldJpsLoad {
    rescan()
    val jps = HeldJpsLoad()
    project.registerOrReplaceServiceInstance(JpsProjectLoadingManager::class.java, jps, testRootDisposable)
    val scope = project.service<ElixirCoroutineService>().supervisedChildScope(javaClass.simpleName)
    Disposer.register(testRootDisposable) { scope.cancel() }
    replaceReaders(scope)
    project.registerOrReplaceServiceInstance(ProjectSdkConditions::class.java, ProjectSdkConditions(project, scope), testRootDisposable)
    return jps
}

/**
 * The real [WslCompatService], but the first time a scan's classpath read asks whether [home] is reachable, it waits for
 * [release], so a change can land after the scan's reads and before it publishes.
 */
private class HeldClasspathRead(private val real: WslCompatService, private val home: String) : WslCompatService by real {
    private val entered = CountDownLatch(1)
    private val released = CountDownLatch(1)
    private val held = AtomicBoolean()

    override fun isReachable(path: String): Boolean {
        if (path == home &&
            !held.get() &&
            Thread.currentThread().stackTrace.any { it.className.startsWith(CLASSPATH_READ) } &&
            held.compareAndSet(false, true)
        ) {
            entered.countDown()
            released.await(30, TimeUnit.SECONDS)
        }
        return real.isReachable(path)
    }

    fun awaitEntered() = SdkFixtures.waitUntil("a scan reads $home's classpath") { entered.count == 0L }

    fun release() = released.countDown()
}

/** The class of the scan's classpath read. */
private const val CLASSPATH_READ = "org.elixir_lang.sdk.condition.BrokenClasspathsKt"

/**
 * The real [WslCompatService], but the first time a scan's classpath read asks whether [home] is reachable, it ends in a
 * [CancellationException] that is not its coroutine's own, as the platform's read of a module disposed meanwhile does.
 */
internal class DisposedMidScan(private val real: WslCompatService, private val home: String) : WslCompatService by real {
    val thrown = AtomicBoolean()

    override fun isReachable(path: String): Boolean {
        if (path == home &&
            Thread.currentThread().stackTrace.any { it.className.startsWith(CLASSPATH_READ) } &&
            thrown.compareAndSet(false, true)
        ) {
            throw CancellationException("module already disposed")
        }
        return real.isReachable(path)
    }
}

/** `hub`'s `test` folder, unmarked. */
private val UNMARKED_TEST = FolderMarkIssue("hub", "test", FolderMark.TEST_SOURCES, "unmarked")

/** `hub`'s `cover` folder, unmarked. */
private val UNMARKED_COVER = FolderMarkIssue("hub", "cover", FolderMark.EXCLUDED, "unmarked")

/** `hub`'s `lib` folder, unmarked. */
private val UNMARKED_LIB = FolderMarkIssue("hub", "lib", FolderMark.SOURCES, "unmarked")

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
