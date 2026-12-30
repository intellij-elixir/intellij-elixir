package org.elixir_lang.notification.setup_sdk

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotifications
import com.intellij.ui.EditorNotificationsImpl
import com.intellij.ui.HyperlinkLabel
import com.intellij.util.ui.UIUtil
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.choice.analysed
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.assertPutsOn
import org.elixir_lang.sdk.condition.awaitAnswer
import org.elixir_lang.sdk.condition.breakClasspath
import org.elixir_lang.sdk.condition.pairedWithABrokenClasspath
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.mixProject
import org.elixir_lang.sdk.condition.namingMissing
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.condition.unpaired
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerVersions
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities

private const val CHOOSE = "Choose Elixir SDK..."
private const val CHOOSE_ERLANG = "Choose Erlang SDK..."
private const val EDIT = "Edit SDK..."
private const val DONT_WARN = "Don't warn for this SDK"
private const val REFRESH = "Refresh Elixir SDK"
private const val RECONFIGURE_NOW = "Reconfigure Now"
private const val DONT_ASK_AGAIN = "Don't ask again"
private const val DONT_WARN_DIFFERENCE = "Don't warn about this difference"

/** An Elixir file under [root], a new content root of [module]. */
internal fun elixirFile(module: Module, root: VirtualFile): VirtualFile {
    PsiTestUtil.addContentRoot(module, root)
    return VfsTestUtil.createFile(root, "banner.ex", "")
}

/** The banner on [file], or null when it shows none. */
private fun bannerOrNull(project: Project, file: VirtualFile): EditorNotificationPanel? =
    read { Provider().collectNotificationData(project, file) }
        ?.apply(FileEditorManager.getInstance(project).openFile(file, false).first()) as EditorNotificationPanel?

/**
 * The banner the open editor on [file] shows once the editors' notifications have settled, or null when it shows none.
 * Read only once [rescan] returns, when every update a scan asked of the editors is queued: draining them while one is
 * being queued fails `completeAsyncTasks`'s own check.
 */
private fun openEditorsBanner(project: Project, file: VirtualFile): JComponent? {
    val editor = FileEditorManager.getInstance(project).openFile(file, false).first()
    val notifications = EditorNotifications.getInstance(project) as EditorNotificationsImpl
    // The platform doesn't ask [Provider] for a banner while the project is indexed.
    IndexingTestUtil.waitUntilIndexesAreReady(project)
    notifications.completeAsyncTasks()
    return notifications.getNotificationPanels(editor).entries.singleOrNull { it.key == Provider::class.java }?.value
}

internal fun banner(project: Project, file: VirtualFile): EditorNotificationPanel {
    val panel = bannerOrNull(project, file)
    assertNotNull("the banner shows", panel)
    return panel!!
}

/** The banner on an Elixir file in [module], under [root]. */
private fun banner(project: Project, module: Module, root: VirtualFile): EditorNotificationPanel = banner(project, elixirFile(module, root))

private val EditorNotificationPanel.links: List<String>
    get() = UIUtil.findComponentsOfType(this, HyperlinkLabel::class.java).map(HyperlinkLabel::getText)

private fun EditorNotificationPanel.click(link: String) =
    UIUtil.findComponentsOfType(this, HyperlinkLabel::class.java).single { it.text == link }.doClick()

/** Clicks the [banner]'s one link, [CHOOSE]. */
private fun clickBannersLink(project: Project, module: Module, root: VirtualFile) {
    val panel = banner(project, module, root)
    assertEquals(listOf(CHOOSE), panel.links)
    panel.click(CHOOSE)
}

/** Makes an Elixir SDK named [name], in the table until [disposable] goes, [project]'s SDK. */
private fun elixirProjectSdk(project: Project, name: String, disposable: Disposable) {
    val sdk = SdkFixtures.register(SdkFixtures.elixirSdk(name, SdkFixtures.fakeHome("elixir/$name")), disposable)
    WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = sdk }
}

