package org.elixir_lang.sdk.condition

import com.intellij.facet.FacetManager
import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleJdkOrderEntry
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.createTestOpenProjectOptions
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.runBlocking
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.help.RecordingBrowserLauncher
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.read
import org.elixir_lang.mix.DepsCheckerService
import org.elixir_lang.mix.depsStatus
import org.elixir_lang.mix.maskMixPackageManager
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.found.ADD_MODULES
import org.elixir_lang.mix.project.found.CONFIGURE_CHILD_APP_MODULES
import org.elixir_lang.mix.project.found.FoundProjects
import org.elixir_lang.mix.project.found.LEAVE_AS_THEY_ARE
import org.elixir_lang.mix.project.found.ReopenedFolder
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.found.moduleFile
import org.elixir_lang.mix.project.found.modulesXml
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.notification.setup_sdk.banner
import org.elixir_lang.notification.setup_sdk.elixirFile
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.package_manager.DepState
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.choice.analysed
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.sdk.choice.takenInFor
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.condition.rescan as scanAndTell
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.status_bar_widget.ElixirEditorBasedSdkWidget
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import javax.swing.JLabel
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** IntelliJ IDEA, the status bar widget off: one notice per cause, told once per project session. */
class SdkNoticesTest : HeavyTestCase() {
    private lateinit var notices: List<Notification>
    private lateinit var chooser: RecordedChooser
    private lateinit var dialog: ScriptedSdkDialog
    private var dumb: DumbModeTestUtils.EternalTaskShutdownToken? = null

