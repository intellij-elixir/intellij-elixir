package org.elixir_lang.sdk.erlang

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.sdks.SdksPage
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.SdkFixtures.settle
import org.elixir_lang.sdk.SdkFixtures.showBesideTabs
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.erlang.ErlangMoveTable.Companion.nameFor
import org.elixir_lang.sdk.elixir.ProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.SdkDialogModel
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.node
import org.elixir_lang.sdk.erlang_dependent.ProjectStructureFake
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.erlangSdkField
import org.elixir_lang.sdk.erlang_dependent.homeField
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.erlang_dependent.pickInField
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable
import org.elixir_lang.facet.sdks.erlang.Configurable as ErlangSdksConfigurable
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/**
 * The plugin's Erlang SDK page, while its home field differs from the saved home, names the Elixir SDKs its Apply also
 * renames, as that Apply names them: those the plugin names, paired with it or picked onto it on their own pages, read
 * with what those pages hold before Apply. In Project Structure, the SDK dialog and Settings.
 */
class ErlangPageLineTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val closing = mutableListOf<() -> Unit>()

    /** [onProjectStructure]'s model. */
    private var projectStructureModel: ProjectSdksModel? = null

    private lateinit var elixirHome: String
    private lateinit var erlangA: String
    private lateinit var erlangB: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdksService.getInstance()!!.resetForTests()
        elixirHome = elixirInstall("1.18.4", "27")
        erlangA = install("27", "27.3.4")
        erlangB = install("27", "27.3.5")
    }

    override fun tearDown() = runAll(
        { closing.asReversed().forEach { it() } },
        { table.restore() },
        { SdksService.getInstance()!!.resetForTests() },
        { super.tearDown() },
    )

    fun testTheLineNamesWhatApplyRenamesOnProjectStructure() = theLineNamesWhatApplyRenames(::onProjectStructure)

    fun testTheLineNamesWhatApplyRenamesOnSettings() = theLineNamesWhatApplyRenames(::onSettings)

    fun testTheLineNamesItsSdksByNameOnProjectStructure() = theLineNamesItsSdksByName(::onProjectStructure)

    fun testTheLineNamesItsSdksByNameOnSettings() = theLineNamesItsSdksByName(::onSettings)

    fun testTheLineNamesAPendingHomeAsApplyDoesOnProjectStructure() = theLineNamesAPendingHomeAsApplyDoes(::onProjectStructure)

    fun testTheLineNamesAPendingHomeAsApplyDoesOnSettings() = theLineNamesAPendingHomeAsApplyDoes(::onSettings)

    fun testTheLineNamesAnSdkPickedOntoItOnItsPageOnProjectStructure() = theLineNamesAnSdkPickedOntoItOnItsPage(::onProjectStructure)

    fun testTheLineNamesAnSdkPickedOntoItOnItsPageOnSettings() = theLineNamesAnSdkPickedOntoItOnItsPage(::onSettings)

    fun testTheLineClearsAtTheSavedHomeOnProjectStructure() = theLineClearsAtTheSavedHome(::onProjectStructure)

    fun testTheLineClearsAtTheSavedHomeOnSettings() = theLineClearsAtTheSavedHome(::onSettings)

    fun testTheLineNamesNothingWhileAnotherHomeIsReadOnProjectStructure() =
        theLineNamesNothingWhileAnotherHomeIsRead(::onProjectStructure)

    fun testTheLineNamesNothingWhileAnotherHomeIsReadOnSettings() = theLineNamesNothingWhileAnotherHomeIsRead(::onSettings)

    fun testTheLineFollowsANameTypedOnAnotherPageOnProjectStructure() = theLineFollowsANameTypedOnAnotherPage(::onProjectStructure)

    fun testTheLineFollowsANameTypedOnAnotherPageOnSettings() = theLineFollowsANameTypedOnAnotherPage(::onSettings)

    fun testTheLineDropsAnSdkRePairedOnItsPageOnProjectStructure() = theLineDropsAnSdkRePairedOnItsPage(::onProjectStructure)

    fun testTheLineDropsAnSdkRePairedOnItsPageOnSettings() = theLineDropsAnSdkRePairedOnItsPage(::onSettings)

    fun testTheLineTakesNoNameAnotherRowShowsOnProjectStructure() = theLineTakesNoNameAnotherRowShows(::onProjectStructure)

    fun testTheLineTakesNoNameAnotherRowShowsOnSettings() = theLineTakesNoNameAnotherRowShows(::onSettings)

    /** Guard: Project Structure's Apply applies R's page with E's, so R's saved name is free for P. */
    fun testTheLineGivesAPickedSdksSavedNameOnProjectStructure() =
        theLineNamesRPickedOntoEMovedToFsHome(::onProjectStructure) { oldR -> oldR to "$oldR (2)" }

    /** Settings applies E's page first, and R keeps its saved name until the Elixir SDKs page applies. */
    fun testTheLineTakesNoNameAPickedSdkStillHoldsOnSettings() =
        theLineNamesRPickedOntoEMovedToFsHome(::onSettings) { oldR -> "$oldR (2)" to oldR }

    /** The line names P for E's new home, and Apply gives P that name; U, the user's, and R, on F, are left out. */
    private fun theLineNamesWhatApplyRenames(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val host = open(staged)

        host.moveErlang(newHome)

        awaitLine(host, nameFor(elixirHome, newHome))
        host.apply()
        assertEquals("Apply gives the name the line gave", nameFor(elixirHome, newHome), staged.p.name)
    }

    /** Q, on an older Elixir paired with E and added after P: the line names Q first, as its name comes first. */
    private fun theLineNamesItsSdksByName(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val olderHome = elixirInstall("1.17.3", "27")
        val older = SdkFixtures.register(SdkFixtures.elixirSdk(nameFor(olderHome, erlangA), olderHome))
        SdkFixtures.commitPairing(older, staged.e, namedByPlugin = true).also(ElixirSdkPathConfigurator::configure)
        SdkFixtures.waitForRegistrationFills()
        settle()
        val newHome = install("26", "26.2.5")
        val host = open(staged)

        host.moveErlang(newHome)

        awaitLine(host, nameFor(olderHome, newHome), nameFor(elixirHome, newHome))
    }

    /** P's home typed on its page, not yet applied: the line names P for that home, as Apply then does. */
    private fun theLineNamesAPendingHomeAsApplyDoes(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val newElixirHome = elixirInstall("1.19.5", "28")
        val host = open(staged)
        host.typeHome(staged.p, newElixirHome)
        SdkFixtures.waitUntil("P's Name follows its home") { host.nameShown(staged.p) == nameFor(newElixirHome, erlangA) }

        host.moveErlang(newHome)

        awaitLine(host, nameFor(newElixirHome, newHome))
        host.apply()
        assertEquals("Apply gives the name the line gave", nameFor(newElixirHome, newHome), staged.p.name)
    }

    /** R, on F, picked onto E on its page: the line names R as well as P. */
    private fun theLineNamesAnSdkPickedOntoItOnItsPage(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val host = open(staged)
        host.pick(staged.r, staged.e)
        SdkFixtures.waitUntil("R's Name follows the pick") { host.nameShown(staged.r) == "${nameFor(elixirHome, erlangA)} (2)" }

        host.moveErlang(newHome)

        awaitLine(host, nameFor(elixirHome, newHome), "${nameFor(elixirHome, newHome)} (2)")
        host.apply()
        assertEquals("Apply gives the name the line gave", "${nameFor(elixirHome, newHome)} (2)", staged.r.name)
    }

    /**
     * R, on F, picked onto E on its page, then E moved to F's home: the line names R's saved name and that name with " (2)",
     * in name order, and Apply gives P and R those names as [names] gives them from R's saved name.
     */
    private fun theLineNamesRPickedOntoEMovedToFsHome(open: (ErlangMoveTable) -> Host, names: (String) -> Pair<String, String>) {
        val staged = stage()
        val (p, r) = names(staged.oldR)
        val host = open(staged)
        host.pick(staged.r, staged.e)
        SdkFixtures.waitUntil("R's Name follows the pick") { host.nameShown(staged.r) == "${nameFor(elixirHome, erlangA)} (2)" }

        host.moveErlang(erlangB)

        awaitLine(host, staged.oldR, "${staged.oldR} (2)")
        host.apply()
        assertEquals("Apply gives P the name the line gave", p, staged.p.name)
        assertEquals("Apply gives R the name the line gave", r, staged.r.name)
    }

    private fun theLineClearsAtTheSavedHome(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val host = open(staged)
        host.moveErlang(newHome)
        awaitLine(host, nameFor(elixirHome, newHome))

        host.moveErlang(erlangA)

        SdkFixtures.waitUntil("the line clears at the saved home") { host.line() == null }
    }

    /** E's home moved on from one home to another whose version is still unread: the line names nothing until it is read. */
    private fun theLineNamesNothingWhileAnotherHomeIsRead(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val unreadHome = install("28", "28.3.1")
        val host = open(staged)
        host.moveErlang(newHome)
        awaitLine(host, nameFor(elixirHome, newHome))
        SdkVersionsStore.getInstance().forgetInstallation(unreadHome)
        val release = SdkFixtures.holdReadOf(unreadHome, testRootDisposable)

        host.moveErlang(unreadHome)

        SdkFixtures.waitUntil("the line names nothing while the home is read") { host.line() == null }
        release()
        SdkFixtures.waitUntil("the home is read") { SdkVersionsStore.getInstance().otpVersion(unreadHome) != null }
        awaitLine(host, nameFor(elixirHome, unreadHome))
    }

    /** P's Name typed on its page while E's page shows the line: shown again, E's page no longer names P. */
    private fun theLineFollowsANameTypedOnAnotherPage(open: (ErlangMoveTable) -> Host) =
        assertTheLineLeavesOutPAfter(open) { host, staged -> host.typeName(staged.p, "mine") }

    /** P picked onto F on its page while E's page shows the line: shown again, E's page no longer names P. */
    private fun theLineDropsAnSdkRePairedOnItsPage(open: (ErlangMoveTable) -> Host) =
        assertTheLineLeavesOutPAfter(open) { host, staged -> host.pick(staged.p, staged.f) }

    /** E's page, opened by [open], showing its move's line, then [edit]: shown again, the line no longer names P. */
    private fun assertTheLineLeavesOutPAfter(open: (ErlangMoveTable) -> Host, edit: (Host, ErlangMoveTable) -> Unit) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val host = open(staged)
        host.moveErlang(newHome)
        awaitLine(host, nameFor(elixirHome, newHome))

        edit(host, staged)
        host.showErlangAgain()

        SdkFixtures.waitUntil("the line leaves P out") { host.line() == null }
    }

    /**
     * F's Name typed, not applied, as the plugin's name for P on E's new home: E's page names P as Apply then does, beside
     * the name F's row shows.
     */
    private fun theLineTakesNoNameAnotherRowShows(open: (ErlangMoveTable) -> Host) {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val host = open(staged)
        val pNew = nameFor(elixirHome, newHome)
        host.typeName(staged.f, pNew)
        host.showErlangAgain()

        host.moveErlang(newHome)

        awaitLine(host, "$pNew (2)")
        host.apply()
        SdkFixtures.waitUntil("Apply names P as the line did") { staged.p.name == "$pNew (2)" }
    }

    /**
     * E renamed on its page, and a new Erlang SDK added at E's home under E's old name, while E's page shows the line: shown
     * again, E's page no longer names P, which stays paired with the new one.
     */
    fun testTheLineLeavesOutAnSdkANewErlangTakesOverOnProjectStructure() =
        assertTheLineLeavesOutPAfter(::onProjectStructure) { host, staged ->
            host.typeName(staged.e, "E renamed")
            projectStructureModel!!.addSdk(SdkFixtures.erlangSdk(staged.e.name, erlangA))
        }

    /**
     * In the SDK dialog, whose model is its own, P's Name typed on its page, which the dialog doesn't show: E's page names
     * only P2, under the name P had, as its Apply would.
     */
    fun testInTheSdkDialogTheLineFollowsANameTypedOnAnotherPage() {
        ApplicationManager.getApplication().replaceService(SdkPageInDialog::class.java, ProjectStructureSdkPage(), testRootDisposable)
        val staged = stage(withP2 = true)
        val newHome = install("26", "26.2.5")
        val model = SdkDialogModel(project, null)
        val dialog = ProjectStructureSdkPage.SdkDialog(staged.e, JPanel(), model)
        closing += { Disposer.dispose(dialog.disposable) }
        settle()
        fun nodeOf(sdk: Sdk) = node(model.tree!!, model.projectSdks.getValue(sdk))!!
        val erlangPage = nodeOf(staged.e).configurable!!.createOptionsPanel()!!
        showBesideTabs(erlangPage)
        nodeOf(staged.p).configurable!!.displayName = "mine"

        homeField(erlangPage).text = newHome

        awaitLine({ lineOn(erlangPage) }, nameFor(elixirHome, newHome))
    }

    /** The homes E's page's line reads stay held while the page is open, and are released when it is disposed. */
    fun testTheLineHoldsTheHomesItReadsUntilThePageIsDisposed() {
        val staged = stage()
        val newHome = install("26", "26.2.5")
        val model = ProjectSdksModel().apply { reset(project) }
        closing += model::disposeUIResources
        ProjectStructureFake.install(project, testRootDisposable)
        val editor = SdkFixtures.openEditor(project, model, model.projectSdks.getValue(staged.e))
        val page = editor.createComponent()!!
        showBesideTabs(page)

        homeField(page).text = newHome

        awaitLine({ lineOn(page) }, nameFor(elixirHome, newHome))
        val homes = arrayOf(elixirHome, newHome)
        SdkFixtures.awaitWatched("the line's homes are held while its page is open", *homes)
        assertFalse("E's saved home, which no name reads, is not held", SdkFixtures.isWatched(erlangA))
        editor.disposeUIResources()
        SdkFixtures.awaitUnwatched("the line's homes are released with its page", *homes)
    }

    private fun awaitLine(host: Host, vararg names: String) = awaitLine(host::line, *names)

    private fun awaitLine(line: () -> String?, vararg names: String) {
        val expected = "Apply also renames ${names.size} Elixir SDK${if (names.size == 1) "" else "s"} named for this Erlang: " +
            names.joinToString(", ")
        SdkFixtures.waitUntil("the line is '$expected'") { line() == expected }
    }

    /** [ErlangMoveTable.stage]'s table, with P2 when [withP2]. */
    private fun stage(withP2: Boolean = false): ErlangMoveTable = ErlangMoveTable.stage(elixirHome, erlangA, erlangB, withP2)

    /** E's page and the Elixir SDKs' pages, one dialog's or Settings'. */
    private interface Host {
        /** E's home field set to [home], as a browse sets it. */
        fun moveErlang(home: String)

        /** The line E's page shows, if any. */
        fun line(): String?

        /** E's page shown again, as when the user comes back to it from another page. */
        fun showErlangAgain()

        fun nameShown(sdk: Sdk): String

        /** [name] typed into [sdk]'s Name field. */
        fun typeName(sdk: Sdk, name: String)

        /** [home] set in [sdk]'s home field, as a browse sets it. */
        fun typeHome(sdk: Sdk, home: String)

        /** [erlang] picked in [sdk]'s Erlang SDK field. */
        fun pick(sdk: Sdk, erlang: Sdk)

        fun apply()
    }

    /** Project Structure over a model reset from the table, with an `SdkEditor` for each copy in its tree, E's showing. */
    private fun onProjectStructure(staged: ErlangMoveTable): Host {
        val fake = ProjectStructureFake.install(project, testRootDisposable)
        val parent = Disposer.newDisposable("Project Structure")
        closing += { Disposer.dispose(parent) }
        val projectStructure = fake.openEditors(project, parent)
        projectStructureModel = projectStructure.model
        fun copy(sdk: Sdk) = projectStructure.copyOf(sdk)
        showBesideTabs(projectStructure.pageOf(staged.e))

        return object : Host {
            override fun moveErlang(home: String) {
                homeField(projectStructure.pageOf(staged.e)).text = home
            }

            override fun line(): String? = lineOn(projectStructure.pageOf(staged.e))

            override fun showErlangAgain() = showBesideTabs(projectStructure.pageOf(staged.e))

            override fun nameShown(sdk: Sdk): String = fake.nameOf(copy(sdk))

            override fun typeName(sdk: Sdk, name: String) = fake.type(copy(sdk), name)

            override fun typeHome(sdk: Sdk, home: String) {
                showBesideTabs(projectStructure.pageOf(sdk))
                homeField(projectStructure.pageOf(sdk)).text = home
            }

            override fun pick(sdk: Sdk, erlang: Sdk) =
                pickInField(erlangSdkField(projectStructure.pageOf(sdk)), copy(erlang))

            override fun apply() = projectStructure.apply()
        }
    }

    /** Settings on a small IDE: the Erlang SDKs page at E, showing, and the Elixir SDKs page. */
    private fun onSettings(staged: ErlangMoveTable): Host {
        val host: Disposable = Disposer.newDisposable("small IDE")
        closing += { Disposer.dispose(host) }
        SdkFixtures.asSmallIde(host)
        SdksService.getInstance()!!.resetForTests()
        val pages = mutableListOf<SdksPage>()
        closing += { pages.toList().forEach(SdksPage::cancel) }
        val erlangPage = SdksPage(ErlangSdksConfigurable(), pages)
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        fun page(): JComponent = erlangPage.select(staged.e).createComponent()
        showBesideTabs(page())

        return object : Host {
            override fun moveErlang(home: String) = erlangPage.typeHome(SdksPage.copy(staged.e), home)

            override fun line(): String? = lineOn(page())

            override fun showErlangAgain() = showBesideTabs(page())

            override fun nameShown(sdk: Sdk): String = elixirPage.nameShown(SdksPage.copy(sdk))

            override fun typeName(sdk: Sdk, name: String) =
                (if (sdk.sdkType is ElixirSdkType) elixirPage else erlangPage).rename(sdk, name)

            override fun typeHome(sdk: Sdk, home: String) {
                elixirPage.view(SdksPage.copy(sdk))
                elixirPage.typeHome(SdksPage.copy(sdk), home)
            }

            override fun pick(sdk: Sdk, erlang: Sdk) {
                elixirPage.view(SdksPage.copy(sdk))
                elixirPage.pickErlang(sdk, erlang)
            }

            override fun apply() {
                erlangPage.apply()
                settle()
                if (elixirPage.isModified) elixirPage.apply()
                settle()
            }
        }
    }

    private companion object {
        /** The Apply line [page] shows, if any. */
        fun lineOn(page: JComponent): String? =
            UIUtil.findComponentsOfType(page, JLabel::class.java)
                .firstOrNull { it.isVisible && it.text.orEmpty().startsWith("Apply also renames") }?.text
    }
}