/** Gives [module] an Elixir facet. */
private fun faceted(module: Module): Module = module.also { FacetModelFixtures.facet(it) }

/** IntelliJ IDEA: the banner on an Elixir file says its module's SDK condition, with the notice's links. */
class ProviderTest : HeavyTestCase() {
    private lateinit var recorded: RecordedChooser

    private lateinit var dialog: ScriptedSdkDialog

    override fun setUp() {
        super.setUp()
        // A fake install's `erl` can't start on Windows, and the deps check isn't these tests' subject.
        disableMixDepsCheck(testRootDisposable)
        recorded = RecordedChooser(testRootDisposable)
        dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
        // The headless one gives a banner's link no component to open a dialog over.
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
    }

    fun testTheModulePanelAsksTheChooserForTheFilesModule() {
        val elixirModule = elixirModule("elixir")

        clickBannersLink(project, elixirModule, tempDir.createVirtualDir())

        recorded.assertChooserAskedFor(elixirModule)
    }

    fun testAFacetedModulesBannerAsksTheChooserForTheFilesModule() {
        clickBannersLink(project, faceted(module), tempDir.createVirtualDir())

        recorded.assertChooserAskedFor(module)
    }

    fun testTheModulePanelFocusesTheFilesModule() {
        val elixirModule = elixirModule("elixir")

        clickBannersLink(project, elixirModule, tempDir.createVirtualDir())

        assertEquals(listOf(elixirModule), recorded.chooserFocused)
    }

    fun testAFacetedModulesBannerFocusesTheFilesModule() {
        clickBannersLink(project, faceted(module), tempDir.createVirtualDir())

        assertEquals(listOf(module), recorded.chooserFocused)
    }

    fun testAnElixirModuleWithNoSdkSaysSo() {
        val panel = banner(project, elixirModule("elixir"), tempDir.createVirtualDir())

        assertEquals("elixir has no Elixir SDK.", panel.text)
        assertEquals(listOf(CHOOSE), panel.links)
    }

    fun testAnUmbrellaAppsFileWithNoSdkNamesItsUmbrella() {
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        val file = fileOfAlpha(hub, alpha)
        rescan(project)

        val panel = banner(project, file)

        assertEquals("hub has no Elixir SDK.", panel.text)
        assertEquals(listOf(CHOOSE), panel.links)
        panel.click(CHOOSE)
        assertEquals(listOf(listOf(hub)), recorded.chooserAsked)
        assertEquals("the file's module, whose umbrella's row the chooser focuses", listOf<Module?>(alpha), recorded.chooserFocused)
    }

    fun testASplitAppsFileShowsItsUmbrellasSdk() {
        val hub = elixirModule("hub").also { on(it, paired("Hub").first) }
        val alpha = elixirModule("alpha").also { on(it, paired("Own").first) }
        val file = fileOfAlpha(hub, alpha)
        rescan(project)

        val panel = banner(project, file)

        assertEquals("alpha uses Own Elixir; its umbrella hub uses Hub Elixir.", panel.text)
        assertEquals(listOf(CHOOSE), panel.links)
        panel.click(CHOOSE)
        recorded.assertChooserAskedFor(alpha)
    }

    fun testASplitUmbrellasOwnFileShowsNoBanner() {
        val hub = elixirModule("hub").also { on(it, paired("Hub").first) }
        val alpha = elixirModule("alpha").also { on(it, paired("Own").first) }
        fileOfAlpha(hub, alpha)
        rescan(project)

        assertNull(bannerOrNull(project, elixirFile(hub, tempDir.createVirtualDir())))
    }

    /** An Elixir file of [alpha], the one app of the umbrella [hub]. */
    private fun fileOfAlpha(hub: Module, alpha: Module): VirtualFile {
        val folder = tempDir.createVirtualDir()
        stageUmbrella(folder, hub, listOf(alpha))
        return VfsTestUtil.createFile(folder, "apps/alpha/banner.ex", "")
    }