    /** Whether the IDE was dumb as each of the service's notices was posted. */
    private val postedDumb: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())

    override fun setUpProject() {
        super.setUpProject()
        if (getTestName(false) == "TheFirstNoticesAfterOpenWaitForSmartMode") {
            // The first scan, of a project whose modules aren't loaded, is over before indexing starts.
            scanToldEarly()
            dumb = DumbModeTestUtils.startEternalDumbModeTask(project)
        }
    }

    override fun setUp() {
        super.setUp()
        // A fake install's `erl` can't start on Windows, so a deps check here would tell its failure beside the notices.
        disableMixDepsCheck(testRootDisposable)
        notices = notifiedOn(project.messageBus, testRootDisposable) { notification ->
            if (notification.title in TITLES) postedDumb += DumbService.isDumb(project)
            notification
        }
        chooser = RecordedChooser(testRootDisposable)
        dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
    }

    override fun tearDown() = runAll(
        { dumb?.let(DumbModeTestUtils::endEternalDumbModeTask) },
        { super.tearDown() },
    )

    private val fresh = FreshRescans(TITLES + TOOL_MANAGER)

    /** Scans [project] again; the first time, as [FreshRescans.rescan] does. */
    private fun rescan(project: Project = this.project) =
        fresh.rescan(this, project, if (project === this.project) notices else openedNotices)

    /** The service's notices, live or not, in the order posted, from the first [rescan]'s re-tell on. */
    private fun posted(from: List<Notification> = notices): List<Notification> = fresh.after(from).filter { it.title in TITLES }

    /** The service's notices not expired, as their title, lines and links. */
    private fun shown(from: List<Notification> = notices): List<Shown> = posted(from).filterNot(Notification::isExpired).map(::Shown)

    /** A scan between fixture steps, returning once its answer is told: by this scan, or by one the steps asked for. */
    private fun scanToldEarly() = scanAndTell(project)

    /**
     * Shows [notifications] in order as the IDE frame's balloon layout does: a new balloon closes the one on screen from
     * its notification group (`BalloonLayoutImpl.add` merges by group id).
     */
    private fun showAsThePlatformDoes(notifications: List<Notification>) {
        for (notification in notifications) {
            runInEdtAndWait {
                notifications.filter { it !== notification && it.groupId == notification.groupId }.forEach { it.balloon?.hide(true) }
            }
            onScreen(notification)
        }
    }

    fun testOneNoticePerCauseNamesEveryModuleAndSdkWithALineEach() = assertOneNoticePerCause(earlyScan = false)

    /** A scan between fixture steps, as on a slow runner, tells a partial answer the final one tells again. */
    fun testAnEarlierScanLeavesOneNoticePerGroup() = assertOneNoticePerCause(earlyScan = true)

    /** Every cause's notice with a line each, after a scan told once `hub` and `alpha` are made when [earlyScan]. */
    private fun assertOneNoticePerCause(earlyScan: Boolean) {
        elixirModule("hub")
        elixirModule("alpha")
        if (earlyScan) scanToldEarly()
        namingMissing(elixirModule("beta"), "Elixir 1.19.5")
        val (gone, _) = paired("Gone")
        on(elixirModule("gamma"), gone)
        on(elixirModule("delta"), unpaired("Unpaired"))
        on(elixirModule("epsilon"), elixirPairedBy("Paired deleted") { SdkFixtures.commitPairing(it, "Erlang 29.0.6") })
        val (filesGone, filesGoneErlang) = paired("Erlang gone")
        on(elixirModule("zeta"), filesGone)
        deleteOnDisk(filesGoneErlang.homePath!!)
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(gone.homePath!!)

        rescan()

        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_NOT_VALID,
                    listOf(
                        "alpha and hub have no Elixir SDK.",
                        "beta uses Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine.",
                        "gamma uses Elixir SDK 'Gone Elixir', whose home ${gone.homePath} doesn't exist. Was it uninstalled?",
                    ),
                    listOf(CHOOSE_ELIXIR_SDK, EDIT_SDK),
                ),
                Shown(
                    ERLANG_SDK_MISSING,
                    listOf(
                        "Unpaired has no Erlang SDK.",
                        "Paired deleted's Erlang SDK 'Erlang 29.0.6' doesn't exist.",
                        "Erlang gone Elixir's Erlang SDK 'Erlang gone Erlang' has no files: its home ${filesGoneErlang.homePath} doesn't exist.",
                    ),
                    listOf(CHOOSE_ERLANG_SDK),
                ),
            ),
            shown(),
        )
        assertTrue("each is a warning that leaves the Notifications tool window once expired", posted().all {
            it.type == NotificationType.WARNING && it.isRemoveWhenExpired
        })
        val groups = posted().map { it.groupId }
        assertEquals("each is in a group of its own", groups.distinct(), groups)
        assertTrue("each group is registered", groups.all(NotificationGroupManager.getInstance()::isGroupRegistered))
    }

    fun testModulesSharingAReasonAndANameShareALine() = assertModulesSharingAReasonShareALine(earlyScan = false)

    /** A scan told while `on A` has no SDK yet leaves no line of it once it has one. */
    fun testAnEarlierScanLeavesNoStaleLine() = assertModulesSharingAReasonShareALine(earlyScan = true)

    /** Modules sharing a reason share a line, after a scan told once `on A` is made, before its SDK, when [earlyScan]. */
    private fun assertModulesSharingAReasonShareALine(earlyScan: Boolean) {
        for (module in listOf("hub", "alpha", "beta")) namingMissing(elixirModule(module), "Elixir 1.19.5")
        namingMissing(elixirModule("gamma"), "Elixir 1.17.3")
        for (sdk in listOf("A", "B")) {
            val module = elixirModule("on $sdk")
            if (earlyScan && sdk == "A") scanToldEarly()
            on(module, unpaired(sdk))
        }

        rescan()

        assertEquals(
            listOf(
                listOf(
                    "alpha, beta and hub use Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine.",
                    "gamma uses Elixir SDK 'Elixir 1.17.3', which doesn't exist on this machine.",
                ),
                listOf("A and B have no Erlang SDK."),
            ),
            shown().map(Shown::lines),
        )
        assertEquals("no home gone, so nothing to edit", listOf(CHOOSE_ELIXIR_SDK), shown().first().links)
    }

    fun testUmbrellaSdksDifferNamesEachAppAndItsUmbrella() {
        val hub = elixirModule("hub").also { on(it, paired("Hub").first) }
        val beta = elixirModule("beta").also { on(it, paired("Own").first) }
        val alpha = elixirModule("alpha").also { on(it, paired("R&D").first) }
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(beta, alpha))

        rescan()

        assertEquals(
            listOf(
                Shown(
                    UMBRELLA_SDKS_DIFFER,
                    listOf(
                        "alpha uses R&D Elixir; its umbrella hub uses Hub Elixir.",
                        "beta uses Own Elixir; its umbrella hub uses Hub Elixir.",
                        "An umbrella builds with one Elixir SDK.",
                    ),
                    listOf(CHOOSE_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
        val notice = posted().single()
        assertTrue("its names are escaped: ${notice.content}", "R&amp;D" in notice.content)
        assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

        click(notice, CHOOSE_ELIXIR_SDK, project)

        assertEquals(listOf(listOf(alpha, beta)), chooser.chooserAsked)
    }

    fun testUmbrellaSdksDifferExpiresOnceTheAppHasItsUmbrellasSdk() {
        val (hubs, _) = paired("Hub")
        val hub = elixirModule("hub").also { on(it, hubs) }
        val alpha = elixirModule("alpha").also { on(it, paired("Own").first) }
        stageUmbrella(tempDir.createVirtualDir(), hub, listOf(alpha))
        rescan()
        val notice = posted().single()

        on(alpha, hubs)
        rescan()

        assertTrue("the notice expired", notice.isExpired)
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testAnUmbrellasAppsWithNoSdkAreNamedOnceByTheirUmbrella() {
        val hub = umbrella("alpha", "beta").first()

        rescan()

        assertEquals(listOf(Shown(ELIXIR_SDK_NOT_VALID, listOf("hub has no Elixir SDK."), listOf(CHOOSE_ELIXIR_SDK))), shown())
        click(posted().single(), CHOOSE_ELIXIR_SDK, project)
        assertEquals(listOf(listOf(hub)), chooser.chooserAsked)
    }

    fun testDeletingAnUmbrellasSdkNamesTheUmbrellaAlone() {
        val (deleted, _) = paired("Deleted")
        umbrella("alpha", "beta").forEach { on(it, deleted) }
        rescan()

        delete(deleted)
        rescan()

        assertEquals(listOf(listOf("Elixir SDK 'Deleted Elixir' was deleted. hub has no Elixir SDK.")), shown().map(Shown::lines))
    }

    /** Naming hub alone, "Use <name>" still reaches the apps it stands for, or it would split them from hub. */
    fun testUseOnAnUmbrellasNoticeGivesItsAppsTheSdkToo() {
        val (working, _) = paired("Working")
        val modules = umbrella("alpha", "beta")
        modules.forEach { namingMissing(it, "Elixir 1.19.5") }
        clearProjectSdkAfterTheTest()
        rescan()
        assertEquals(
            listOf(listOf("hub uses Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine.")),
            shown().map(Shown::lines),
        )

        click(posted().single(), use(working), project)

        for (module in modules) assertSame(module.name, working, ModuleRootManager.getInstance(module).sdk)
        rescan()
        assertEquals(emptyList<Shown>(), shown())
    }

    /** hub reads the project SDK and alpha names its own: "Use <name>" gives alpha hub's entry, not one of its own. */
    fun testUseOnASplitUmbrellaWithNoValidSdkMakesItWhole() {
        val (working, _) = paired("Working")
        val (hub, alpha) = umbrella("alpha")
        namingMissing(alpha, "Elixir 1.19.5")
        clearProjectSdkAfterTheTest()
        rescan()
        val notice = posted().single { it.title == ELIXIR_SDK_NOT_VALID }

        click(notice, use(working), project)

        assertSame(working, ProjectRootManager.getInstance(project).projectSdk)
        assertEquals(List(2) { ElixirSdkAssignment.Entry.Inherited }, read { listOf(hub, alpha).map(ElixirSdkAssignment::entry) })
        rescan()
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testConfigureFromOnAnUmbrellasNoticeGivesItsAppsTheSdkToo() {
        mise.pinsTheOffer()
        val modules = umbrella("alpha", "beta")
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescan()
        onScreen(posted().single())
        ToolManagerSdkCheckerService.getInstance(project)
        SdkFixtures.waitUntil("mise's offer") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }
        // The SDKs the click registers.
        val table = SdkFixtures.TableSnapshot()

        try {
            click(posted().last(), CONFIGURE_FROM_MISE, project)

            SdkFixtures.waitUntil("hub is configured") { ModuleRootManager.getInstance(modules.first()).sdk != null }
            assertEquals("one SDK for hub and its apps", 1, modules.map { ModuleRootManager.getInstance(it).sdk }.distinct().size)
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    /** The umbrella `hub`, with the apps named [apps], none with an SDK, hub first. */
    private fun umbrella(vararg apps: String): List<Module> {
        val hub = elixirModule("hub")
        val modules = apps.map(::elixirModule)
        stageUmbrella(tempDir.createVirtualDir(), hub, modules)
        return listOf(hub) + modules
    }

    fun testDeletingAnElixirSdkInUseTellsItWasDeletedNamingItsModules() {
        val (deleted, _) = paired("Deleted")
        val hub = elixirModule("hub").also { on(it, deleted) }
        on(elixirModule("alpha"), deleted)
        val file = elixirFile(hub, tempDir.createVirtualDir())
        rescan()

        delete(deleted)
        rescan()

        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_NOT_VALID,
                    listOf("Elixir SDK 'Deleted Elixir' was deleted. alpha and hub have no Elixir SDK."),
                    listOf(CHOOSE_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
        assertEquals("today's banner", "hub's Elixir SDK 'Deleted Elixir' doesn't exist.", banner(project, file).text)
    }

    fun testDeletingAnElixirSdkWhoseHomeIsGoneTellsItWasDeleted() {
        val (gone, _) = paired("Gone")
        on(elixirModule("hub"), gone)
        deleteOnDisk(gone.homePath!!)
        rescan()

        delete(gone)
        rescan()

        assertEquals(listOf(listOf("Elixir SDK 'Gone Elixir' was deleted. hub has no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testADeletionNoticeWaitsForTheModalDialogToClose() {
        val (deleted, _) = paired("Deleted")
        on(elixirModule("hub"), deleted)
        rescan()

        SdkFixtures.inADialog {
            delete(deleted)
            rescan()
            SdkFixtures.settle()

            assertEquals("nothing told while the dialog is open", emptyList<Notification>(), posted())
        }
        // Deleting the SDK also has its homes' versions forgotten, which can ask for a scan that then tells it.
        SdkFixtures.waitUntil("the deletion is told once the dialog closes") { shown().isNotEmpty() }
        rescan()

        assertEquals(listOf(listOf("Elixir SDK 'Deleted Elixir' was deleted. hub has no Elixir SDK.")), shown().map(Shown::lines))
        assertEquals("told once", 1, posted().size)
    }

    /** The project's first notice, as [testTheFirstNoticesAfterOpenWaitForSmartMode]'s is. */
    fun testADeletionNoticeHeldByADialogAlsoWaitsForSmartMode() {
        val (deleted, _) = paired("Deleted")
        on(elixirModule("hub"), deleted)
        rescan()
        dumb = DumbModeTestUtils.startEternalDumbModeTask(project)

        SdkFixtures.inADialog {
            delete(deleted)
            rescan()
        }
        dispatchForAWhile(millis = 1_000)
        assertTrue("still dumb", DumbService.isDumb(project))
        assertEquals("no notice while dumb", emptyList<Notification>(), posted())

        DumbModeTestUtils.endEternalDumbModeTaskAndWaitForSmartMode(project, dumb!!)
        dumb = null
        SdkFixtures.waitUntil("the deletion is told once smart") { shown().isNotEmpty() }

        assertEquals(listOf(listOf("Elixir SDK 'Deleted Elixir' was deleted. hub has no Elixir SDK.")), shown().map(Shown::lines))
        assertEquals("posted once smart", listOf(false), postedDumb)
    }

    fun testACauseDroppedWhileHeldIsNeverTold() {
        val (deleted, _) = paired("Back")
        on(elixirModule("hub"), deleted)
        rescan()

        SdkFixtures.inADialog {
            delete(deleted)
            rescan()
            SdkFixtures.pairedInTable(deleted.name, erlangName = "Back again Erlang", add = { SdkFixtures.register(it, testRootDisposable) })
            rescan()
        }
        SdkFixtures.settle()

        assertEquals("nothing told", emptyList<Notification>(), posted())
    }

    /** Added back by the OK that closes the dialog, so before a scan answers it: the deletion is never told. */
    fun testACauseDroppedAsTheDialogClosesIsNeverTold() {
        val (deleted, _) = paired("Back")
        on(elixirModule("hub"), deleted)
        rescan()

        SdkFixtures.inADialog {
            delete(deleted)
            rescan()
            SdkFixtures.pairedInTable(deleted.name, erlangName = "Back again Erlang", add = { SdkFixtures.register(it, testRootDisposable) })
        }
        SdkFixtures.settle()
        rescan()

        assertEquals("nothing told", emptyList<Notification>(), posted())
    }

    fun testDeletingAPairedErlangSdkTellsItWasDeletedNamingEveryElixirSdkLeftWithoutIt() {
        val asked = noAsk()
        val (a, erlang) = paired("A")
        val b = pairedWith("B Elixir", erlang)
        val hub = elixirModule("hub").also { on(it, b) }
        on(elixirModule("alpha"), a)
        val file = elixirFile(hub, tempDir.createVirtualDir())
        rescan()

        delete(erlang)
        rescan()

        assertEquals("no dialog", emptyList<String>(), asked.events)
        assertEquals(
            listOf(
                Shown(
                    ERLANG_SDK_MISSING,
                    listOf("Erlang SDK 'A Erlang' was deleted. A Elixir and B Elixir have no Erlang SDK."),
                    listOf(CHOOSE_ERLANG_SDK),
                ),
            ),
            shown(),
        )
        assertEquals("today's banner", "Elixir SDK 'B Elixir' has no Erlang SDK.", banner(project, file).text)
        click(posted().single(), CHOOSE_ERLANG_SDK, project)
        assertEquals("the first SDK's page", listOf(ScriptedSdkDialog.Opened(a.name, made = false)), dialog.opened)
    }

    fun testAnErlangRenamedThenDeletedBeforeThePassTellsItWasDeleted() {
        val asked = noAsk()
        val (elixir, erlang) = paired("Renamed")
        on(elixirModule("hub"), elixir)
        rescan()

        // The pass that repairs the Elixir SDK's pairing waits for the EDT, so it hasn't run when the SDK goes.
        delete(SdkFixtures.renameInTable(erlang.name, "Renamed Erlang renamed"))
        rescan()

        assertEquals("no dialog", emptyList<String>(), asked.events)
        assertEquals(
            listOf(listOf("Erlang SDK 'Renamed Erlang renamed' was deleted. Renamed Elixir has no Erlang SDK.")),
            shown().map(Shown::lines),
        )
    }

    fun testAStaleNamedPairingAtTheDeletedHomeTellsItWasDeleted() {
        val asked = noAsk()
        val home = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val erlang = erlangAt("Stale Erlang", home)
        val elixir = elixirPairedBy("Stale Elixir") {
            SdkFixtures.commitPairing(it, "Stale name", home)
            ElixirSdkPathConfigurator.configure(it)
        }
        on(elixirModule("hub"), elixir)
        rescan()
        assertTrue("precondition: it runs on the SDK at its home", SdkConditions.of(elixir) is SdkCondition.Runs)

        delete(erlang)
        rescan()

        assertEquals("no dialog", emptyList<String>(), asked.events)
        assertEquals(
            listOf(listOf("Erlang SDK 'Stale Erlang' was deleted. Stale Elixir has no Erlang SDK.")),
            shown().map(Shown::lines),
        )
    }

    fun testDeletingAnErlangSdkTellsEachRefusedElixirSdkOnIt() {
        val asked = noAsk()
        val (filesGone, filesGoneErlang) = paired("Files gone")
        on(elixirModule("alpha"), filesGone)
        val (homeGone, working) = paired("Home gone")
        on(elixirModule("hub"), homeGone)
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(filesGoneErlang.homePath!!)
        deleteOnDisk(homeGone.homePath!!)
        rescan()

        delete(filesGoneErlang)
        delete(working)
        rescan()

        assertEquals("no dialog", emptyList<String>(), asked.events)
        assertEquals(
            listOf(
                Shown(
                    ERLANG_SDK_MISSING,
                    listOf(
                        "Erlang SDK 'Files gone Erlang' was deleted. Files gone Elixir has no Erlang SDK.",
                        "Erlang SDK 'Home gone Erlang' was deleted. Home gone Elixir has no Erlang SDK.",
                    ),
                    listOf(CHOOSE_ERLANG_SDK),
                ),
            ),
            shown(),
        )
    }

    fun testDeletingAnErlangSdkWithASecondAtItsHomeTellsNothing() {
        val asked = noAsk()
        val (elixir, erlang) = paired("Twin")
        erlangAt("Twin second Erlang", erlang.homePath!!)
        on(elixirModule("hub"), elixir)
        rescan()

        delete(erlang)
        rescan()

        assertEquals("no dialog", emptyList<String>(), asked.events)
        assertEquals("no notice", emptyList<Shown>(), shown())
        assertTrue("still runs", SdkConditions.of(elixir) is SdkCondition.Runs)
    }

    fun testAnElixirSdkThenRefusedForAnotherErlangSdksFilesIsToldThat() {
        val (elixir, erlang) = paired("Twin gone")
        val second = erlangAt("Twin gone second Erlang", erlang.homePath!!)
        on(elixirModule("hub"), elixir)
        deleteOnDisk(erlang.homePath!!)
        rescan()

        delete(erlang)
        rescan()

        assertEquals(
            listOf(listOf("Twin gone Elixir's Erlang SDK '${second.name}' has no files: its home ${second.homePath} doesn't exist.")),
            shown().map(Shown::lines),
        )
    }

    fun testAReferenceMissingAtOpenKeepsItsLine() {
        namingMissing(elixirModule("beta"), "Elixir 1.19.5")
        val (deleted, _) = paired("Deleted")
        on(elixirModule("hub"), deleted)
        rescan()

        delete(deleted)
        rescan()

        assertTrue(
            "beta's line: ${shown()}",
            "beta uses Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine." in shown().single().lines,
        )
    }

    fun testAnSdkCancelledInItsDialogIsNotADeletion() {
        val (_, erlang) = paired("Working")
        val hub = elixirModule("hub")
        namingMissing(hub, "Cancelled Elixir")
        rescan()
        val cancelled = SdkFixtures.commitPairing(SdkFixtures.elixirSdk("Cancelled Elixir", SdkFixtures.elixirHome("1.18.4")), erlang)
        SdkFixtures.loadHome(cancelled)

        takenInFor(cancelled, made = true) {
            rescan()
            assertTrue(
                "precondition: hub runs on it",
                project.service<ProjectSdkConditions>().latest.value?.modules?.get("hub") is SdkCondition.Runs,
            )
            false
        }
        rescan()

        assertEquals(
            listOf(listOf("hub uses Elixir SDK 'Cancelled Elixir', which doesn't exist on this machine.")),
            shown().map(Shown::lines),
        )
    }

    /** A deletion is told by its notice alone. */
    fun testEachConditionIsToldOnce() {
        val appTitles = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title }
        val (deleted, _) = paired("Deleted")
        on(elixirModule("hub"), deleted)
        rescan()

        delete(deleted)
        rescan()

        assertEquals(listOf(ELIXIR_SDK_NOT_VALID), fresh.after(notices).map(Notification::getTitle) + synchronized(appTitles) { appTitles.toList() })
    }

    fun testANullOrUnreachableHomeSaysSo() {
        val (_, erlang) = paired("Erlang for both")
        removeTheDistribution()
        val homeless = elixirOn("No home", null, erlang)
        on(elixirModule("hub"), homeless)
        val wsl = elixirOn("WSL Elixir", WSL_ELIXIR_HOME, erlang)
        on(elixirModule("alpha"), wsl)
        val wslErlang = erlang("WSL Erlang", WSL_ERLANG_HOME)
        on(elixirModule("beta"), elixirPairedBy("Paired WSL") { SdkFixtures.commitPairing(it, wslErlang) })

        rescan()

        assertEquals(
            listOf(
                listOf(
                    "alpha uses Elixir SDK 'WSL Elixir', whose home is in WSL distribution '$DISTRIBUTION', which is not installed.",
                    "hub uses Elixir SDK 'No home', whose home doesn't exist.",
                ),
                listOf(
                    "Paired WSL's Erlang SDK 'WSL Erlang' has no files: its home is in WSL distribution '$DISTRIBUTION', which is not installed.",
                ),
            ),
            shown().map(Shown::lines),
        )
    }

    fun testAfterOpenWithAMixProjectTheDepsCheckPostsNothingBesideTheNotices() {
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        val none = elixirModule("hub")
        val missing = elixirModule("alpha").also { namingMissing(it, "Elixir 1.19.5") }
        val unpaired = elixirModule("beta")
            .also { on(it, unpaired("Unpaired")) }
        val (_, erlang) = paired("Erlang for the homeless")
        val homeless = elixirOn("No home", null, erlang)
        val nullHome = elixirModule("gamma").also { on(it, homeless) }
        val (deleted, _) = paired("Deleted")
        val homeGone = elixirModule("delta").also { on(it, deleted) }
        val appTitles = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title }
        val roots = listOf(none, missing, unpaired, nullHome, homeGone).map { module ->
            val root = createTempDir(module.name)
            File(root, "mix.exs").writeText("defmodule ${module.name.replaceFirstChar(Char::uppercase)}.MixProject do\nend\n")
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)!!.also { PsiTestUtil.addContentRoot(module, it) }
        }
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(deleted.homePath!!)

        rescan()
        MixSyncTestHelpers.runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("test", full = true) }
        dispatchForAWhile()

        assertEquals(
            "the check read each root",
            roots.map { it.url }.toSet(),
            project.service<DepsCheckerService>().statusCacheKeys.intersect(roots.map { it.url }.toSet()),
        )
        assertEquals(listOf(ELIXIR_SDK_NOT_VALID, ERLANG_SDK_MISSING), shown().map(Shown::title))
        assertEquals(
            "nothing beside them",
            emptyList<String>(),
            synchronized(notices) { notices.filterNot { it.title in TITLES }.map { "${it.groupId}: ${it.title}" } } +
                synchronized(appTitles) { appTitles.toList() },
        )
    }

    fun testTheFirstNoticesAfterOpenWaitForSmartMode() {
        elixirModule("hub")
        val conditions = project.service<ProjectSdkConditions>()
        val rescan = ApplicationManager.getApplication().executeOnPooledThread { runBlocking { conditions.rescan() } }

        SdkFixtures.waitUntil("latest holds hub while dumb") { conditions.latest.value?.modules?.containsKey("hub") == true }
        elixirModule("alpha")
        SdkFixtures.waitUntil("latest holds alpha, added while dumb") { conditions.latest.value?.modules?.containsKey("alpha") == true }
        dispatchForAWhile(millis = 1_000)
        assertTrue("still dumb", DumbService.isDumb(project))
        assertEquals("no notice while dumb", emptyList<Notification>(), posted())

        DumbModeTestUtils.endEternalDumbModeTaskAndWaitForSmartMode(project, dumb!!)
        dumb = null
        SdkFixtures.waitUntil("rescan returns", condition = rescan::isDone)
        rescan.get(0, TimeUnit.SECONDS)

        assertEquals(listOf(listOf("alpha and hub have no Elixir SDK.")), shown().map(Shown::lines))
        assertEquals("posted once smart", listOf(false), postedDumb)
    }

    fun testADismissedNoticeStaysAway() {
        elixirModule("hub")
        rescan()
        posted().single().expire()

        // A plain module added is a change the service scans for, and changes no member.
        doCreateRealModule("plain")
        rescan()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals(1, posted().size)
    }

    fun testADismissedNoticeStaysAwayWhenAMemberIsFixed() {
        val hub = elixirModule("hub")
        elixirModule("alpha")
        rescan()
        posted().single().expire()

        on(hub, paired("Working").first)
        rescan()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals(1, posted().size)
    }

    fun testANoticeWhoseBalloonClosedStaysAwayWhenAMemberIsFixed() {
        val hub = elixirModule("hub")
        elixirModule("alpha")
        rescan()
        val first = posted().single()
        val balloon = onScreen(first)
        runInEdtAndWait { balloon.hide() }

        on(hub, paired("Working").first)
        rescan()

        assertEquals("one notice posted", 1, posted().size)
        assertFalse("still in the Notifications tool window", first.isExpired)
    }

    fun testTwoCausesToldInOneScanStayOpenOnceBothShow() {
        val hub = elixirModule("hub")
        elixirModule("alpha")
        on(elixirModule("beta"), unpaired("Unpaired"))
        rescan()
        val told = posted()
        assertEquals(listOf(ELIXIR_SDK_NOT_VALID, ERLANG_SDK_MISSING), told.map(Notification::getTitle))

        showAsThePlatformDoes(told)

        assertTrue("both still open once the second shows", told.all { it.balloon != null })
        on(hub, paired("Working").first)
        rescan()
        assertEquals(
            "the open notice is replaced by one naming the rest",
            listOf(listOf("alpha has no Elixir SDK.")),
            shown().filter { it.title == ELIXIR_SDK_NOT_VALID }.map(Shown::lines),
        )
    }

    fun testANewMemberReplacesAnOpenNoticeWithOneNamingAll() {
        elixirModule("hub")
        rescan()
        val first = posted().single()
        onScreen(first)

        elixirModule("alpha")
        rescan()

        assertTrue("the first expired", first.isExpired)
        assertEquals(listOf(listOf("alpha and hub have no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testANewMemberTellsADismissedNoticeAgainNamingAll() {
        elixirModule("hub")
        rescan()
        posted().single().expire()

        elixirModule("alpha")
        rescan()

        assertEquals(listOf(listOf("alpha and hub have no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testAMemberFixedReplacesAnOpenNoticeWithOneNamingTheRest() {
        val hub = elixirModule("hub")
        elixirModule("alpha")
        rescan()
        val first = posted().single()
        onScreen(first)

        on(hub, paired("Working").first)
        rescan()

        assertTrue("the first expired", first.isExpired)
        assertEquals(listOf(listOf("alpha has no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testAFixedConditionExpiresItsNoticeAndItsReturnIsToldAgain() {
        val hub = elixirModule("hub")
        rescan()
        val first = posted().single()

        on(hub, paired("Working").first)
        rescan()

        assertTrue("the notice expired", first.isExpired)
        assertEquals(emptyList<Shown>(), shown())

        ModuleRootModificationUtil.setModuleSdk(hub, null)
        rescan()

        assertEquals(listOf(listOf("hub has no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testAReopenedProjectTellsAStandingConditionAgain() {
        val root = createTempDir("reopened").toPath()
        var opened = openProject(root)
        newElixirModule(opened, root, "hub")
        rescan(opened)
        val first = posted(openedNotices).single()
        assertEquals("hub has no Elixir SDK.", first.content)
        first.expire()
        PlatformTestUtil.saveProject(opened)
        close(opened)

        opened = openProject(root)
        rescan(opened)

        assertEquals(listOf(listOf("hub has no Elixir SDK.")), shown(openedNotices).map(Shown::lines))
    }

    fun testNoToolManagerAnswerGivesNoMiseLinkAndItsLaterOfferIsAddedToAnOpenNotice() {
        val mise = FakeToolManager().install(testRootDisposable)
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        PsiTestUtil.addContentRoot(hub, tempDir.createVirtualDir())
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescan()
        val first = posted().single()
        assertEquals("no mise link before the tool manager answers", listOf(CHOOSE_ELIXIR_SDK), Shown(first).links)
        onScreen(first)

        ToolManagerSdkCheckerService.getInstance(project)

        SdkFixtures.waitUntil("mise's offer added") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }
        assertTrue("the first expired", first.isExpired)
        assertEquals(listOf(listOf("hub has no Elixir SDK.")), shown().map(Shown::lines))
    }

    /** Replaced, it would lose a click made as it goes. */
    fun testAToolManagerWithNothingToOfferLeavesAnOpenNoticeAsItIs() {
        mise.answer = { null }
        folderOf(elixirModule("hub"))
        rescan()
        val first = posted().single()
        onScreen(first)

        rescanPins()

        assertFalse("the notice stays open", first.isExpired)
        assertEquals(listOf(first), posted())
    }

    fun testElixirSdkNotValidsChooseAsksTheChooserForItsModulesOnlyOnceClicked() {
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        on(elixirModule("beta"), unpaired("Unpaired"))
        rescan()
        assertEquals("no ask before a click", emptyList<List<Module>>(), chooser.chooserAsked)

        click(posted().first { it.title == ELIXIR_SDK_NOT_VALID }, CHOOSE_ELIXIR_SDK, project)

        assertEquals(listOf(listOf(alpha, hub)), chooser.chooserAsked)
    }

    /** Modules "m01" and on, [count] of them. */
    private fun modules(count: Int): List<Module> = (1..count).map { elixirModule("m%02d".format(it)) }

    fun testElixirSdkNotValidNamesFiveModules() {
        modules(5)
        rescan()

        assertEquals(listOf("m01, m02, m03, m04 and m05 have no Elixir SDK."), shown().single().lines)
    }

    fun testElixirSdkNotValidCountsASixthModuleWhateverItsReason() {
        val modules = modules(12)
        modules.drop(6).forEach { namingMissing(it, "Elixir 1.19.5") }
        rescan()

        assertEquals(
            listOf(
                "m01, m02, m03, m04, m05 and 1 more have no Elixir SDK.",
                "m07, m08, m09, m10, m11 and 1 more use Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine.",
            ),
            shown().single().lines,
        )
    }

    fun testElixirSdkNotValidOfManyModulesNamesFiveAndItsLinkActsOnAll() {
        val modules = modules(62)
        rescan()

        assertEquals(listOf("m01, m02, m03, m04, m05 and 57 more have no Elixir SDK."), shown().single().lines)
        click(posted().single(), CHOOSE_ELIXIR_SDK, project)
        assertEquals(listOf(modules), chooser.chooserAsked)
    }

    fun testChooseElixirSdkFocusesTheNewestMadeModule() {
        val folder = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(elixirModule("hub"), folder)
        project.service<SeenMixProjects>().seed(emptyList())
        // The last made is neither the first nor the last by name.
        for (name in listOf("alpha", "gamma", "beta")) {
            WriteAction.run<Throwable> { VfsUtil.saveText(folder.createChildDirectory(this, name).createChildData(this, "mix.exs"), mixExs(name)) }
            onPooledThread { runBlocking { FoundProjects(project).makeAtOpen() } }
        }
        rescan()

        click(posted().first { it.title == ELIXIR_SDK_NOT_VALID }, CHOOSE_ELIXIR_SDK, project)

        assertEquals(listOf(listOf("alpha", "beta", "gamma", "hub")), chooser.chooserAsked.map { asked -> asked.map(Module::getName) })
        assertEquals(listOf("beta"), chooser.chooserFocused.map { it?.name })
    }

    fun testElixirSdkNotValidsEditSdkOpensItsFirstGoneHomesSdksPage() {
        elixirModule("alpha")
        val (a, _) = paired("A gone")
        on(elixirModule("gamma"), a)
        val (b, _) = paired("B gone")
        on(elixirModule("beta"), b)
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(a.homePath!!)
        deleteOnDisk(b.homePath!!)
        rescan()

        click(posted().single(), EDIT_SDK, project)

        assertEquals("the SDK of the first module its home names", listOf(ScriptedSdkDialog.Opened(b.name, made = false)), dialog.opened)
        assertEquals("no ask", emptyList<List<Module>>(), chooser.chooserAsked)
    }

    fun testErlangSdkMissingsChooseErlangSdkOpensItsFirstElixirSdksPage() {
        on(elixirModule("hub"), unpaired("B unpaired"))
        on(elixirModule("alpha"), unpaired("A unpaired"))
        rescan()

        click(posted().single(), CHOOSE_ERLANG_SDK, project)

        assertEquals(listOf(ScriptedSdkDialog.Opened("A unpaired", made = false)), dialog.opened)
        assertEquals("no settings opened", emptyList<Pair<Project?, SettingsPage>>(), chooser.settingsOpened)
        assertEquals("no ask", emptyList<List<Module>>(), chooser.chooserAsked)
    }

    /** A dismissed notice kept in the Notifications tool window opens the page of the SDK its cause names now. */
    fun testADismissedErlangSdkMissingsChooseErlangSdkOpensTheElixirSdkItNamesNowOnceTheFirstIsRemoved() {
        on(elixirModule("hub"), unpaired("B unpaired"))
        val alpha = elixirModule("alpha")
        val a = unpaired("A unpaired")
        on(alpha, a)
        rescan()
        val first = posted().single()

        on(alpha, paired("Working").first)
        WriteAction.runAndWait<Throwable> { ProjectJdkTable.getInstance().removeJdk(a) }
        rescan()
        click(first, CHOOSE_ERLANG_SDK, project)

        assertEquals("one notice posted", 1, posted().size)
        assertEquals(listOf(ScriptedSdkDialog.Opened("B unpaired", made = false)), dialog.opened)
    }

    /** A dismissed notice kept in the Notifications tool window asks the chooser for the modules its cause names now. */
    fun testADismissedElixirSdkNotValidsChooseAsksForTheModulesItNamesNowOnceOneIsFixed() {
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        rescan()
        val first = posted().single()

        on(alpha, paired("Working").first)
        rescan()
        click(first, CHOOSE_ELIXIR_SDK, project)

        assertEquals("one notice posted", 1, posted().size)
        assertEquals(listOf(listOf(hub)), chooser.chooserAsked)
    }

    /** A dismissed notice kept in the Notifications tool window configures only the modules its cause names now. */
    fun testADismissedElixirSdkNotValidsConfigureFromLeavesAModuleFixedSinceAlone() {
        val mise = FakeToolManager().install(testRootDisposable)
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        PsiTestUtil.addContentRoot(hub, tempDir.createVirtualDir())
        val alpha = elixirModule("alpha")
        PsiTestUtil.addContentRoot(alpha, tempDir.createVirtualDir())
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescan()
        // On screen, so the offer replaces it with a notice that holds the offer's link and is then dismissed.
        onScreen(posted().single())
        ToolManagerSdkCheckerService.getInstance(project)
        SdkFixtures.waitUntil("mise's offer for both") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }
        val first = posted().last()
        val working = paired("Working").first
        // The SDKs the click registers.
        val table = SdkFixtures.TableSnapshot()

        try {
            on(alpha, working)
            rescan()
            click(first, CONFIGURE_FROM_MISE, project)

            assertSame("none posted after it", first, posted().last())
            SdkFixtures.waitUntil("hub is configured") { ModuleRootManager.getInstance(hub).sdk != null }
            assertEquals("alpha left on its own SDK", working.name, ModuleRootManager.getInstance(alpha).sdk?.name)
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    /** A dismissed notice kept in the Notifications tool window configures from the tool manager its link names alone. */
    fun testADismissedElixirSdkNotValidsConfigureFromLeavesAnotherToolManagersPinsAlone() {
        val asdf = FakeToolManager("asdf", "asdf")
        FakeToolManager.install(testRootDisposable, mise, asdf)
        mise.pinsTheOffer()
        asdf.pinsTheOffer()
        val hub = elixirModule("hub")
        toolManagerRoot(hub)
        rescanPins()
        val notice = posted().single()
        assertEquals("precondition: its links", listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK), Shown(notice).links)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(asdf.name, environment = false))
        rescanPins()
        assertSame("precondition: the notice kept", notice, posted().single())
        // The SDKs a click that configures registers.
        val table = SdkFixtures.TableSnapshot()

        try {
            click(notice, CONFIGURE_FROM_MISE, project)
            dispatchForAWhile(2_000)

            assertNothingWritten(hub)
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    /** As a kept Erlang SDK missing does, a kept Elixir SDK not valid opens the gone home its cause names now. */
    fun testADismissedElixirSdkNotValidsEditSdkOpensTheGoneHomeItNamesNowOnceTheFirstIsFixed() {
        val (a, _) = paired("A gone")
        val alpha = elixirModule("alpha")
        on(alpha, a)
        val (b, _) = paired("B gone")
        on(elixirModule("beta"), b)
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(a.homePath!!)
        deleteOnDisk(b.homePath!!)
        rescan()
        val first = posted().single()

        on(alpha, paired("Working").first)
        rescan()
        click(first, EDIT_SDK, project)

        assertEquals("one notice posted", 1, posted().size)
        assertEquals(listOf(ScriptedSdkDialog.Opened(b.name, made = false)), dialog.opened)
    }

    /** A kept Elixir SDK not valid that names no gone home since its one was fixed opens no page. */
    fun testADismissedElixirSdkNotValidsEditSdkOpensNoPageOnceItNamesNoGoneHome() {
        val (a, _) = paired("A gone")
        val alpha = elixirModule("alpha")
        on(alpha, a)
        elixirModule("beta")
        deleteOnDisk(a.homePath!!)
        rescan()
        val first = posted().single()

        on(alpha, paired("Working").first)
        rescan()
        click(first, EDIT_SDK, project)

        assertEquals("one notice posted", 1, posted().size)
        assertEquals(emptyList<ScriptedSdkDialog.Opened>(), dialog.opened)
    }

    fun testAnOtpMismatchGetsOneNoticePerSdkWithItsLinks() {
        val (mismatched, _) = otpMismatched()
        val hub = elixirModule("hub").also { on(it, mismatched) }
        val alpha = elixirModule("alpha").also { on(it, mismatched) }
        on(elixirModule("beta"), paired("Working").first)

        rescan()

        assertEquals(
            listOf(
                Shown(
                    OTP_VERSION_MISMATCH,
                    listOf("$OTP_MISMATCH Mix may fail to start."),
                    listOf(CHOOSE_ELIXIR_SDK, CHOOSE_ERLANG_SDK, DONT_WARN),
                ),
            ),
            shown(),
        )
        assertEquals("no ask before a click", emptyList<List<Module>>(), chooser.chooserAsked)

        click(posted().single(), CHOOSE_ELIXIR_SDK, project)
        assertEquals("the covered modules on that SDK", listOf(listOf(alpha, hub)), chooser.chooserAsked)

        click(posted().single(), CHOOSE_ERLANG_SDK, project)
        assertEquals("its Elixir SDK's page", listOf(ScriptedSdkDialog.Opened(mismatched.name, made = false)), dialog.opened)
        assertEquals("no settings opened", emptyList<Pair<Project?, SettingsPage>>(), chooser.settingsOpened)
    }

    fun testDontWarnForThisSdkExpiresItsNoticeHereAndInAnotherProjectOnTheSdk() {
        val (mismatched, _) = otpMismatched()
        on(elixirModule("hub"), mismatched)
        val root = createTempDir("other").toPath()
        var other = openProject(root)
        newElixirModule(other, root, "other_hub", mismatched)
        rescan()
        rescan(other)
        val here = posted().single()
        val there = posted(openedNotices).single()

        click(here, DONT_WARN, project)
        rescan()
        rescan(other)

        assertTrue("its notice expired", here.isExpired)
        assertEquals(emptyList<Shown>(), shown())
        assertTrue("the other project's notice expired at its next scan", there.isExpired)

        PlatformTestUtil.saveProject(other)
        close(other)
        other = openProject(root)
        rescan(other)

        assertEquals("nothing at the other's reopen", emptyList<Notification>(), posted(openedNotices))
    }

    /** "Don't warn for this SDK", clicked on a notice kept after its SDK is renamed, still quiets that SDK. */
    fun testDontWarnForThisSdkFollowsTheSdksRename() {
        val (mismatched, _) = otpMismatched()
        on(elixirModule("hub"), mismatched)
        rescan()
        val kept = posted().single()

        try {
            SdkFixtures.renameInTable(mismatched.name, "Renamed Mismatched")
            click(kept, DONT_WARN, project)
            rescan()

            assertEquals(emptyList<Shown>(), shown().filter { it.title == OTP_VERSION_MISMATCH })
        } finally {
            SdkFixtures.clearRenames()
        }
    }

    fun testABrokenClasspathGetsOneNoticeWhoseRefreshReReadsTheSdksItNamesAlone() {
        val broken = pairedWithABrokenClasspath("Broken")
        val (other, _) = paired("Other")
        val marker = SdkFixtures.addedRoot()
        SdkFixtures.commit(other) { addRoot(marker, OrderRootType.CLASSES) }
        on(elixirModule("hub"), broken)
        on(elixirModule("alpha"), other)

        rescan()

        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_WARNING,
                    listOf(
                        "Elixir SDK 1.18.4: Missing Elixir ebin paths or classpath entries; " +
                            "Erlang SDK classpath entries missing - reopen SDK settings to fix.",
                    ),
                    listOf(REFRESH_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
        val notice = posted().single()
        assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

        click(notice, REFRESH_ELIXIR_SDK, project)

        assertFalse("its class roots read again", broken.rootProvider.getFiles(OrderRootType.CLASSES).isEmpty())
        assertTrue("an SDK it doesn't name left as it was", marker in other.rootProvider.getFiles(OrderRootType.CLASSES))
        SdkFixtures.waitUntil("the scan the click asks for expires the notice") { notice.isExpired }
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testRefreshElixirSdkGivesTheElixirSdkItsErlangSdksRefreshedClasspath() {
        val (elixir, erlang) = paired("Both")
        breakClasspath(elixir)
        breakClasspath(erlang)
        on(elixirModule("hub"), elixir)

        rescan()
        val notice = posted().single()

        click(notice, REFRESH_ELIXIR_SDK, project)

        assertTrue(
            "the Elixir SDK's class roots hold its Erlang SDK's, read again first",
            SdkFixtures.hasErlangClasspath(elixir, erlang),
        )
        SdkFixtures.waitUntil("the scan the click asks for expires the notice") { notice.isExpired }
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testABrokenClasspathIsNotToldForAnSdkWhoseHomeIsGone() {
        val (gone, _) = paired("Gone")
        breakClasspath(gone)
        on(elixirModule("hub"), gone)
        deleteOnDisk(gone.homePath!!)

        rescan()

        assertEquals(listOf(ELIXIR_SDK_NOT_VALID), shown().map(Shown::title))
    }

    fun testAnUnmarkedFolderGetsOneNoticeWhoseReconfigureNowMarksIt() {
        val hub = elixirModule("hub").also { on(it, paired("Working").first) }
        mixRoot(hub, "test")

        rescan()

        assertEquals(
            listOf(
                Shown(
                    PROJECT_STRUCTURE_SUBOPTIMAL,
                    listOf(
                        "test/ is not marked as ${FolderMark.TEST_SOURCES.displayName} in module 'hub'. " +
                            "Some code insight features may not work correctly.",
                    ),
                    listOf(RECONFIGURE_NOW, DONT_ASK_AGAIN),
                ),
            ),
            shown(),
        )
        val notice = posted().single()
        assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

        click(notice, RECONFIGURE_NOW, project)

        assertTrue(
            "the missing mark added",
            ModuleRootManager.getInstance(hub).contentEntries.single().sourceFolders.single { it.url.endsWith("/test") }.isTestSource,
        )
        SdkFixtures.waitUntil("the scan the click asks for expires the notice") { notice.isExpired }
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testAFolderThatIsAnotherModulesContentRootGetsNoNotice() {
        val hub = elixirModule("hub").also { on(it, paired("Working").first) }
        val root = mixRoot(hub, "web")
        PsiTestUtil.addContentRoot(createModule("web"), root.findChild("web")!!)

        rescan()

        assertEquals(emptyList<Shown>(), shown())
    }

    fun testUnmarkedFoldersAcrossModulesShareOneNotice() {
        mixRoot(elixirModule("hub"), "test", "lib")
        mixRoot(elixirModule("alpha"), "test")

        rescan()

        assertEquals(
            listOf(listOf("3 folder mark issues across 2 modules. Some code insight features may not work correctly.")),
            shown().filter { it.title == PROJECT_STRUCTURE_SUBOPTIMAL }.map(Shown::lines),
        )
    }

    fun testDontAskAgainHoldsInThisProjectAcrossAReopenAndNotInAnother() {
        mixRoot(elixirModule("hub").also { on(it, paired("Working").first) }, "test")
        val root = createTempDir("held").toPath()
        var held = openProject(root)
        newMixModule(held, root, "other_hub")
        rescan(held)
        rescan()
        val notice = posted(openedNotices).single { it.title == PROJECT_STRUCTURE_SUBOPTIMAL }

        click(notice, DONT_ASK_AGAIN, held)

        assertTrue("its notice expired", notice.isExpired)
        rescan(held)
        assertEquals("not told again", 1, posted(openedNotices).count { it.title == PROJECT_STRUCTURE_SUBOPTIMAL })
        assertEquals(
            "another open project with an unmarked folder is still told",
            listOf(PROJECT_STRUCTURE_SUBOPTIMAL),
            shown().map(Shown::title),
        )

        PlatformTestUtil.saveProject(held, true)
        close(held)
        held = openProject(root)
        rescan(held)

        assertEquals("nothing at its reopen", emptyList<Shown>(), shown(openedNotices).filter { it.title == PROJECT_STRUCTURE_SUBOPTIMAL })
    }

    fun testAnUmbrellaWhoseAppsWereWrittenOutsideTheVfsIsTold() {
        val hub = elixirModule("hub").also { on(it, paired("Working").first) }
        // `mix new --umbrella` writes apps/; `mix new` in it then writes an app the VFS learns of only from a refresh.
        val apps = mixRoot(hub, "apps", umbrella = true).findChild("apps")!!
        apps.children
        writeMixProject(File(apps.path, "alpha"), "alpha", "test")
        assertNull("precondition: the VFS doesn't hold the app", apps.findChild("alpha"))

        assertAlphasTestIsTold()
    }

    fun testAnUmbrellaWhoseAppsFolderWasWrittenOutsideTheVfsIsTold() {
        val hub = elixirModule("hub").also { on(it, paired("Working").first) }
        val root = mixRoot(hub, umbrella = true)
        root.children
        // `mix new` in a new `apps/` writes the folder the VFS learns of only from a refresh of the root.
        writeMixProject(File(root.path, "apps/alpha"), "alpha", "test")
        assertNull("precondition: the VFS doesn't hold apps/", root.findChild("apps"))

        assertAlphasTestIsTold()
    }

    fun testAnUmbrellaWhoseAppsPathAppsWereWrittenOutsideTheVfsIsTold() {
        val hub = elixirModule("hub").also { on(it, paired("Working").first) }
        val packages = mixRoot(hub, "packages", umbrella = true, appsPath = "packages").findChild("packages")!!
        packages.children
        writeMixProject(File(packages.path, "alpha"), "alpha", "test")
        assertNull("precondition: the VFS doesn't hold the app", packages.findChild("alpha"))

        assertAlphasTestIsTold("packages")
    }

    /** Scans again, and finds the one notice telling of the umbrella app `alpha`'s unmarked `test` folder in `hub`. */
    private fun assertAlphasTestIsTold(appsPath: String = "apps") {
        rescan()

        assertEquals(
            listOf(
                listOf(
                    "$appsPath/alpha/test/ is not marked as ${FolderMark.TEST_SOURCES.displayName} in module 'hub'. " +
                        "Some code insight features may not work correctly.",
                ),
            ),
            shown().map(Shown::lines),
        )
    }

    fun testMixProjectsWithoutModulesAreToldInOneInformationNotice() {
        val three = openWithoutModules(*mixProject("web/elixir", "web_elixir"), *mixProject("web/admin"), *mixProject("integration_test"))
        assertEquals(
            listOf(
                Shown(
                    MIX_PROJECTS_WITHOUT_MODULES,
                    listOf("3 Mix projects in this project have no module:", "integration_test, web/admin and web/elixir"),
                    listOf(ADD_MODULES, LEAVE_AS_THEY_ARE),
                ),
            ),
            shown(openedNotices),
        )
        assertEquals(NotificationType.INFORMATION, posted(openedNotices).single().type)
        close(three)

        openWithoutModules(*mixProject("web"))
        assertEquals(listOf(listOf("1 Mix project in this project has no module:", "web")), shown(openedNotices).map(Shown::lines))
    }

    fun testAnUmbrellasAppsAreToldInItsWords() {
        val alpha = openWithoutModules(*mixProject("hub/apps/alpha"), umbrellas = listOf("hub"))
        assertEquals(
            listOf(
                "<code>hub</code> is an umbrella app; its child app <code>alpha</code> is currently configured as a plain subfolder in <code>hub</code>'s IDE module. $RECOMMENDED",
            ),
            withoutModules().lines,
        )
        close(alpha)

        val both = openWithoutModules(*mixProject("hub/apps/alpha", "another_name"), *mixProject("hub/apps/beta"), umbrellas = listOf("hub"))
        assertEquals(
            listOf(
                "<code>hub</code> is an umbrella app; its child apps <code>alpha</code> and <code>beta</code> are currently configured as plain subfolders in <code>hub</code>'s IDE module. $RECOMMENDED",
            ),
            withoutModules().lines,
        )
        close(both)

        openWithoutModules(
            *mixProject("hub/apps/alpha"), *mixProject("nerves/apps/gamma"), *mixProject("hub/tools"),
            "bare/mix.exs" to UMBRELLA_MIX_EXS, *mixProject("bare/apps/delta"),
            umbrellas = listOf("hub", "nerves"),
        )
        assertEquals(
            listOf(
                "<code>hub</code> is an umbrella app; its child app <code>alpha</code> is currently configured as a plain subfolder in <code>hub</code>'s IDE module. " +
                    "<code>nerves</code> is an umbrella app; its child app <code>gamma</code> is currently configured as a plain subfolder in <code>nerves</code>'s IDE module. $RECOMMENDED",
                "3 other Mix projects in this project have no module:",
                "bare, bare/apps/delta and hub/tools",
            ),
            withoutModules().lines,
        )
    }

    fun testEachListNamesFiveAndCountsTheRestWhichAlsoGetTheirModules() {
        val apps = (1..6).map { "app$it" }
        val tools = (1..6).map { "tool$it" }
        val opened = openWithoutModules(
            *apps.flatMap { mixProject("hub/apps/$it").asIterable() }.toTypedArray(),
            *tools.flatMap { mixProject(it).asIterable() }.toTypedArray(),
            umbrellas = listOf("hub"),
        )

        assertEquals(
            listOf(
                "<code>hub</code> is an umbrella app; its child apps <code>app1</code>, <code>app2</code>, <code>app3</code>, <code>app4</code>, " +
                    "<code>app5</code> and 1 more are currently configured as plain subfolders in <code>hub</code>'s IDE module. $RECOMMENDED",
                "6 other Mix projects in this project have no module:",
                "tool1, tool2, tool3, tool4, tool5 and 1 more",
            ),
            withoutModules().lines,
        )
        assertOneLinkMakes(opened, ADD_MODULES, LEAVE_AS_THEY_ARE, LEARN_MORE, modules = listOf(apps, listOf("hub", "plain"), tools).flatten())
    }

    /** Windows allows no folder of such a name. */
    fun testAnUmbrellaAppsNameIsTextInItsNotice() {
        rescan()
        val answer = project.service<ProjectSdkConditions>().latest.value!!
        val without = MixProjectsWithoutModules(setOf(LightVirtualFile()), listOf(AppsWithoutModules("h<b>ub", listOf("a<i>"))), listOf("x<u>"))

        val body = noticesOf(answer.copy(withoutModules = without), null).single { it.cause == NoticeCause.MixProjectsWithoutModules }.body

        assertEquals(
            "<code>h&lt;b&gt;ub</code> is an umbrella app; its child app <code>a&lt;i&gt;</code> is currently configured as a plain subfolder in " +
                "<code>h&lt;b&gt;ub</code>'s IDE module. $RECOMMENDED<br>1 other Mix project in this project has no module:<br>x&lt;u&gt;",
            body,
        )
    }

    fun testOneLinkMakesTheModules() {
        val general = openWithoutModules(*mixProject("web"), *mixProject("admin"))
        assertOneLinkMakes(general, ADD_MODULES, LEAVE_AS_THEY_ARE, modules = listOf("admin", "plain", "web"))
        close(general)

        val apps = openWithoutModules(*mixProject("hub/apps/alpha"), umbrellas = listOf("hub"))
        assertOneLinkMakes(apps, CONFIGURE_CHILD_APP_MODULES, LEAVE_AS_THEY_ARE, LEARN_MORE, modules = listOf("alpha", "hub", "plain"))
    }

    /** Asserts that [opened]'s notice has [links], and that the first leaves it with [modules]. */
    private fun assertOneLinkMakes(opened: Project, vararg links: String, modules: List<String>) {
        assertEquals(links.toList(), withoutModules().links)

        click(posted(openedNotices).single { it.title == MIX_PROJECTS_WITHOUT_MODULES }, links.first(), opened)

        awaitAnswer(opened, "no Mix project without a module") { it.withoutModules.folders.isEmpty() }
        assertEquals(modules, ModuleManager.getInstance(opened).modules.map(Module::getName).sorted())
    }

    fun testLearnMoreOpensTheUmbrellaTopicAndLeavesTheNoticeUp() {
        val browser = RecordingBrowserLauncher.install(testRootDisposable)
        val opened = openWithoutModules(*mixProject("hub/apps/alpha"), umbrellas = listOf("hub"))
        val notice = posted(openedNotices).single { it.title == MIX_PROJECTS_WITHOUT_MODULES }

        click(notice, LEARN_MORE, opened)

        assertEquals(listOf(HelpTopic.UMBRELLA_PROJECTS.url), browser.urls)
        rescan(opened)
        assertFalse("the notice stays", notice.isExpired)
    }

    /** The open project's notice of the Mix projects without modules. */
    private fun withoutModules(): Shown = shown(openedNotices).single { it.title == MIX_PROJECTS_WITHOUT_MODULES }

    /**
     * A project with a Java module at its root, each of [umbrellas] with a module, and the Mix projects in [files], opened
     * for the first time with a plugin that asks about them.
     */
    private fun openWithoutModules(vararg files: Pair<String, String>, umbrellas: List<String> = emptyList()): Project {
        val folder = ReopenedFolder(createTempDir("without_modules").toPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("plain.iml", *umbrellas.map { "$it/$it.iml" }.toTypedArray()),
            "plain.iml" to moduleFile("JAVA_MODULE"),
            *umbrellas.flatMap { listOf("$it/$it.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID), "$it/mix.exs" to UMBRELLA_MIX_EXS) }.toTypedArray(),
            *files,
        )
        return openProject(folder.path).also { opened ->
            SdkFixtures.waitUntil("the Mix projects without modules told") { openedNotices.any { it.title == MIX_PROJECTS_WITHOUT_MODULES } }
            rescan(opened)
        }
    }

    fun testNeitherABrokenClasspathNorAnUnmarkedFolderStopsARunOrTheDepsCheck() {
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        val (broken, _) = paired("Broken")
        breakClasspath(broken)
        val hub = elixirModule("hub").also { on(it, broken) }
        val root = mixRoot(hub, "test")
        val queried = Collections.synchronizedList(mutableListOf<String>())
        maskMixPackageManager(testRootDisposable) { url -> queried += url; depsStatus(DepState.OK) }
        val refusals = cantRunNotices(project.messageBus, testRootDisposable)

        rescan()
        assertEquals("both stand", listOf(ELIXIR_SDK_WARNING, PROJECT_STRUCTURE_SUBOPTIMAL), shown().map(Shown::title))

        val run = org.elixir_lang.mix.Configuration("Run", project, org.elixir_lang.mix.configuration.Factory).apply {
            configurationModule.module = hub
            workingDirectory = root.path
        }
        val started = onPooledThread { runCatching { run.commandLine() } }
        MixSyncTestHelpers.runSuspendOnPooledThread { project.service<DepsCheckerService>().checkDepsStatus("test", full = true) }

        assertNull("the run starts", started.exceptionOrNull())
        assertEquals("nothing said it can't run", emptyList<Pair<String, List<String>>>(), refusals())
        assertEquals("the deps check queried its root", listOf(root.url), queried.distinct())
    }

    fun testBeforeAChoiceElixirSdkNotValidOffersToUseTheToolManagerThatPinsIt() {
        val pins = mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        // The SDKs the click registers.
        val table = SdkFixtures.TableSnapshot()

        try {
            rescanOnceTheToolManagerAnswers()
            assertEquals(
                listOf(Shown(ELIXIR_SDK_NOT_VALID, listOf("hub has no Elixir SDK."), listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE, CHOOSE_ELIXIR_SDK))),
                shown(),
            )

            click(posted().single(), USE_WITH_ENVIRONMENT_NAMING_PINS, project)

            assertEquals(listOf(true, mise.name, true), toolManagerState(project).choice())
            val pinned = FileUtil.toSystemIndependentName(pins.elixir!!.installPath)
            SdkFixtures.waitUntil("hub is configured from mise's pin") { ModuleRootManager.getInstance(hub).sdk?.homePath == pinned }
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    fun testBeforeAChoiceUseMiseLeavesItsEnvironmentOff() {
        mise.pinsAnUninstalledElixir()
        folderOf(elixirModule("hub"))
        rescanOnceTheToolManagerAnswers()

        click(posted().single(), USE_MISE, project)

        assertEquals(listOf(true, mise.name, false), toolManagerState(project).choice())
    }

    fun testAFailedUseMiseNamesItsLink() = assertAFailedUseNamesItsLink(USE_MISE) { posted().single() }

    fun testAFailedUseMiseWithItsEnvironmentNamesItsLink() =
        assertAFailedUseNamesItsLink(USE_WITH_ENVIRONMENT_NAMING_PINS) { posted().single() }

    /** Asserts what is told when hub's pins make no SDK, after a click on [link] in [notice]. */
    private fun assertAFailedUseNamesItsLink(link: String, sdk: Sdk? = null, notice: () -> Notification) {
        mise.pinsWhoseErlangIsGone()
        val hub = elixirModule("hub")
        folderOf(hub)
        sdk?.let { on(hub, it) }
        rescanOnceTheToolManagerAnswers()
        val failures = cantRunNotices(project.messageBus, testRootDisposable)

        click(notice(), link, project)

        SdkFixtures.waitUntil("the failure is told") { failures().isNotEmpty() }
        assertEquals(
            listOf("Can't run '$link': hub: no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4."),
            failures().map { (text, _) -> text },
        )
    }

    fun testBeforeAChoiceElixirSdkNotValidTellsThePinsThatDiffer() {
        val hub = elixirModule("hub")
        mise.pinsAnotherIn(folderOf(hub).toNioPath())
        folderOf(elixirModule("web"))

        rescanOnceTheToolManagerAnswers()

        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_NOT_VALID,
                    listOf(
                        "hub and web have no Elixir SDK.",
                        "mise specifies different versions for them: hub Elixir 1.17.3-otp-27, Erlang 27.3.4; web Elixir 1.18.4-otp-27, Erlang 27.3.4.",
                    ),
                    listOf(USE_WITH_ENVIRONMENT, USE_MISE, CHOOSE_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
    }

    fun testUseMiseOnASplitUmbrellaWithNoValidSdkMakesItWhole() =
        assertASplitUmbrellaWithNoValidSdkIsMadeWhole(only1162(), USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE)

    /** "Configure from mise" gives the app its root's SDK, so its own version would be installed for nothing. */
    fun testAnAppSplitFromAnUmbrellaWithNoValidSdkIsNotToldToInstallItsOwnPin() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))

        assertASplitUmbrellaWithNoValidSdkIsMadeWhole(only1162(installed = false), CONFIGURE_FROM_MISE)
    }

    /** An umbrella with no SDK and its app web, which names a missing one, mise answering [webs] for web's folder and offering [links]. */
    private fun assertASplitUmbrellaWithNoValidSdkIsMadeWhole(webs: ToolManagerResult, vararg links: String) {
        val hubs = mise.offeredPins()
        val modules = umbrella("web")
        val web = modules.last()
        namingMissing(web, "Elixir 1.19.5")
        val webFolder = ModuleRootManager.getInstance(web).contentRoots.single().toNioPath()
        mise.answer = { if (it == webFolder) webs else hubs }
        rescanOnceTheToolManagerAnswers()
        assertEquals(
            Shown(
                ELIXIR_SDK_NOT_VALID,
                listOf("hub has no Elixir SDK.", "web uses Elixir SDK 'Elixir 1.19.5', which doesn't exist on this machine."),
                links.toList() + CHOOSE_ELIXIR_SDK,
            ),
            shown().single { it.title == ELIXIR_SDK_NOT_VALID },
        )

        assertMakesWhole(modules, hubs) { click(posted().last { it.title == ELIXIR_SDK_NOT_VALID }, links.last(), project) }
    }

    fun testElixirSdkNotValidSaysThePinIsNotInstalledUntilItIs() {
        val hub = elixirModule("hub")
        val folder = pinNotInstalledIn(hub)
        elixirModule("alpha")
        rescanOnceTheToolManagerAnswers()
        val notInstalled = "hub has no Elixir SDK: mise specifies Elixir 1.18.4-otp-27, which isn't installed. " +
            "Run `${mise.executable} install` in ${folder.name}."
        assertEquals(
            listOf(Shown(ELIXIR_SDK_NOT_VALID, listOf("alpha has no Elixir SDK.", notInstalled), listOf(CHOOSE_ELIXIR_SDK))),
            shown(),
        )
        onScreen(posted().single())

        mise.pinsTheOffer()
        ToolManagerSdkCheckerService.getInstance(project).requestScan()

        SdkFixtures.waitUntil("the installed pin's link leads") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }
        assertEquals(listOf(listOf("alpha and hub have no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testAPinnedProjectIsOfferedItsToolManagerOnce() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        val working = paired("Working").first
        on(hub, working)
        rescanOnceTheToolManagerAnswers()

        val offer = toolManagerOffers().single()
        assertEquals(
            Shown(
                "",
                OFFERED,
                listOf(USE_WITH_ENVIRONMENT, USE_MISE, DONT_ASK_AGAIN),
            ),
            Shown(offer).copy(title = ""),
        )
        assertEquals(NotificationType.INFORMATION, offer.type)

        click(offer, DONT_ASK_AGAIN, project)

        assertTrue("it closes", offer.isExpired)
        assertEquals("still to choose", listOf(false, null), toolManagerState(project).choice().take(2))
        assertNoSecondOffer(hub, working)
    }

    /** The main folder has the config and no module. */
    fun testTheOfferSaysToInstallInTheProjectDirectoryWhatItsModulesInherit() {
        mise.pinsAnUninstalledErlang()
        val working = paired("Working").first
        for (name in listOf("hub", "web")) elixirModule(name).let { module ->
            folderOf(module)
            on(module, working)
        }
        rescanOnceTheToolManagerAnswers()

        assertEquals(
            listOf(
                "mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3 for this project. " +
                    "Erlang 27.3 isn't installed: run `${mise.executable} install` in the project directory.",
            ),
            Shown(toolManagerOffers().single()).lines,
        )
    }

    /** Its own notice says nothing of mise. */
    fun testAPinnedProjectIsOfferedItsToolManagerBesideErlangSdkMissing() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, unpaired("Unpaired"))
        rescanOnceTheToolManagerAnswers()

        assertEquals(listOf(ERLANG_SDK_MISSING), shown().map(Shown::title))
        assertEquals("offers made", 1, toolManagerOffers().size)
    }

    fun testAnOfferClosedWithItsXIsNotMadeAgain() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        val working = paired("Working").first
        on(hub, working)
        rescanOnceTheToolManagerAnswers()
        runInEdtAndWait { onScreen(toolManagerOffers().single()).hide() }

        assertNoSecondOffer(hub, working)
    }

    /** Pins of an Elixir 1.16.2 and no Erlang. */
    private fun only1162(installed: Boolean = true) =
        mise.success(ToolEntry("1.16.2-otp-27", elixirInstall("1.16.2", "27"), installed), null)

    /** An umbrella on a working SDK and its app web on [webOn], if given, mise answering [hubs] and [webs] for their folders, before a choice. */
    private fun undecidedUmbrella(
        hubs: ToolManagerResult?,
        webs: ToolManagerResult?,
        webOn: Sdk? = null,
    ): List<Module> {
        val working = paired("Working").first
        val (hub, web) = umbrella("web")
        on(hub, working)
        on(web, webOn ?: working)
        val webFolder = ModuleRootManager.getInstance(web).contentRoots.single().toNioPath()
        mise.answer = { if (it == webFolder) webs else hubs }
        rescanOnceTheToolManagerAnswers()
        return listOf(hub, web)
    }

    fun testAnUmbrellaWhoseAppAloneIsPinnedIsOfferedNothing() {
        undecidedUmbrella(hubs = null, webs = mise.offeredPins())

        assertEquals(emptyList<Shown>(), toolManagerOffers().map(::Shown))
    }

    fun testAnAppsPinNotInstalledIsNotInItsUmbrellasOffer() {
        undecidedUmbrella(mise.offeredPins(), only1162(installed = false))

        assertEquals(listOf(OFFERED), toolManagerOffers().map { Shown(it).lines })
    }

    fun testUseMiseOnAnUmbrellaWhoseAppIsPinnedToAnotherVersionKeepsItWhole() {
        val hubs = mise.offeredPins()
        val modules = undecidedUmbrella(hubs, only1162())
        assertEquals(listOf(OFFERED), toolManagerOffers().map { Shown(it).lines })

        assertMakesWhole(modules, hubs) { click(toolManagerOffers().single(), USE_MISE, project) }
    }

    /** "Use mise" gives the app its root's SDK, so its own version would be installed for nothing. */
    fun testAnAppSplitFromAnUmbrellaThatIsOfferedMiseIsLeftOutAndTheUmbrellaMadeWhole() {
        val hubs = mise.offeredPins()
        val modules = undecidedUmbrella(hubs, only1162(installed = false), webOn = unpinned("Own"))
        assertEquals(listOf(OFFERED), toolManagerOffers().map { Shown(it).lines })

        assertMakesWhole(modules, hubs) { click(toolManagerOffers().single(), USE_MISE, project) }
    }

    /** Runs [click], and asserts that it puts [modules], an umbrella and its apps, on the one SDK [pins] make, none split. */
    private fun assertMakesWhole(modules: List<Module>, pins: ToolManagerResult.Success, click: () -> Unit) =
        assertPutsOn(modules, pins.versions, click) {
            rescan()
            assertEquals("nothing is split", emptyList<Shown>(), shown())
        }

    fun testAnAppSplitFromAnUmbrellaWithNoPinsIsOfferedItsOwn() {
        val (_, web) = undecidedUmbrella(hubs = null, only1162(installed = false), webOn = unpinned("Own"))

        val folder = FileUtil.getRelativePath(project.basePath!!, ModuleRootManager.getInstance(web).contentRoots.single().path, '/')!!
        assertTrue(folder, folder.endsWith("/apps/web"))
        assertEquals(
            listOf(
                listOf(
                    "mise specifies Elixir 1.16.2-otp-27 for this project. " +
                        "Elixir 1.16.2-otp-27 isn't installed: run `${mise.executable} install` in $folder.",
                ),
            ),
            toolManagerOffers().map { Shown(it).lines },
        )
    }

    /** Asserts that [hub] losing its SDK, which its own notice then offers mise for, and being put back on [working] brings no offer. */
    private fun assertNoSecondOffer(hub: Module, working: Sdk) {
        ModuleRootModificationUtil.setSdkInherited(hub)
        rescan()
        assertEquals("the notice for hub offers mise", listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE), shown().single().links.take(2))
        on(hub, working)
        rescan()
        assertEquals("hub's notice is gone", emptyList<Shown>(), shown())

        assertEquals("offers made", 1, toolManagerOffers().size)
    }

    fun testUseMiseInTheOfferChoosesItAndEndsTheOffer() {
        val pins = mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, paired("Working").first)
        val table = SdkFixtures.TableSnapshot()

        try {
            rescanOnceTheToolManagerAnswers()
            val offer = toolManagerOffers().single()

            click(offer, USE_WITH_ENVIRONMENT, project)

            assertEquals(listOf(true, mise.name, true), toolManagerState(project).choice())
            SdkFixtures.waitUntil("the offer ends") { offer.isExpired }
            assertEquals("offers made", 1, toolManagerOffers().size)
            // The offer ends at the choice, before the click registers its SDK.
            val pinned = FileUtil.toSystemIndependentName(pins.elixir!!.installPath)
            SdkFixtures.waitUntil("hub is configured from mise's pin") { ModuleRootManager.getInstance(hub).sdk?.homePath == pinned }
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    fun testAFailedUseMiseInTheOfferNamesItsLink() =
        assertAFailedUseNamesItsLink(USE_MISE, paired("Working").first) { toolManagerOffers().single() }

    fun testAFailedUseMiseWithItsEnvironmentInTheOfferNamesItsLink() =
        assertAFailedUseNamesItsLink(USE_WITH_ENVIRONMENT, paired("Working").first) { toolManagerOffers().single() }

    fun testAnUntrustedProjectIsOfferedNoToolManager() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, paired("Working").first)

        untrusted(project) {
            analysed(project)
            rescan()

            assertEquals(emptyList<Notification>(), toolManagerOffers())
            assertEquals(emptyList<Path>(), mise.asked)
        }
    }

    fun testAReopenedProjectIsOfferedItsToolManagerAgainUntilDontAskAgain() {
        mise.pinsTheOffer()
        val root = createTempDir("pinned").toPath()
        val working = paired("Working").first
        var opened = openProject(root)
        newElixirModule(opened, root, "hub", working)
        PsiTestUtil.addContentRoot(ModuleManager.getInstance(opened).findModuleByName("hub")!!, tempDir.createVirtualDir())
        analysed(opened)
        SdkFixtures.waitUntil("the offer") { toolManagerOffers(openedNotices).size == 1 }
        runInEdtAndWait { toolManagerOffers(openedNotices).single().expire() }
        PlatformTestUtil.saveProject(opened)
        close(opened)

        opened = openProject(root)
        analysed(opened)

        SdkFixtures.waitUntil("the offer again") { toolManagerOffers(openedNotices).size == 1 }
        click(toolManagerOffers(openedNotices).single(), DONT_ASK_AGAIN, opened)
        PlatformTestUtil.saveProject(opened, true)
        close(opened)

        opened = openProject(root)
        analysed(opened)
        rescan(opened)

        assertEquals(emptyList<Notification>(), toolManagerOffers(openedNotices))
    }

    fun testTrustInMiseTrustsTheConfigOnItsClickAloneAndTheOfferFollows() {
        mise.refusesUntilTrusted()
        val hub = elixirModule("hub")
        val folder = folderOf(hub)
        on(hub, paired("Working").first)
        rescanOnceTheToolManagerAnswers()

        val refused = pins().single()
        assertEquals(refusedConfig(folder), Shown(refused))
        assertEquals("trusted before the click", emptyList<Pair<Path, String>>(), mise.trusted)
        assertEquals("offers made of pins not read", emptyList<Notification>(), toolManagerOffers())
        val failures = cantRunNotices(project.messageBus, testRootDisposable)

        click(refused, TRUST, project)

        SdkFixtures.waitUntil("the offer follows") { toolManagerOffers().size == 1 }
        assertEquals(listOf(folder.toNioPath() to folder.toNioPath().resolve("mise.toml").toString()), mise.trusted)
        assertTrue("the config is trusted", refused.isExpired)
        assertEquals(emptyList<Any>(), failures())
        mise.assertNeverOnTheEdtOrUnderAReadLock()
    }

    fun testATrustInMiseThatFailsSaysWhyAndItsNoticeStays() {
        mise.refusesUntilTrusted()
        mise.trustFailure = "Path does not exist: /srv/<hub>/mise.toml"
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, paired("Working").first)
        rescanOnceTheToolManagerAnswers()
        val refused = pins().single()
        val failures = cantRunNotices(project.messageBus, testRootDisposable)

        click(refused, TRUST, project)

        SdkFixtures.waitUntil("the failure is told") { failures().isNotEmpty() }
        rescanOnceTheToolManagerAnswers()
        assertEquals(listOf("Can't run 'Trust folder in mise': Path does not exist: /srv/<hub>/mise.toml" to emptyList<String>()), failures())
        assertFalse("the user can try again", refused.isExpired)
    }

    fun testMiseChosenLeavesARefusedConfigsOpenNoticeAsItIs() {
        mise.refusesUntilTrusted()
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, paired("Working").first)
        rescanOnceTheToolManagerAnswers()

        assertStaysOnceMiseIsChosen(::pins)
    }

    fun testMiseChosenLeavesAnOpenElixirSdkNotValidWithOnlyARefusedConfigAsItIs() {
        mise.refusesUntilTrusted()
        folderOf(elixirModule("hub"))
        rescanOnceTheToolManagerAnswers()

        assertStaysOnceMiseIsChosen(::posted)
    }

    fun testARefusedConfigIsToldOnceBesideErlangSdkMissing() {
        mise.refusesUntilTrusted()
        val hub = elixirModule("hub")
        val folder = folderOf(hub)
        on(hub, unpaired("Unpaired"))
        rescanOnceTheToolManagerAnswers()
        rescan()

        assertEquals(listOf(ERLANG_SDK_MISSING), shown().map(Shown::title))
        assertEquals(listOf(refusedConfig(folder)), pins().map(::Shown))
    }

    fun testOpenMiseTomlOpensTheRefusedConfig() {
        mise.refusesUntilTrusted()
        val hub = elixirModule("hub")
        val folder = folderOf(hub)
        val config = WriteAction.computeAndWait<VirtualFile, Throwable> { folder.createChildData(this, "mise.toml") }
        on(hub, paired("Working").first)
        rescanOnceTheToolManagerAnswers()

        click(pins().single(), openConfig(folder), project)

        SdkFixtures.waitUntil("mise.toml opens") { FileEditorManager.getInstance(project).isFileOpen(config) }
        assertEquals(emptyList<Pair<Path, String>>(), mise.trusted)
        runInEdtAndWait { FileEditorManager.getInstance(project).closeFile(config) }
    }

    /** mise prints the config's real path. */
    fun testARefusedConfigInTheMainFolderOfAProjectOpenedThroughASymlinkIsNamedAlone() {
        val (opened, folder) = openedThroughASymlink()
        mise.answer = { mise.untrustedConfig(folder.resolve("mise.toml")) }

        val told = trustNotice(opened)

        assertEquals("mise needs your permission to read mise.toml", told.title)
        assertEquals(listOf(TRUST, "Open mise.toml", DONT_ASK_AGAIN), Shown(told).links)
    }

    fun testARefusedConfigOfAModuleInAProjectOpenedThroughASymlinkIsNamedAndOpenedUnderTheModule() {
        val (opened, folder, link) = openedThroughASymlink("hub")
        val config = Files.createDirectories(folder.resolve("hub/.mise")).resolve("config.toml")
        Files.writeString(config, "")
        mise.answer = { mise.untrustedConfig(config) }

        val told = trustNotice(opened)
        assertEquals("mise needs your permission to read hub/.mise/config.toml", told.title)
        click(told, "Open hub/.mise/config.toml", opened)

        fun openFiles() = FileEditorManager.getInstance(opened).openFiles.map { it.toNioPath() }
        SdkFixtures.waitUntil("the config opens") { openFiles().isNotEmpty() }
        assertEquals(listOf(link.resolve("hub/.mise/config.toml")), openFiles())
    }

    /** A project opened through a symlink, whose module "hub" is in its folder [module]; with its real folder and the symlink. */
    private fun openedThroughASymlink(module: String = ""): Triple<Project, Path, Path> {
        val folder = createTempDir("real").toPath().toRealPath()
        VfsRootAccess.allowRootAccess(testRootDisposable, folder.toString())
        val link = Files.createSymbolicLink(createTempDir("links").toPath().toRealPath().resolve("link"), folder)
        Files.createDirectories(folder.resolve(module))
        val opened = openProject(link)
        assertEquals("precondition", FileUtil.toSystemIndependentName(link.toString()), opened.basePath)
        newElixirModule(opened, link, "hub", paired("Working").first)
        val content = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(link.resolve(module))!!
        PsiTestUtil.addContentRoot(ModuleManager.getInstance(opened).findModuleByName("hub")!!, content)
        return Triple(opened, folder, link)
    }

    private fun trustNotice(opened: Project): Notification {
        analysed(opened)
        rescan(opened)
        return fresh.after(openedNotices).single { TRUST in Shown(it).links }
    }

    /** One notice, with mise's reason inside. */
    fun testAModuleWithNoSdkWhoseConfigMiseRefusesIsToldOnce() {
        mise.refusesUntilTrusted()
        val folder = folderOf(elixirModule("hub"))
        rescanOnceTheToolManagerAnswers()

        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_NOT_VALID,
                    listOf("hub has no Elixir SDK. mise won't use ${folder.name}/mise.toml until you trust its folder, so the plugin can't tell which versions it needs."),
                    listOf(TRUST, openConfig(folder), CHOOSE_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
        assertEquals(emptyList<Notification>(), pins())
        onScreen(posted().single())

        click(posted().single(), TRUST, project)

        SdkFixtures.waitUntil("the pins' links follow") {
            shown().singleOrNull()?.links == listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE, CHOOSE_ELIXIR_SDK)
        }
    }

    fun testADismissedNoticeIsToldAgainWithTheNextConfigToTrust() {
        mise.refusesUntilTrusted()
        val alphas = folderOf(elixirModule("alpha"))
        val betas = folderOf(elixirModule("beta"))
        rescanPins()
        val first = posted().single()
        assertEquals("the first config", listOf(TRUST, openConfig(alphas), CHOOSE_ELIXIR_SDK), Shown(first).links)

        click(first, TRUST, project)
        SdkFixtures.waitUntil("alpha's config is trusted") { mise.trusted.isNotEmpty() }
        rescanPins()
        rescanPins()

        assertEquals(
            listOf(listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE, TRUST, openConfig(betas), CHOOSE_ELIXIR_SDK)),
            shown().map(Shown::links),
        )
        assertEquals("told once for each config", 2, posted().size)
    }

    fun testADismissedNoticeIsToldAgainWithThePinsOfAConfigTrustedInATerminal() {
        mise.refusesUntilTrusted()
        val folder = folderOf(elixirModule("hub"))
        rescanPins()
        posted().single().expire()

        mise.trusted += folder.toNioPath() to folder.toNioPath().resolve("mise.toml").toString()
        rescanPins()
        rescanPins()

        assertEquals(listOf(listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE, CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
        assertEquals("told again once", 2, posted().size)
    }

    fun testADismissedNoticeIsToldAgainOnceWhenTheConfigTrustedSpecifiesAVersionNotInstalled() {
        mise.refusesUntilTrusted()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        val folder = folderOf(elixirModule("hub"))
        rescanPins()
        posted().single().expire()

        mise.answer = { only1162(installed = false) }
        rescanPins()
        rescanPins()

        val notInstalled = "hub has no Elixir SDK: mise specifies Elixir 1.16.2-otp-27, which isn't installed. " +
            "Run `${mise.executable} install` in ${folder.name}."
        assertEquals(listOf(Shown(ELIXIR_SDK_NOT_VALID, listOf(notInstalled), listOf(CHOOSE_ELIXIR_SDK))), shown())
        assertEquals("told again once", 2, posted().size)

        posted().last().expire()
        mise.answer = { only1162() }
        rescanPins()

        assertEquals("once installed", emptyList<Shown>(), shown())
        assertEquals("notices posted", 2, posted().size)
    }

    fun testADismissedNoticeThatSaysAVersionIsNotInstalledStaysAwayOnceTheConfigToTrustsModuleIsFixed() {
        mise.refusesUntilTrusted()
        val refuses = mise.answer
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        val hubs = folderOf(elixirModule("hub")).toNioPath()
        val web = elixirModule("web")
        val webs = folderOf(web)
        mise.answer = { if (it == hubs) only1162(installed = false) else refuses(it) }
        rescanPins()
        val first = posted().single()
        assertEquals("precondition: web's config", listOf(TRUST, openConfig(webs), CHOOSE_ELIXIR_SDK), Shown(first).links)
        first.expire()

        on(web, paired("Working").first)
        rescanPins()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals("notices posted", 1, posted().size)
    }

    fun testANoticeDismissedBeforeMiseRefusesAConfigIsToldAgainWithIt() {
        mise.answer = { null }
        val folder = folderOf(elixirModule("hub"))
        rescanPins()
        val first = posted().single()
        assertEquals("before mise answers", listOf(CHOOSE_ELIXIR_SDK), Shown(first).links)
        first.expire()

        mise.refusesUntilTrusted()
        rescanPins()
        rescanPins()

        assertEquals(listOf(listOf(TRUST, openConfig(folder), CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
        assertEquals("told again once", 2, posted().size)
    }

    fun testADismissedNoticeWithAConfigToTrustStaysAwayOnceThatConfigsModuleIsFixed() {
        mise.refusesUntilTrusted()
        val hubs = folderOf(elixirModule("hub")).toNioPath()
        mise.trusted += hubs to hubs.resolve("mise.toml").toString()
        val web = elixirModule("web")
        val webs = folderOf(web)
        rescanPins()
        val first = posted().single()
        assertEquals(
            "precondition: hub's pins and web's config",
            listOf(USE_WITH_ENVIRONMENT_NAMING_PINS, USE_MISE, TRUST, openConfig(webs), CHOOSE_ELIXIR_SDK),
            Shown(first).links,
        )
        first.expire()

        on(web, paired("Working").first)
        rescanPins()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals("notices posted", 1, posted().size)
    }

    fun testADismissedNoticeWithAConfigToTrustStaysAwayOnceNoToolManagerIsUsed() {
        mise.refusesUntilTrusted()
        folderOf(elixirModule("hub"))
        rescanPins()
        posted().single().expire()

        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false, enabled = false))
        rescanPins()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals("notices posted", 1, posted().size)
    }

    fun testADismissedNoticeWithAConfigToTrustStaysAwayWhenMiseGivesNoAnswerInBetween() {
        mise.refusesUntilTrusted()
        val refuses = mise.answer
        folderOf(elixirModule("hub"))
        rescanPins()
        posted().single().expire()

        mise.answer = { null }
        rescanPins()
        mise.answer = refuses
        rescanPins()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals("notices posted", 1, posted().size)
    }

    /** The text and links of the report that "mix test" can't run for [refusals]. */
    private fun cantRun(vararg refusals: SdkRefusal): Pair<String, List<String>> {
        val told = cantRunNotices(project.messageBus, testRootDisposable)
        SdkRefusals.report(project, "mix test", refusals.toList())
        return told().single()
    }

    fun testARefusedRunSaysWhichConfigItsLinksTrust() {
        mise.refusesUntilTrusted()
        val folder = folderOf(elixirModule("hub"))
        rescanOnceTheToolManagerAnswers()

        assertEquals(
            "Can't run 'mix test': hub has no Elixir SDK. mise won't use ${folder.name}/mise.toml until you trust its folder, so the plugin can't tell which versions it needs." to
                listOf(TRUST, openConfig(folder), CHOOSE_ELIXIR_SDK),
            cantRun(NoElixirSdk("hub")),
        )
    }

    fun testARefusedRunSaysWhichPinIsNotInstalled() {
        val folder = pinNotInstalledIn(elixirModule("hub"))
        elixirModule("alpha")
        rescanOnceTheToolManagerAnswers()

        assertEquals(
            "Can't run 'mix test': alpha has no Elixir SDK. hub has no Elixir SDK: mise specifies Elixir 1.18.4-otp-27, which isn't installed. " +
                "Run `${mise.executable} install` in ${folder.name}." to listOf(CHOOSE_ELIXIR_SDK),
            cantRun(NoElixirSdk("alpha"), NoElixirSdk("hub")),
        )
    }

    /** A module on an Elixir SDK of its own that isn't mise's, in a folder of its own, mise chosen. */
    private fun drifting(name: String, sdk: Sdk = unpinned("$name's")): Module = elixirModule(name).also {
        on(it, sdk)
        toolManagerRoot(it)
    }

    /** A working Elixir SDK 1.17.3, which [mise] pins nowhere, its versions read. */
    private fun unpinned(name: String): Sdk = paired(name, install("27", "27.3.4"), elixirInstall("1.17.3", "27")).first

    private val hubDiffers = "hub's Elixir SDK is 1.17.3 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4."

    /** The link that opens the `mise.toml` in [folder], which isn't the project's main folder. */
    private fun openConfig(folder: VirtualFile) = "Open ${folder.name}/mise.toml"

    /** The notice of a refused `mise.toml` in the [folder] of a working module. */
    private fun refusedConfig(folder: VirtualFile) = Shown(
        "mise needs your permission to read ${folder.name}/mise.toml",
        listOf(
            "This file can run code or change your environment, so mise won't use it until you trust its folder. " +
                "Until then, the plugin can't tell which Elixir and Erlang versions the project needs.",
        ),
        listOf(TRUST, openConfig(folder), DONT_ASK_AGAIN),
    )

    /** The tool manager's notices not expired. */
    private fun drifts(): List<Shown> = pins().filterNot(Notification::isExpired).map(::Shown)

    private fun driftOf(vararg lines: String) = Shown(TOOL_MANAGER, lines.toList(), listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK, DONT_WARN_DIFFERENCE))

    fun testAnSdkThatIsntThePinnedOneIsToldWithTheWidgetOffUntilConfiguredFromThePins() {
        widgetSetting(on = false)
        val offer = mise.pinsTheOffer()
        val hub = drifting("hub")
        // The SDKs the click registers.
        val table = SdkFixtures.TableSnapshot()

        try {
            rescanOnceTheToolManagerAnswers()

            assertEquals(listOf(driftOf(hubDiffers)), drifts())
            assertEquals("no other condition", emptyList<Shown>(), shown())
            val notice = pins().single()
            assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

            click(notice, CHOOSE_ELIXIR_SDK, project)
            assertEquals(listOf(listOf(hub)), chooser.chooserAsked)
            assertEquals("opened on the pins", listOf(true), chooser.chooserPinsFirst)

            click(notice, CONFIGURE_FROM_MISE, project)
            val pinned = FileUtil.toSystemIndependentName(offer.elixir!!.installPath)
            SdkFixtures.waitUntil("hub is configured from mise's pins") { ModuleRootManager.getInstance(hub).sdk?.homePath == pinned }
            SdkFixtures.waitUntil("its notice goes") { notice.isExpired }
            rescanPins()
            assertEquals(emptyList<Shown>(), drifts())
        } finally {
            runInEdtAndWait { table.restore() }
        }
    }

    fun testADriftingElixirBuiltForItsErlangsReleaseDoesntRepeatItWhateverTheErlangsVersionText() {
        mise.pinsTheOffer()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        // A packager's text whose leading number is not the major.
        val packaged = "8.2 (OTP 27)"
        val hub = elixirModule("hub").also { on(it, paired("Own", install("27", packaged), elixirInstall("1.17.3", "27")).first) }
        folderOf(hub)

        rescanOnceTheToolManagerAnswers()

        assertEquals(listOf(driftOf(hubDiffers.replace("Erlang 27.3.4),", "Erlang $packaged),"))), drifts())
    }

    fun testAPinNotInstalledIsToldForAWorkingModuleUntilItIs() {
        val hub = elixirModule("hub").also { on(it, unpinned("Own")) }
        val folder = pinNotInstalledIn(hub)
        rescanOnceTheToolManagerAnswers()
        val notInstalled = "mise specifies Elixir 1.18.4-otp-27 for hub, which isn't installed: run `${mise.executable} install` in ${folder.name}."
        assertEquals(listOf(Shown(TOOL_MANAGER, listOf(notInstalled), emptyList())), drifts())

        mise.pinsTheOffer()
        rescanPins()

        assertEquals("the difference follows", listOf(driftOf(hubDiffers)), drifts())
    }

    /** Modules made out of name order are named in name order; one with no Elixir SDK has a notice of its own. */
    fun testModulesThatDriftShareANoticeWithoutOneThatHasNoSdk() {
        mise.pinsTheOffer()
        for (name in listOf("hub", "alpha")) drifting(name)
        folderOf(elixirModule("beta"))

        rescanOnceTheToolManagerAnswers()

        assertEquals(listOf(driftOf("alpha and hub's Elixir SDKs differ from the versions mise specifies.")), drifts())
        assertEquals(listOf(listOf("beta has no Elixir SDK.")), shown().map(Shown::lines))
    }

    fun testAnUmbrellasAppsThatDriftWithItAreToldAsIt() {
        val offer = mise.offeredPins()
        mise.answer = { offer }
        val own = unpinned("Own")
        val modules = umbrella("alpha", "beta").onEach { on(it, own) }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescanOnceTheToolManagerAnswers()
        assertEquals(listOf(driftOf(hubDiffers)), drifts())

        assertMakesWhole(modules, offer) { click(pins().single(), CONFIGURE_FROM_MISE, project) }
    }

    /** An umbrella on [sdk] and its app web on [webOn], mise chosen and answering [hubs] and [webs] for their folders. */
    private fun umbrellaOn(sdk: Sdk, hubs: ToolManagerResult?, webs: ToolManagerResult?, webOn: Sdk = sdk): List<Module> {
        val (hub, web) = umbrella("web")
        on(hub, sdk)
        on(web, webOn)
        val webFolder = ModuleRootManager.getInstance(web).contentRoots.single().toNioPath()
        mise.answer = { if (it == webFolder) webs else hubs }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescanOnceTheToolManagerAnswers()
        return listOf(hub, web)
    }

    /** The Elixir SDK that [pins] make. */
    private fun pinnedBy(pins: ToolManagerResult.Success): Sdk =
        paired("Pinned", pins.versions.erlang!!.installPath, pins.versions.elixir!!.installPath).first

    /** The module each banner's drift names, by the banner's module. */
    private fun bannerDrifts(): Map<String, String> =
        project.service<ProjectSdkConditions>().latest.value!!.drift.mapValues { (_, drift) -> drift.module }

    fun testAnUmbrellasAppOnTheSdkItsRootPinsIsToldOfItsOwnPinsOnlyOnceSplit() {
        val hubs = mise.offeredPins()
        val (_, web) = umbrellaOn(pinnedBy(hubs), hubs, only1162())
        assertEquals(emptyList<Shown>(), drifts())
        assertEquals(emptyMap<String, String>(), bannerDrifts())

        on(web, unpinned("Own"))
        rescanPins()

        assertEquals(listOf(driftOf("web's Elixir SDK is 1.17.3 (Erlang 27.3.4), but mise specifies Elixir 1.16.2-otp-27.")), drifts())
        assertEquals(mapOf("web" to "web"), bannerDrifts())
    }

    fun testAnUmbrellasAppOnTheSdkItsRootPinsIsNotToldToInstallItsOwnPin() {
        val hubs = mise.offeredPins()
        umbrellaOn(pinnedBy(hubs), hubs, only1162(installed = false))

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals(emptyMap<String, String>(), bannerDrifts())
    }

    fun testAnUmbrellasAppPinnedAloneIsToldNothing() {
        umbrellaOn(unpinned("Own"), hubs = null, webs = mise.offeredPins())

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals(emptyMap<String, String>(), bannerDrifts())
    }

    fun testAnUmbrellasAppIsToldAsItsRootWhenItsOwnPinsDifferToo() {
        umbrellaOn(unpinned("Own"), mise.offeredPins(), only1162())

        assertEquals(listOf(driftOf(hubDiffers)), drifts())
        assertEquals(mapOf("hub" to "hub", "web" to "hub"), bannerDrifts())
    }

    fun testAnUmbrellasAppIsToldAsItsRootWhenItsOwnPinsAreMet() {
        val own = unpinned("Own")
        umbrellaOn(own, mise.offeredPins(), mise.success(own.homePath!!, null))

        assertEquals(listOf(driftOf(hubDiffers)), drifts())
        assertEquals(mapOf("hub" to "hub", "web" to "hub"), bannerDrifts())
    }

    fun testAnAppSplitFromAnUmbrellaThatDriftsTooIsLeftOutAndTheUmbrellaMadeWhole() =
        assertASplitAppIsToldAsItsRoot(only1162())

    /** "Configure from mise" gives the app its root's SDK, so its own version would be installed for nothing. */
    fun testAnAppSplitFromAnUmbrellaThatDriftsIsNotToldToInstallItsOwnPin() =
        assertASplitAppIsToldAsItsRoot(only1162(installed = false))

    private fun assertASplitAppIsToldAsItsRoot(webs: ToolManagerResult) {
        val hubs = mise.offeredPins()
        val modules = umbrellaOn(unpinned("Own"), hubs, webs, webOn = unpinned("Web"))
        assertEquals(listOf(driftOf(hubDiffers)), drifts())

        assertMakesWhole(modules, hubs) { click(pins().single(), CONFIGURE_FROM_MISE, project) }
    }

    /** "Configure from mise" can't act on the umbrella, so it gives the app its own. */
    fun testAnAppSplitFromAnUmbrellaWhosePinIsNotInstalledIsToldOfItsOwn() {
        val webs = mise.offeredPins()
        val own = unpinned("Own")
        val (hub, web) = umbrellaOn(own, only1162(installed = false), webs, webOn = unpinned("Web"))
        val folder = ModuleRootManager.getInstance(hub).contentRoots.single().name
        val notInstalled = "mise specifies Elixir 1.16.2-otp-27 for hub, which isn't installed: run `${mise.executable} install` in $folder."
        assertEquals(listOf(driftOf(hubDiffers.replace("hub", "web"), notInstalled)), drifts())

        assertPutsOn(listOf(web), webs.versions, { click(pins().single(), CONFIGURE_FROM_MISE, project) }) {
            assertSame(own, ModuleRootManager.getInstance(hub).sdk)
        }
    }

    /** No link configures the umbrella from an Erlang alone, so "Configure from mise" gives the app its own. */
    fun testAnAppSplitFromAnUmbrellaThatPinsNoElixirIsToldOfItsOwn() {
        val webs = mise.offeredPins()
        val own = unpinned("Own")
        val erlang = mise.success(null, ToolEntry("26.2.5", install("26", "26.2.5"), true))
        val (hub, web) = umbrellaOn(own, erlang, webs, webOn = unpinned("Web"))
        assertEquals(listOf(driftOf("hub and web's Elixir SDKs differ from the versions mise specifies.")), drifts())

        assertPutsOn(listOf(web), webs.versions, { click(pins().single(), CONFIGURE_FROM_MISE, project) }) {
            assertSame(own, ModuleRootManager.getInstance(hub).sdk)
        }
    }

    /** No link acts on an app from an Erlang alone, so the umbrella's difference doesn't stand for the app's. */
    fun testAnAppThatPinsNoElixirSplitFromAnUmbrellaThatDriftsIsToldOfItsOwn() {
        val hubs = mise.offeredPins()
        val web = unpinned("Web")
        val erlang = mise.success(null, ToolEntry("26.2.5", install("26", "26.2.5"), true))
        val modules = umbrellaOn(unpinned("Own"), hubs, erlang, webOn = web)
        assertEquals(listOf(driftOf("hub and web's Elixir SDKs differ from the versions mise specifies.")), drifts())
        assertEquals(mapOf("hub" to "hub", "web" to "web"), bannerDrifts())

        assertPutsOn(modules.take(1), hubs.versions, { click(pins().single(), CONFIGURE_FROM_MISE, project) }) {
            assertSame(web, ModuleRootManager.getInstance(modules.last()).sdk)
        }
    }

    fun testDontWarnAboutAnUmbrellasDifferenceIsOfTheAppSplitFromItToo() {
        umbrellaOn(unpinned("Own"), mise.offeredPins(), only1162(), webOn = unpinned("Web"))

        click(pins().single(), DONT_WARN_DIFFERENCE, project)
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
    }

    fun testAnAppSplitFromAnUmbrellaWhoseDifferenceIsQuietIsToldOfANewOneOfItsOwn() {
        val (_, web) = umbrellaOn(unpinned("Own"), mise.offeredPins(), only1162(), webOn = unpinned("Web"))
        click(pins().single(), DONT_WARN_DIFFERENCE, project)
        rescanPins()

        on(web, paired("Other", install("27", "27.3.4"), elixirInstall("1.16.1", "27")).first)
        rescanPins()

        assertEquals(listOf(driftOf("web's Elixir SDK is 1.16.1 (Erlang 27.3.4), but mise specifies Elixir 1.16.2-otp-27.")), drifts())
        assertEquals(mapOf("web" to "web"), bannerDrifts())
    }

    fun testChoosingNoToolManagerEndsDrift() {
        mise.pinsTheOffer()
        drifting("hub")
        rescanOnceTheToolManagerAnswers()
        val notice = pins().single()

        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false, enabled = false))

        SdkFixtures.waitUntil("the notice goes") { notice.isExpired }
        rescanPins()
        assertEquals(emptyList<Shown>(), drifts())
    }

    fun testADismissedDriftIsToldAgainOnlyForANewDifference() {
        mise.pinsTheOffer()
        val hub = drifting("hub")
        rescanOnceTheToolManagerAnswers()
        pins().single().expire()

        rescanPins()
        assertEquals("the same difference", emptyList<Shown>(), drifts())

        on(hub, paired("Other", install("27", "27.3.4"), elixirInstall("1.16.2", "27")).first)
        rescanPins()
        assertEquals(
            listOf(driftOf("hub's Elixir SDK is 1.16.2 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4.")),
            drifts(),
        )
    }

    fun testADismissedDriftIsNotToldAgainOnceItsSdksVersionIsRead() {
        mise.pinsTheOffer()
        val home = SdkFixtures.elixirHome("1.17.3")
        // No background read of the home finds a version until the file is back.
        assertTrue("deleted elixir.app", File(home, "lib/elixir/ebin/elixir.app").delete())
        val own = paired("Own", install("27", "27.3.4"), home).first
        drifting("hub", own)
        rescanOnceTheToolManagerAnswers()
        val told = pins().single()
        assertTrue(told.content, StringUtil.unescapeXmlEntities(told.content).startsWith("hub's Elixir SDK at ${own.homePath} is not mise's "))
        told.expire()

        SdkFixtures.writeElixirApp(File(home), "1.17.3")
        MixSyncTestHelpers.runSuspendOnPooledThread { SdkVersionsFiller.fill(home) }
        assertEquals("1.17.3", SdkVersionsStore.getInstance().elixirVersions(home)?.elixirVersion)
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
    }

    fun testDriftDismissedIsBackOnceTheProjectReopens() {
        mise.pinsTheOffer()
        val root = createTempDir("drifting").toPath()
        var opened = openProject(root)
        newElixirModule(opened, root, "hub", unpinned("Picked"))
        PsiTestUtil.addContentRoot(ModuleManager.getInstance(opened).findModuleByName("hub")!!, tempDir.createVirtualDir())
        ToolManagerSettings.adopt(opened, ToolManagerOptIns(mise.name, environment = false))
        fun told() = synchronized(openedNotices) { openedNotices.filter { StringUtil.unescapeXmlEntities(it.content) == hubDiffers } }
        analysed(opened)
        SdkFixtures.waitUntil("the drift is told") { told().size == 1 }
        runInEdtAndWait { told().single().expire() }
        PlatformTestUtil.saveProject(opened, true)
        close(opened)

        opened = openProject(root)
        analysed(opened)

        SdkFixtures.waitUntil("the drift is told again") { told().size == 1 }
    }

    fun testDontWarnAboutThisDifferenceHoldsOnceTheProjectReopens() {
        mise.pinsTheOffer()
        val root = createTempDir("quieted").toPath()
        var opened = openProject(root)
        newElixirModule(opened, root, "hub", unpinned("Picked"))
        PsiTestUtil.addContentRoot(ModuleManager.getInstance(opened).findModuleByName("hub")!!, tempDir.createVirtualDir())
        ToolManagerSettings.adopt(opened, ToolManagerOptIns(mise.name, environment = false))
        fun told() = synchronized(openedNotices) { openedNotices.filter { DONT_WARN_DIFFERENCE in Shown(it).links } }
        analysed(opened)
        SdkFixtures.waitUntil("the drift is told") { told().size == 1 }
        click(told().single(), DONT_WARN_DIFFERENCE, opened)
        PlatformTestUtil.saveProject(opened, true)
        close(opened)

        opened = openProject(root)
        analysed(opened)
        rescan(opened)

        assertEquals(emptyList<Shown>(), told().map(::Shown))
    }

    fun testDontWarnAboutThisDifferenceHoldsUntilThePinsOrTheSdkChange() {
        val pins = mise.pinsTheOffer()
        val own = unpinned("Own")
        val hub = drifting("hub", own)
        rescanOnceTheToolManagerAnswers()
        val notice = pins().single()

        click(notice, DONT_WARN_DIFFERENCE, project)
        rescanPins()
        assertTrue("its notice goes", notice.isExpired)
        assertEquals("the same difference", emptyList<Shown>(), drifts())

        on(hub, paired("Other", install("27", "27.3.4"), elixirInstall("1.16.2", "27")).first)
        rescanPins()
        var another = "hub's Elixir SDK is 1.16.2 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4."
        assertEquals("another SDK", listOf(driftOf(another)), drifts())

        click(pins().last(), DONT_WARN_DIFFERENCE, project)
        rescanPins()
        assertEquals("that difference", emptyList<Shown>(), drifts())

        on(hub, own)
        rescanPins()
        assertEquals("the first difference, back", emptyList<Shown>(), drifts())

        on(hub, paired("Third", install("27", "27.3.4"), elixirInstall("1.16.1", "27")).first)
        rescanPins()
        another = another.replace("1.16.2", "1.16.1")
        assertEquals("a third SDK", listOf(driftOf(another)), drifts())

        mise.answer = { mise.success(pins.elixir!!.copy(version = "1.18.5-otp-27", installPath = "/elixir/1.18.5"), pins.erlang) }
        rescanPins()
        assertEquals("another version pinned", listOf(driftOf(another.replace("1.18.4", "1.18.5"))), drifts())
    }

    /** One notice tells both modules'. */
    fun testDontWarnAboutThisDifferenceLeavesAnotherModulesAndAPinToInstall() {
        mise.pinsTheOffer()
        drifting("hub")
        pinNotInstalledIn(elixirModule("web").also { on(it, unpinned("Web")) })
        rescanOnceTheToolManagerAnswers()
        val both = drifts().single()
        assertEquals(listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK, DONT_WARN_DIFFERENCE), both.links)
        assertEquals("hub's difference, then web's pin", 2, both.lines.size)
        onScreen(pins().single())

        click(pins().single(), DONT_WARN_DIFFERENCE, project)
        rescanPins()
        assertEquals(listOf(Shown(TOOL_MANAGER, listOf(both.lines.last()), emptyList())), drifts())

        drifting("alpha")
        rescanPins()
        assertEquals(listOf(driftOf(hubDiffers.replace("hub", "alpha"), both.lines.last())), drifts())
    }

    fun testDontWarnAboutThisDifferenceOfAnUmbrellaIsOfItsAppsToo() {
        mise.pinsTheOffer()
        val own = unpinned("Own")
        umbrella("alpha", "beta").forEach { on(it, own) }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescanOnceTheToolManagerAnswers()

        click(pins().single(), DONT_WARN_DIFFERENCE, project)
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("their banners read this", emptyMap<String, Any>(), project.service<ProjectSdkConditions>().latest.value!!.drift)
    }

    /** As the platform's "Don't show again for this project" does, on each in turn. */
    @Suppress("UnstableApiUsage") // `Notification.setDoNotAskFor` is `@Experimental`
    fun testSilencingOneToolManagerNoticeLeavesTheOthers() {
        val causes = listOf(
            NoticeCause.ToolManagerOffer,
            NoticeCause.ToolManagerConfigRefused,
            NoticeCause.ToolManagerConfigUnreadable,
            NoticeCause.PinDrift,
            NoticeCause.ToolManager,
        )
        runInEdtAndWait { SdkNotices(project).post(causes.map { Notice(it, setOf(it), listOf("$it")) }, unreadable = emptySet()) }
        val told = synchronized(notices) { notices.takeLast(causes.size) }
        assertEquals("precondition", causes.map { "$it" }, told.map { it.content })

        val silenced = mutableListOf<NoticeCause>()
        for ((cause, notification) in causes.zip(told)) {
            notification.setDoNotAskFor(project)
            silenced += cause
            assertEquals(silenced, causes.filter(SdkNotices(project)::isSilenced))
        }
    }

    fun testDontAskAgainAboutARefusedConfigLeavesDriftAndElixirSdkNotValid() {
        mise.refusesUntilTrusted()
        val hub = elixirModule("hub")
        folderOf(hub)
        on(hub, unpinned("Own"))
        val alpha = elixirModule("alpha")
        val alphas = folderOf(alpha)
        rescanPins()

        click(pins().single(), DONT_ASK_AGAIN, project)
        rescanPins()
        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("trusted", emptyList<Pair<Path, String>>(), mise.trusted)
        assertEquals("alpha has no SDK", listOf(listOf(TRUST, openConfig(alphas), CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))

        on(alpha, unpinned("Alpha's"))
        mise.pinsTheOffer()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescanPins()
        assertEquals(listOf(driftOf("alpha and hub's Elixir SDKs differ from the versions mise specifies.")), drifts())
    }

    fun testAConfigMiseDoesNotTrustIsToldInPlaceOfDrift() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub").also { on(it, unpinned("Own")) }
        val folder = toolManagerRoot(hub)
        rescanOnceTheToolManagerAnswers()
        assertEquals("precondition: it drifts", listOf(driftOf(hubDiffers)), drifts())

        mise.answer = { folder -> mise.untrustedConfig(folder.resolve("mise.toml")) }
        rescanPins()

        assertEquals(listOf(refusedConfig(folder)), drifts())
    }

    /** [mise] can't read the `mise.toml` in any folder, for a mistake at [line], if any. */
    private fun miseCantRead(line: Int? = 2, reason: String = "invalid basic string, expected `\"`") {
        mise.answer = { mise.unreadableConfig(it.resolve("mise.toml"), line, reason) }
    }

    /** The notice of a `mise.toml` in the [folder] of a working module that mise can't read, for the reason [why]. */
    private fun unreadableConfig(folder: VirtualFile, why: String = "Line 2: invalid basic string, expected `\"`") = Shown(
        "mise can't read ${folder.name}/mise.toml",
        listOf("$why. Until this is fixed, the plugin can't tell which Elixir and Erlang versions the project needs."),
        listOf(openConfig(folder), DONT_ASK_AGAIN),
    )

    /** The folder of a new module [name] on a working SDK. */
    private fun workingFolder(name: String = "hub"): VirtualFile =
        folderOf(elixirModule(name).also { on(it, paired("$name's").first) })

    fun testAConfigMiseCantReadIsToldUntilItCanAndANewMistakeInItAgain() {
        miseCantRead()
        val folder = workingFolder()
        rescanPins()
        assertEquals(listOf(unreadableConfig(folder)), drifts())
        val notice = pins().single()
        assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

        mise.answer = { null }
        rescanPins()
        assertTrue("mise reads the file", notice.isExpired)
        assertEquals(emptyList<Shown>(), drifts())

        miseCantRead()
        rescanPins()
        assertEquals("a new mistake", listOf(unreadableConfig(folder)), drifts())
    }

    fun testAMistakeWithNoLineIsToldByItsReasonAlone() {
        mise.answer = {
            mise.unreadableConfig(it.resolve(".tool-versions"), line = null, "invalid tool version \"\\\"1.20.4\": contains forbidden character '\"'")
        }
        val folder = workingFolder()
        rescanPins()

        assertEquals(
            listOf(
                Shown(
                    "mise can't read ${folder.name}/.tool-versions",
                    listOf(
                        "Invalid tool version \"\\\"1.20.4\": contains forbidden character '\"'. " +
                            "Until this is fixed, the plugin can't tell which Elixir and Erlang versions the project needs.",
                    ),
                    listOf("Open ${folder.name}/.tool-versions", DONT_ASK_AGAIN),
                ),
            ),
            drifts(),
        )
    }

    fun testAMistakesReasonIsShownAsText() {
        miseCantRead(reason = "expected `<b>`")
        workingFolder()
        folderOf(elixirModule("alpha"))
        rescanPins()

        assertEquals(
            listOf(true, true),
            listOf(pins().single(), posted().single()).map { "expected `&lt;b&gt;`" in it.content },
        )
    }

    fun testAConfigMiseCantReadOutsideTheMainFolderIsNamedWithItsFolder() {
        val folder = VfsTestUtil.createDir(tempDir.createVirtualDir(), "hub")
        PsiTestUtil.addContentRoot(elixirModule("hub").also { on(it, paired("hub's").first) }, folder)
        val config = folder.toNioPath().resolve("mise.toml")
        val configs = listOf(config, config.parent.resolveSibling("mise.toml"), Path.of("/home/user/.config/mise/config.toml"))

        val told = configs.map { path ->
            mise.answer = { mise.unreadableConfig(path, folder = it) }
            rescanPins()
            drifts().single().run { title to links.first() }
        }

        assertEquals(configs.map { "${it.parent.fileName}/${it.fileName}" }.map { "mise can't read $it" to "Open $it" }, told)
    }

    fun testAConfigMiseCantReadInTheMainFolderIsNamedAlone() {
        val (opened, folder) = openedThroughASymlink()
        mise.answer = { mise.unreadableConfig(folder.resolve("mise.toml"), folder = it) }

        analysed(opened)
        rescan(opened)

        val told = fresh.after(openedNotices).filter { it.groupId == TOOL_MANAGER }.map(::Shown)
        assertEquals(listOf("mise can't read mise.toml" to listOf("Open mise.toml", DONT_ASK_AGAIN)), told.map { it.title to it.links })
    }

    /** The one-based line the caret is on in [config], open in an editor. */
    private fun caretLine(config: VirtualFile): Int? = runInEdtAndGet {
        FileEditorManager.getInstance(project).getEditors(config).filterIsInstance<TextEditor>().firstOrNull()
            ?.editor?.caretModel?.logicalPosition?.line?.plus(1)
    }

    /** A `mise.toml` of several lines in [folder], closed when the test ends. */
    private fun miseToml(folder: VirtualFile): VirtualFile =
        WriteAction.computeAndWait<VirtualFile, Throwable> {
            folder.createChildData(this, "mise.toml").also { VfsUtil.saveText(it, "[tools]\nelixir = \"1.20.4\n\n") }
        }.also { config ->
            Disposer.register(testRootDisposable) { runInEdtAndWait { FileEditorManager.getInstance(project).closeFile(config) } }
        }

    fun testOpenMiseTomlPutsTheCaretAtTheMistake() {
        miseCantRead()
        val folder = workingFolder()
        val config = miseToml(folder)
        rescanPins()

        click(pins().single(), openConfig(folder), project)
        SdkFixtures.waitUntil("the caret is at the mistake") { caretLine(config) == 2 }

        miseCantRead(line = null)
        rescanPins()
        click(pins().last(), openConfig(folder), project)
        SdkFixtures.waitUntil("with no line, the caret is at the start") { caretLine(config) == 1 }
    }

    fun testOpenMiseTomlOnAClosedNoticePutsTheCaretWhereTheMistakeIsNow() {
        miseCantRead()
        val folder = workingFolder()
        val config = miseToml(folder)
        rescanPins()
        val closed = pins().single().also(Notification::expire)

        miseCantRead(line = 3)
        rescanPins()
        click(closed, openConfig(folder), project)

        SdkFixtures.waitUntil("the config opens") { caretLine(config) != null }
        dispatchForAWhile()
        assertEquals(3, caretLine(config))
    }

    fun testDontAskAgainAboutAConfigMiseCantReadHoldsForItsNextMistake() {
        miseCantRead()
        workingFolder()
        rescanPins()
        val notice = pins().single()

        click(notice, DONT_ASK_AGAIN, project)
        assertTrue("it closes", notice.isExpired)
        mise.answer = { null }
        rescanPins()
        miseCantRead()
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertTrue("a new service for the project", SdkNotices(project).isSilenced(NoticeCause.ToolManagerConfigUnreadable))
    }

    fun testAMistakeThatMovesReplacesAnOpenNoticeAndLeavesAClosedOne() {
        miseCantRead()
        val folder = workingFolder()
        rescanPins()
        val open = pins().single()
        onScreen(open)

        miseCantRead(line = 3)
        rescanPins()
        assertTrue("replaced", open.isExpired)
        assertEquals(listOf(unreadableConfig(folder, "Line 3: invalid basic string, expected `\"`")), drifts())

        pins().last().expire()
        miseCantRead(line = 4)
        rescanPins()
        assertEquals("closed", emptyList<Shown>(), drifts())
    }

    fun testTrustingAConfigMiseCantReadTellsItsMistakeInstead() {
        mise.answer = { folder ->
            val config = folder.resolve("mise.toml")
            if (mise.trusted.any { it.second == "$config" }) mise.unreadableConfig(config) else mise.untrustedConfig(config)
        }
        val folder = workingFolder()
        rescanPins()
        val refused = pins().single()
        assertEquals("precondition", refusedConfig(folder), Shown(refused))

        click(refused, TRUST, project)

        SdkFixtures.waitUntil("the config is trusted") { mise.trusted.isNotEmpty() }
        rescanPins()
        assertEquals(listOf(unreadableConfig(folder)), drifts())
        assertTrue("the permission is given", refused.isExpired)
    }

    fun testAConfigMiseCantReadIsToldByElixirSdkNotValidAloneBesideAnothersOwnNotice() {
        miseCantRead()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        val hubs = folderOf(elixirModule("hub"))
        rescanPins()
        val hubsNotice = Shown(
            ELIXIR_SDK_NOT_VALID,
            listOf(
                "hub has no Elixir SDK. mise can't read ${hubs.name}/mise.toml (line 2: invalid basic string, expected `\"`), " +
                    "so the plugin can't tell which versions it needs.",
            ),
            listOf(openConfig(hubs), CHOOSE_ELIXIR_SDK),
        )
        assertEquals(listOf(hubsNotice), shown())
        assertEquals("no notice of its own", emptyList<Shown>(), drifts())

        val webs = workingFolder("web")
        rescanPins()

        assertEquals(listOf(hubsNotice), shown())
        assertEquals(listOf(unreadableConfig(webs)), drifts())
    }

    fun testTwoModulesWhoseOneConfigMiseCantReadShareALine() {
        val config = folderOf(elixirModule("hub")).toNioPath().resolveSibling("mise.toml")
        folderOf(elixirModule("alpha"))
        mise.answer = { mise.unreadableConfig(config, line = null, reason = "Permission denied (os error 13)", folder = it) }
        rescanPins()

        val name = "${config.parent.fileName}/mise.toml"
        assertEquals(
            listOf(
                Shown(
                    ELIXIR_SDK_NOT_VALID,
                    listOf(
                        "alpha and hub have no Elixir SDK. mise can't read $name (Permission denied (os error 13)), " +
                            "so the plugin can't tell which versions they need.",
                    ),
                    // It is in the project's main folder, which a link leaves out.
                    listOf("Open mise.toml", CHOOSE_ELIXIR_SDK),
                ),
            ),
            shown(),
        )
    }

    fun testAConfigToTrustLeadsTheLinksOfOneMiseCantRead() {
        val alphas = folderOf(elixirModule("alpha"))
        val hubs = folderOf(elixirModule("hub"))
        mise.answer = { folder ->
            val config = folder.resolve("mise.toml")
            if (folder == alphas.toNioPath()) mise.unreadableConfig(config) else mise.untrustedConfig(config)
        }
        rescanPins()

        assertEquals(listOf(listOf(TRUST, openConfig(hubs), openConfig(alphas), CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
    }

    /** Has the user close the notice of a drifting hub; returns what mise answered. */
    private fun closedDrift(): (Path) -> ToolManagerResult? {
        mise.pinsTheOffer()
        drifting("hub")
        rescanPins()
        pins().single().expire()
        return mise.answer
    }

    fun testAClosedDriftStaysClosedOverAFailedScan() {
        val reads = closedDrift()

        mise.fails()
        rescanPins()
        mise.answer = reads
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("notices posted", 1, pins().size)
    }

    fun testAClosedDriftStaysClosedOnceMiseReadsItsConfigAgain() {
        val reads = closedDrift()

        miseCantRead()
        rescanPins()
        mise.answer = reads
        rescanPins()
        assertEquals("the same difference", emptyList<Shown>(), drifts())

        miseCantRead()
        rescanPins()
        mise.answer = { only1162() }
        rescanPins()
        assertEquals("another", listOf(driftOf("hub's Elixir SDK is 1.17.3 (Erlang 27.3.4), but mise specifies Elixir 1.16.2-otp-27.")), drifts())
    }

    fun testADriftOnScreenGoesWhileMiseCantReadItsConfigAndComesBack() {
        mise.pinsTheOffer()
        val reads = mise.answer
        drifting("hub")
        rescanPins()
        val drift = pins().single()
        onScreen(drift)

        miseCantRead()
        rescanPins()
        assertTrue("it goes", drift.isExpired)

        mise.answer = reads
        rescanPins()
        assertEquals("it comes back", listOf(driftOf(hubDiffers)), drifts())
    }

    fun testAClosedDriftOfAConfigMiseCantReadIsRememberedOverAnotherModulesDrift() {
        mise.pinsTheOffer()
        val reads = mise.answer
        val hubs = folderOf(elixirModule("hub").also { on(it, unpinned("Own")) }).toNioPath()
        val web = drifting("web")
        rescanPins()
        pins().single().expire()

        mise.answer = { if (it == hubs) mise.unreadableConfig(it.resolve("mise.toml")) else reads(it) }
        rescanPins()
        on(web, paired("Other", install("27", "27.3.4"), elixirInstall("1.16.2", "27")).first)
        rescanPins()
        val webs = "web's Elixir SDK is 1.16.2 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4."
        assertEquals("precondition: web's is told anew", listOf(driftOf(webs)), drifts().filter { it.title == TOOL_MANAGER })
        pins().filterNot(Notification::isExpired).forEach(Notification::expire)
        val told = pins().size

        mise.answer = reads
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("notices posted", told, pins().size)
    }

    fun testAClosedPermissionNoticeStaysClosedOverAFailedScan() {
        mise.refusesUntilTrusted()
        val refuses = mise.answer
        workingFolder()
        rescanPins()
        pins().single().expire()

        mise.fails()
        rescanPins()
        mise.answer = refuses
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("notices posted", 1, pins().size)
    }

    /** Puts the one of [notices] on screen, runs [change] and [scan], and asserts that it stays with nothing else posted. */
    private fun assertStaysOnScreenOver(
        notices: () -> List<Notification>,
        scan: () -> Unit = ::rescanPins,
        change: () -> Unit,
    ): Notification {
        val notice = notices().single()
        onScreen(notice)

        change()
        scan()

        assertFalse("the notice stays", notice.isExpired)
        assertEquals("notices posted", listOf(notice), notices())
        return notice
    }

    fun testAnOpenElixirSdkNotValidStaysWhilePinsThatReadTheSameChangeAndConfiguresFromTheNewOnes() {
        val old = mise.offeredPins()
        val new = mise.success(ToolEntry("1.16.2-otp-27", elixirInstall("1.16.2", "27"), true), old.versions.erlang)
        mise.answer = { old }
        val hub = elixirModule("hub")
        toolManagerRoot(hub)
        rescanPins()

        val notice = assertStaysOnScreenOver(::posted) { mise.answer = { new } }

        assertPutsOn(listOf(hub), new.versions, { click(notice, CONFIGURE_FROM_MISE, project) })
    }

    fun testAnOpenPermissionNoticeStaysOnceItsFirstModuleGoesAndTrustsInAnothersFolder() {
        val parent = tempDir.createVirtualDir()
        val config = parent.toNioPath().resolve("mise.toml")
        val (alpha, beta) = listOf("alpha", "beta").map { name ->
            elixirModule(name).also {
                on(it, paired("$name's").first)
                PsiTestUtil.addContentRoot(it, VfsTestUtil.createDir(parent, name))
            }
        }
        mise.answer = { mise.untrustedConfig(config) }
        rescanPins()

        val notice = assertStaysOnScreenOver(::pins) {
            WriteAction.runAndWait<Throwable> { ModuleManager.getInstance(project).disposeModule(alpha) }
        }
        click(notice, TRUST, project)

        SdkFixtures.waitUntil("the config is trusted") { mise.trusted.isNotEmpty() }
        assertEquals(listOf(folderPath(beta) to "$config"), mise.trusted)
    }

    private fun folderPath(module: Module): Path = ModuleRootManager.getInstance(module).contentRoots.single().toNioPath()

    fun testAnOpenDriftStaysForAnotherSdkOfTheSameVersionsAndDontWarnQuietsIt() {
        mise.pinsTheOffer()
        val hub = drifting("hub")
        rescanPins()

        val notice = assertStaysOnScreenOver(::pins) { on(hub, unpinned("Other")) }
        click(notice, DONT_WARN_DIFFERENCE, project)
        rescanPins()

        assertEquals(emptyList<Shown>(), drifts())
        assertEquals("its banner reads this", emptyMap<String, Any>(), project.service<ProjectSdkConditions>().latest.value!!.drift)
    }

    fun testAnOpenOtpMismatchStaysOnceAnotherModuleHasItAndAsksForBoth() {
        val (mismatched, _) = otpMismatched()
        val hub = elixirModule("hub").also { on(it, mismatched) }
        rescan()

        var alpha: Module? = null
        val notice = assertStaysOnScreenOver(::posted, scan = { rescan() }) { alpha = elixirModule("alpha").also { on(it, mismatched) } }
        click(notice, CHOOSE_ELIXIR_SDK, project)

        assertEquals(listOf(listOf(alpha, hub)), chooser.chooserAsked)
    }

    fun testAClosedOtpMismatchIsToldAgainOnceAnotherModuleHasIt() {
        val (mismatched, _) = otpMismatched()
        on(elixirModule("hub"), mismatched)
        rescan()
        posted().single().expire()

        on(elixirModule("alpha"), mismatched)
        rescan()

        assertEquals(listOf(OTP_VERSION_MISMATCH), shown().map(Shown::title))
        assertEquals("told again", 2, posted().size)
    }

    fun testAnOpenPermissionNoticeIsReplacedByOneForAnotherConfigOfTheSameName() {
        mise.refusesUntilTrusted()
        val (first, second) = listOf("one", "two").map { name ->
            VfsTestUtil.createDir(tempDir.createVirtualDir(), "hub").also { folder ->
                PsiTestUtil.addContentRoot(elixirModule(name).also { on(it, paired("$name's").first) }, folder)
            }
        }
        rescanPins()
        val notice = pins().single()
        assertEquals("precondition", refusedConfig(first), Shown(notice))
        onScreen(notice)

        // As `mise trust` in a terminal does.
        mise.trusted += first.toNioPath() to first.toNioPath().resolve("mise.toml").toString()
        rescanPins()
        assertTrue("replaced", notice.isExpired)
        assertEquals(listOf(refusedConfig(second)), drifts())
        click(pins().last(), TRUST, project)

        SdkFixtures.waitUntil("a config is trusted") { mise.trusted.size == 2 }
        assertEquals(second.toNioPath().resolve("mise.toml").toString(), mise.trusted.last().second)
    }

    fun testTheTrustLinkOfAClosedElixirSdkNotValidTrustsNoOtherConfig() {
        mise.refusesUntilTrusted()
        val alphas = folderOf(elixirModule("alpha")).toNioPath()
        folderOf(elixirModule("beta"))
        rescanPins()
        val closed = posted().single().also(Notification::expire)
        val alphasConfig = alphas to alphas.resolve("mise.toml").toString()
        mise.trusted += alphasConfig
        rescanPins()

        click(closed, TRUST, project)

        SdkFixtures.waitUntil("the click trusts a config") { mise.trusted.size == 2 }
        assertEquals(listOf(alphasConfig, alphasConfig), mise.trusted)
    }

    fun testMixDepsSilencedStaySilentOnceTheProjectReopens() {
        val root = createTempDir("silenced").toPath()
        var opened = openProject(root)
        fun told() = synchronized(openedNotices) { openedNotices.filter { it.title == "Mix deps check failed (hub)" } }
        Notifier.mixDepsCheckFailed(opened, "hub", "no mix")
        SdkFixtures.waitUntil("the failure is told") { told().size == 1 }
        click(told().single(), DONT_ASK_AGAIN, opened)
        PlatformTestUtil.saveProject(opened, true)
        close(opened)

        opened = openProject(root)
        Notifier.mixDepsCheckFailed(opened, "hub", "no mix")
        dispatchForAWhile()

        assertEquals(emptyList<Shown>(), told().map(::Shown))
    }

    fun testToolManagerErrorsAloneAreToldWithNoElixirSdkAndOpenTheModuleSdksPage() {
        errorsIn(elixirModule("hub"))

        rescanOnceTheToolManagerAnswers()

        assertEquals(
            listOf(
                PinShown(
                    "Elixir SDK Not Configured",
                    "No Elixir SDK is configured for this project. Code insight will not work." +
                        "<br><br><b>Tool manager errors:</b><br>&#8226; [${mise.name}] $MISE_ERROR",
                    listOf(OPEN_RECORDED),
                ),
            ),
            pinNotices(),
        )

        val notice = pins().single()
        assertTrue("its group is registered", NotificationGroupManager.getInstance().isGroupRegistered(notice.groupId))

        click(notice, OPEN_RECORDED, project)

        assertEquals(listOf(project to SettingsPage.MODULE_SDKS), chooser.settingsOpened)
    }

    fun testToolManagerErrorsAloneAreNotToldWhileAModulesElixirSdkHomeIsGone() {
        val gone = paired("Gone").first
        errorsIn(elixirModule("hub").also { on(it, gone) })
        deleteOnDisk(gone.homePath!!)

        rescanOnceTheToolManagerAnswers()

        assertEquals(emptyList<PinShown>(), pinNotices())
    }

    fun testToolManagerErrorsAloneAreNotToldWhileAModulesElixirSdkHasNoErlangSdk() {
        errorsIn(elixirModule("hub").also { on(it, unpaired("Unpaired")) })

        rescanOnceTheToolManagerAnswers()

        assertEquals(emptyList<PinShown>(), pinNotices())
    }

    fun testToolManagerErrorsAloneAreToldWhileTheOnlyElixirSdkNamedIsMissing() {
        errorsIn(elixirModule("hub").also { namingMissing(it, "Missing") })

        rescanOnceTheToolManagerAnswers()

        assertEquals(listOf("Elixir SDK Not Configured"), pinNotices().map(PinShown::title))
    }

    fun testToolManagerErrorsAloneAreNotToldWhileAModuleHasAnElixirSdk() {
        errorsIn(elixirModule("hub"))
        errorsIn(elixirModule("alpha").also { on(it, paired("Working").first) })

        rescanOnceTheToolManagerAnswers()

        assertEquals(emptyList<PinShown>(), pinNotices())
    }

    /**
     * A faceted module of another type whose own Elixir SDK differs from the Elixir project SDK, both working, gets no
     * notice, and the widget tells nothing of it.
     */
    fun testAModulesOwnElixirSdkDifferingFromTheProjectsIsToldByNothing() {
        val projectSdk = SdkFixtures.makeProjectSdk(project, paired("Project").first)
        Disposer.register(testRootDisposable) {
            WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
        }
        val faceted = SdkFixtures.inheritingFacetModule(doCreateRealModule("faceted"))
        on(faceted, paired("Own").first)
        assertNotSame("precondition: the SDKs differ", projectSdk, ModuleRootManager.getInstance(faceted).sdk)
        Disposer.register(testRootDisposable, ElixirEditorBasedSdkWidget(project, widgetScope()))

        rescan()
        dispatchForAWhile()

        assertEquals(emptyList<String>(), synchronized(notices) { notices.map { "${it.groupId}: ${it.title}: ${it.content}" } })
    }

    fun testOneWorkingElixirSdkLeadsTheLinksWithUseThenChoose() {
        val (working, _) = paired("Working")
        elixirModule("hub")

        rescan()

        assertEquals(listOf(Shown(ELIXIR_SDK_NOT_VALID, listOf("hub has no Elixir SDK."), listOf(use(working), CHOOSE_ELIXIR_SDK))), shown())
    }

    fun testTwoWorkingElixirSdksGiveChooseAlone() {
        paired("A")
        paired("B")
        elixirModule("hub")

        rescan()

        assertEquals(listOf(listOf(CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
    }

    fun testConfigureFromOpensANewElixirSdksPageOverTheClickedLink() {
        mise.pins(elixirInstall("1.18.4", "27"), null)
        toolManagerRoot(elixirModule("hub"))
        rescan()
        onScreen(posted().single())
        ToolManagerSdkCheckerService.getInstance(project)
        SdkFixtures.waitUntil("mise's offer") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }

        click(posted().last(), CONFIGURE_FROM_MISE, project)

        SdkFixtures.waitUntil("the new SDK's page opens") { dialog.opened.isNotEmpty() }
        assertEquals(CONFIGURE_FROM_MISE, (dialog.parents.single() as JLabel).text)
    }

    fun testNoWorkingElixirSdkGivesChooseAlone() {
        elixirModule("hub")
        unpaired("Unpaired")

        rescan()

        assertEquals(listOf(listOf(CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
    }

    fun testAToolManagersOfferLeadsInsteadOfUse() {
        mise.pinsTheOffer()
        val hub = elixirModule("hub")
        PsiTestUtil.addContentRoot(hub, tempDir.createVirtualDir())
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        paired("Working")
        rescan()
        onScreen(posted().single())

        ToolManagerSdkCheckerService.getInstance(project)

        SdkFixtures.waitUntil("mise's offer replaces Use") { shown().singleOrNull()?.links == listOf(CONFIGURE_FROM_MISE, CHOOSE_ELIXIR_SDK) }
    }

    fun testAnOpenNoticeIsReplacedAsUsesOfferComesAndGoes() {
        elixirModule("hub")
        rescan()
        val first = posted().single()
        onScreen(first)

        val (working, _) = paired("Working")
        rescan()

        assertTrue("the first expired as the offer came", first.isExpired)
        assertEquals(listOf(listOf(use(working), CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
        val second = posted().last()
        onScreen(second)

        paired("Second")
        rescan()

        assertTrue("the second expired as the offer went", second.isExpired)
        assertEquals(listOf(listOf(CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
    }

    fun testADismissedNoticeStaysAwayAsUsesOfferComes() {
        elixirModule("hub")
        rescan()
        posted().single().expire()

        paired("Working")
        rescan()

        assertEquals(emptyList<Shown>(), shown())
        assertEquals(1, posted().size)
    }

    fun testUseOnIdeaSetsTheProjectSdkLeavingTheModuleEntriesThenTheNoticeExpires() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        val jdk = SdkFixtures.jdk("Own JDK", testRootDisposable)
        on(alpha, jdk)
        clearProjectSdkAfterTheTest()
        rescan()
        val notice = posted().single()
        assertEquals(listOf("alpha and hub have no Elixir SDK."), Shown(notice).lines)

        click(notice, use(working), project)

        assertSame("the project SDK", working, ProjectRootManager.getInstance(project).projectSdk)
        assertNamesNoSdkOfItsOwn(hub)
        assertSame("alpha keeps its own JDK", jdk, ModuleRootManager.getInstance(alpha).sdk)
        assertEquals("no ask", emptyList<List<Module>>(), chooser.chooserAsked)
        rescan()
        assertTrue("the notice expired", notice.isExpired)
        assertEquals(emptyList<Shown>(), shown())
    }

    fun testUseWritesNothingForAnSdkDeletedFirst() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()

        WriteAction.runAndWait<Throwable> { ProjectJdkTable.getInstance().removeJdk(working) }
        click(notice, use(working), project)

        assertNothingWritten(hub)
    }

    fun testUseWritesNothingForAnSdkRefusedFirst() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()

        deleteOnDisk(working.homePath!!)
        click(notice, use(working), project)

        assertNothingWritten(hub)
    }

    /** A dismissed notice kept in the Notifications tool window writes nothing once a second working SDK is added. */
    fun testADismissedNoticesUseWritesNothingOnceASecondWorkingSdkIsAdded() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()
        notice.expire()

        paired("Second")
        rescan()
        click(notice, use(working), project)

        assertNothingWritten(hub)
    }

    /** A dismissed notice's "Use <name>" writes nothing once another SDK is the one working Elixir SDK. */
    fun testADismissedNoticesUseWritesNothingOnceAnotherSdkIsTheOneWorking() {
        val (first, _) = paired("First")
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()
        notice.expire()

        // Made first, as a home made after the deletion would take the deleted one's path.
        val (second, _) = paired("Second")
        deleteOnDisk(first.homePath!!)
        rescan()
        assertEquals("precondition: the notice kept", 1, posted().size)
        assertEquals("precondition: the second works", second.name, project.service<ProjectSdkConditions>().latest.value?.onlyWorkingElixirSdk)
        click(notice, use(first), project)

        assertNothingWritten(hub)
    }

    /** A dismissed notice's refused "Use <name>" leaves the tool window, and the notice is told with its current links. */
    fun testADismissedNoticesRefusedUseIsReplacedByTheNoticeWithItsCurrentLinks() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()
        paired("Second")
        rescan()
        assertEquals("precondition: the dismissed notice kept as it was", listOf(Shown(notice)), shown())
        assertEquals("precondition: its links", listOf(use(working), CHOOSE_ELIXIR_SDK), Shown(notice).links)

        click(notice, use(working), project)

        assertNothingWritten(hub)
        assertTrue("the refused link's notification expired", notice.isExpired)
        SdkFixtures.waitUntil("the click's scan tells the notice again") { shown().isNotEmpty() }
        assertEquals(listOf(listOf(CHOOSE_ELIXIR_SDK)), shown().map(Shown::links))
    }

    fun testUseOfAnSdkRefusedWithNoChangeSourceSeeingItScansAndReplacesTheNotice() {
        val wsl = InstallableDistribution(createTempDir("wsl elixir"))
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, wsl, testRootDisposable)
        val erlang = erlang("WSL Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))
        val elixir = elixirOn("WSL Elixir", WSL_ELIXIR_HOME, erlang)
        val hub = elixirModule("hub")
        rescan()
        val notice = posted().single()
        assertEquals("precondition: offered", listOf(use(elixir), CHOOSE_ELIXIR_SDK), Shown(notice).links)
        onScreen(notice)

        wsl.installed = false
        click(notice, use(elixir), project)

        assertNothingWritten(hub)
        SdkFixtures.waitUntil("the click's scan replaces the notice") { shown().singleOrNull()?.links == listOf(CHOOSE_ELIXIR_SDK) }
        assertTrue("the first expired", notice.isExpired)
    }

    fun testUseLeadsAMissingAndAGoneSdksNoticeToo() {
        val (gone, _) = paired("Gone")
        val (working, _) = paired("Working")
        deleteOnDisk(gone.homePath!!)
        namingMissing(elixirModule("hub"), "Elixir 1.19.5")
        on(elixirModule("alpha"), gone)

        rescan()

        assertEquals(listOf(listOf(use(working), CHOOSE_ELIXIR_SDK, EDIT_SDK)), shown().map(Shown::links))
    }

    fun testUseNamesTheSdkInAnElixirModulesOwnEntryLeavingNoProjectSdk() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        namingMissing(hub, "Elixir 1.19.5")
        clearProjectSdkAfterTheTest()
        rescan()

        click(posted().single(), use(working), project)

        assertSame("hub's own entry", working, ModuleRootManager.getInstance(hub).sdk)
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testUseNamesTheSdkInAnElixirModulesOwnEntryLeavingARefusedProjectSdk() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        namingMissing(hub, "Elixir 1.19.5")
        val refused = unpaired("Refused")
        SdkFixtures.makeProjectSdk(project, refused)
        clearProjectSdkAfterTheTest()
        rescan()

        click(posted().first { it.title == ELIXIR_SDK_NOT_VALID }, use(working), project)

        assertSame("hub's own entry", working, ModuleRootManager.getInstance(hub).sdk)
        assertSame("the project SDK left as it was", refused, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testUseOnAFacetedModulesOwnEntrySetsTheProjectSdkItThenInherits() {
        val (working, _) = paired("Working")
        FacetModelFixtures.facet(module)
        namingMissing(module, "Elixir 1.19.5")
        clearProjectSdkAfterTheTest()
        rescan()

        click(posted().single(), use(working), project)

        assertSame("the project SDK", working, ProjectRootManager.getInstance(project).projectSdk)
        assertTrue("the module inherits it", ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testUseReplacesADanglingProjectSdkName() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        clearProjectSdkAfterTheTest()
        WriteAction.runAndWait<Throwable> {
            ProjectRootManager.getInstance(project).setProjectSdkName("Elixir 1.19.5", ElixirSdkType.instance.name)
        }
        rescan()

        click(posted().single(), use(working), project)

        assertSame("the project SDK", working, ProjectRootManager.getInstance(project).projectSdk)
        assertNamesNoSdkOfItsOwn(hub)
    }

    fun testUseNamesTheSdkInAnElixirModulesOwnEntryWhoseSdksHomeIsGone() {
        val (gone, _) = paired("Gone")
        val (working, _) = paired("Working")
        deleteOnDisk(gone.homePath!!)
        val hub = elixirModule("hub")
        on(hub, gone)
        clearProjectSdkAfterTheTest()
        rescan()

        click(posted().single(), use(working), project)

        assertSame("hub's own entry", working, ModuleRootManager.getInstance(hub).sdk)
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testUseReplacesAProjectSdkWhoseHomeIsGone() {
        val (gone, _) = paired("Gone")
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        SdkFixtures.makeProjectSdk(project, gone)
        clearProjectSdkAfterTheTest()
        deleteOnDisk(gone.homePath!!)
        rescan()

        click(posted().single { !it.isExpired }, use(working), project)

        assertSame("the project SDK", working, ProjectRootManager.getInstance(project).projectSdk)
        assertNamesNoSdkOfItsOwn(hub)
    }

    fun testDeletingOneOfTwoWorkingSdksOffersTheOtherWhereTheDeletedOneWasNamed() {
        val (deleted, _) = paired("Deleted")
        val (other, _) = paired("Other")
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        on(hub, deleted)
        on(alpha, deleted)
        clearProjectSdkAfterTheTest()
        rescan()
        assertEquals("precondition: nothing to tell", emptyList<Shown>(), shown())

        delete(deleted)
        rescan()
        val notice = posted().single { !it.isExpired }
        assertEquals(
            Shown(
                ELIXIR_SDK_NOT_VALID,
                listOf("Elixir SDK '${deleted.name}' was deleted. alpha and hub have no Elixir SDK."),
                listOf(use(other), CHOOSE_ELIXIR_SDK),
            ),
            Shown(notice),
        )

        click(notice, use(other), project)

        assertSame("hub's own entry", other, ModuleRootManager.getInstance(hub).sdk)
        assertSame("alpha's own entry", other, ModuleRootManager.getInstance(alpha).sdk)
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testUseWritesBothMissingNamesOfOneNotice() {
        val (working, _) = paired("Working")
        val hub = elixirModule("hub")
        namingMissing(hub, "Elixir 1.19.5")
        val alpha = elixirModule("alpha")
        clearProjectSdkAfterTheTest()
        WriteAction.runAndWait<Throwable> {
            ProjectRootManager.getInstance(project).setProjectSdkName("Elixir 1.17.3", ElixirSdkType.instance.name)
        }
        rescan()

        click(posted().single(), use(working), project)

        assertSame("hub's own entry", working, ModuleRootManager.getInstance(hub).sdk)
        assertSame("the project SDK alpha inherits", working, ProjectRootManager.getInstance(project).projectSdk)
        assertNamesNoSdkOfItsOwn(alpha)
    }

    /** Records any question asked until the test ends, each answered by cancelling. */
    private fun noAsk(): Asked = Asked().also { it.recordMessages(testRootDisposable) }

    /** A working Elixir SDK [name] on a home on disk, paired with [erlang]. */
    private fun pairedWith(name: String, erlang: Sdk): Sdk =
        elixirPairedBy(name) {
            SdkFixtures.commitPairing(it, erlang)
            ElixirSdkPathConfigurator.configure(it)
        }

    /** An Erlang SDK [name] at [home], with its code paths. */
    private fun erlangAt(name: String, home: String): Sdk =
        SdkFixtures.withCodePaths(erlang(name, home))

    /** Sets the project SDK back to none when the test ends, before its SDKs leave the table. */
    private fun clearProjectSdkAfterTheTest() =
        Disposer.register(testRootDisposable) {
            WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
        }

    /** Asserts [module] still reads the project SDK, naming no SDK of its own. */
    private fun assertNamesNoSdkOfItsOwn(module: Module) =
        assertEquals(
            "${module.name} names no SDK of its own",
            emptyList<ModuleJdkOrderEntry>(),
            ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<ModuleJdkOrderEntry>(),
        )

    /** Asserts a click wrote nothing: no project SDK, [module] still reading it, and no chooser asked. */
    private fun assertNothingWritten(module: Module) {
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
        assertNamesNoSdkOfItsOwn(module)
        assertEquals("no ask", emptyList<List<Module>>(), chooser.chooserAsked)
    }

    /** The one tool manager, mise, recording what it was asked. */
    private val mise by lazy { FakeToolManager().install(testRootDisposable) }

    /** Gives [module] a content root where mise pins an Elixir it hasn't installed; returns the root. */
    private fun pinNotInstalledIn(module: Module): VirtualFile {
        val folder = folderOf(module)
        val elsewhere = mise.answer
        val notInstalled = mise.success(ToolEntry("1.18.4-otp-27", SdkFixtures.fakeHome("mise/elixir"), false), null)
        mise.answer = { if (it == folder.toNioPath()) notInstalled else elsewhere(it) }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        return folder
    }

    /** Gives [module] a content root where mise answers [MISE_ERROR]. */
    private fun errorsIn(module: Module) {
        mise.answer = { ToolManagerResult.Error(mise.name, MISE_ERROR) }
        toolManagerRoot(module)
    }

    /** Gives [module] a content root, the user having chosen mise. */
    private fun toolManagerRoot(module: Module): VirtualFile =
        folderOf(module).also { ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false)) }

    /** Asserts that the one notice of [notices], on screen, isn't replaced when the user chooses mise. */
    private fun assertStaysOnceMiseIsChosen(notices: () -> List<Notification>) {
        val notice = notices().single()
        onScreen(notice)

        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        rescanPins()

        assertFalse("the notice stays open", notice.isExpired)
        assertEquals(listOf(notice), notices())
    }

    /** Gives [module] a content root; returns it. */
    private fun folderOf(module: Module): VirtualFile = tempDir.createVirtualDir().also { PsiTestUtil.addContentRoot(module, it) }

    /** Every offer of a tool manager made on open, live or not. */
    private fun toolManagerOffers(from: List<Notification> = notices): List<Notification> =
        synchronized(from) { from.filter { it.content.startsWith("mise specifies") } }

    /** Scans the tool manager's pins, then the conditions. */
    private fun rescanPins() {
        analysed(project)
        rescan()
    }

    /** Starts the tool manager's scan, as the project's startup does, and scans once its analysis has every root. */
    private fun rescanOnceTheToolManagerAnswers() {
        val analyser = ToolManagerSdkAnalyser.getInstance(project)
        ToolManagerSdkCheckerService.getInstance(project)
        val roots = ProjectRootManager.getInstance(project).contentRoots.toList()
        SdkFixtures.waitUntil("mise answers for each root") {
            roots.all { it.toNioPath() in mise.asked } && analyser.latestAnalysisResult != null
        }
        dispatchForAWhile()
        rescan()
    }

    /** The tool manager's notices, live or not, in the order posted. */
    private fun pins(): List<Notification> = fresh.after(notices).filter { it.groupId == TOOL_MANAGER }

    /** The tool manager's notices not expired, as their title shown, body and links. */
    private fun pinNotices(): List<PinShown> =
        pins().filterNot(Notification::isExpired).map {
            PinShown(StringUtil.unescapeXmlEntities(it.title), it.content, it.actions.map { action -> action.templateText.orEmpty() })
        }

    /** A tool manager's notice as the user sees it: its title, its body's HTML and its links. */
    private data class PinShown(val title: String, val body: String, val links: List<String>)

    /**
     * A content root of [module] holding a `mix.exs` and the folders [folders], none marked, as a Mix project the IDE
     * didn't import.
     */
    private fun mixRoot(
        module: Module,
        vararg folders: String,
        umbrella: Boolean = false,
        appsPath: String = "apps",
    ): VirtualFile {
        val root = createTempDir(module.name)
        File(root, "mix.exs").writeText(
            when {
                !umbrella -> "defmodule ${module.name.replaceFirstChar(Char::uppercase)}.MixProject do\nend\n"
                appsPath == "apps" -> UMBRELLA_MIX_EXS
                else -> mixExsReturning("[apps_path: \"$appsPath\"]")
            },
        )
        for (folder in folders) File(root, folder).mkdirs()
        return LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)!!.also { PsiTestUtil.addContentRoot(module, it) }
    }

    /** An Elixir module [name] of [opened] at [root], its content root a Mix project with an unmarked `test` folder. */
    private fun newMixModule(opened: Project, root: Path, name: String) {
        newElixirModule(opened, root, name)
        File(root.toFile(), "mix.exs").writeText("defmodule Held.MixProject do\nend\n")
        File(root.toFile(), "test").mkdirs()
        val content = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!
        PsiTestUtil.addContentRoot(ModuleManager.getInstance(opened).findModuleByName(name)!!, content)
    }

    /** The notices the project [openProject] last opened posts, from before its startup. */
    private var openedNotices: List<Notification> = emptyList()

    /** Opens the project at [root] until the test ends, recording its notices in [openedNotices] from before its startup. */
    private fun openProject(root: Path): Project {
        VfsRootAccess.allowRootAccess(testRootDisposable, root.toString())
        openedNotices = emptyList()
        val options = createTestOpenProjectOptions(beforeOpen = { opening ->
            openedNotices = notifiedOn(opening.messageBus, opening) { it }
        })
        val opened = ProjectManagerEx.getInstanceEx().openProject(root, options)!!
        Disposer.register(testRootDisposable) { if (!opened.isDisposed) PlatformTestUtil.forceCloseProjectWithoutSaving(opened) }
        IndexingTestUtil.waitUntilIndexesAreReady(opened)
        return opened
    }

    private fun close(opened: Project) {
        assertTrue("precondition: the project closes", ProjectManagerEx.getInstanceEx().forceCloseProject(opened, save = false))
    }

    private fun newElixirModule(opened: Project, root: Path, name: String, sdk: Sdk? = null) {
        val module = WriteAction.computeAndWait<Module, Throwable> {
            ModuleManager.getInstance(opened).newModule(root.resolve("$name.iml"), ELIXIR_MODULE_TYPE_ID)
        }
        sdk?.let { on(module, it) }
    }

    /** A notice as the user sees it: its title, its lines and its links. */
    private data class Shown(val title: String, val lines: List<String>, val links: List<String>) {
        constructor(notification: Notification) : this(
            StringUtil.unescapeXmlEntities(notification.title),
            notification.content.split("<br>").map(StringUtil::unescapeXmlEntities),
            notification.actions.map { it.templateText.orEmpty() },
        )
    }

    internal companion object {
        const val ELIXIR_SDK_NOT_VALID = "Elixir SDK not valid"
        const val ERLANG_SDK_MISSING = "Erlang SDK missing"
        const val MIX_PROJECTS_WITHOUT_MODULES = "Mix projects without modules"
        const val OTP_VERSION_MISMATCH = "OTP version mismatch"
        const val ELIXIR_SDK_WARNING = "Elixir SDK Warning"
        const val PROJECT_STRUCTURE_SUBOPTIMAL = "Elixir: Project Structure Suboptimal"
        const val UMBRELLA_SDKS_DIFFER = "Umbrella SDKs differ"
        val OFFERED = listOf("mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4 for this project.")
        val TITLES = setOf(
            ELIXIR_SDK_NOT_VALID,
            ERLANG_SDK_MISSING,
            OTP_VERSION_MISMATCH,
            UMBRELLA_SDKS_DIFFER,
            ELIXIR_SDK_WARNING,
            PROJECT_STRUCTURE_SUBOPTIMAL,
            MIX_PROJECTS_WITHOUT_MODULES,
        )

        const val RECOMMENDED =
            "For the most accurate code intelligence, we recommend that child apps are configured with their own IDE modules."
        const val LEARN_MORE = "Learn more"
        const val CHOOSE_ELIXIR_SDK = "Choose Elixir SDK..."
        const val CHOOSE_ERLANG_SDK = "Choose Erlang SDK..."
        const val EDIT_SDK = "Edit SDK..."
        const val CONFIGURE_FROM_MISE = "Configure from mise"
        const val USE_MISE = "Use mise"
        const val USE_WITH_ENVIRONMENT = "Use mise with its environment"

        /** [USE_WITH_ENVIRONMENT] where every module pins what [FakeToolManager.pinsTheOffer] does. */
        const val USE_WITH_ENVIRONMENT_NAMING_PINS = "$USE_WITH_ENVIRONMENT (Elixir 1.18.4-otp-27, Erlang 27.3.4)"
        const val TRUST = "Trust folder in mise"
        const val DONT_WARN_DIFFERENCE = "Don't warn about this difference"
        const val DONT_WARN = "Don't warn for this SDK"
        const val REFRESH_ELIXIR_SDK = "Refresh Elixir SDK"
        const val RECONFIGURE_NOW = "Reconfigure Now"
        const val DONT_ASK_AGAIN = "Don't ask again"

        /** The tool manager's notices' group. */
        const val TOOL_MANAGER = "Elixir SDK tool manager"
        const val MISE_ERROR = "mise's config here is not trusted"
        const val OPEN_RECORDED = "Open Recorded..."

        fun use(sdk: Sdk): String = "Use ${sdk.name}"
    }
}

/**
 * Each project's first [rescan] settles, tells every live notice of [groups] afresh and scans again, so the notices read
 * [after] it are those its own scan tells: a scan between fixture steps further apart than the service's debounce tells
 * a partial answer, which the final one tells again, or leaves its lines in.
 */
private class FreshRescans(private val groups: Set<String>) {
    /** Each project's notices, by how many it held at its re-tell. */
    private val retoldAt = IdentityHashMap<List<Notification>, Int>()

    /** Scans [project], whose notices are [notices], again. */
    fun rescan(test: HeavyTestCase, project: Project, notices: List<Notification>) {
        if (notices !in retoldAt) {
            test.rescan(project)
            val conditions = project.service<ProjectSdkConditions>()
            runInEdtAndWait {
                val live = synchronized(notices) {
                    retoldAt[notices] = notices.size
                    notices.filter { !it.isExpired && it.groupId in groups }
                }
                live.forEach(conditions::tellAgain)
            }
        }
        test.rescan(project)
    }

    /** [notices] from their project's re-tell on, all of them before it. */
    fun after(notices: List<Notification>): List<Notification> = synchronized(notices) { notices.drop(retoldAt[notices] ?: 0) }
}

/** WSL as the IDE sees it: one distribution, its homes found in [root] while [installed], then not installed. */
internal class InstallableDistribution(private val root: File) : WslCompatService by MockWslCompatService() {
    @Volatile
    var installed = true

    init {
        // Seen by the VFS now, so a lookup asking for no refresh, as the scan's under its read lock, finds it.
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)
    }

    override fun isReachable(path: String): Boolean = installed || !isWslUncPath(path)

    override fun findFileByPath(path: String, refresh: Boolean): VirtualFile? =
        when {
            !isWslUncPath(path) -> LocalFileSystem.getInstance().findFileByPath(path)
            !installed -> null
            refresh -> LocalFileSystem.getInstance().refreshAndFindFileByIoFile(root)
            else -> LocalFileSystem.getInstance().findFileByIoFile(root)
        }
}

/** A small IDE: "Use <name>" names the SDK in each named module's facet. */
class SdkNoticesSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    private lateinit var notices: List<Notification>

    override fun setUp() {
        super.setUp()
        // A fake install's `erl` can't start on Windows, so a deps check here would tell its failure beside the notices.
        disableMixDepsCheck(testRootDisposable)
        notices = notifiedOn(project.messageBus, testRootDisposable) { it }
    }

    private val fresh = FreshRescans(SdkNoticesTest.TITLES + SdkNoticesTest.TOOL_MANAGER)

    private fun rescan() = fresh.rescan(this, project, notices)

    private fun notValid(): Notification = fresh.after(notices).single { it.title == SdkNoticesTest.ELIXIR_SDK_NOT_VALID }

    fun testUseSetsEachNamedModulesFacet() {
        val (working, _) = paired("Working")
        FacetModelFixtures.facet(module)
        val alpha = elixirModule("alpha")
        rescan()

        click(notValid(), "Use ${working.name}", project)

        assertSame(working, ElixirSdkLookup.facetSdk(module))
        assertSame(working, ElixirSdkLookup.facetSdk(alpha))
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testUseNamesTheSdkInAFacetNamingAMissingOne() {
        val (working, _) = paired("Working")
        FacetModelFixtures.nameFacet(module, "Elixir 1.19.5")
        rescan()

        click(notValid(), "Use ${working.name}", project)

        assertSame(working, ElixirSdkLookup.facetSdk(module))
    }

    fun testUseLeavesAModuleWhoseFacetWasRemovedAfterItsNoticeWithoutOne() {
        val (working, _) = paired("Working")
        FacetModelFixtures.facet(module)
        rescan()
        val notice = notValid()
        WriteAction.runAndWait<Throwable> {
            val facets = FacetManager.getInstance(module).createModifiableModel()
            facets.removeFacet(FacetManager.getInstance(module).getFacetByType(Facet.ID)!!)
            facets.commit()
        }

        click(notice, "Use ${working.name}", project)

        assertNull("the facet stays removed", FacetManager.getInstance(module).getFacetByType(Facet.ID))
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
    }
}
