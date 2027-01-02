package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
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
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.UiInterceptors
import com.intellij.ui.components.ActionLink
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
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.condition.readOtpMismatch
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.SAVED_FOR_YOU
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.assertPairedWithErlangAt
import org.elixir_lang.tool_manager.cantRunNotices
import org.elixir_lang.tool_manager.configureAndWait
import org.elixir_lang.tool_manager.elixirSdksAt
import org.elixir_lang.tool_manager.pairedElixir
import org.elixir_lang.tool_manager.registeredErlang
import org.elixir_lang.tool_manager.sdkDialog
import org.elixir_lang.tool_manager.sdkOf
import org.elixir_lang.tool_manager.textOf
import org.elixir_lang.tool_manager.twoSdksOnTheInstall
import org.elixir_lang.tool_manager.versions
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import kotlin.io.path.createDirectories

/** What a row shows as [item]: an SDK by name, [PROJECT_SDK], a tool manager's entry as it is drawn, or [NONE]. */
internal fun SdkComboBox.text(item: SdkListItem?): String = when (item) {
    is SdkListItem.ProjectSdkItem -> PROJECT_SDK
    is SdkListItem.SdkItem -> item.sdk.name
    is SdkListItem.SdkReferenceItem -> if (item.sdkType is Type) drawn(item).trim() else item.name
    is SdkListItem.NoneSdkItem, null -> NONE
    is SdkListItem.InvalidSdkItem -> "invalid ${item.sdkName}"
    else -> item.toString()
}

private fun SdkComboBox.drawn(item: SdkListItem?): String {
    val drawn = renderer.getListCellRendererComponent(JList(), item, -1, false, false)
    return UIUtil.uiTraverser(drawn).filter(SimpleColoredComponent::class.java).first()!!.getCharSequence(false).toString()
}

internal fun SdkComboBox.items(): List<SdkListItem> = model.listModel.items

internal val SdkRows.Row.shown: String get() = combo.text(combo.selectedItem)

/** The row's value as its field draws it, "Project SDK Elixir 1.18" or "<No Project SDK>". */
internal val SdkRows.Row.drawn: String get() = combo.drawn(combo.selectedItem)

/** The SDKs, entries and items "Project SDK" and none that [this] row lists, in its order. */
internal val SdkRows.Row.listed: List<String>
    get() = combo.items().filter { it !is SdkListItem.ActionItem && it !is SdkListItem.GroupItem && it !is SdkListItem.SuggestedItem }
        .map(combo::text)

internal fun waitForEntry(row: SdkRows.Row, entry: String = ENTRY) =
    SdkFixtures.waitUntil("'$entry' is listed", state = { ", but only ${row.listed}" }) { entry in row.listed }

/** Whether [this] row lists no tool manager's entry. */
internal val SdkRows.Row.listsNoEntry: Boolean get() = listed.none { it.startsWith("mise:") || it.startsWith("Use ") }

/** The module row named [name]. */
internal fun SdkRows.row(name: String): SdkRows.Row = moduleRows.single { it.name == name }

/** Picks the item [text] in [this] row, as the user does, once it is listed: an SDK is, some events after it is added. */
internal fun SdkRows.Row.pick(text: String) {
    waitForEntry(this, text)
    combo.selectedItem = combo.items().single { combo.text(it) == text }
}

/** The row's "Edit SDK...". */
internal val SdkRows.Row.edit: ActionLink get() = UIUtil.findComponentOfType(editPlace, ActionLink::class.java)!!

private val SdkRowsDialog.projectRow: SdkRows.Row? get() = sdkRows.projectRow

private val SdkRowsDialog.moduleRows: List<SdkRows.Row> get() = sdkRows.moduleRows

private val SdkRowsDialog.rowsPanel: JComponent get() = sdkRows.rowsPanel

private fun SdkRowsDialog.row(module: Module): SdkRows.Row = moduleRows.single { it.module == module }

/** The row's list as its popup opens it: the add actions, and any SDK found on disk. */
internal fun SdkComboBox.openPopup(): List<SdkListItem> {
    firePopupMenuWillBecomeVisible()
    return items().also { firePopupMenuWillBecomeInvisible() }
}

/** Whether [this] is the field's "Add Elixir SDK from disk...". */
internal fun SdkListItem.isAdd(): Boolean =
    this is SdkListItem.ActionItem && role == SdkListItem.ActionRole.ADD && action.sdkType === Type.instance

/** Picks the row's one popup item [matches] accepts, then lets the SDK dialog open. */
private fun SdkRows.Row.pickInPopup(matches: (SdkListItem) -> Boolean) {
    combo.selectedItem = combo.openPopup().single(matches)
    SdkFixtures.settle()
}

/** Picks the row's "Add Elixir SDK from disk...", with the install scripted, then lets the SDK dialog open. */
internal fun SdkRows.Row.addFromDisk() = pickInPopup { it.isAdd() }

/** Picks the row's Detected item, then lets the SDK dialog open. */
internal fun SdkRows.Row.pickDetected() = pickInPopup { it is SdkListItem.SuggestedItem }

/** The Erlang SDK an added SDK is paired with, returned, and the install a row's Add picks, until [disposable] is disposed. */
private fun scriptTheAdd(disposable: Disposable): Sdk {
    val erlang = SdkFixtures.register(SdkFixtures.erlangSdk(ADD_ERLANG, install("27", "27.3.4")), disposable)
    ScriptedFileChooserFactory(Asked(), elixirInstall("1.18.4", "27")).install(disposable)
    return erlang
}