    fun testAModuleSdkMissingFromTheTableShowsTheBannerBesideAnElixirProjectSdk() {
        val elixirModule = elixirModule("elixir")
        namingMissing(elixirModule, "Elixir removed")
        elixirProjectSdk(project, "Elixir project", testRootDisposable)

        val panel = banner(project, elixirModule, tempDir.createVirtualDir())

        assertEquals("elixir's Elixir SDK 'Elixir removed' doesn't exist.", panel.text)
        assertEquals(listOf(CHOOSE), panel.links)
    }

    fun testAnElixirSdkWhoseHomeIsGoneSaysSo() {
        val elixirModule = elixirModule("elixir")
        val (elixir, _) = paired("Homeless")
        on(elixirModule, elixir)
        val file = elixirFile(elixirModule, tempDir.createVirtualDir())
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(elixir.homePath!!)

        val panel = banner(project, file)

        assertEquals("elixir's Elixir SDK '${elixir.name}': its home doesn't exist.", panel.text)
        assertEquals(listOf(CHOOSE, EDIT), panel.links)
        panel.click(EDIT)
        assertEquals(listOf(ScriptedSdkDialog.Opened(elixir.name, made = false)), dialog.opened)
    }

    fun testAnElixirSdkWithNoErlangSdkSaysSoAndChooseErlangSdkOpensItsPage() {
        val elixirModule = elixirModule("elixir")
        on(elixirModule, unpaired("Unpaired"))

        val panel = banner(project, elixirModule, tempDir.createVirtualDir())

        assertEquals("Elixir SDK 'Unpaired' has no Erlang SDK.", panel.text)
        assertEquals(listOf(CHOOSE_ERLANG), panel.links)
        panel.click(CHOOSE_ERLANG)
        assertEquals(listOf(ScriptedSdkDialog.Opened("Unpaired", made = false)), dialog.opened)
        assertEquals("no settings opened", emptyList<Pair<Project?, SettingsPage>>(), recorded.settingsOpened)
    }

    fun testAnErlangSdkWhoseHomeIsGoneSaysSo() {
        val elixirModule = elixirModule("elixir")
        val (elixir, erlang) = paired("Erlang gone")
        on(elixirModule, elixir)
        val file = elixirFile(elixirModule, tempDir.createVirtualDir())
        deleteOnDisk(erlang.homePath!!)

        val panel = banner(project, file)

        assertEquals("Elixir SDK '${elixir.name}': its Erlang SDK '${erlang.name}' has no files.", panel.text)
        assertEquals(listOf(CHOOSE_ERLANG), panel.links)
    }

    fun testAnOtpMismatchSaysSoWithItsLinks() {
        val elixirModule = elixirModule("elixir")
        val (mismatched, _) = otpMismatched()
        on(elixirModule, mismatched)
        val file = elixirFile(elixirModule, tempDir.createVirtualDir())

        val panel = banner(project, file)

        assertEquals(OTP_MISMATCH, panel.text)
        assertEquals(listOf(CHOOSE, CHOOSE_ERLANG, DONT_WARN), panel.links)
        panel.click(CHOOSE)
        assertEquals(listOf(listOf(elixirModule)), recorded.chooserAsked)
        assertEquals(listOf<Module?>(elixirModule), recorded.chooserFocused)
        panel.click(CHOOSE_ERLANG)
        assertEquals("its Elixir SDK's page", listOf(ScriptedSdkDialog.Opened(mismatched.name, made = false)), dialog.opened)

        assertNotNull("the open editor shows the banner", openEditorsBanner(project, file))

        panel.click(DONT_WARN)
        rescan(project)

        assertNull("the open editor shows no banner once the SDK's warning is off", openEditorsBanner(project, file))
    }

