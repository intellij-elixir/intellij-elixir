package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.ui.ProjectJdksEditor
import com.intellij.openapi.roots.ModuleJdkOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.UiInterceptors
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.UIUtil
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.condition.readOtpMismatch
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedErlangStep
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.assertPairedWithErlangAt
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.mise.MiseToolManager
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.tool_manager.twoSdksOnTheInstall
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JList
import kotlin.io.path.createDirectories

/** What a row shows: an SDK by name, [PROJECT_SDK], an entry's name, or [NONE]. */
private fun SdkListItem?.text(): String = when (this) {
    is SdkListItem.ProjectSdkItem -> PROJECT_SDK
    is SdkListItem.SdkItem -> sdk.name
    is SdkListItem.SdkReferenceItem -> name
    is SdkListItem.NoneSdkItem, null -> NONE
    is SdkListItem.InvalidSdkItem -> "invalid $sdkName"
    else -> toString()
}

private fun SdkComboBox.items(): List<SdkListItem> = model.listModel.items

private val SdkRowsDialog.Row.shown: String get() = combo.selectedItem.text()

/** The row's value as its field draws it, "Project SDK Elixir 1.18" or "<No Project SDK>". */
private val SdkRowsDialog.Row.drawn: String
    get() {
        val drawn = combo.renderer.getListCellRendererComponent(JList(), combo.selectedItem, -1, false, false)
        return UIUtil.uiTraverser(drawn).filter(SimpleColoredComponent::class.java).first()!!.getCharSequence(false).toString()
    }

/** The SDKs, entries and items "Project SDK" and none that [this] row lists, in its order. */
private val SdkRowsDialog.Row.listed: List<String>
    get() = combo.items().filter { it !is SdkListItem.ActionItem && it !is SdkListItem.GroupItem && it !is SdkListItem.SuggestedItem }
        .map { it.text() }

/** Whether [this] row lists no tool manager's entry. */
private val SdkRowsDialog.Row.listsNoEntry: Boolean get() = listed.none { it.startsWith("mise:") }

/** Picks the item [text] in [this] row, as the user does. */
private fun SdkRowsDialog.Row.pick(text: String) {
    combo.selectedItem = combo.items().single { it.text() == text }
}

private fun SdkRowsDialog.row(module: Module): SdkRowsDialog.Row = moduleRows.single { it.module == module }

/** The row's list as its popup opens it: the add actions, and any SDK found on disk. */
private fun SdkComboBox.openPopup(): List<SdkListItem> {
    firePopupMenuWillBecomeVisible()
    return items().also { firePopupMenuWillBecomeInvisible() }
}

/** Whether [this] is the field's "Add Elixir SDK from disk...". */
internal fun SdkListItem.isAdd(): Boolean =
    this is SdkListItem.ActionItem && role == SdkListItem.ActionRole.ADD && action.sdkType === Type.instance

/** Picks the row's one popup item [matches] accepts, then lets the SDK dialog open. */
private fun SdkRowsDialog.Row.pickInPopup(matches: (SdkListItem) -> Boolean) {
    combo.selectedItem = combo.openPopup().single(matches)
    SdkFixtures.settle()
}

/** Picks the row's "Add Elixir SDK from disk...", with the install scripted, then lets the SDK dialog open. */
private fun SdkRowsDialog.Row.addFromDisk() = pickInPopup { it.isAdd() }

/** Picks the row's Detected item, then lets the SDK dialog open. */
private fun SdkRowsDialog.Row.pickDetected() = pickInPopup { it is SdkListItem.SuggestedItem }

/**
 * The Erlang SDK an added SDK is paired with, returned, the install a row's Add picks, and an Erlang step that would pick
 * it, each recorded in [asked] until [disposable] is disposed.
 */
private fun scriptTheAdd(asked: Asked, disposable: Disposable): Sdk {
    val erlang = SdkFixtures.register(SdkFixtures.erlangSdk(ADD_ERLANG, install("27", "27.3.4")), disposable)
    ScriptedFileChooserFactory(asked, elixirInstall("1.18.4", "27")).install(disposable)
    ScriptedErlangStep(asked, ScriptedErlangStep.pick(ADD_ERLANG)).install(disposable)
    return erlang
}

/** The label [text] under this component, once it shows. */
private fun javax.swing.JComponent.waitForLine(text: String) = waitFor(text) { it == text }