/** The label [text] under this component, once it shows. */
internal fun JComponent.waitForLine(text: String) = waitFor(text) { it == text }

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

    private fun rows(focus: Module? = null, modules: List<Module> = listOfNotNull(focus), pinsFirst: Boolean = false): SdkRowsDialog =
        rowsDialog(project, testRootDisposable, modules, focus, pinsFirst)

    private fun ask(
        focus: Module? = null,
        modules: List<Module> = listOfNotNull(focus),
        ok: Boolean = true,
        pinsFirst: Boolean = false,
        gestures: SdkRowsDialog.() -> Unit = {},
    ): SdkRowsAnswer? = askRows(project, testRootDisposable, modules, focus, ok, pinsFirst, gestures).also {
        // With no targets of its own, it ends once what OK started has.
        if (it?.use != null) configureAndWait(project)
    }

    /** What is told while OK on the chooser, driven by [gestures], configures the entries its rows hold. */
    private fun toldByOk(gestures: SdkRowsDialog.() -> Unit): List<String> = cantRunNotices(project) { ask(gestures = gestures) }.map(::textOf)

    /** The chooser over the pins [toolManager] answers now. */
    private fun rowsOnceScanned(): SdkRowsDialog {
        analysed(project)
        return rows()
    }

    private val tableNames: List<String> get() = ProjectJdkTable.getInstance().allJdks.map { it.name }.sorted()

    private fun removeFromTable(sdk: Sdk) {
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(sdk) }
        SdkFixtures.settle()
    }

    private fun folder(module: Module) {
        PsiTestUtil.addContentRoot(module, tempDir.createVirtualDir())
    }

    private fun folderOf(module: Module): Path = ModuleRootManager.getInstance(module).contentRoots.single().toNioPath()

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

    fun testPickingWhatTheRowsShowWritesNothing() {
        projectSdk(working("Rows project"))
        inheriting("alpha")
        owning("beta", working("Rows own"))

        val answer = ask { for (row in sdkRows.rows) row.pick(row.shown) }

        assertEquals(SdkRowsAnswer(null, emptyMap(), null), answer)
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

        assertFalse(PROJECT_SDK in projectRow.combo.openPopup().map(projectRow.combo::text))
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
        // Or the rows' read of the old version may be recorded after the new one's.
        SdkFixtures.awaitRead(upgraded)
        SdkFixtures.waitUntil("the newer home is offered") { rows.projectRow!!.shown == "Rows older" }
        SdkFixtures.renameInTable("Rows older", "Rows renamed")
        SdkFixtures.waitUntil("the row follows the rename") { rows.projectRow!!.shown == "Rows renamed" }

        SdkFixtures.writeElixirApp(File(upgraded), "1.19.0")
        runSuspendOnPooledThread { SdkVersionsFiller.fill(upgraded) }

        SdkFixtures.waitUntil("the offer follows the upgrade") { rows.projectRow!!.shown == "Rows upgraded" }
    }

    fun testTheOfferFollowsAnSdkGivenANewerHomeAndKeepsItOnceItsPageCloses() {
        working("Rows older", "1.17.3")
        val moved = working("Rows moved", "1.16.3")
        val rows = rows()
        SdkFixtures.waitUntil("the newer home is offered") { rows.projectRow!!.shown == "Rows older" }

        val newer = SdkFixtures.elixirHome("1.19.0")
        val page = Disposer.newDisposable(testRootDisposable, "SDK page")
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnreadBlocking(newer, heldBy = page) }
        SdkFixtures.settle()
        SdkFixtures.commitHome(moved, newer)
        SdkFixtures.settle()
        assertEquals("Rows moved", rows.projectRow!!.shown)

        Disposer.dispose(page)
        SdkFixtures.watchSettles("the sweep after the page closes finishes")
        SdkFixtures.settle()

        assertEquals("Rows moved", rows.projectRow!!.shown)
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

        assertEquals("Rows only", rows.projectRow!!.shown)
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
        assertNull(UIUtil.getParentOfType(JBScrollPane::class.java, rows.sdkRows.manageSdksLink))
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

        SdkFixtures.awaitRead(elixirHome)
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
        rows.projectRow!!.pick(NONE)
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

    fun testBeforeAChoiceAPinnedModulesRowIsPreselectedOnUseMise() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        val before = tableNames

        waitForEntry(rows.row(alpha))

        assertEquals(ENTRY, rows.row(alpha).shown)
        assertEquals(before, tableNames)
    }

    fun testOnceMiseIsChosenItsEntrySaysSo() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()

        waitForEntry(rows.row(alpha), CHOSEN_ENTRY)

        assertEquals(CHOSEN_ENTRY, rows.row(alpha).shown)
        assertFalse(ENTRY in rows.row(alpha).listed)
    }

    fun testOnceNoToolManagerIsChosenNoPinsAreOffered() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        waitForEntry(rows.row(alpha))

        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false, enabled = false))

        SdkFixtures.waitUntil("the entry goes") { rows.row(alpha).listsNoEntry }
    }

    fun testAConfigThatPinsNoElixirIsNotOffered() {
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        val offer = toolManager.offeredPins()
        val pins = ToolManagerResult.Success(versions(erlang = offer.versions.erlang))
        toolManager.answer = { if (it == folderOf(beta)) offer else pins }
        val rows = rowsOnceScanned()

        // Every row gets its pins of an analysis at once.
        waitForEntry(rows.row(beta))

        assertTrue(rows.row(alpha).listsNoEntry)
    }

    fun testOpeningTheChooserAsksTheToolManagerOnce() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)
        toolManager.asked.clear()

        scanAfter(project, testRootDisposable).invoke { rows() }
        dispatchForAWhile(millis = 1500)

        assertEquals(listOf(folderOf(alpha)), toolManager.asked)
    }

    fun testOpeningTheChooserReadsWhatWasInstalledSinceTheLastScan() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsAnUninstalledErlang()
        analysed(project)
        toolManager.pinsTheOffer()

        val row = rows().row(alpha)

        SdkFixtures.waitUntil("the installed pins are preselected") { row.shown == ENTRY }
        assertFalse(ERLANG_NOT_INSTALLED in row.listed)
    }

    fun testOpeningTheChooserReadsAConfigTrustedSinceTheLastScan() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.answer = { toolManager.untrustedConfig() }
        analysed(project)
        toolManager.pinsTheOffer()

        val rows = rows()

        SdkFixtures.waitUntil("the trusted config's pins are preselected") { rows.row(alpha).shown == ENTRY }
        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
    }

    fun testEachToolManagerHasAnEntryAndOnlyTheFirstIsPreselected() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        val asdf = withAsdf()
        for (manager in listOf(toolManager, asdf)) manager.pinsTheOffer(onlyIn = folderOf(alpha))
        val rows = rowsOnceScanned()
        val row = rows.row(alpha)

        waitForEntry(row, ASDF_ENTRY)

        assertEquals(listOf(ENTRY, ASDF_ENTRY), row.listed.filter { it.startsWith("Use ") })
        assertEquals(ENTRY, row.shown)
    }

    fun testAFirstToolManagersLaterPinsArePreselectedInPlaceOfTheSeconds() {
        for (name in listOf("alpha", "beta")) inheriting(name).also(::folder)
        withAsdf().pinsTheOffer()
        toolManager.answer = { toolManager.untrustedConfig() }
        val rows = rowsOnceScanned()
        fun shown() = (listOf(rows.projectRow!!) + rows.moduleRows).map { it.shown }
        SdkFixtures.waitUntil("asdf's entry is preselected") { shown().all { it == ASDF_ENTRY } }

        toolManager.pinsTheOffer()
        analysed(project)

        SdkFixtures.waitUntil("mise's entry is preselected in every row") { shown() == listOf(ENTRY, ENTRY, ENTRY) }
    }

    fun testTheToolManagerTheUserPickedKeepsTheOtherRowsOnceAFirstOnePinsToo() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        val beta = inheriting("beta").also(::folder)
        val asdf = withAsdf()
        val offer = asdf.pinsTheOffer()
        toolManager.answer = { toolManager.untrustedConfig() }
        toolManager.answersOnlyIn(folderOf(alpha))
        analysed(project)

        ask {
            waitForEntry(row(beta), ASDF_ENTRY)
            row(alpha).pick(ASDF_ENTRY)
            toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
            analysed(project)
            SdkFixtures.waitUntil("mise's pins reach the chooser") { rowsPanel.shown { "is not trusted." in it } == null }

            assertEquals(ASDF_ENTRY, row(alpha).shown)
            assertEquals(ASDF_ENTRY, row(beta).shown)
        }

        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), projectSdk)
        assertTrue(listOf(alpha, beta).all { ModuleRootManager.getInstance(it).isSdkInherited })
    }

    fun testWhileARowHoldsAToolManagersEntryTheOthersListNoOtherToolManagers() {
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        val asdf = withAsdf()
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        asdf.pinsTheOffer(onlyIn = folderOf(beta))
        val rows = rowsOnceScanned()
        waitForEntry(rows.row(alpha))
        assertTrue("beta's while alpha holds mise's", rows.row(beta).listsNoEntry)

        rows.row(alpha).pick(NONE)
        rows.row(beta).pick(ASDF_ENTRY)

        assertTrue("alpha's while beta holds asdf's", rows.row(alpha).listsNoEntry)
        rows.row(beta).pick(NONE)
        assertTrue("alpha's once beta let go", ENTRY in rows.row(alpha).listed)
    }

    /** asdf, the tool manager after [toolManager]. */
    private fun withAsdf(): FakeToolManager =
        FakeToolManager("asdf", "asdf").also { FakeToolManager.install(testRootDisposable, toolManager, it) }

    fun testAnUntrustedProjectOffersNoPinsAndOpeningTheChooserRunsNoToolManager() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)
        val scanned = scanAfter(project, testRootDisposable)
        lateinit var rows: SdkRowsDialog
        scanned { rows = rows() }
        waitForEntry(rows.row(alpha))
        toolManager.asked.clear()

        untrusted(project) {
            SdkFixtures.waitUntil("the entry goes") { rows.row(alpha).listsNoEntry }
            scanned { rows() }
            assertEquals(emptyList<Path>(), toolManager.asked)
        }
    }

    fun testARowWithNoFolderLeavesTheProjectSdkRowTheOtherRowsPins() {
        elixirModule("alpha").also(::folder)
        elixirModule("beta")
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()

        waitForEntry(rows.projectRow!!)

        assertEquals(ENTRY, rows.projectRow!!.shown)
    }

    fun testSamePinsEverywhereWriteInherit() {
        val alpha = elixirModule("alpha").also(::folder)
        val beta = elixirModule("beta").also(::folder)
        val offer = toolManager.pinsTheOffer()
        analysed(project)

        val answer = ask {
            val projectRow = projectRow!!
            waitForEntry(projectRow)
            assertEquals(listOf(ENTRY, ENTRY, ENTRY), (listOf(projectRow) + moduleRows).map { it.shown })
        }

        assertEquals("the rows holding an entry are in nothing else", SdkRowsAnswer(null, emptyMap(), null, use = answer!!.use), answer)
        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), projectSdk)
        assertTrue(listOf(alpha, beta).all { ModuleRootManager.getInstance(it).isSdkInherited })
    }

    fun testAModuleRowsProjectSdkPickOnTheProjectSdkRowsEntryInheritsWhatItMakes() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        val offer = toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(projectRow!!)
            projectRow!!.pick(ENTRY)
            row(alpha).pick(PROJECT_SDK)
        }

        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), projectSdk)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testWhileTheProjectSdkRowHoldsTheEntryAFacetOnlyRowShowsIt() {
        elixirModule("alpha").also(::folder)
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()

        waitForEntry(rows.projectRow!!)

        assertEquals(ENTRY, rows.projectRow!!.shown)
        assertEquals("Project SDK $ENTRY", rows.row(module).drawn)
    }

    fun testARowOfAModuleThatIsntElixirLeavesTheProjectSdkRowItsEntry() {
        inheriting("alpha").also(::folder)
        val plain = createModule("plain").also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)
        val rows = rows(focus = plain)

        waitForEntry(rows.projectRow!!)

        assertTrue(rows.row(plain).listsNoEntry)
    }

    fun testAFacetOnlyModulesPinsOfferTheProjectSdkRowItsEntry() {
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()

        waitForEntry(rows.projectRow!!)

        assertTrue(rows.row(module).listsNoEntry)
    }

    fun testAFacetOnlyModulesPinThatIsntInstalledIsOfferedUnpickedInTheProjectSdkRow() {
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsAnUninstalledErlang()
        val rows = rowsOnceScanned()
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow, ERLANG_NOT_INSTALLED)
        assertEquals(NO_PROJECT_SDK, projectRow.drawn)

        projectRow.pick(ERLANG_NOT_INSTALLED)

        rows.assertAsksToInstallIn(module, projectRow)
    }

    /** [row] warns that a version its entry names isn't installed in [module]'s folder, OK allowed. */
    private fun SdkRowsDialog.assertAsksToInstallIn(module: Module, row: SdkRows.Row) {
        val warning = doValidateAll().single { it.component === row.combo }
        assertEquals("Run `${toolManager.executable} install` in ${folderOf(module).fileName}, then reopen.", warning.message)
        assertTrue(warning.okEnabled)
    }

    fun testAPinWhoseErlangIsntInstalledIsLabelledAndOkLeavesTheRowsSdk() {
        toolManager.pinsAnUninstalledErlang()
        assertAnUninstalledPinIsLabelledAndLeavesTheRowsSdk(ERLANG_NOT_INSTALLED)
    }

    fun testAPinWhoseElixirIsntInstalledIsLabelledAndOkLeavesTheRowsSdk() {
        toolManager.pinsAnUninstalledElixir()
        assertAnUninstalledPinIsLabelledAndLeavesTheRowsSdk("Use mise: Elixir 1.20.4-rc.0-otp-29 (not installed), Erlang 27.3.4")
    }

    fun testPinsOfWhichNeitherIsInstalledAreBothLabelledAndOkLeavesTheRowsSdk() {
        toolManager.pinsNeitherInstalled()
        assertAnUninstalledPinIsLabelledAndLeavesTheRowsSdk("Use mise: Elixir 1.20.4 (not installed), Erlang 29.0.6 (not installed)")
    }

    private fun assertAnUninstalledPinIsLabelledAndLeavesTheRowsSdk(entry: String) {
        val own = working("Rows own")
        val alpha = owning("alpha", own).also(::folder)
        inheriting("beta").also(::folder)
        toolManager.answersOnlyIn(folderOf(alpha))
        analysed(project)
        val before = tableNames

        val told = toldByOk {
            waitForEntry(row(alpha), entry)
            assertEquals("Rows own", row(alpha).shown)
            row(alpha).pick(entry)
            assertAsksToInstallIn(alpha, row(alpha))
        }

        assertEmpty(told)
        assertEquals(toolManager.name, toolManagerState(project).chosen)
        assertSame(own, sdkOf(alpha))
        assertEquals(before, tableNames)
    }

    fun testAskedForItsPinsAModulesRowOpensOnThemOverItsOwnSdk() {
        projectSdk(working("Rows project"))
        val own = working("Rows own", "1.19.0")
        val (alpha, beta, gamma) = listOf("alpha", "beta", "gamma").map { name -> owning(name, own).also(::folder) }
        val offer = toolManager.pinsTheOffer()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = false))
        analysed(project)
        val asToday = rows(modules = listOf(alpha))
        waitForEntry(asToday.row(alpha), CHOSEN_ENTRY)
        assertEquals("opened any other way", "Rows own", asToday.row(alpha).shown)

        ask(modules = listOf(alpha, beta), pinsFirst = true) {
            waitForEntry(row(gamma), CHOSEN_ENTRY)
            assertEquals(listOf(CHOSEN_ENTRY, CHOSEN_ENTRY, "Rows own"), listOf(alpha, beta, gamma).map { row(it).shown })
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertEquals(listOf(made, made, own), listOf(alpha, beta, gamma).map(::sdkOf))
    }

    fun testAskedForItsPinsAnUmbrellasAppsRowIsItsRoots() {
        projectSdk(working("Rows project"))
        val own = working("Rows own")
        val modules = umbrella(owning("hub", own)) { owning(it, own) }
        val (hub, alpha) = modules
        val offer = toolManager.pinsTheOffer()
        analysed(project)

        ask(modules = listOf(alpha), pinsFirst = true) {
            waitForEntry(row(hub))
            assertEquals(ENTRY, row(hub).shown)
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        for (module in modules) assertSame(module.name, made, sdkOf(module))
    }

    fun testAskedForItsPinsAModuleThatTakesTheProjectSdkHasTheProjectSdkRowsWhileEveryRowAgrees() {
        projectSdk(working("Rows project"))
        SdkFixtures.inheritingFacetModule(module)
        folder(module)
        toolManager.pinsTheOffer()
        analysed(project)
        val rows = rows(modules = listOf(module), pinsFirst = true)

        waitForEntry(rows.projectRow!!)

        assertEquals(ENTRY, rows.projectRow!!.shown)

        inheriting("alpha").also(::folder)
        toolManager.pinsAnotherIn(folderOf(module))
        analysed(project)
        val differing = rows(modules = listOf(module), pinsFirst = true)
        waitForEntry(differing.moduleRows.single { it.name == "alpha" })

        assertTrue(differing.projectRow!!.listsNoEntry)
        assertEquals("Rows project", differing.projectRow!!.shown)
    }

    fun testAskedForItsPinsARowWhosePinIsntInstalledKeepsItsSdk() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        toolManager.pinsAnUninstalledErlang()
        analysed(project)
        val rows = rows(modules = listOf(alpha), pinsFirst = true)

        waitForEntry(rows.row(alpha), ERLANG_NOT_INSTALLED)

        assertEquals("Rows own", rows.row(alpha).shown)
    }

    fun testAPinThatIsntInstalledIsNotPreselectedNorIsAnSdkOnItsInstall() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        pairedElixir("Rows on the install", toolManager.pinsAnUninstalledErlang().elixir!!.installPath, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        working("Rows newer", "1.19.0")
        val rows = rows()
        val before = rows.row(alpha).shown
        analysed(project)

        waitForEntry(rows.row(alpha), ERLANG_NOT_INSTALLED)

        assertEquals(before, rows.row(alpha).shown)
        assertEquals("Rows newer", rows.projectRow!!.shown)
    }

    fun testWithNoElixirSdkTheProjectSdkRowCanLeaveItsEntry() {
        elixirModule("alpha").also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)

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
        analysed(project)
        waitForEntry(rows.projectRow!!)
        assertEquals(PROJECT_SDK, row.shown)

        row.pick(NONE)

        assertEquals(PROJECT_SDK, row.shown)
        assertFalse(row.changed)
    }

    fun testALateAnalysisFillsOnlyTheRowsTheUserHasNotChanged() {
        working("Rows Elixir")
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        val release = toolManager.holdsTheOffer()
        startScanning(project)
        val rows = rows()

        rows.row(alpha).pick("Rows Elixir")
        release.countDown()
        waitForEntry(rows.row(alpha))
        waitForEntry(rows.row(beta))

        assertEquals("Rows Elixir", rows.row(alpha).shown)
        assertEquals(ENTRY, rows.row(beta).shown)
    }

    fun testALaterAnalysisReplacesTheEntryOfARowTheUserHasNotChanged() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        waitForEntry(rows.row(alpha))
        toolManager.answer = { null }

        analysed(project)

        SdkFixtures.waitUntil("the entry goes") { rows.row(alpha).listsNoEntry }
        assertEquals(listOf(NONE, false), listOf(rows.row(alpha).shown, rows.projectRow!!.holdsEntry))
    }

    fun testAnUntouchedRowShowsItsPinsNewErlang() {
        val alpha = inheriting("alpha").also(::folder)
        val offer = toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        SdkFixtures.waitUntil("the entry is held") { rows.row(alpha).shown == ENTRY }
        val pins = toolManager.success(offer.elixir!!, ToolEntry("27.3.5", install("27", "27.3.5"), true))
        toolManager.answer = { pins }

        analysed(project)

        SdkFixtures.waitUntil("the new Erlang is shown") { rows.row(alpha).shown == "Use mise: Elixir 1.18.4-otp-27, Erlang 27.3.5" }
        assertEquals(1, rows.row(alpha).listed.count { it.startsWith("Use ") })
    }

    fun testAnUntouchedRowLeavesItsEntryOnceItsErlangIsntInstalled() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        SdkFixtures.waitUntil("the entry is held") { rows.row(alpha).shown == ENTRY }
        toolManager.pinsAnUninstalledErlang()

        analysed(project)

        waitForEntry(rows.row(alpha), ERLANG_NOT_INSTALLED)
        assertEquals(NONE, rows.row(alpha).shown)
    }

    fun testAnEntryTheUserPickedTakesItsNewPins() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        inheriting("beta").also(::folder)
        toolManager.pinsAnUninstalledErlang()
        toolManager.answersOnlyIn(folderOf(alpha))
        analysed(project)
        lateinit var offer: ToolManagerVersions

        ask {
            val row = row(alpha)
            waitForEntry(row, ERLANG_NOT_INSTALLED)
            row.pick(ERLANG_NOT_INSTALLED)
            offer = toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
            analysed(project)
            SdkFixtures.waitUntil("the entry has the new pins") { row.shown == ENTRY }
            assertFalse(ERLANG_NOT_INSTALLED in row.listed)
        }

        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), sdkOf(alpha))
    }

    fun testAnEntryTheUserPickedInTheProjectSdkRowTakesItsNewPins() {
        inheriting("alpha").also(::folder)
        toolManager.pinsAnUninstalledErlang()
        val rows = rowsOnceScanned()
        val projectRow = rows.projectRow!!
        waitForEntry(projectRow, ERLANG_NOT_INSTALLED)
        projectRow.pick(ERLANG_NOT_INSTALLED)
        toolManager.pinsTheOffer()

        analysed(project)

        SdkFixtures.waitUntil("the entry has the new pins") { projectRow.shown == ENTRY }
        assertFalse(ERLANG_NOT_INSTALLED in projectRow.listed)
    }

    fun testAnEntryTheUserPickedStaysOnceNothingIsPinned() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        val beta = owning("beta", working("Rows other")).also(::folder)
        toolManager.pinsTheOffer()
        val rows = rowsOnceScanned()
        waitForEntry(rows.row(alpha))
        rows.row(alpha).pick(ENTRY)
        toolManager.answer = { null }

        analysed(project)
        SdkFixtures.waitUntil("beta's entry goes") { rows.row(beta).listsNoEntry }

        assertEquals(ENTRY, rows.row(alpha).shown)
    }

    fun testAnEntryTheUserPickedLeavesTheOtherToolManagersToTheirNewPins() {
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        inheriting("beta").also(::folder)
        val asdf = withAsdf()
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        asdf.pinsAnUninstalledErlang()
        asdf.answersOnlyIn(folderOf(alpha))
        val row = rowsOnceScanned().row(alpha)
        waitForEntry(row, ASDF_ERLANG_NOT_INSTALLED)
        row.pick(ENTRY)
        toolManager.answer = { null }
        asdf.pinsTheOffer(onlyIn = folderOf(alpha))

        analysed(project)

        SdkFixtures.waitUntil("asdf's entry has its new pins") { ASDF_ENTRY in row.listed }
        assertFalse(ASDF_ERLANG_NOT_INSTALLED in row.listed)
        assertEquals(ENTRY, row.shown)
    }

    fun testSdksMadeAtOkOnly() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        val offer = toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        analysed(project)
        val before = tableNames

        ask {
            waitForEntry(row(alpha))
            assertEquals(before, tableNames)
        }

        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        assertSame(made, sdkOf(alpha))
        assertPairedWithErlangAt(made, offer.erlang!!.installPath)
    }

    fun testDifferingPinsGiveEachRowItsOwnSdk() {
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        toolManager.pinsAnotherIn(folderOf(beta))
        analysed(project)

        ask {
            waitForEntry(row(alpha))
            waitForEntry(row(beta), FOLDER_ENTRY)
            assertTrue("no pins are every row's", projectRow!!.listsNoEntry)
        }

        assertEquals(
            listOf("Elixir 1.18.4-otp-27 (Erlang 27.3.4)", "Elixir 1.17.3-otp-27 (Erlang 27.3.4)"),
            listOf(alpha, beta).map { sdkOf(it)?.name },
        )
    }

    fun testOneOkWritesAPlainRowAndAnEntryRowAndChoosesTheToolManagerOnce() {
        val plain = working("Rows plain")
        val alpha = inheriting("alpha").also(::folder)
        val beta = inheriting("beta").also(::folder)
        val offer = toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        analysed(project)
        val changes = settingsChanges(project, testRootDisposable) {}

        val answer = ask {
            waitForEntry(row(alpha))
            row(beta).pick("Rows plain")
        }

        assertEquals(mapOf(beta to RowPick.Own(plain)), answer!!.rows)
        assertSame(plain, sdkOf(beta))
        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), sdkOf(alpha))
        assertEquals("times the settings changed", 1, changes.size)
    }

    fun testWithNoErlangPinnedTheEntryIsPreselectedAndOkOpensTheNewSdksPage() {
        val alpha = inheriting("alpha").also(::folder)
        val elixirHome = elixirInstall("1.18.4", "27")
        toolManager.pins(elixirHome, null)
        val dialog = sdkDialog(registeredErlang("Rows page Erlang", install("27", "27.3.4")), testRootDisposable)
        inheriting("beta").also(::folder)
        toolManager.answersOnlyIn(folderOf(alpha))
        analysed(project)

        ask {
            waitForEntry(row(alpha), ELIXIR_ONLY)
            assertEquals(ELIXIR_ONLY, row(alpha).shown)
            assertNull("no line is said", rowsPanel.shown { it.startsWith("alpha: ") })
        }

        assertEquals(listOf(true), dialog.opened.map { it.made })
        assertSame(elixirSdksAt(elixirHome).single(), sdkOf(alpha))
    }

    fun testCancelMakesNoSdkAndChoosesNothing() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        analysed(project)
        val before = tableNames

        ask(ok = false) { waitForEntry(row(alpha)) }

        assertEquals(before, tableNames)
        assertFalse(toolManagerState(project).decided)
    }

    fun testAModuleRowOnAProjectSdkEntryThatMakesNoSdkKeepsItsOwnSdk() {
        val own = working("Rows own")
        val alpha = owning("alpha", own).also(::folder)
        toolManager.pinsWhoseErlangIsGone()
        analysed(project)

        val told = toldByOk {
            waitForEntry(projectRow!!)
            assertEquals(ENTRY, projectRow!!.shown)
            row(alpha).pick(PROJECT_SDK)
        }

        assertEquals(listOf("Can't run 'Configure from mise': alpha: no SDK could be made of mise's Elixir 1.18.4-otp-27 and Erlang 27.3.4."), told)
        assertSame(own, sdkOf(alpha))
        assertNull(projectSdk)
    }

    fun testAToolManagersErrorIsSaidUntilALaterScanOffers() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.answer = { toolManager.untrustedConfig() }
        val rows = rowsOnceScanned()

        rows.rowsPanel.waitFor("alpha's error") { "alpha: " in it && "is not trusted." in it }
        assertTrue(rows.row(alpha).listsNoEntry)
        assertNull("nothing here asks mise again", rows.rowsPanel.shown { it == "Check again" })

        toolManager.pinsTheOffer()
        analysed(project)

        waitForEntry(rows.row(alpha))
        assertNull(rows.rowsPanel.shown { "is not trusted." in it })
    }

    fun testAConfigMiseCantReadIsSaidUnderItsModulesRow() {
        val alpha = inheriting("alpha").also(::folder)
        toolManager.answer = { toolManager.unreadableConfig(it.resolve("mise.toml"), reason = "expected `<b>`") }
        val rows = rowsOnceScanned()

        rows.rowsPanel.waitFor("why mise can't read alpha's config") {
            "alpha: mise can't read ${folderOf(alpha).fileName}/mise.toml (line 2: expected `<b>`), so the plugin can't tell which versions it needs." in
                StringUtil.unescapeXmlEntities(it)
        }
        assertTrue(rows.row(alpha).listsNoEntry)
    }

    fun testTheEntryIsPreselectedOverTheInstallsOneSdkWhichOkGives() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        val elixirHome = elixirInstall("1.18.4", "27")
        val onInstall = pairedElixir("Rows on the install", elixirHome, registeredErlang("Rows on the install Erlang", install("27", "27.3.4")))
        toolManager.pins(elixirHome, null)
        analysed(project)

        ask {
            waitForEntry(row(alpha), ELIXIR_ONLY)
            assertEquals(ELIXIR_ONLY, row(alpha).shown)
            projectRow!!.pick(onInstall.name)
        }

        assertSame(onInstall, sdkOf(alpha))
    }

    fun testAnEntryWhoseInstallHasSeveralSdksIsPreselectedAndOkTellsWhy() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        val elixirHome = elixirInstall("1.18.4", "27")
        twoSdksOnTheInstall(elixirHome, "Rows several")
        toolManager.pins(elixirHome, null)
        toolManager.answersOnlyIn(folderOf(alpha))
        analysed(project)

        val told = toldByOk {
            waitForEntry(row(alpha), ELIXIR_ONLY)
            assertEquals(ELIXIR_ONLY, row(alpha).shown)
        }

        assertEquals(listOf("Can't run 'Configure from mise': alpha: mise's Elixir 1.18.4-otp-27 install has several SDKs."), told)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testTheEnvironmentBoxShowsTheSettingAndWhomItIsSavedFor() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = true))
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        val rows = rows()
        assertNull(rows.rowsPanel.shown { it == ENVIRONMENT || it == SAVED_FOR_YOU })
        analysed(project)

        waitForEntry(rows.row(alpha), CHOSEN_ENTRY)

        assertTrue(rows.rowsPanel.waitFor(ENVIRONMENT).isSelected)
        assertNotNull(rows.rowsPanel.shown { it.trim() == SAVED_FOR_YOU })
    }

    fun testOkOnAnEntryChoosesItsToolManagerWithTheBoxAsLeft() {
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(row(alpha))
            val environment = rowsPanel.waitFor(ENVIRONMENT)
            assertFalse(environment.isSelected)
            environment.doClick()
        }

        assertEquals(listOf(true, toolManager.name, true), toolManagerState(project).choice())
    }

    fun testAPlainPickChoosesNoToolManager() {
        val plain = working("Rows plain")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        analysed(project)
        val before = toolManagerState(project).choice()

        val answer = ask {
            waitForEntry(row(alpha))
            row(alpha).pick("Rows plain")
        }

        assertNull(answer!!.use)
        assertSame(plain, sdkOf(alpha))
        assertEquals(before, toolManagerState(project).choice())
    }

    fun testTheEnvironmentBoxHidesOnceNoRowHoldsAnEntry() {
        working("Rows Elixir")
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta").also(::folder)
        toolManager.pinsTheOffer(onlyIn = folderOf(alpha))
        val rows = rowsOnceScanned()
        waitForEntry(rows.row(alpha))
        rows.rowsPanel.waitFor(ENVIRONMENT)

        rows.row(alpha).pick("Rows Elixir")

        assertNull(rows.rowsPanel.shown { it == ENVIRONMENT })
    }

    fun testUntickingTheEnvironmentTurnsItOff() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(toolManager.name, environment = true))
        val alpha = inheriting("alpha").also(::folder)
        inheriting("beta")
        toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(row(alpha), CHOSEN_ENTRY)
            rowsPanel.waitFor(ENVIRONMENT).doClick()
        }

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

    fun testAnSdkAddedFromAnotherMachineOpensNoPageAndIsNotSaved() {
        val alpha = inheriting("alpha")
        scriptTheAdd(testRootDisposable)
        val dialog = sdkDialog()
        val rows = rowsDialog(project, testRootDisposable, emptyList(), focus = null, machine = anotherMachine(testRootDisposable))
        val before = tableNames

        rows.row(alpha).addFromDisk()

        assertEmpty(dialog.opened)
        assertEquals(before, tableNames)
    }

    fun testCancelKeepsTheAddedSdk() {
        val alpha = inheriting("alpha")
        val erlangHome = scriptTheAdd(testRootDisposable).homePath!!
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
        scriptTheAdd(testRootDisposable)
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
        val erlangHome = scriptTheAdd(testRootDisposable).homePath!!
        val dialog = sdkDialog()

        val answer = ask {
            val row = row(alpha)
            row.addFromDisk()
            val created = Facet.sdks().single()
            assertEquals(listOf(ScriptedSdkDialog.Opened(created.name, made = true)), dialog.opened)
            assertEquals(created.name, row.shown)
            assertTrue("the other rows list it", created.name in projectRow!!.listed)
        }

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
        val erlangHome = scriptTheAdd(testRootDisposable).homePath!!
        val dialog = sdkDialog()
        val rows = rows()
        rows.row(beta).pick(other.name)
        val projectRow = rows.projectRow!!

        projectRow.pickDetected()

        val saved = elixirSdksAt(home).single()
        assertEquals(listOf(ScriptedSdkDialog.Opened(saved.name, made = true)), dialog.opened)
        assertPairedWithErlangAt(saved, erlangHome)
        val copy = rows.sdkRows.model.projectSdks[saved]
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
    fun testALateAnalysisPicksInARowWhoseDetectedPickWasCancelled() {
        val alpha = inheriting("alpha").also(::folder)
        SdkFixtures.detectsElixir(elixirInstall("1.17.3", "27"), testRootDisposable)
        val dialog = sdkDialog(saves = false)
        val release = toolManager.holdsTheOffer()
        startScanning(project)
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
        scriptTheAdd(testRootDisposable)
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
        val erlang = scriptTheAdd(testRootDisposable)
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
        val erlang = scriptTheAdd(testRootDisposable)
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
                SdkFixtures.commitHome(sdk, elixirInstall("1.18.4", "27"))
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

        rows().sdkRows.manageSdksLink.doClick()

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

    fun testAddKeepsAPairingCommittedWhileTheChooserIsOpen() {
        val alpha = inheriting("alpha")
        val unpaired = broken()
        val erlang = scriptTheAdd(testRootDisposable)
        sdkDialog()
        val rows = rows()

        SdkFixtures.commitPairing(unpaired, erlang)
        rows.row(alpha).addFromDisk()

        assertEquals("the SDK added is in the table", 2, Facet.sdks().size)
        assertEquals(erlang.name, storedErlangName(unpaired))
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

    /** Manage SDKs... opens Project Structure, whose pages change the SDKs the rows opened on. */
    fun testAnSdkTheProjectIsGivenWhileTheChooserIsOpenIsNotWrittenOver() {
        working("Rows newer", "1.19.0")
        val given = working("Rows given")

        ask {
            assertEquals("Rows newer", projectRow!!.shown)
            projectSdk(given)
            SdkFixtures.settle()
        }

        assertSame(given, projectSdk)
    }

    fun testAnSdkTheProjectIsGivenWhileItsRowHoldsAnEntryIsNotWrittenOver() {
        inheriting("alpha").also(::folder)
        val given = working("Rows given")
        toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(projectRow!!)
            assertEquals(ENTRY, projectRow!!.shown)
            projectSdk(given)
            SdkFixtures.settle()
            assertEquals("Rows given", projectRow!!.shown)
        }

        assertSame(given, projectSdk)
    }

    fun testAskedForItsPinsARowKeepsThemOverAnotherSdkItsModuleIsGiven() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        val other = working("Rows other")
        toolManager.pinsTheOffer()
        analysed(project)

        ask(modules = listOf(alpha), ok = false, pinsFirst = true) {
            waitForEntry(row(alpha))
            assertEquals(ENTRY, row(alpha).shown)
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            assertEquals(ENTRY, row(alpha).shown)
        }
    }

    fun testARowWhoseModulesSdkIsTakenAwayWhileTheChooserIsOpenLeavesItInheriting() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own")).also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)

        val answer = ask {
            waitForEntry(row(alpha))
            assertEquals("Rows own", row(alpha).shown)
            ModuleRootModificationUtil.setSdkInherited(alpha)
            SdkFixtures.settle()
            assertEquals(PROJECT_SDK, row(alpha).shown)
        }

        assertEquals(SdkRowsAnswer(null, emptyMap(), null), answer)
    }

    fun testTheProjectSdkRowShowsAnotherSdkTheProjectIsGivenWhileTheChooserIsOpen() {
        projectSdk(working("Rows project"))
        val other = working("Rows other")

        ask {
            projectSdk(other)
            SdkFixtures.settle()
            assertEquals("Rows other", projectRow!!.shown)
        }
    }

    fun testAnSdkTheProjectIsGivenIsShownOverANewerOne() {
        val given = working("Rows given")

        ask {
            assertEquals("Rows given", projectRow!!.shown)
            projectSdk(given)
            SdkFixtures.settle()
            working("Rows newer", "1.19.0")
            SdkFixtures.settle()
            assertEquals("Rows given", projectRow!!.shown)
        }

        assertSame(given, projectSdk)
    }

    fun testAModuleRowShowsAnotherSdkItsModuleIsGivenWhileTheChooserIsOpen() {
        val alpha = owning("alpha", working("Rows own"))
        val other = working("Rows other")

        ask {
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            assertEquals("Rows other", row(alpha).shown)
        }
    }

    fun testAModuleRowThatShowedAnotherSdkShowsTheNextOnceThatOneIsRemoved() {
        val alpha = owning("alpha", working("Rows own"))
        val other = working("Rows other")
        val next = working("Rows next")

        ask {
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            removeFromTable(other)
            ModuleRootModificationUtil.setModuleSdk(alpha, next)
            SdkFixtures.settle()
            assertEquals("Rows next", row(alpha).shown)
        }
    }

    fun testTheProjectSdkRowThatShowedAnotherSdkShowsTheNextOnceThatOneIsRemoved() {
        projectSdk(working("Rows project"))
        val other = working("Rows other")
        val next = working("Rows next")

        ask {
            projectSdk(other)
            SdkFixtures.settle()
            removeFromTable(other)
            projectSdk(next)
            SdkFixtures.settle()
            assertEquals("Rows next", projectRow!!.shown)
        }
    }

    fun testARowPickedBackToItsModulesSdkShowsTheNextOnesItsModuleIsGiven() {
        val alpha = owning("alpha", working("Rows own"))
        val other = working("Rows other")
        val next = working("Rows next")

        ask {
            row(alpha).pick("Rows next")
            row(alpha).pick("Rows own")
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            assertEquals("Rows other", row(alpha).shown)
            removeFromTable(other)
            ModuleRootModificationUtil.setModuleSdk(alpha, next)
            SdkFixtures.settle()
            assertEquals("Rows next", row(alpha).shown)
        }
    }

    fun testARowPickedBackToAnSdkThatIsThenRemovedShowsTheOneItsModuleIsGiven() {
        val own = working("Rows own")
        val alpha = owning("alpha", own)
        val next = working("Rows next")

        ask {
            row(alpha).pick("Rows next")
            row(alpha).pick("Rows own")
            removeFromTable(own)
            ModuleRootModificationUtil.setModuleSdk(alpha, next)
            SdkFixtures.settle()
            assertEquals("Rows next", row(alpha).shown)
        }
    }

    fun testARowWhosePickIsRemovedShowsAnotherSdkItsModuleIsGiven() {
        val alpha = owning("alpha", working("Rows own"))
        val picked = working("Rows picked")
        val next = working("Rows next")

        ask {
            row(alpha).pick("Rows picked")
            removeFromTable(picked)
            ModuleRootModificationUtil.setModuleSdk(alpha, next)
            SdkFixtures.settle()
            assertEquals("Rows next", row(alpha).shown)
        }
    }

    fun testARowPickedToNothingShowsAnSdkTheProjectIsGiven() {
        inheriting("alpha").also(::folder)
        toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(projectRow!!)
            projectRow!!.pick(NONE)
            projectSdk(working("Rows given"))
            SdkFixtures.settle()
            assertEquals("Rows given", projectRow!!.shown)
        }
    }

    fun testARowLeftWithNothingToInheritShowsAnSdkItsModuleIsGivenNext() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own"))
        val next = working("Rows next")

        ask {
            SdkFixtures.projectJdk(project, "JDK 25", testRootDisposable)
            ModuleRootModificationUtil.setSdkInherited(alpha)
            SdkFixtures.settle()
            assertEquals(NONE, row(alpha).shown)
            ModuleRootModificationUtil.setModuleSdk(alpha, next)
            SdkFixtures.settle()
            assertEquals("Rows next", row(alpha).shown)
        }
    }

    fun testAPickStaysAndIsWrittenOverAnotherSdkItsModuleIsGiven() {
        val alpha = owning("alpha", working("Rows own"))
        val picked = working("Rows picked")
        val other = working("Rows other")

        ask {
            row(alpha).pick("Rows picked")
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            assertEquals("Rows picked", row(alpha).shown)
        }

        assertSame(picked, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAPickToInheritStaysAndIsWrittenOverAnotherSdkItsModuleIsGiven() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own"))
        val other = working("Rows other")

        ask {
            row(alpha).pick(PROJECT_SDK)
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            assertEquals(PROJECT_SDK, row(alpha).shown)
        }

        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAPickBackOfTheSdkTheModuleHadIsWrittenOverTheOneItIsGiven() {
        val own = working("Rows own")
        val alpha = owning("alpha", own)
        val other = working("Rows other")

        ask {
            ModuleRootModificationUtil.setModuleSdk(alpha, other)
            SdkFixtures.settle()
            row(alpha).pick("Rows own")
        }

        assertSame(own, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAPickTheModuleIsGivenMeanwhileIsNoChange() {
        val alpha = owning("alpha", working("Rows own"))
        val picked = working("Rows picked")

        val answer = ask {
            row(alpha).pick("Rows picked")
            ModuleRootModificationUtil.setModuleSdk(alpha, picked)
            SdkFixtures.settle()
        }

        assertEmpty(answer!!.rows.keys)
    }

    fun testARootsChangeThatLeavesTheSdksLeavesTheRows() {
        projectSdk(working("Rows project"))
        val alpha = owning("alpha", working("Rows own"))
        working("Rows picked")

        ask(ok = false) {
            projectRow!!.pick("Rows picked")
            row(alpha).pick(PROJECT_SDK)
            folder(alpha)
            SdkFixtures.settle()
            assertEquals(listOf("Rows picked", PROJECT_SDK), listOf(projectRow!!, row(alpha)).map { it.shown })
        }
    }

    fun testAJdkTheProjectIsGivenWhileTheChooserIsOpenIsKept() {
        SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)
        working("Rows Elixir")
        lateinit var given: Sdk

        ask {
            assertEquals("Rows Elixir", projectRow!!.shown)
            given = SdkFixtures.projectJdk(project, "JDK 25", testRootDisposable)
            SdkFixtures.settle()
            assertEquals(listOf("Keep JDK 25"), projectRow!!.listed.filter { it.startsWith("Keep ") })
            assertEquals("Keep JDK 25", projectRow!!.shown)
        }

        assertSame(given, projectSdk)
    }

    fun testASplitMadeWhileTheChooserIsOpenIsShownAndMadeWhole() {
        projectSdk(working("Rows Elixir"))
        val own = working("Elixir 1.19.5", "1.19.5")
        val (hub, alpha, beta) = umbrella()

        val answer = ask {
            ModuleRootModificationUtil.setModuleSdk(alpha, own)
            SdkFixtures.settle()
            assertTrue(row(hub).changed)
            rowsPanel.waitForLine("alpha uses Elixir 1.19.5; OK gives it hub's")
        }

        assertEquals(mapOf(hub to listOf(alpha, beta)), answer!!.apps)
        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAModuleRemovedWhileTheChooserIsOpenLosesItsRow() {
        working("Rows picked")
        val (alpha, beta) = listOf("alpha", "beta").map(::inheriting)

        val answer = ask {
            row(alpha).pick("Rows picked")
            row(beta).pick("Rows picked")
            remove(alpha)
            assertEquals(listOf(beta), moduleRows.map { it.module })
            assertNull(UIUtil.uiTraverser(rowsPanel).filter(JLabel::class.java).find { it.isVisible && it.text == "alpha:" })
        }

        assertEquals(setOf(beta), answer!!.rows.keys)
    }

    fun testAnUmbrellasAppRemovedWhileTheChooserIsOpenIsNotWritten() {
        working("Rows picked")
        val (hub, alpha, beta) = umbrella()

        val answer = ask {
            row(hub).pick("Rows picked")
            remove(alpha)
            rowsPanel.waitForLine("umbrella: beta uses hub's SDK")
        }

        assertEquals(mapOf(hub to listOf(beta)), answer!!.apps)
    }

    private fun remove(module: Module) {
        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(module) }
        SdkFixtures.settle()
    }

    fun testARowOnAnSdkRenamedSinceOpensOnIt() {
        val own = renamed("Rows own")
        val alpha = inheriting("alpha")
        ModuleRootModificationUtil.updateModel(alpha) { it.setInvalidSdk("Rows own", Type.instance.name) }

        val answer = ask {
            assertEquals("Rows own renamed", row(alpha).shown)
            assertSame(own, row(alpha).sdk)
        }

        assertEmpty(answer!!.rows.keys)
        assertEquals("Rows own", ModuleRootManager.getInstance(alpha).orderEntries.filterIsInstance<ModuleJdkOrderEntry>().single().jdkName)
    }

    fun testTheProjectSdkRowOnAnSdkRenamedSinceOpensOnIt() {
        val sdk = renamed("Rows project")
        working("Rows newer", "1.19.0")
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).setProjectSdkName("Rows project", Type.instance.name) }

        val answer = ask {
            assertEquals("Rows project renamed", projectRow!!.shown)
            assertSame(sdk, projectRow!!.sdk)
        }

        assertEquals(SdkRowsAnswer(null, emptyMap(), null), answer)
        assertEquals("Rows project", ProjectRootManager.getInstance(project).projectSdkName)
    }

    /** An Elixir SDK named [name] until its rename to "[name] renamed". */
    private fun renamed(name: String): Sdk {
        working(name)
        return SdkFixtures.waitingOutTheWorkStartedBy(project) { SdkFixtures.renameInTable(name, "$name renamed") }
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
        analysed(project)

        val answer = ask {
            waitForEntry(row(hub))
            assertNull(doValidateAll().find { it.component === row(hub).combo })
        }

        val target = answer!!.use!!.targets.single() as PinsTarget.OfModule
        assertEquals(listOf(hub, alpha, beta), listOf(target.module) + target.apps)
        val made = elixirSdksAt(offer.elixir!!.installPath).single()
        for (module in listOf(hub, alpha, beta)) assertSame(module.name, made, sdkOf(module))
    }

    fun testAnUmbrellaRootOnTheProjectSdkRowsPinsInheritsWithItsApps() {
        val (hub, alpha, beta) = umbrella()
        ModuleRootModificationUtil.setModuleSdk(alpha, working("Rows own"))
        val offer = toolManager.pinsTheOffer()
        analysed(project)

        ask {
            waitForEntry(projectRow!!)
            assertEquals(listOf(ENTRY, ENTRY), listOf(projectRow!!, row(hub)).map { it.shown })
        }

        assertSame(elixirSdksAt(offer.elixir!!.installPath).single(), projectSdk)
        for (module in listOf(hub, alpha, beta)) assertTrue(module.name, ModuleRootManager.getInstance(module).isSdkInherited)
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
        FakeToolManager().install(testRootDisposable)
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

    /** Settings, which Manage SDKs... opens on a small IDE, has the module's facet too. */
    fun testARowShowsAnotherSdkItsFacetIsGivenWhileTheChooserIsOpen() {
        val before = models.register("Rows before")
        val other = models.register("Rows other")
        FacetModelFixtures.assign(module, before)

        askRows(project, testRootDisposable) {
            assertEquals("Rows before", row(module).shown)
            FacetModelFixtures.assign(module, other)
            SdkFixtures.settle()
            assertEquals("Rows other", row(module).shown)
        }

        assertEquals("Rows other", FacetModelFixtures.storedName(module))
    }

    fun testAnAddOpensTheNewSdksPage() {
        val erlang = scriptTheAdd(testRootDisposable)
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

/** The rows dialog over [project], on [machine], with its umbrellas, for [modules], focused by [focus], disposed with [disposable]. */
@Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
private fun rowsDialog(
    project: Project,
    disposable: Disposable,
    modules: List<Module>,
    focus: Module?,
    pinsFirst: Boolean = false,
    machine: EelDescriptor = project.getEelDescriptor(),
    umbrellaRoots: Map<String, String> = umbrellaRootsOf(rowModules(project, modules, focus)),
): SdkRowsDialog = SdkRowsDialog(project, machine, umbrellaRoots, null, modules, focus, pinsFirst).also { Disposer.register(disposable, it.disposable) }

/** The umbrellas among [modules], as a scan now would hold them. */
private fun umbrellaRootsOf(modules: List<Module>): Map<String, String> =
    ElixirSdkAssignment.appRoots(modules).entries.associate { (app, root) -> app.name to root.name }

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
    pinsFirst: Boolean = false,
    gestures: SdkRowsDialog.() -> Unit = {},
): SdkRowsAnswer? {
    var answered: SdkRowsAnswer? = null
    // Until a scan has answered, the chooser opens later.
    if (rowModules(project, modules, focus).size > 1) runSuspendOnPooledThread { project.service<ProjectSdkConditions>().rescan() }
    SdkChoice { _, askedFor, _, focused, onPins, umbrellaRoots ->
        rowsDialog(project, disposable, askedFor, focused, onPins, umbrellaRoots = umbrellaRoots).run {
            gestures()
            if (ok) clickOk() else doCancelAction()
            answer.also { answered = it }
        }
    }.ask(project, modules, parent = JPanel(), focus = focus, pinsFirst = pinsFirst)
    return answered
}

internal const val PROJECT_SDK = "Project SDK"
internal const val NONE = "<None>"
internal const val NO_PROJECT_SDK = "<No Project SDK>"
internal const val CHOSEN_ENTRY = "mise: Elixir 1.18.4-otp-27, Erlang 27.3.4"
internal const val ENTRY = "Use $CHOSEN_ENTRY"
internal const val FOLDER_ENTRY = "Use mise: Elixir 1.17.3-otp-27, Erlang 27.3.4"
private const val ELIXIR_ONLY = "Use mise: Elixir 1.18.4-otp-27"
private const val ERLANG_NOT_INSTALLED = "Use mise: Elixir 1.18.4-otp-27, Erlang 27.3 (not installed)"
internal const val ASDF_ENTRY = "Use asdf: Elixir 1.18.4-otp-27, Erlang 27.3.4"
private const val ASDF_ERLANG_NOT_INSTALLED = "Use asdf: Elixir 1.18.4-otp-27, Erlang 27.3 (not installed)"
private const val BROKEN = "Rows broken"
private const val MISMATCHED = "Rows mismatched"
private const val GONE = "Rows gone"
private const val ADD_ERLANG = "Rows installed Erlang"