    fun testAWorkingSdkShowsNoBanner() {
        val elixirModule = elixirModule("elixir")
        on(elixirModule, paired("Working").first)

        assertNull(bannerOrNull(project, elixirFile(elixirModule, tempDir.createVirtualDir())))
    }

    fun testAModuleNeitherElixirNorFacetedShowsNoBanner() {
        assertNull(bannerOrNull(project, elixirFile(module, tempDir.createVirtualDir())))
    }

    fun testAToolManagersOfferLeadsTheLinks() {
        val file = fileMiseOffersToConfigure { pinsTheOffer() }

        assertEquals(listOf("Configure from mise", CHOOSE), banner(project, file).links)
    }

    fun testTheOffersLinkCallsTheToolManagerByItsDisplayName() {
        val file = fileMiseOffersToConfigure(FakeToolManager("a", "A")) { pinsTheOffer() }

        assertEquals("Configure from A", banner(project, file).links.first())
    }

    fun testBeforeAChoiceUsingTheToolManagerThatPinsItLeadsTheLinks() {
        val file = filePinnedBy(FakeToolManager()) { pinsTheOffer() }

        assertEquals(
            listOf("Use mise with its environment (Elixir 1.18.4-otp-27, Erlang 27.3.4)", "Use mise", CHOOSE),
            banner(project, file).links,
        )
    }

    fun testAPinNotInstalledIsWhyTheModuleHasNoElixirSdk() {
        val mise = FakeToolManager()
        val file = fileMiseOffersToConfigure(mise) { pinsAnUninstalledElixir() }

        val panel = banner(project, file)

        assertEquals(
            "hub has no Elixir SDK: mise specifies Elixir 1.20.4-rc.0-otp-29, which isn't installed. " +
                "Run `${mise.executable} install` in ${file.parent.name}.",
            panel.text,
        )
        assertEquals(listOf(CHOOSE), panel.links)
    }

    fun testAConfigMiseDoesNotTrustIsToldAndTrustedFromTheBanner() {
        val file = filePinnedBy(FakeToolManager()) { refusesUntilTrusted() }

        val panel = banner(project, file)

        assertEquals("hub has no Elixir SDK. mise won't use ${file.parent.name}/mise.toml until you trust its folder, so the plugin can't tell which versions it needs.", panel.text)
        assertEquals(listOf("Trust folder in mise", "Open ${file.parent.name}/mise.toml", CHOOSE), panel.links)
    }

    fun testAConfigMiseCantReadIsToldInTheBanner() {
        val mise = FakeToolManager()
        val file = filePinnedBy(mise) { answer = { unreadableConfig(it.resolve("mise.toml"), reason = "expected `<b>`") } }

        val panel = banner(project, file)

        assertEquals("hub has no Elixir SDK. mise can't read ${file.parent.name}/mise.toml (line 2: expected `<b>`), so the plugin can't tell which versions it needs.", panel.text)
        assertEquals(listOf("Open ${file.parent.name}/mise.toml", CHOOSE), panel.links)
    }

    fun testConfigureFromInAnUmbrellasFileConfiguresTheAppsSplitFromItToo() = assertConfiguresEveryAppFrom("banner.ex")

    fun testConfigureFromInAnUnsplitAppsFileConfiguresTheAppsSplitFromItsUmbrellaToo() =
        assertConfiguresEveryAppFrom("apps/admin/banner.ex")

    private fun assertConfiguresEveryAppFrom(file: String) {
        val (modules, panel, pins) = driftingUmbrella(file)

        assertPutsOn(modules, pins, { panel.click("Configure from mise") })
    }

    fun testDontWarnAboutAnUmbrellasDifferenceInItsFileQuietsTheAppsSplitFromItToo() = assertQuietsEveryAppFrom("banner.ex")

    fun testDontWarnAboutAnUmbrellasDifferenceInAnUnsplitAppsFileQuietsTheAppsSplitFromItToo() =
        assertQuietsEveryAppFrom("apps/admin/banner.ex")