/** IntelliJ IDEA: a Project SDK row and a row per Elixir module, built unshown and driven as the user does. */
class SdkRowsDialogTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val asked = Asked()
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        asked.recordMessages(testRootDisposable)
        toolManager.install(testRootDisposable)
        // Its installs' `erl` is an empty file, which Windows can't start, so a deps check on a `mix.exs` here fails.
        disableMixDepsCheck(testRootDisposable)
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    /** An `ELIXIR_MODULE` inheriting the project SDK, as IntelliJ IDEA creates one. */
    private fun inheriting(name: String): Module = elixirModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) }

    private fun owning(name: String, sdk: Sdk): Module = elixirModule(name).also { ModuleRootModificationUtil.setModuleSdk(it, sdk) }

    /** [module] made facet-only, inheriting, and given [sdk] as its own entry. */
    private fun facetOnlyOwning(sdk: Sdk) {
        SdkFixtures.inheritingFacetModule(module)
        ModuleRootModificationUtil.setModuleSdk(module, sdk)
    }

    /** An Elixir SDK [vsn] at [home] paired with an installed Erlang SDK. */
    private fun paired(name: String, vsn: String, home: String): Sdk =
        pairedElixir(name, home, registeredErlang("$name Erlang", install("27", "27.3.4")))
            .also { SdkFixtures.commit(it) { versionString = vsn } }

    /** An Elixir SDK [vsn] paired with an installed Erlang SDK, which the rows take. */
    private fun working(name: String, vsn: String = "1.18.4"): Sdk = paired(name, vsn, elixirInstall(vsn, "27"))

    /** An Elixir SDK [vsn] paired with no Erlang SDK, which a changed row refuses. */
    private fun broken(vsn: String = "1.18.4"): Sdk = SdkFixtures.register(SdkFixtures.elixirSdk(BROKEN, elixirInstall(vsn, "27")), testRootDisposable)

    /** An Elixir SDK [vsn] paired with an installed Erlang SDK, whose own home is gone, which a pick refuses. */
    private fun gone(vsn: String = "1.19.0"): Sdk = paired(GONE, vsn, fakeHome("elixir/$GONE"))

    private fun projectSdk(sdk: Sdk) = SdkFixtures.makeProjectSdk(project, sdk)

    private val projectSdk: Sdk? get() = ProjectRootManager.getInstance(project).projectSdk

    private fun rows(focus: Module? = null, modules: List<Module> = listOfNotNull(focus)): SdkRowsDialog =
        rowsDialog(project, testRootDisposable, modules, focus)

    private fun ask(
        focus: Module? = null,
        modules: List<Module> = listOfNotNull(focus),
        ok: Boolean = true,
        gestures: SdkRowsDialog.() -> Unit = {},
    ): SdkRowsAnswer? = askRows(project, testRootDisposable, modules, focus, ok, gestures)

    private val tableNames: List<String> get() = ProjectJdkTable.getInstance().allJdks.map { it.name }.sorted()

    private fun removeFromTable(sdk: Sdk) {
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(sdk) }
        SdkFixtures.settle()
    }

    private fun folder(module: Module) {
        PsiTestUtil.addContentRoot(module, tempDir.createVirtualDir())
    }

    private fun folderOf(module: Module): Path = ModuleRootManager.getInstance(module).contentRoots.single().toNioPath()

    private fun waitForEntry(row: SdkRowsDialog.Row) = SdkFixtures.waitUntil("the mise entry is listed") { ENTRY in row.listed }

    fun testModuleRowsFollowTheProjectSdkRow() {
        val older = working("Rows older", "1.17.3")
        working("Rows newer", "1.18.4")
        val alpha = inheriting("alpha")
        val rows = rows()

        rows.projectRow!!.pick("Rows older")

        val row = rows.row(alpha)
        assertEquals(PROJECT_SDK, row.shown)
        assertSame(older, row.combo.getSelectedSdk())
    }

    fun testJdkProjectSdkOffersKeep() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        working("Rows Elixir")

        val row = rows().projectRow!!

        assertEquals("Keep JDK 21", row.listed.first())
        assertEquals("Rows Elixir", row.shown)
    }

    fun testKeepWritesNothing() {
        val jdk = SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        working("Rows Elixir")
        val alpha = inheriting("alpha")

        val answer = ask { projectRow!!.pick("Keep JDK 21") }

        assertEquals(SdkRowsAnswer(null, emptyMap(), null), answer)
        assertSame(jdk, projectSdk)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testOnKeepAModuleRowOnProjectSdkShowsNone() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        working("Rows Elixir")
        val alpha = inheriting("alpha")
        val rows = rows()
        val row = rows.row(alpha)
        assertEquals(PROJECT_SDK, row.shown)

        rows.projectRow!!.pick("Keep JDK 21")

        assertEquals(NONE, row.shown)
    }

    fun testOnKeepAModuleRowChangedBackToProjectSdkShowsNone() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        working("Rows Elixir")
        val alpha = inheriting("alpha")
        val rows = rows()
        val row = rows.row(alpha)
        row.pick("Rows Elixir")
        row.pick(PROJECT_SDK)

        rows.projectRow!!.pick("Keep JDK 21")

        assertEquals(NONE, row.shown)
    }

    fun testNoElixirSdkShowsNoProjectSdk() {
        val alpha = inheriting("alpha")

        val rows = rows()

        val projectRow = rows.projectRow!!
        assertEquals(NO_PROJECT_SDK, projectRow.drawn)
        assertFalse(PROJECT_SDK in projectRow.listed)
        val row = rows.row(alpha)
        assertEquals(NONE, row.shown)
        assertFalse(PROJECT_SDK in row.listed)
    }

    fun testJdkWithNoElixirSdkKeepsTheJdk() {
        val jdk = SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)

        val answer = ask { assertEquals("Keep JDK 21", projectRow!!.shown) }

        assertEquals(SdkRowsAnswer(null, emptyMap(), null), answer)
        assertSame(jdk, projectSdk)
    }

    fun testTheProjectSdkRowNeverListsProjectSdk() {
        broken()
        val rows = rows()
        val projectRow = rows.projectRow!!

        projectRow.pick(BROKEN)

        assertFalse(PROJECT_SDK in projectRow.combo.openPopup().map { it.text() })
    }

    fun testAModuleRowListsProjectSdkOnceTheProjectSdkRowIsElixir() {
        broken()
        val alpha = inheriting("alpha")
        val rows = rows()
        val row = rows.row(alpha)
        assertFalse(PROJECT_SDK in row.listed)

        rows.projectRow!!.pick(BROKEN)

        assertTrue(PROJECT_SDK in row.listed)
    }

    fun testAModuleRowWithItsOwnSdkListsProjectSdkOnceTheProjectSdkRowIsElixir() {
        val alpha = owning("alpha", broken())
        val rows = rows()
        val row = rows.row(alpha)
        assertFalse(PROJECT_SDK in row.listed)

        rows.projectRow!!.pick(BROKEN)

        assertTrue(PROJECT_SDK in row.listed)
    }

    fun testAFacetOnlyModulesOwnEntryIsSetToInherit() {
        projectSdk(working("Rows project"))
        val own = working("Rows own")
        facetOnlyOwning(own)

        val answer = ask {
            val row = row(module)
            assertEquals(listOf(PROJECT_SDK), row.listed)
            assertEquals(PROJECT_SDK, row.shown)
        }

        assertEquals(RowPick.Inherit, answer!!.rows[module])
        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testOnKeepAFacetOnlyModuleKeepsItsOwnEntry() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        val own = working("Rows own")
        facetOnlyOwning(own)

        val answer = ask { projectRow!!.pick("Keep JDK 21") }

        assertFalse(module in answer!!.rows)
        assertSame(own, ModuleRootManager.getInstance(module).sdk)
    }

    fun testOverAJdkTheProjectSdkRowsElixirPickSetsAFacetOnlyModulesOwnEntryToInherit() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        val own = working("Rows own")
        facetOnlyOwning(own)

        val answer = ask { assertEquals("Rows own", projectRow!!.shown) }

        assertSame(own, answer!!.projectSdk)
        assertEquals(RowPick.Inherit, answer.rows[module])
        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testADanglingOwnSdkIsShownAndKept() {
        projectSdk(working("Rows project"))
        val gone = working("Rows gone")
        val alpha = owning("alpha", gone)
        removeFromTable(gone)

        val answer = ask { assertEquals("invalid Rows gone", row(alpha).shown) }

        assertFalse(alpha in answer!!.rows)
        assertFalse(ModuleRootManager.getInstance(alpha).isSdkInherited)
        assertEquals("Rows gone", ModuleRootManager.getInstance(alpha).orderEntries.filterIsInstance<ModuleJdkOrderEntry>().single().jdkName)
    }

    fun testAProjectSdkPickWritesInherit() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own"))

        val answer = ask { row(alpha).pick(PROJECT_SDK) }

        assertEquals(RowPick.Inherit, answer!!.rows[alpha])
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAnUntouchedOkKeepsAModulesJdk() {
        projectSdk(working("Rows project"))
        val jdk = SdkFixtures.jdk("JDK 21", testRootDisposable)
        val alpha = owning("alpha", jdk)

        val answer = ask { assertEquals(PROJECT_SDK, row(alpha).shown) }

        assertFalse(alpha in answer!!.rows)
        assertSame(jdk, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAnUntouchedOkLeavesAModuleWithNoSdkUninherited() {
        projectSdk(working("Rows project"))
        val alpha = elixirModule("alpha")

        val answer = ask { assertEquals(PROJECT_SDK, row(alpha).shown) }

        assertFalse(alpha in answer!!.rows)
        assertFalse(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testWithNoElixirSdkToOfferAFacetOnlyModuleKeepsItsOwnEntry() {
        val own = broken()
        facetOnlyOwning(own)

        val answer = ask { assertEquals(NONE, row(module).shown) }

        assertFalse(module in answer!!.rows)
        assertSame(own, ModuleRootManager.getInstance(module).sdk)
    }

    fun testOpeningOffers() {
        projectSdk(working("Rows project", "1.17.3"))
        working("Rows newer", "1.18.4")
        val own = working("Rows own", "1.16.3")
        val alpha = owning("alpha", own)
        val beta = inheriting("beta")
        val gamma = elixirModule("gamma")

        val rows = rows()

        assertEquals("Rows project", rows.projectRow!!.shown)
        assertEquals(listOf("Rows own", PROJECT_SDK, PROJECT_SDK), listOf(alpha, beta, gamma).map { rows.row(it).shown })
    }

    fun testWithNoElixirProjectSdkTheNewestWorkingIsOffered() {
        working("Rows older", "1.17.3")
        working("Rows newer", "1.18.4")
        broken("1.19.0")

        assertEquals("Rows newer", rows().projectRow!!.shown)
    }

    fun testWithNoElixirProjectSdkTheNewestByItsHomeIsOffered() {
        // Each saved before its home was upgraded in place.
        paired("Rows upgraded", "mise Elixir 1.17.3 (OTP 27)", elixirInstall("1.19.0", "27"))
        paired("Rows not upgraded", "mise Elixir 1.18.4 (OTP 27)", elixirInstall("1.18.4", "27"))

        assertEquals("Rows upgraded", rows().projectRow!!.shown)
    }

    fun testWithNoElixirProjectSdkAReleaseIsOfferedOverItsDevBuild() {
        working("Rows release", "1.21.0")
        working("Rows dev", "1.21.0-dev")

        assertEquals("Rows release", rows().projectRow!!.shown)
    }

    fun testTheNewestIsOfferedOnceUnreadHomesAreRead() {
        val older = SdkFixtures.elixirHome("1.17.3")
        val newer = SdkFixtures.elixirHome("1.19.0")
        // The labels disagree with the homes, so only a read of the homes offers the newer.
        paired("Rows older", "1.18.4", older)
        paired("Rows newer", "1.17.3", newer)
        val store = SdkVersionsStore.getInstance()
        listOf(older, newer).forEach { store.setElixirVersions(it, null) }

        val rows = rows()

        SdkFixtures.waitUntil("the offer follows the homes once they are read") { rows.projectRow!!.shown == "Rows newer" }
    }

    fun testTheOfferFollowsAnUpgradeAfterTheOfferedSdkIsRenamed() {
        val older = SdkFixtures.elixirHome("1.17.3")
        val upgraded = SdkFixtures.elixirHome("1.16.3")
        paired("Rows older", "1.17.3", older)
        paired("Rows upgraded", "1.16.3", upgraded)
        val rows = rows()
        SdkFixtures.waitUntil("the newer home is offered") { rows.projectRow!!.shown == "Rows older" }
        SdkFixtures.renameInTable("Rows older", "Rows renamed")
        SdkFixtures.waitUntil("the row follows the rename") { rows.projectRow!!.shown == "Rows renamed" }

        SdkFixtures.writeElixirApp(File(upgraded), "1.19.0")
        runSuspendOnPooledThread(60_000) { SdkVersionsFiller.fill(upgraded) }

        SdkFixtures.waitUntil("the offer follows the upgrade") { rows.projectRow!!.shown == "Rows upgraded" }
    }

    fun testTheOfferFollowsAnSdkGivenANewerHomeAndKeepsItOnceItsPageCloses() {
        working("Rows older", "1.17.3")
        val moved = working("Rows moved", "1.16.3")
        val rows = rows()
        SdkFixtures.waitUntil("the newer home is offered") { rows.projectRow!!.shown == "Rows older" }

        val newer = SdkFixtures.elixirHome("1.19.0")
        val page = Disposer.newDisposable(testRootDisposable, "SDK page")
        runSuspendOnPooledThread(60_000) { SdkVersionsFiller.fillIfUnreadBlocking(newer, heldBy = page) }
        SdkFixtures.settle()
        SdkFixtures.commit(moved) { homePath = newer }
        SdkFixtures.settle()
        assertEquals("Rows moved", rows.projectRow!!.shown)

        Disposer.dispose(page)
        SdkFixtures.watchSettles("the sweep after the page closes finishes")
        SdkFixtures.settle()

        assertEquals("Rows moved", rows.projectRow.shown)
    }

    fun testTheOnlyOfferedSdkIsStillOfferedOnceItsHomeIsBack() {
        val only = working("Rows only")
        val home = only.homePath
        val rows = rows()
        assertEquals("Rows only", rows.projectRow!!.shown)

        SdkFixtures.commit(only) { homePath = fakeHome("elixir/moved") }
        SdkFixtures.settle()
        SdkFixtures.commit(only) { homePath = home }
        SdkFixtures.settle()

        assertEquals("Rows only", rows.projectRow.shown)
    }

    fun testWithNoElixirProjectSdkAnSdkWhoseHomeIsGoneIsNotOffered() {
        gone()

        assertEquals(NO_PROJECT_SDK, rows().projectRow!!.drawn)
    }

    fun testFacetOnlyRowOffersOnlyProjectSdk() {
        working("Rows Elixir")
        SdkFixtures.inheritingFacetModule(module)

        val answer = ask {
            val row = row(module)
            assertEquals(listOf(PROJECT_SDK), row.listed)
            assertEquals(PROJECT_SDK, row.shown)
            assertEmpty(row.combo.openPopup().filterIsInstance<SdkListItem.ActionItem>())
        }

        assertFalse(module in answer!!.rows)
    }

    fun testPastTenRowsTheRowsScrollAndManageSdksStaysOutside() {
        working("Rows working")
        val modules = (1..12).map { inheriting("m$it") }
        val rows = rows()

        val scroll = UIUtil.getParentOfType(JBScrollPane::class.java, rows.row(modules.last()).combo)!!

        assertTrue("shorter than its rows", scroll.preferredSize.height < scroll.viewport.view.preferredSize.height)
        assertNull(UIUtil.getParentOfType(JBScrollPane::class.java, rows.manageSdksLink))
    }

    fun testUpToTenRowsShowWhole() {
        working("Rows working")
        inheriting("alpha")
        val rows = rows()

        val scroll = UIUtil.getParentOfType(JBScrollPane::class.java, rows.row(rows.moduleRows.single().module!!).combo)!!

        assertEquals(scroll.viewport.view.preferredSize.height, scroll.preferredSize.height)
    }

    fun testOkWritesOnlyChangedRows() {
        projectSdk(working("Rows project"))
        val own = working("Rows own")
        val other = working("Rows other")
        val alpha = owning("alpha", own)
        val beta = owning("beta", own)
        val gamma = inheriting("gamma")

        val answer = ask { row(alpha).pick("Rows other") }

        assertEquals(SdkRowsAnswer(null, mapOf(alpha to RowPick.Own(other)), null), answer)
        assertSame(other, ModuleRootManager.getInstance(alpha).sdk)
        assertSame(own, ModuleRootManager.getInstance(beta).sdk)
        assertTrue(ModuleRootManager.getInstance(gamma).isSdkInherited)
        assertEquals("Rows project", projectSdk?.name)
    }

    fun testCancelWritesNothing() {
        val own = working("Rows own")
        working("Rows other")
        val alpha = owning("alpha", own)

        val answer = ask(ok = false) {
            row(alpha).pick("Rows other")
            projectRow!!.pick("Rows other")
        }

        assertNull(answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
        assertNull(projectSdk)
    }

    fun testChangedBrokenRowRefusesOk() {
        val own = working("Rows own")
        projectSdk(own)
        broken()
        val alpha = owning("alpha", own)
        val rows = rows()
        val row = rows.row(alpha)

        row.pick(BROKEN)
        rows.clickOk()

        val refusal = rows.doValidateAll().single()
        assertSame(row.combo, refusal.component)
        assertEquals("Internal Erlang SDK is not configured. Set it before picking this Elixir SDK.", refusal.message)
        assertFalse(refusal.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAChangedRowHoldingAnSdkWhoseHomeIsGoneRefusesOk() {
        val own = working("Rows own")
        projectSdk(own)
        val gone = gone()
        val alpha = owning("alpha", own)
        val rows = rows()
        val row = rows.row(alpha)

        row.pick(GONE)
        rows.clickOk()

        val refusal = rows.doValidateAll().single()
        assertSame(row.combo, refusal.component)
        assertEquals("Elixir SDK ($GONE) home directory (${gone.homePath}) does not exist. Did you uninstall it?", refusal.message)
        assertFalse(refusal.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testUnchangedBrokenRowAllowsOk() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", broken())
        val rows = rows()

        val outline = rows.doValidateAll().single()
        rows.clickOk()

        assertSame(rows.row(alpha).combo, outline.component)
        assertTrue(outline.okEnabled)
        assertEquals(SdkRowsAnswer(null, emptyMap(), null), rows.answer)
    }

    fun testARowPickingAnOtpMismatchedSdkWarnsAndOkAnswersWithThePick() {
        val own = working("Rows own")
        projectSdk(own)
        val (mismatched, _) = otpMismatched(MISMATCHED)
        val alpha = owning("alpha", own)
        val rows = rows()
        val row = rows.row(alpha)

        row.pick(mismatched.name)

        val warning = rows.doValidateAll().single()
        assertSame(row.combo, warning.component)
        assertEquals(Triple(OTP_MISMATCH, true, true), Triple(warning.message, warning.warning, warning.okEnabled))
        rows.clickOk()
        assertEquals(SdkRowsAnswer(null, mapOf(alpha to RowPick.Own(mismatched)), null), rows.answer)
    }

    fun testARowPickingAnSdkWarnsOnceItsVersionsAreReadAndShowAnOtpMismatch() {
        val own = working("Rows own")
        projectSdk(own)
        val erlangHome = SdkFixtures.erlangHome("28", "28.3")
        val elixirHome = SdkFixtures.elixirHome("1.20.4")
        val (mismatched, _) = SdkFixtures.registerPaired(MISMATCHED, erlangHome, elixirHome, testRootDisposable)
        SdkFixtures.waitForRegistrationFills()
        val alpha = owning("alpha", own)
        val rows = rows()
        rows.row(alpha).pick(mismatched.name)
        assertEquals("nothing while its versions are unread", emptyList<ValidationInfo>(), rows.doValidateAll())

        readOtpMismatch(erlangHome, elixirHome)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEquals(listOf(OTP_MISMATCH), rows.doValidateAll().map(ValidationInfo::message))
    }

    fun testARowPickingAnOtpMismatchedSdkWhoseWarningIsOffShowsNothing() {
        val own = working("Rows own")
        val (mismatched, _) = otpMismatched(MISMATCHED)
        WriteAction.run<Throwable> { ElixirSdkMutation.setOtpMismatchWarningSuppressed(mismatched, true) }
        val alpha = owning("alpha", own)
        val rows = rows()

        rows.row(alpha).pick(mismatched.name)

        assertEquals(emptyList<ValidationInfo>(), rows.doValidateAll())
    }

    fun testARefusedPickShowsItsRefusalBesideAnotherRowsOtpMismatchWarning() {
        val own = working("Rows own")
        projectSdk(own)
        val (mismatched, _) = otpMismatched(MISMATCHED)
        broken()
        val alpha = owning("alpha", own)
        val beta = owning("beta", own)
        val rows = rows()

        rows.row(alpha).pick(mismatched.name)
        rows.row(beta).pick(BROKEN)

        assertEquals(
            listOf(
                Triple(OTP_MISMATCH, true, true),
                Triple("Internal Erlang SDK is not configured. Set it before picking this Elixir SDK.", false, false),
            ),
            rows.doValidateAll().map { Triple(it.message, it.warning, it.okEnabled) },
        )
    }

    fun testARowChangedToABrokenProjectSdkRefusesOk() {
        val own = working("Rows own")
        projectSdk(broken())
        val alpha = owning("alpha", own)
        val rows = rows()
        val row = rows.row(alpha)

        row.pick(PROJECT_SDK)
        rows.clickOk()

        val refusal = rows.doValidateAll().single { it.component === row.combo }
        assertFalse(refusal.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAFacetOnlyModulesOwnEntryOverABrokenProjectSdkRefusesOk() {
        projectSdk(broken())
        val own = working("Rows own")
        facetOnlyOwning(own)
        val rows = rows()
        val row = rows.row(module)

        rows.clickOk()

        val refusal = rows.doValidateAll().single { it.component === row.combo }
        assertEquals("Internal Erlang SDK is not configured. Set it before picking this Elixir SDK.", refusal.message)
        assertFalse(refusal.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(module).sdk)
    }

    fun testOnKeepAModuleRowsProjectSdkPickRefusesOk() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        val own = working("Rows own")
        val alpha = owning("alpha", own)
        val rows = rows()
        val row = rows.row(alpha)
        rows.projectRow!!.pick("Keep JDK 21")
        row.pick(PROJECT_SDK)

        rows.clickOk()

        val refusal = rows.doValidateAll().singleOrNull { it.component === row.combo }
        assertEquals("No Elixir project SDK to inherit.", refusal?.message)
        assertFalse(refusal!!.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testWithNoProjectSdkAModuleRowsProjectSdkPickRefusesOk() {
        broken()
        val gone = working("Rows gone")
        val alpha = owning("alpha", gone)
        removeFromTable(gone)
        val rows = rows()
        val row = rows.row(alpha)
        rows.projectRow!!.pick(BROKEN)
        rows.projectRow.pick(NONE)
        row.pick(PROJECT_SDK)

        rows.clickOk()

        val refusal = rows.doValidateAll().singleOrNull { it.component === row.combo }
        assertEquals("No Elixir project SDK to inherit.", refusal?.message)
        assertFalse(refusal!!.okEnabled)
        assertNull(rows.answer)
        assertFalse(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAFacetOnlyRowWithNoOwnEntryOverABrokenProjectSdkAllowsOk() {
        projectSdk(broken())
        SdkFixtures.inheritingFacetModule(module)

        val answer = ask()

        assertFalse(module in answer!!.rows)
        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testPinnedFolderRowOffersMiseEntry() {
        val alpha = inheriting("alpha")
        inheriting("beta")
        folder(alpha)
        toolManager.pinsTheOffer()
        val before = tableNames
        val rows = rows()
        val row = rows.row(alpha)

        waitForEntry(row)

        assertEquals(ENTRY, row.shown)
        assertEquals(before, tableNames)
    }

    fun testAnUntrustedProjectOffersNoPins() {
        val alpha = inheriting("alpha")
        folder(alpha)
        toolManager.pinsTheOffer()

        untrusted(project) {
            val rows = rows()
            dispatchForAWhile()

            assertFalse("the mise entry is listed", ENTRY in rows.row(alpha).listed)
        }
        assertEquals(emptyList<Path>(), toolManager.asked)
    }

    fun testARowWithNoFolderLeavesTheProjectSdkRowTheOtherRowsPins() {
        elixirModule("alpha").also(::folder)
        elixirModule("beta")
        toolManager.pinsTheOffer()
        val rows = rows()

        waitForEntry(rows.projectRow!!)

        assertEquals(ENTRY, rows.projectRow.shown)
    }

    fun testSamePinsEverywhereWriteInherit() {
        val alpha = elixirModule("alpha").also(::folder)
        val beta = elixirModule("beta").also(::folder)
        val offer = toolManager.pinsTheOffer()

        val answer = ask {
            val projectRow = projectRow!!
            waitForEntry(projectRow)
            assertEquals(listOf(ENTRY, ENTRY, ENTRY), (listOf(projectRow) + moduleRows).map { it.shown })
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertEquals(SdkRowsAnswer(made, mapOf(alpha to RowPick.Inherit, beta to RowPick.Inherit), null), answer?.copy(optIns = null))
        assertSame(made, projectSdk)
        assertTrue(listOf(alpha, beta).all { ModuleRootManager.getInstance(it).isSdkInherited })
    }

    fun testAModuleRowsProjectSdkPickOnTheProjectSdkRowsEntryInheritsWhatItMakes() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        val offer = toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(projectRow!!)
            projectRow.pick(ENTRY)
            row(alpha).pick(PROJECT_SDK)
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertSame(made, answer!!.projectSdk)
        assertEquals(RowPick.Inherit, answer.rows[alpha])
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testWhileTheProjectSdkRowHoldsTheEntryAFacetOnlyRowShowsIt() {
        elixirModule("alpha").also(::folder)
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsTheOffer()
        val rows = rows()

        waitForEntry(rows.projectRow!!)

        assertEquals(ENTRY, rows.projectRow.shown)
        assertEquals("Project SDK $ENTRY", rows.row(module).drawn)
    }

    fun testAFacetOnlyModulesPinsOfferTheProjectSdkRowItsEntry() {
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsTheOffer()
        val rows = rows()

        waitForEntry(rows.projectRow!!)

        assertTrue(rows.row(module).listsNoEntry)
    }

    fun testAFacetOnlyModulesUninstalledErlangPinIsSaid() {
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        pinsAnUninstalledErlang()
        val rows = rows()

        rows.rowsPanel.waitForLine("${module.name}: mise pins Erlang 27.3, which isn't installed")
    }

    fun testWithNoElixirSdkTheProjectSdkRowCanLeaveItsEntry() {
        elixirModule("alpha").also(::folder)
        toolManager.pinsTheOffer()

        val answer = ask {
            val projectRow = projectRow!!
            waitForEntry(projectRow)
            assertEquals(ENTRY, projectRow.shown)
            projectRow.pick(NONE)
        }

        assertNotNull(answer)
        assertNull(projectSdk)
    }

    fun testANoneModuleRowPickedOnceThereIsAProjectSdkShowsProjectSdk() {
        elixirModule("alpha").also(::folder)
        val beta = elixirModule("beta")
        toolManager.pinsTheOffer()
        val rows = rows()
        val row = rows.row(beta)
        assertEquals(NONE, row.shown)
        waitForEntry(rows.projectRow!!)
        assertEquals(PROJECT_SDK, row.shown)

        row.pick(NONE)

        assertEquals(PROJECT_SDK, row.shown)
        assertFalse(row.changed)
    }

    fun testLateMiseAnswerKeepsChangedRow() {
        working("Rows Elixir")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val release = toolManager.holdsTheOffer()
        val rows = rows()
        val row = rows.row(alpha)

        row.pick("Rows Elixir")
        release.countDown()
        waitForEntry(row)

        assertEquals("Rows Elixir", row.shown)
    }

    fun testSdksMadeAtOkOnly() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        val offer = toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        val before = tableNames

        val answer = ask {
            waitForEntry(row(alpha))
            assertEquals(before, tableNames)
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertEquals(RowPick.Own(made), answer!!.rows[alpha])
        assertPairedWithErlangAt(made, offer.erlang!!.installPath)
    }

    fun testANewerSdkMadeAtOkLeavesTheProjectSdkRowOnItsOffer() {
        val offered = working("Rows offered", "1.17.3")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))

        val answer = ask {
            waitForEntry(row(alpha))
            assertEquals("Rows offered", projectRow!!.shown)
        }

        assertEquals(offered, answer!!.projectSdk)
    }

    fun testCancelMakesNoSdk() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        val before = tableNames

        ask(ok = false) { waitForEntry(row(alpha)) }

        assertEquals(before, tableNames)
    }

    /** Pins of an installed Elixir and of an Erlang 27.3 that isn't installed; answers the Elixir install. */
    private fun pinsAnUninstalledErlang(): String {
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.answer = { toolManager.success(ToolEntry("1.18.4-otp-27", elixirHome, true), ToolEntry("27.3", fakeHome("erlang/27.3"), false)) }
        return elixirHome
    }

    /** Pins whose Erlang registers nothing at OK, so their entry makes no SDK. */
    private fun pinsWhoseErlangIsGone(): String = elixirInstall("1.18.4", "27").also { toolManager.pins(it, fakeHome("erlang/gone")) }

    fun testAnEntryThatMakesNoSdkKeepsTheChooserOpen() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        pinsWhoseErlangIsGone()
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        val row = rows.row(alpha)
        waitForEntry(row)

        rows.clickOk()

        assertNull(rows.answer)
        assertFalse("the entry is still offered", row.listsNoEntry)
        assertEquals(NONE, row.shown)
        rows.rowsPanel.waitForLine("alpha: no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4")
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)

        row.pick(ENTRY)
        rows.clickOk()

        assertEmpty(asked.events)
        assertNull(rows.answer)
    }

    fun testAnEntryWhoseErlangFailsToRegisterDoesntTakeTheInstallsSdk() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        pairedElixir("Rows on the install", pinsWhoseErlangIsGone(), registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        val rows = rows()
        val row = rows.row(alpha)
        waitForEntry(row)

        rows.clickOk()

        assertNull(rows.answer)
        assertEquals(PROJECT_SDK, row.shown)
        rows.rowsPanel.waitForLine("alpha: no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4")
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testTheOfferStillFollowsTheNewestAfterAnOkThatMadeNoSdk() {
        working("Rows older", "1.17.3")
        val moved = working("Rows moved", "1.16.3")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        pinsWhoseErlangIsGone()
        val pins = toolManager.answer
        val folder = folderOf(alpha)
        toolManager.answer = { if (it == folder) pins(it) else null }
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        waitForEntry(rows.row(alpha))
        SdkFixtures.waitUntil("the newer SDK is offered") { rows.projectRow!!.shown == "Rows older" }

        rows.clickOk()
        assertNull(rows.answer)
        assertEquals("Rows older", rows.projectRow!!.shown)
        SdkFixtures.commit(moved) { homePath = SdkFixtures.elixirHome("1.19.0") }

        SdkFixtures.waitUntil("the newest is offered") { rows.projectRow.shown == "Rows moved" }
    }

    fun testAnEntryThatMakesARefusedSdkKeepsTheChooserOpenOnIt() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val elixirHome = elixirInstall("1.18.4", "27")
        // Its version was read before its files went, so it registers, and the SDK paired with it is refused.
        val erlangHome = fakeHome("erlang/read-then-gone").also { SdkVersionsStore.getInstance().setOtpVersion(it, "27.3.4") }
        toolManager.pins(elixirHome, erlangHome)
        val dialog = sdkDialog()
        val rows = rows()
        val row = rows.row(alpha)
        waitForEntry(row)

        rows.clickOk()
        SdkFixtures.settle()

        assertNull(rows.answer)
        assertEmpty("the table's SDK opens no SDK dialog", dialog.opened)
        assertEquals(elixirSdksAt(elixirHome).single().name, row.shown)
        val refusal = rows.doValidateAll().single { it.component === row.combo }
        assertFalse(refusal.okEnabled)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAModuleRowOnAProjectSdkEntryThatMakesNoSdkKeepsItsOwnSdk() {
        val own = working("Rows own")
        val alpha = owning("alpha", own).also(::folder)
        pinsWhoseErlangIsGone()
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        waitForEntry(rows.projectRow!!)
        assertEquals(ENTRY, rows.projectRow.shown)

        rows.row(alpha).pick(PROJECT_SDK)
        rows.clickOk()

        assertNull(rows.answer)
        rows.rowsPanel.waitForLine("Project SDK: no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4")
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
        assertNull(projectSdk)
    }

    fun testWithNoElixirSdkAProjectSdkRowEntryThatMakesNoSdkOpensAsItDid() {
        val alpha = inheriting("alpha").also(::folder)
        pinsWhoseErlangIsGone()
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow)
        assertEquals(ENTRY, projectRow.shown)

        rows.clickOk()

        assertNull(rows.answer)
        assertEquals(NO_PROJECT_SDK, projectRow.drawn)
        assertFalse(projectRow.changed)
        assertEquals(NONE, rows.row(alpha).shown)
    }

    fun testAfterAFailedOkAModuleRowChangedBackToProjectSdkShowsNone() {
        val alpha = inheriting("alpha").also(::folder)
        pinsWhoseErlangIsGone()
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        val row = rows.row(alpha)
        waitForEntry(row)
        row.pick(ENTRY)
        row.pick(PROJECT_SDK)

        rows.clickOk()

        assertNull(rows.answer)
        assertEquals(NONE, row.shown)
    }

    fun testAProjectSdkRowEntryThatMakesNoSdkOpensOnTheSavedSdkAsTheTableNowHasIt() {
        projectSdk(working("Rows saved"))
        inheriting("alpha").also(::folder)
        pinsWhoseErlangIsGone()
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val rows = rows()
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow)
        projectRow.pick(ENTRY)
        SdkFixtures.renameInTable("Rows saved", "Rows renamed")
        SdkFixtures.settle()

        rows.clickOk()

        assertNull(rows.answer)
        assertEquals("Rows renamed", projectRow.shown)
        assertFalse(projectRow.changed)
    }

    fun testAnEntryThatMakesAnSdkOnlyItsErlangRepairsIsTaken() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        val offer = toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        // Paired with the pinned Erlang's home, whose SDK the table has lost, so a pick refuses it until OK registers one.
        val repaired = pairedElixir("Rows repaired", offer.elixir!!.installPath, SdkFixtures.erlangSdk("Rows lost Erlang", offer.erlang!!.installPath))
        assertNotNull(pairingRefusal(repaired))
        val rows = rows()
        waitForEntry(rows.row(alpha))

        rows.clickOk()

        assertEquals(RowPick.Own(repaired), rows.answer!!.rows[alpha])
    }

    fun testUninstalledErlangPinNotOffered() {
        val alpha = inheriting("alpha").also(::folder)
        pinsAnUninstalledErlang()
        val rows = rows()

        rows.rowsPanel.waitForLine("alpha: mise pins Erlang 27.3, which isn't installed")

        assertTrue(rows.row(alpha).listsNoEntry)
    }

    fun testAnUninstalledErlangPinListsTheInstallsOneSdkWithoutPickingIt() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val onInstall = pairedElixir("Rows on the install", pinsAnUninstalledErlang(), registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        working("Rows newer", "1.19.0")
        val rows = rows()
        val row = rows.row(alpha)
        val before = row.shown

        rows.rowsPanel.waitForLine("alpha: mise pins Erlang 27.3, which isn't installed")

        assertEquals(before, row.shown)
        assertFalse("not picked", before == onInstall.name)
        assertTrue("still listed", onInstall.name in row.listed)
        assertTrue(row.listsNoEntry)
    }

    fun testAnUninstalledElixirPinSaysNothing() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.answer = { toolManager.success(ToolEntry("1.18.4-otp-27", fakeHome("elixir/1.18.4"), false), ToolEntry("27.3", fakeHome("erlang/27.3"), false)) }
        val rows = rows()
        val row = rows.row(alpha)

        SdkFixtures.waitUntil("the folder's check has ended") { row.check?.isCompleted == true }

        assertTrue(row.listsNoEntry)
        assertNull(rows.rowsPanel.shown { it.startsWith("alpha: mise pins") })
    }

    fun testElixirPinWithNoErlangNotOffered() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pins(elixirInstall("1.18.4", "27"), null)
        val rows = rows()

        rows.rowsPanel.waitForLine("alpha: mise pins Elixir 1.18.4-otp-27 but no Erlang")

        assertTrue(rows.row(alpha).listsNoEntry)
    }

    fun testMiseErrorIsSaidUntilCheckAgainOffers() {
        val alpha = inheriting("alpha").also(::folder)
        val pins = toolManager.offeredPins()
        var trusted = false
        toolManager.answer = { if (trusted) pins else ToolManagerResult.Error(toolManager.name, MiseToolManager.untrustedConfigDescription("/project/mise.toml")) }
        val rows = rows()
        val row = rows.row(alpha)

        rows.rowsPanel.waitFor("alpha's error") { "alpha: " in it && "is not trusted." in it }
        assertTrue(row.listsNoEntry)

        trusted = true
        rows.rowsPanel.waitFor("Check again").doClick()

        waitForEntry(row)
        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
    }

    fun testCheckAgainKeepsOnlyTheLatestCheck() {
        val alpha = inheriting("alpha").also(::folder)
        val pins = toolManager.offeredPins()
        val untrusted = ToolManagerResult.Error(toolManager.name, MiseToolManager.untrustedConfigDescription("/project/mise.toml"))
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        toolManager.answer = {
            when (calls.incrementAndGet()) {
                1 -> untrusted
                2 -> untrusted.also { release.await(10, TimeUnit.SECONDS) }
                else -> pins
            }
        }
        val rows = rows()
        val row = rows.row(alpha)
        rows.rowsPanel.waitFor("alpha's error") { "is not trusted." in it }

        rows.rowsPanel.waitFor("Check again").doClick()
        SdkFixtures.waitUntil("the second check is asking") { calls.get() == 2 }
        val second = row.check!!
        rows.rowsPanel.waitFor("Check again").doClick()
        waitForEntry(row)
        assertFalse("the second check must still be pending", second.isCompleted)
        release.countDown()
        SdkFixtures.waitUntil("the second check has ended") { second.isCompleted }
        dispatchForAWhile()

        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
        assertEquals(ENTRY, row.shown)
    }

    fun testOneSdkOnAnUnpairedPinsInstallIsOffered() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val elixirHome = elixirInstall("1.18.4", "27")
        val onInstall = pairedElixir("Rows on the install", elixirHome, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        working("Rows newer", "1.19.0")
        toolManager.pins(elixirHome, null)
        val rows = rows()
        val row = rows.row(alpha)

        SdkFixtures.waitUntil("the install's SDK is offered") { row.shown == onInstall.name }

        assertTrue(row.listsNoEntry)
    }

    fun testSeveralSdksOnPinnedInstallOffered() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val elixirHome = elixirInstall("1.18.4", "27")
        val several = twoSdksOnTheInstall(elixirHome, "Rows several")
        toolManager.pins(elixirHome, null)
        val rows = rows()
        val row = rows.row(alpha)
        val before = row.shown

        SdkFixtures.waitUntil("the folder's check has ended") { row.check?.isCompleted == true }

        assertTrue(row.listed.containsAll(several.map { it.name }))
        assertTrue(row.listsNoEntry)
        assertEquals(before, row.shown)
        assertNull(rows.rowsPanel.shown { it.startsWith("alpha: mise pins") })
    }

    fun testBoxesShowSettings() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        val rows = rows()
        assertNull(rows.rowsPanel.shown { it == IN_STEP })

        waitForEntry(rows.row(alpha))

        assertTrue(rows.rowsPanel.waitFor(IN_STEP).isSelected)
        assertFalse(rows.rowsPanel.waitFor(ENVIRONMENT).isSelected)
    }

    fun testWithMiseOffTheBoxIsUntickedAndAnUntouchedOkLeavesItOff() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(row(alpha))
            assertFalse(rowsPanel.waitFor(IN_STEP).isSelected)
        }

        assertNull(answer!!.optIns)
        assertFalse(ToolManagerSettings.getInstance(project).isChosen(toolManager))
    }

    fun testTheBoxesHideOnceNoRowHoldsAnEntry() {
        working("Rows Elixir")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        val rows = rows()
        waitForEntry(rows.row(alpha))
        rows.rowsPanel.waitFor(IN_STEP)

        rows.row(alpha).pick("Rows Elixir")

        assertNull(rows.rowsPanel.shown { it == IN_STEP })
    }

    fun testUntickingTheFirstBoxChoosesNone() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = true))
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(row(alpha))
            rowsPanel.waitFor(IN_STEP).doClick()
        }

        assertEquals(ToolManagerOptIns(toolManager.name, environment = true, enabled = false), answer!!.optIns)
        assertEquals(listOf(true, null, false), toolManagerState(project).choice())
    }

    fun testTickingAndUntickingFromUndecidedLeavesItUndecided() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(row(alpha))
            rowsPanel.waitFor(IN_STEP).doClick()
            rowsPanel.waitFor(ENVIRONMENT).doClick()
            rowsPanel.waitFor(IN_STEP).doClick()
        }

        assertNull(answer!!.optIns)
        assertEquals(listOf(false, null), toolManagerState(project).choice().take(2))
    }

    fun testUntickingOnlyTheEnvironmentTurnsItOff() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = true))
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(row(alpha))
            rowsPanel.waitFor(ENVIRONMENT).doClick()
        }

        assertEquals(ToolManagerOptIns(toolManager.name, environment = false), answer!!.optIns)
        assertEquals(listOf(true, toolManager.name, false), toolManagerState(project).choice())
    }

    fun testDetectedSdksAreListed() {
        val alpha = inheriting("alpha")
        SdkFixtures.inheritingFacetModule(module)
        val home = elixirInstall("1.18.4", "27")
        SdkFixtures.detectsElixir(home, testRootDisposable)
        val rows = rows()

        for (row in listOf(rows.row(alpha), rows.projectRow!!)) {
            val items = row.combo.openPopup()
            assertTrue("${row.name} lists the SDK detected", items.any { (it as? SdkListItem.SuggestedItem)?.homePath == home })
            assertTrue("${row.name} keeps Add", items.any { it.isAdd() })
        }
        assertEmpty("a facet-only row lists none", rows.row(module).combo.openPopup().filterIsInstance<SdkListItem.SuggestedItem>())
    }

    /** The SDK dialog, scripted: its OK pairs the SDK it opened on with [ADD_ERLANG], or it is cancelled unless [saves]. */
    private fun sdkDialog(saves: Boolean = true): ScriptedSdkDialog = ScriptedSdkDialog(
        save = if (saves) { sdk -> SdkFixtures.commitPairing(sdk, ProjectJdkTable.getInstance().findJdk(ADD_ERLANG)!!) } else null
    ).install(testRootDisposable)

    fun testCancelKeepsTheAddedSdk() {
        val alpha = inheriting("alpha")
        val erlangHome = scriptTheAdd(asked, testRootDisposable).homePath!!
        sdkDialog()

        ask(ok = false) { row(alpha).addFromDisk() }

        assertPairedWithErlangAt(Facet.sdks().single(), erlangHome)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testDialogCancelTakesTheSdkOut() {
        val dialog = sdkDialog(saves = false)

        assertACancelledFromDiskPickLeavesTheRowAndTheTable()

        assertEquals(1, dialog.opened.size)
    }

    /** IntelliJ IDEA's own SDK dialog, cancelled: it takes the SDK out of the table before the row goes back. */
    fun testTheSdkDialogsCancelLeavesTheRowAndTheTableAsTheyWere() {
        // Shown, a modal dialog holds back the chooser's own events until it closes, so it is disposed only after them.
        UiInterceptors.registerPossible(testRootDisposable, object : UiInterceptors.UiInterceptor<ProjectJdksEditor>(ProjectJdksEditor::class.java) {
            override fun doIntercept(component: ProjectJdksEditor) = Disposer.register(testRootDisposable, component.disposable)
        })
        ApplicationManager.getApplication().replaceService(SdkPageInDialog::class.java, ProjectStructureSdkPage(), testRootDisposable)

        assertACancelledFromDiskPickLeavesTheRowAndTheTable()
    }

    /** A from-disk pick in a row on its own SDK, whose SDK dialog the installed host cancels, leaves the table and the rows as they were. */
    private fun assertACancelledFromDiskPickLeavesTheRowAndTheTable() {
        val alpha = owning("alpha", working("Rows own"))
        scriptTheAdd(asked, testRootDisposable)
        val rows = rows()
        val row = rows.row(alpha)
        val before = tableNames
        val listed = listOf(row, rows.projectRow!!).associateWith { it.listed }

        row.addFromDisk()

        assertEquals(before, tableNames)
        assertEquals("Rows own", row.shown)
        assertFalse(row.changed)
        for ((each, was) in listed) assertEquals("${each.name} lists what it did", was, each.listed)
        assertEmpty(rows.doValidateAll())
    }

    fun testAddFromDiskSelectsTheNewSdk() {
        val alpha = inheriting("alpha")
        val erlangHome = scriptTheAdd(asked, testRootDisposable).homePath!!
        val dialog = sdkDialog()

        val answer = ask {
            val row = row(alpha)
            row.addFromDisk()
            val created = Facet.sdks().single()
            assertEquals(listOf(ScriptedSdkDialog.Opened(created.name, made = true)), dialog.opened)
            assertEquals(created.name, row.shown)
            assertTrue("the other rows list it", created.name in projectRow!!.listed)
        }

        assertFalse("no Erlang dialog", "erlang" in asked.events)
        val created = Facet.sdks().single()
        assertEquals(RowPick.Own(created), answer!!.rows[alpha])
        assertPairedWithErlangAt(created, erlangHome)
    }

    fun testSavedSdkReloadsEveryRow() {
        val other = working("Rows B")
        val alpha = inheriting("alpha")
        val beta = inheriting("beta")
        val home = elixirInstall("1.18.4", "27")
        SdkFixtures.detectsElixir(home, testRootDisposable)
        val erlangHome = scriptTheAdd(asked, testRootDisposable).homePath!!
        val dialog = sdkDialog()
        val rows = rows()
        rows.row(beta).pick(other.name)
        val projectRow = rows.projectRow!!

        projectRow.pickDetected()

        val saved = elixirSdksAt(home).single()
        assertEquals(listOf(ScriptedSdkDialog.Opened(saved.name, made = true)), dialog.opened)
        assertPairedWithErlangAt(saved, erlangHome)
        val copy = rows.model.projectSdks[saved]
        assertSame("the Project SDK row holds the saved SDK's fresh copy", copy, (projectRow.combo.selectedItem as SdkListItem.SdkItem).sdk)
        assertTrue(projectRow.changed)
        assertEquals("beta keeps its unsaved pick", other.name, rows.row(beta).shown)
        assertTrue("alpha's row lists it", saved.name in rows.row(alpha).listed)
        assertEquals("alpha inherits it", "Project SDK ${saved.name}", rows.row(alpha).drawn)
        assertEmpty(rows.doValidateAll())
        rows.clickOk()
        assertSame(saved, rows.answer!!.projectSdk)
    }

    /** A Detected pick the user changes before the SDK dialog opens on it opens none, and no row lists the SDK it made. */
    fun testAPickChangedBeforeTheSdkDialogOpensLeavesNoNewSdk() {
        val other = working("Rows B")
        val alpha = inheriting("alpha")
        SdkFixtures.detectsElixir(elixirInstall("1.18.4", "27"), testRootDisposable)
        val dialog = sdkDialog(saves = false)
        val rows = rows()
        val row = rows.row(alpha)
        val before = tableNames
        val listed = listOf(row, rows.projectRow!!).associateWith { it.listed }

        row.combo.selectedItem = row.combo.openPopup().single { it is SdkListItem.SuggestedItem }
        row.pick(other.name)
        SdkFixtures.settle()

        assertEmpty("no SDK dialog opens", dialog.opened)
        assertEquals(other.name, row.shown)
        assertEquals(before, tableNames)
        for ((each, was) in listed) assertEquals("${each.name} lists what it did", was, each.listed)
    }

    /** A pick the SDK dialog's Cancel gave back is no change of the user's: a late mise answer still picks in the row. */
    fun testALateMiseAnswerPicksInARowWhoseDetectedPickWasCancelled() {
        val alpha = inheriting("alpha").also(::folder)
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        val dialog = sdkDialog(saves = false)
        val release = toolManager.holdsTheOffer()
        val rows = rows()
        val row = rows.row(alpha)

        row.pickDetected()
        assertEquals(1, dialog.opened.size)
        release.countDown()
        waitForEntry(row)
        SdkFixtures.settle()

        assertEquals(ENTRY, row.shown)
    }

    fun testADetectedPickCancelledInTheProjectSdkRowLeavesTheModuleRowsAsTheyWere() {
        projectSdk(working("Rows Elixir"))
        val alpha = inheriting("alpha")
        SdkFixtures.detectsElixir(elixirInstall("1.18.4", "27"), testRootDisposable)
        val dialog = sdkDialog(saves = false)
        val rows = rows()
        val projectRow = rows.projectRow!!

        projectRow.pickDetected()

        assertEquals(1, dialog.opened.size)
        assertEquals("Rows Elixir", projectRow.shown)
        assertFalse(projectRow.changed)
        assertEquals("Project SDK Rows Elixir", rows.row(alpha).drawn)
    }

    fun testADetectedPickCancelledInAProjectSdkRowWithNoSdkLeavesItAsItOpened() {
        val alpha = inheriting("alpha")
        SdkFixtures.detectsElixir(elixirInstall("1.18.4", "27"), testRootDisposable)
        val dialog = sdkDialog(saves = false)
        val rows = rows()
        val projectRow = rows.projectRow!!
        val listed = listOf(projectRow, rows.row(alpha)).associateWith { it.listed }

        projectRow.pickDetected()

        assertEquals(1, dialog.opened.size)
        assertEquals(NO_PROJECT_SDK, projectRow.drawn)
        assertFalse(projectRow.changed)
        assertEquals(NONE, rows.row(alpha).shown)
        for ((each, was) in listed) assertEquals("${each.name} lists what it did", was, each.listed)
    }

    /** The Project SDK row, back from a cancelled pick, shows what it held, even once the table has an SDK it would open on now. */
    fun testADetectedPickCancelledInAProjectSdkRowWithNoSdkLeavesItOnNoneAfterAnotherRowsAddWasSaved() {
        val alpha = inheriting("alpha")
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        scriptTheAdd(asked, testRootDisposable)
        sdkDialog()
        val rows = rows()
        val projectRow = rows.projectRow!!
        rows.row(alpha).addFromDisk()
        val added = Facet.sdks().single()
        val dialog = sdkDialog(saves = false)

        projectRow.pickDetected()

        assertEquals(1, dialog.opened.size)
        assertEquals(NO_PROJECT_SDK, projectRow.drawn)
        assertFalse(projectRow.changed)
        assertEquals(added.name, rows.row(alpha).shown)
        rows.clickOk()
        assertNull(rows.answer!!.projectSdk)
    }

    fun testWhileTheSdkDialogIsOpenTheRowHoldsTheNewSdk() {
        val alpha = inheriting("alpha")
        val erlang = scriptTheAdd(asked, testRootDisposable)
        val rows = rows()
        val row = rows.row(alpha)
        val held = mutableListOf<String>()
        ScriptedSdkDialog { sdk ->
            held += row.shown
            SdkFixtures.commitPairing(sdk, erlang)
        }.install(testRootDisposable)

        row.addFromDisk()

        val created = Facet.sdks().single()
        assertEquals(listOf(created.name), held)
        assertEquals(created.name, row.shown)
        assertTrue(row.changed)
    }

    fun testAnSdkAddedToTheTableOpensNoDialog() {
        working("Rows A")
        val alpha = inheriting("alpha")
        val erlang = scriptTheAdd(asked, testRootDisposable)
        val dialog = sdkDialog()
        val rows = rows()
        val row = rows.row(alpha)
        row.pick("Rows A")

        working("Rows B")
        SdkFixtures.commitPairing(ProjectJdkTable.getInstance().findJdk("Rows A")!!, erlang)
        SdkFixtures.settle()

        assertEmpty(dialog.opened)
        assertEquals("Rows A", row.shown)
    }

    fun testAnEntryMadeAtOkOpensNoDialog() {
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        val betaFolder = ModuleRootManager.getInstance(beta).contentRoots.single().name
        val made = toolManager.offeredPins()
        val gone = toolManager.success(ToolEntry("1.19.0-otp-27", elixirInstall("1.19.0", "27"), true), ToolEntry("27.3.4", fakeHome("erlang/gone"), true))
        toolManager.answer = { if (it.fileName.toString() == betaFolder) gone else made }
        ScriptedErlangStep(asked, ScriptedErlangStep.cancel).install(testRootDisposable)
        val dialog = sdkDialog()
        val rows = rows()
        waitForEntry(rows.row(alpha))
        SdkFixtures.waitUntil("beta's entry is listed") { rows.row(beta).listed.any { it.startsWith("mise:") } }

        rows.clickOk()
        SdkFixtures.settle()

        assertNull("beta's entry made no SDK, so the chooser stays open", rows.answer)
        val sdk = elixirSdksAt((made as ToolManagerResult.Success).versions.elixir!!.installPath).single()
        // beta now holds the SDK alpha's entry made, which the rows follow again once the table changes it.
        rows.row(beta).pick(sdk.name)
        SdkFixtures.commit(sdk) { versionString = "${sdk.versionString} again" }
        SdkFixtures.settle()

        assertEmpty(dialog.opened)
        assertEquals(sdk.name, rows.row(beta).shown)
    }

    fun testEditSdkOpensTheBrokenRowsPage() {
        val own = working("Rows own")
        projectSdk(own)
        val erlang = registeredErlang("Rows Erlang", install("27", "27.3.4"))
        val pair: (Sdk) -> Unit = { SdkFixtures.commitPairing(it, erlang) }
        // Each kind of broken SDK, and what its page does to fix it.
        val fixes = mapOf(
            broken() to pair,
            pairedElixir("Rows Erlang gone", elixirInstall("1.18.4", "27"), registeredErlang("Rows gone Erlang", fakeHome("erlang/gone"))) to pair,
            pairedElixir("Rows Elixir gone", fakeHome("elixir/gone"), erlang) to { sdk: Sdk ->
                SdkFixtures.commit(sdk) { homePath = elixirInstall("1.18.4", "27") }
            },
        )
        val dialog = ScriptedSdkDialog { sdk -> fixes.getValue(sdk)(sdk) }.install(testRootDisposable)
        for (sdk in fixes.keys) {
            dialog.opened.clear()
            val alpha = owning("alpha ${sdk.name}", own)
            val rows = rows()
            val row = rows.row(alpha)
            rows.doValidateAll()
            assertFalse("${sdk.name}: no Edit SDK... while the row is working", row.edit.isVisible)

            row.pick(sdk.name)
            assertTrue("${sdk.name} is refused", rows.doValidateAll().isNotEmpty())
            assertTrue("${sdk.name}: Edit SDK... shows", row.edit.isVisible)
            assertEquals("Edit SDK for alpha ${sdk.name}", row.edit.accessibleContext.accessibleName)
            assertFalse("${sdk.name}: not on the working Project SDK row", rows.projectRow!!.edit.isVisible)
            row.edit.doClick()
            SdkFixtures.settle()

            assertEquals(listOf(ScriptedSdkDialog.Opened(sdk.name, made = false)), dialog.opened)
            assertEmpty("${sdk.name}: the outline clears", rows.doValidateAll())
            assertFalse(row.edit.isVisible)
            assertEquals(sdk.name, row.shown)
            rows.clickOk()
            assertEquals(RowPick.Own(sdk), rows.answer!!.rows[alpha])
        }
    }

    fun testEditSdkWhoseOkWritesNothingRereadsTheRow() {
        val home = fakeHome("elixir/back")
        val alpha = owning("alpha", paired("Rows back", "1.18.4", home))
        // The install comes back while its page is open, and the page's OK has nothing to write.
        ScriptedSdkDialog {
            Path.of(home).createDirectories()
            LocalFileSystem.getInstance().refreshAndFindFileByPath(home)
        }.install(testRootDisposable)
        val rows = rows()
        val row = rows.row(alpha)
        assertNotEmpty(rows.doValidateAll())

        row.edit.doClick()
        SdkFixtures.settle()

        assertEmpty("the outline clears", rows.doValidateAll())
        assertFalse(row.edit.isVisible)
    }

    fun testManageSdksOpensTheSdksPage() {
        val recorded = RecordedChooser(testRootDisposable)

        rows().manageSdksLink.doClick()

        assertEquals(listOf(project to SettingsPage.SDKS), recorded.settingsOpened)
    }

    fun testAnSdkAddedToTheTableIsListedAndThePickKept() {
        working("Rows A")
        val alpha = inheriting("alpha")
        val rows = rows()
        val row = rows.row(alpha)
        row.pick("Rows A")

        working("Rows B")
        SdkFixtures.settle()

        assertEquals(listOf("Rows A", "Rows B"), row.listed.filter { it.startsWith("Rows ") })
        assertEquals("Rows A", row.shown)
        assertEquals(1, tableNames.count { it == "Rows B" })
    }

    fun testRemovingAPickedSdkFromTheTableWritesNothing() {
        val own = working("Rows own")
        val picked = working("Rows picked")
        val alpha = owning("alpha", own)

        val answer = ask {
            val row = row(alpha)
            row.pick("Rows picked")
            removeFromTable(picked)
            assertFalse("Rows picked" in row.listed)
            assertEquals("invalid Rows picked", row.shown)
        }

        assertFalse(alpha in answer!!.rows)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testRemovingTheProjectSdkRowsPickTakesItFromTheModuleRows() {
        val picked = working("Rows picked")
        val alpha = inheriting("alpha")
        val rows = rows()
        assertEquals("Project SDK Rows picked", rows.row(alpha).drawn)

        removeFromTable(picked)

        assertEquals("invalid Rows picked", rows.projectRow!!.shown)
        assertEquals(NONE, rows.row(alpha).shown)
    }

    fun testAPairingCommittedWhileTheChooserIsOpenLetsItsPickThrough() {
        val own = working("Rows own")
        projectSdk(own)
        val unpaired = broken()
        val alpha = owning("alpha", own)
        // Registered first, so the table's one change while the chooser is open is the pairing's edit.
        val erlang = registeredErlang("Rows Erlang", install("27", "27.3.4"))
        val rows = rows()
        rows.row(alpha).pick(BROKEN)
        assertNotEmpty(rows.doValidateAll())

        SdkFixtures.commitPairing(unpaired, erlang)
        SdkFixtures.settle()
        assertEmpty(rows.doValidateAll())
        rows.clickOk()

        assertEquals(RowPick.Own(unpaired), rows.answer!!.rows[alpha])
    }

    fun testARenamedSdkKeepsItsRow() {
        val own = working("Rows own")
        val alpha = owning("alpha", own)
        val rows = rows()

        SdkFixtures.renameInTable("Rows own", "Rows renamed")
        SdkFixtures.settle()

        assertEquals("Rows renamed", rows.row(alpha).shown)
        rows.clickOk()

        assertFalse(alpha in rows.answer!!.rows)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    /** The banner's row comes first, then the others by name, made here out of name order. */
    fun testBannerRowFirstAndFocused() {
        val gamma = inheriting("gamma")
        val beta = inheriting("beta")
        val alpha = inheriting("alpha")

        val rows = rows(focus = beta)

        assertEquals(listOf(beta, alpha, gamma), rows.moduleRows.map { it.module })
        assertSame(rows.row(beta).combo, rows.preferredFocusedComponent)
    }

    /** With no banner the rows go by name, made here out of name order. */
    fun testOtherAsksGoByName() {
        SdkFixtures.inheritingFacetModule(module)
        val beta = inheriting("beta")
        val alpha = inheriting("alpha")

        val rows = rows()

        val shown = rows.moduleRows.map { it.module }
        assertEquals(listOf(alpha, beta), shown.filter { it != module })
        assertTrue("the facet-only module's row: $shown", module in shown)
        assertSame(rows.row(alpha).combo, rows.preferredFocusedComponent)
    }

    fun testAnAskedModuleThatIsNotElixirsGetsARow() {
        working("Rows Elixir")

        val rows = rows(focus = module)

        assertEquals(listOf(module), rows.moduleRows.map { it.module })
        assertSame(rows.projectRow!!.combo, rows.preferredFocusedComponent)
    }

    fun testAModuleAskedForWithNoBannerGetsARow() {
        working("Rows Elixir")

        val rows = rows(modules = listOf(module))

        assertEquals(listOf(module), rows.moduleRows.map { it.module })
    }

    fun testWithNoElixirModuleRowTheProjectSdkRowIsFocused() {
        SdkFixtures.inheritingFacetModule(module)

        val rows = rows()

        assertSame(rows.projectRow!!.combo, rows.preferredFocusedComponent)
    }

    fun testFacetOnlyBannerFocusesTheProjectSdkRow() {
        val alpha = inheriting("alpha")
        SdkFixtures.inheritingFacetModule(module)

        val rows = rows(focus = module)

        assertEquals(listOf(module, alpha), rows.moduleRows.map { it.module })
        assertSame(rows.projectRow!!.combo, rows.preferredFocusedComponent)
    }

    /** [hub], an umbrella, and its [apps], each made by [app], by default inheriting the project SDK. */
    private fun umbrella(
        hub: Module = inheriting("hub"),
        apps: List<String> = listOf("alpha", "beta"),
        app: (String) -> Module = ::inheriting,
    ): List<Module> = listOf(hub) + apps.map(app).also { stageUmbrella(tempDir.createVirtualDir(), hub, it) }

    fun testOneAppUmbrellaRowSaysUses() {
        umbrella(apps = listOf("alpha"))

        rows().rowsPanel.waitForLine("umbrella: alpha uses hub's SDK")
    }

    /** Only the Project SDK row reaches an app that isn't an `ELIXIR_MODULE`, so it keeps its own row. */
    fun testFacetOnlyAppKeepsItsRow() {
        val own = working("Rows own")
        val hub = owning("hub", own)
        umbrella(hub) { name ->
            if (name == "alpha") SdkFixtures.inheritingFacetModule(createModule(name)) else owning(name, own)
        }

        val rows = rows()

        assertEquals(setOf("hub", "alpha"), rows.moduleRows.map { it.module!!.name }.toSet())
        assertFalse(rows.row(hub).changed)
        rows.rowsPanel.waitForLine("umbrella: beta uses hub's SDK")
    }

    /** A root whose own entry is a JDK reads the project SDK, as its inheriting apps do, so the row isn't split. */
    fun testJdkRootIsNotSplit() {
        projectSdk(working("Rows Elixir"))
        val (hub) = umbrella(owning("hub", SdkFixtures.jdk("JDK 21", testRootDisposable)))

        val rows = rows()

        assertFalse(rows.row(hub).changed)
        rows.rowsPanel.waitForLine("umbrella: alpha, beta use hub's SDK")
        assertNull(rows.row(hub).appsLines.find { "OK gives" in it })
    }

    fun testUmbrellaAppsAreNamedInNameOrder() {
        umbrella(apps = listOf("beta", "alpha"))

        rows().rowsPanel.waitForLine("umbrella: alpha, beta use hub's SDK")
    }

    fun testSplitAppsAreNamedInNameOrder() {
        projectSdk(working("Rows Elixir"))
        val own = working("Elixir 1.19.5", "1.19.5")
        val (hub, beta, alpha) = umbrella(apps = listOf("beta", "alpha"))
        for (app in listOf(beta, alpha)) ModuleRootModificationUtil.setModuleSdk(app, own)

        assertEquals(
            listOf(
                "umbrella: alpha, beta use hub's SDK",
                "alpha uses Elixir 1.19.5; OK gives it hub's",
                "beta uses Elixir 1.19.5; OK gives it hub's",
            ),
            rows().row(hub).appsLines,
        )
    }

    fun testUmbrellaHasOneRow() {
        val (hub) = umbrella()

        val rows = rows()

        assertEquals(listOf(hub), rows.moduleRows.map { it.module })
        rows.rowsPanel.waitForLine("umbrella: alpha, beta use hub's SDK")
    }

    fun testUmbrellaOkWritesEveryApp() {
        val pick = working("Rows pick")
        val (hub, alpha, beta) = umbrella()

        val answer = ask { row(hub).pick("Rows pick") }

        assertEquals(mapOf(hub to RowPick.Own(pick)), answer!!.rows)
        assertEquals(mapOf(hub to listOf(alpha, beta)), answer.apps)
        for (module in listOf(hub, alpha, beta)) {
            assertFalse(module.name, ModuleRootManager.getInstance(module).isSdkInherited)
            assertSame(module.name, pick, ModuleRootManager.getInstance(module).sdk)
        }
    }

    fun testAppBannerFocusesUmbrellaRow() {
        val gamma = inheriting("gamma")
        val (hub, alpha, _) = umbrella()

        val rows = rows(focus = alpha)

        assertEquals(listOf(hub, gamma), rows.moduleRows.map { it.module })
        assertSame(rows.row(hub).combo, rows.preferredFocusedComponent)
    }

    fun testSplitUmbrellaRowIsChanged() {
        projectSdk(working("Rows Elixir"))
        val own = working("Elixir 1.19.5", "1.19.5")
        val (hub, alpha, beta) = umbrella()
        ModuleRootModificationUtil.setModuleSdk(alpha, own)

        val answer = ask {
            assertTrue(row(hub).changed)
            rowsPanel.waitForLine("alpha uses Elixir 1.19.5; OK gives it hub's")
        }

        assertEquals(mapOf(hub to RowPick.Inherit), answer!!.rows)
        assertEquals(mapOf(hub to listOf(alpha, beta)), answer.apps)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    /** A split umbrella's root row holding its folder's pins is made whole at OK, which makes their SDK for every app. */
    fun testSplitUmbrellaTakesItsRootsPins() {
        projectSdk(working("Rows Elixir"))
        val own = working("Rows own")
        val (hub, alpha, beta) = umbrella()
        ModuleRootModificationUtil.setModuleSdk(alpha, own)
        val offer = toolManager.pinsTheOffer()

        val answer = ask {
            waitForEntry(row(hub))
            assertNull(doValidateAll().find { it.component === row(hub).combo })
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertEquals(RowPick.Own(made), answer!!.rows[hub])
        for (module in listOf(hub, alpha, beta)) assertSame(module.name, made, ModuleRootManager.getInstance(module).sdk)
    }

    /** A root naming an SDK the table lost gives its apps none, so OK refuses rather than copy that name over theirs. */
    fun testGoneRootRefusesOkForItsSplitApps() {
        projectSdk(working("Rows Elixir"))
        val gone = working("Rows gone")
        val own = working("Rows own")
        val (hub, alpha, beta) = umbrella(owning("hub", gone))
        ModuleRootModificationUtil.setModuleSdk(alpha, own)
        removeFromTable(gone)
        val rows = rows()

        rows.clickOk()

        val refusal = rows.doValidateAll().singleOrNull { it.component === rows.row(hub).combo }
        assertEquals("No Elixir SDK to give alpha, beta.", refusal?.message)
        assertFalse(refusal!!.okEnabled)
        assertNull(rows.answer)
        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
        assertTrue(ModuleRootManager.getInstance(beta).isSdkInherited)
    }

    fun testTheRefusalNamesTheSplitAppsInNameOrder() {
        projectSdk(working("Rows Elixir"))
        val gone = working("Rows gone")
        val (hub, beta) = umbrella(owning("hub", gone), apps = listOf("beta", "alpha"))
        ModuleRootModificationUtil.setModuleSdk(beta, working("Rows own"))
        removeFromTable(gone)
        val rows = rows()

        rows.clickOk()

        assertEquals("No Elixir SDK to give alpha, beta.", rows.doValidateAll().singleOrNull { it.component === rows.row(hub).combo }?.message)
    }
}

/** A small IDE: a row per Elixir module, each writing its facet, and no Project SDK row. */
class SdkRowsDialogSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    override fun setUp() {
        super.setUp()
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
    }

    fun testSmallIdeRowsSetFacets() {
        val before = models.register("Rows before")
        rowsPick()
        FacetModelFixtures.assign(module, before)
        val other = createModule("other").also { FacetModelFixtures.assign(it, before) }

        val answered = askRows(project, testRootDisposable) {
            assertNull(projectRow)
            assertSame(moduleRows.first().combo, preferredFocusedComponent)
            row(module).pick("Rows pick")
        }

        assertEquals(mapOf(module to RowPick.Own(Facet.sdkNamed("Rows pick")!!)), answered!!.rows)
        assertEquals("Rows pick", FacetModelFixtures.storedName(module))
        assertEquals("Rows before", FacetModelFixtures.storedName(other))
    }

    fun testTheBannersModuleWithNoFacetGetsARowAndOkGivesItTheFacet() {
        rowsPick()

        askRows(project, testRootDisposable, listOf(module), focus = module) {
            assertSame(row(module).combo, preferredFocusedComponent)
            row(module).pick("Rows pick")
        }

        assertEquals("Rows pick", FacetModelFixtures.storedName(module))
    }

    fun testAFacetNamingAnSdkTheTableLostIsShownAndKept() {
        val gone = models.register("Rows gone")
        FacetModelFixtures.assign(module, gone)
        models.remove(gone)
        SdkFixtures.settle()

        val answered = askRows(project, testRootDisposable) { assertEquals("invalid Rows gone", row(module).shown) }

        assertEmpty(answered!!.rows.keys)
        assertEquals("Rows gone", FacetModelFixtures.storedName(module))
    }

    fun testAnAddOpensTheNewSdksPageWithNoErlangDialog() {
        val asked = Asked()
        val erlang = scriptTheAdd(asked, testRootDisposable)
        val dialog = ScriptedSdkDialog(takesIn = false) { sdk -> SdkFixtures.commitPairing(SdkFixtures.register(sdk, testRootDisposable), erlang) }
            .install(testRootDisposable)

        askRows(project, testRootDisposable, listOf(module), focus = module) {
            val row = row(module)
            row.addFromDisk()
            val made = Facet.sdks().single()
            assertEquals(listOf(ScriptedSdkDialog.Opened(made.name, made = true)), dialog.opened)
            assertEquals(made.name, row.shown)
        }

        assertEquals(Facet.sdks().single().name, FacetModelFixtures.storedName(module))
        assertFalse("no Erlang dialog", "erlang" in asked.events)
    }

    /** A root whose facet names no SDK gives its app none, so OK refuses rather than clear the app's. */
    fun testRootWithNoSdkRefusesOkForItsSplitApp() {
        rowsPick()
        val alpha = createModule("alpha").also { FacetModelFixtures.assign(it, Facet.sdkNamed("Rows pick")!!) }
        stageUmbrella(tempDir.createVirtualDir(), module, listOf(alpha))
        val rows = rowsDialog(project, testRootDisposable, listOf(module, alpha), null)

        rows.clickOk()

        val refusal = rows.doValidateAll().singleOrNull { it.component === rows.row(module).combo }
        assertEquals("No Elixir SDK to give alpha.", refusal?.message)
        assertFalse(refusal!!.okEnabled)
        assertNull(rows.answer)
        assertEquals("Rows pick", FacetModelFixtures.storedName(alpha))
    }

    /** "Rows pick", an Elixir SDK paired with an installed Erlang SDK. */
    private fun rowsPick() {
        pairedForNext("Rows pick", "Rows pick Erlang", testRootDisposable)
    }
}

/** The rows dialog over [project] for [modules], focused by [focus], disposed with [disposable]. */
private fun rowsDialog(project: Project, disposable: Disposable, modules: List<Module>, focus: Module?): SdkRowsDialog =
    SdkRowsDialog(project, null, modules, focus).also { Disposer.register(disposable, it.disposable) }

/**
 * Asks [project]'s chooser for [modules], focused by [focus], its rows dialog driven by [gestures] then closed by OK, or
 * Cancel unless [ok]; answers its answer.
 */
private fun askRows(
    project: Project,
    disposable: Disposable,
    modules: List<Module> = emptyList(),
    focus: Module? = null,
    ok: Boolean = true,
    gestures: SdkRowsDialog.() -> Unit = {},
): SdkRowsAnswer? {
    var answered: SdkRowsAnswer? = null
    SdkChoice { _, askedFor, _, focused ->
        rowsDialog(project, disposable, askedFor, focused).run {
            gestures()
            if (ok) clickOk() else doCancelAction()
            answer.also { answered = it }
        }
    }.ask(project, modules, focus = focus)
    return answered
}

private const val PROJECT_SDK = "Project SDK"
private const val NONE = "<None>"
private const val NO_PROJECT_SDK = "<No Project SDK>"
private const val ENTRY = "mise: Elixir 1.18.4-otp-27, Erlang 27.3.4"
private const val BROKEN = "Rows broken"
private const val MISMATCHED = "Rows mismatched"
private const val GONE = "Rows gone"
private const val ADD_ERLANG = "Rows installed Erlang"