    private fun assertQuietsEveryAppFrom(file: String) {
        val (_, panel) = driftingUmbrella(file)

        panel.click(DONT_WARN_DIFFERENCE)
        rescan(project)

        assertEquals("differences told", emptyMap<String, Any>(), project.service<ProjectSdkConditions>().latest.value!!.drift)
    }

    fun testAnAppWhoseDifferenceNoLinkCanEndKeepsOutOfItsUmbrellasBanner() {
        val (modules, panel, pins) = driftingUmbrella("banner.ex") { mise, web ->
            val pinned = mise.answer
            val erlang = mise.success(null, ToolEntry("26.2.5", install("26", "26.2.5"), true))
            mise.answer = { if (it == web) erlang else pinned(it) }
        }
        val web = modules.single { it.name == "web" }
        val own = ModuleRootManager.getInstance(web).sdk

        assertPutsOn(modules.take(2), pins, { panel.click("Configure from mise") }) {
            assertSame(own, ModuleRootManager.getInstance(web).sdk)
        }
    }

    /**
     * The umbrella `hub` and its apps, `web` and `api` split from it and `admin` not, none on the SDK mise, once [pin] has
     * been given it and web's folder, pins: the modules, the banner on [file], and hub's pins.
     */
    private fun driftingUmbrella(
        file: String,
        pin: (FakeToolManager, Path) -> Unit = { _, _ -> },
    ): Triple<List<Module>, EditorNotificationPanel, ToolManagerVersions> {
        fun own(name: String) = paired(name, install("27", "27.3.4"), elixirInstall("1.17.3", "27")).first
        val modules = listOf("hub", "admin", "api", "web").map(::elixirModule)
        val folder = tempDir.createVirtualDir()
        stageUmbrella(folder, modules.first(), modules.drop(1))
        val hubs = own("Hub")
        for (module in modules.take(2)) on(module, hubs)
        for (module in modules.drop(2)) on(module, own(module.name))
        val mise = FakeToolManager().install(testRootDisposable)
        val pins = mise.pinsTheOffer()
        pin(mise, folder.toNioPath().resolve("apps/web"))
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        val shown = VfsTestUtil.createFile(folder, file, "")
        analysed(project)
        rescan(project)

        val panel = banner(project, shown)
        assertEquals("hub's Elixir SDK is 1.17.3 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4.", panel.text)
        assertEquals(listOf("Configure from mise", CHOOSE, DONT_WARN_DIFFERENCE), panel.links)
        return Triple(modules, panel, pins)
    }

    fun testAnSdkThatIsntThePinnedOneIsToldInItsModulesFilesAlone() {
        val hub = elixirModule("hub").also { on(it, unpinned()) }
        val file = elixirFile(hub, tempDir.createVirtualDir())
        val web = elixirModule("web")
        val webs = elixirFile(web, tempDir.createVirtualDir())
        val mise = FakeToolManager().install(testRootDisposable)
        val pins = mise.pinsTheOffer()
        on(web, paired("Pinned", pins.erlang!!.installPath, pins.elixir!!.installPath).first)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        analysed(project)
        rescan(project)

        val panel = banner(project, file)

        assertEquals("hub's Elixir SDK is 1.17.3 (Erlang 27.3.4), but mise specifies Elixir 1.18.4-otp-27 and Erlang 27.3.4.", panel.text)
        assertEquals(listOf("Configure from mise", CHOOSE, DONT_WARN_DIFFERENCE), panel.links)
        assertNull("web's is the pinned one", bannerOrNull(project, webs))

        panel.click(CHOOSE)

        recorded.assertChooserAskedFor(hub)
        assertEquals("opened on the pins", listOf(true), recorded.chooserPinsFirst)

        panel.click(DONT_WARN_DIFFERENCE)
        rescan(project)

        assertNull("the difference is quieted", bannerOrNull(project, file))
    }

    fun testAPinNotInstalledIsToldInAWorkingModulesFiles() {
        val hub = elixirModule("hub").also { on(it, unpinned()) }
        val file = elixirFile(hub, tempDir.createVirtualDir())
        val mise = FakeToolManager().install(testRootDisposable)
        mise.pinsAnUninstalledElixir()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        analysed(project)
        rescan(project)

        val panel = banner(project, file)

        assertEquals(
            "mise specifies Elixir 1.20.4-rc.0-otp-29 for hub, which isn't installed: run `${mise.executable} install` in ${file.parent.name}.",
            panel.text,
        )
        assertEquals(emptyList<String>(), panel.links)
    }

    /** A working Elixir SDK 1.17.3, which no [FakeToolManager] pins, its versions read. */
    private fun unpinned() = paired("Unpinned", install("27", "27.3.4"), elixirInstall("1.17.3", "27")).first

    fun testConfigureFromOpensANewElixirSdksPageOverTheBanner() {
        val file = fileMiseOffersToConfigure { pins(elixirInstall("1.18.4", "27"), null) }
        val panel = banner(project, file)

        panel.click("Configure from mise")

        SdkFixtures.waitUntil("the new SDK's page opens") { dialog.opened.isNotEmpty() }
        assertTrue(SwingUtilities.isDescendingFrom(dialog.parents.single(), panel))
    }

    /** An Elixir file in a module with no SDK that mise, which the user chose, pinning what [pin] has it pin, has answered for. */
    private fun fileMiseOffersToConfigure(mise: FakeToolManager = FakeToolManager(), pin: FakeToolManager.() -> Unit): VirtualFile {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        return filePinnedBy(mise, pin)
    }

    /** As [fileMiseOffersToConfigure], with no tool manager chosen. */
    private fun filePinnedBy(mise: FakeToolManager, pin: FakeToolManager.() -> Unit): VirtualFile {
        mise.install(testRootDisposable)
        mise.pin()
        val hub = elixirModule("hub")
        val file = elixirFile(hub, tempDir.createVirtualDir())
        analysed(project)
        return file
    }

    fun testConditionOnesBannerLeadsWithUseForEachReasonOnceScanned() {
        val hub = elixirModule("hub")
        val alpha = elixirModule("alpha")
        namingMissing(alpha, "Elixir 1.19.5")
        val gamma = elixirModule("gamma")
        val (gone, _) = paired("Gone")
        on(gamma, gone)
        val (working, _) = paired("Working")
        val files = listOf(hub, alpha, gamma).associateWith { elixirFile(it, tempDir.createVirtualDir()) }
        // Last: a home made after it would take its folder name again.
        deleteOnDisk(gone.homePath!!)

        rescan(project)

        assertEquals(
            "each reason's banner leads with Use",
            files.keys.associate { it.name to "Use ${working.name}" },
            files.entries.associate { (module, file) -> module.name to banner(project, file).links.first() },
        )
    }

    fun testUseOnTheBannerWritesForItsModuleAlone() {
        val hub = elixirModule("hub")
        namingMissing(hub, "Elixir 1.19.5")
        val alpha = elixirModule("alpha")
        namingMissing(alpha, "Elixir 1.19.5")
        val (working, _) = paired("Working")
        val file = elixirFile(alpha, tempDir.createVirtualDir())
        rescan(project)

        banner(project, file).click("Use ${working.name}")

        assertSame("alpha's own entry", working, ModuleRootManager.getInstance(alpha).sdk)
        assertNull("hub's own entry left naming the missing SDK", ModuleRootManager.getInstance(hub).sdk)
        assertNull("no project SDK", ProjectRootManager.getInstance(project).projectSdk)
        assertEquals("no ask", emptyList<List<Module>>(), recorded.chooserAsked)
    }

    fun testTheLinksStandUnderTheSentenceWhileTheEditorHasNoRoomForBoth() {
        val panel = banner(project, elixirModule("hub"), tempDir.createVirtualDir())
        val sentence = UIUtil.findComponentsOfType(panel, JLabel::class.java).single { it.text == panel.text }
        val link = UIUtil.findComponentsOfType(panel, HyperlinkLabel::class.java).single()
        val room = panel.preferredSize.width
        val editor = JPanel(BorderLayout()).apply { add(panel, BorderLayout.NORTH) }

        fun settle() {
            UIUtil.layoutRecursively(editor)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        }

        /** Where the link is, and whether the whole sentence shows, in an editor [width] wide. */
        fun at(width: Int): Pair<String, Boolean> {
            editor.setSize(width, 400)
            repeat(3) { settle() }
            val linkTop = SwingUtilities.convertPoint(link, 0, 0, panel).y
            val sentenceBottom = SwingUtilities.convertPoint(sentence, 0, sentence.height, panel).y
            return (if (linkTop < sentenceBottom) "beside" else "under") to (sentence.width >= sentence.preferredSize.width)
        }

        assertEquals("room for both", "beside" to true, at(room))
        assertEquals("a pixel short", "under" to true, at(room - 1))
        assertEquals("Alt+Enter still offers the link", CHOOSE, panel.intentionAction?.text)
        assertEquals("room again", "beside" to true, at(room))
        assertEquals("no room for the sentence alone", "under" to false, at(sentence.preferredSize.width / 2))
        assertEquals("the tooltip has all of it", panel.text, StringUtil.unescapeXmlEntities(sentence.toolTipText))
    }

    fun testAFixedConditionShowsNoBannerOnceRescanned() {
        val elixirModule = elixirModule("elixir")
        val file = elixirFile(elixirModule, tempDir.createVirtualDir())
        rescan(project)
        assertNotNull("the open editor shows the banner", openEditorsBanner(project, file))

        on(elixirModule, paired("Fix").first)
        rescan(project)

        assertNull("the open editor shows no banner", openEditorsBanner(project, file))
    }

    fun testAConditionOnlyTheScanSeesShowsInTheOpenEditorOnceRescanned() {
        val elixirModule = elixirModule("elixir")
        val (elixir, _) = paired("Versions")
        on(elixirModule, elixir)
        val file = elixirFile(elixirModule, tempDir.createVirtualDir())
        rescan(project)
        assertNull("precondition: no banner while it runs", openEditorsBanner(project, file))

        // Read versions change no module root, so only the scan updates the open editor.
        SdkVersionsStore.getInstance().setElixirVersions(elixir.homePath!!, ElixirVersions("1.18.4", OtpMajor.Known("26")))
        rescan(project)

        val shown = openEditorsBanner(project, file) as EditorNotificationPanel?
        assertEquals("Elixir 1.18.4 was built for Erlang/OTP 26, but its Erlang SDK is Erlang/OTP 27.3.4.", shown?.text)
    }

    fun testABrokenClasspathShowsOnceScannedAndItsRefreshClearsIt() {
        val hub = elixirModule("hub")
        val broken = pairedWithABrokenClasspath("Broken")
        on(hub, broken)
        val file = elixirFile(hub, tempDir.createVirtualDir())

        rescan(project)

        val panel = banner(project, file)
        assertEquals(
            "Elixir SDK 1.18.4: Missing Elixir ebin paths or classpath entries; " +
                "Erlang SDK classpath entries missing - reopen SDK settings to fix.",
            panel.text,
        )
        assertEquals(listOf(REFRESH), panel.links)

        panel.click(REFRESH)

        awaitAnswer(project, "the scan the click asks for finds the classpath whole") { it.classpaths.isEmpty() }
        rescan(project)
        assertNull("that scan clears the open editor's banner", openEditorsBanner(project, file))
    }

    fun testAnOtpMismatchShowsBeforeABrokenClasspath() {
        val hub = elixirModule("hub")
        val (mismatched, _) = otpMismatched()
        breakClasspath(mismatched)
        on(hub, mismatched)
        val file = elixirFile(hub, tempDir.createVirtualDir())

        rescan(project)

        assertEquals(
            "precondition: the scan found the broken classpath",
            setOf(mismatched.name),
            project.service<ProjectSdkConditions>().latest.value?.classpaths?.keys,
        )
        val panel = banner(project, file)
        assertEquals(OTP_MISMATCH, panel.text)
        assertEquals(listOf(CHOOSE, CHOOSE_ERLANG, DONT_WARN), panel.links)
    }

    fun testAnUnmarkedFolderShowsOnceScannedAndDontAskAgainClearsIt() {
        val hub = elixirModule("hub")
        on(hub, paired("Working").first)
        val root = mixProject(createTempDir("hub"), "hub", "test")
        val file = elixirFile(hub, root)

        rescan(project)

        val panel = banner(project, file)
        assertEquals(
            "test/ is not marked as ${FolderMark.TEST_SOURCES.displayName} in module 'hub'. " +
                "Some code insight features may not work correctly.",
            panel.text,
        )
        assertEquals(listOf(RECONFIGURE_NOW, DONT_ASK_AGAIN), panel.links)

        panel.click(DONT_ASK_AGAIN)

        awaitAnswer(project, "the scan the click asks for drops the unmarked folders") { it.folderMarks.isEmpty() }
        rescan(project)
        assertNull("that scan clears the open editor's banner", openEditorsBanner(project, file))
    }

    fun testAFolderThatIsAnotherModulesContentRootGetsNoBanner() {
        val hub = elixirModule("hub")
        on(hub, paired("Working").first)
        val root = mixProject(createTempDir("hub"), "hub", "web")
        val file = elixirFile(hub, root)
        PsiTestUtil.addContentRoot(createModule("web"), root.findChild("web")!!)

        rescan(project)

        assertNull("no banner", bannerOrNull(project, file))
    }

    fun testAConditionOfItsSdkShowsBeforeAnUnmarkedFolder() {
        val hub = elixirModule("hub")
        val root = mixProject(createTempDir("hub"), "hub", "test")
        val file = elixirFile(hub, root)

        rescan(project)

        assertEquals("hub has no Elixir SDK.", banner(project, file).text)
    }
}

/** A small IDE: the banner names the facet's module. */
class ProviderSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    private lateinit var recorded: RecordedChooser

    override fun setUp() {
        super.setUp()
        recorded = RecordedChooser(testRootDisposable)
    }

    fun testTheFacetPanelAsksTheChooserForTheFilesModule() {
        clickBannersLink(project, faceted(module), tempDir.createVirtualDir())

        recorded.assertChooserAskedFor(module)
    }

    fun testAnElixirModulesBannerNamesTheModule() {
        val elixirModule = elixirModule("elixir")

        assertEquals("elixir has no Elixir SDK.", banner(project, elixirModule, tempDir.createVirtualDir()).text)
    }

    fun testUseLeadsTheBannerOnceScannedAndSetsTheFacet() {
        val (working, _) = paired("Working")
        val file = elixirFile(faceted(module), tempDir.createVirtualDir())
        rescan(project)
        val panel = banner(project, file)
        assertEquals(listOf("Use ${working.name}", CHOOSE), panel.links)

        panel.click("Use ${working.name}")

        assertSame(working, ElixirSdkLookup.facetSdk(module))
    }

    fun testAFacetWithNoSdkShowsTheBannerBesideAnElixirProjectSdk() {
        elixirProjectSdk(project, "Elixir set in IntelliJ IDEA", testRootDisposable)

        assertEquals("${module.name} has no Elixir SDK.", banner(project, faceted(module), tempDir.createVirtualDir()).text)
    }
}
