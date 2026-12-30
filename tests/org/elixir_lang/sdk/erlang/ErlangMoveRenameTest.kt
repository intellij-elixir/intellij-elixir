package org.elixir_lang.sdk.erlang

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.ui.SdkEditor
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.sdks.SdksPage
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.asStored
import org.elixir_lang.sdk.SdkFixtures.inADialog
import org.elixir_lang.sdk.SdkFixtures.settle
import org.elixir_lang.sdk.SdkFixtures.showBesideTabs
import org.elixir_lang.sdk.SdkFixtures.storedErlangHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.erlang.ErlangMoveTable.Companion.WORK
import org.elixir_lang.sdk.erlang.ErlangMoveTable.Companion.nameFor
import org.elixir_lang.sdk.erlang_dependent.ProjectStructureFake
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.erlangSdkField
import org.elixir_lang.sdk.erlang_dependent.homeField
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.erlang_dependent.pickInField
import org.elixir_lang.sdk.erlang_dependent.suppressCheckBox
import java.util.concurrent.TimeUnit
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable
import org.elixir_lang.facet.sdks.erlang.Configurable as ErlangSdksConfigurable
import org.intellij.erlang.sdk.ErlangSdkType as IntellijErlangSdkType

/**
 * An Erlang SDK's home moved to another version, then applied: the Elixir SDKs paired with it that the plugin names are
 * renamed for the new Erlang, in the table and in each open model's copy and editor; a name the user gave, and an Elixir SDK
 * paired with another Erlang SDK, are not. In Project Structure, with an `SdkEditor` open on each copy as
 * `JdkListConfigurable.loadTree` builds them, and on Settings, whose Erlang and Elixir SDKs are pages of their own.
 */
class ErlangMoveRenameTest : PlatformTestCase() {
    private val dialog = Disposer.newDisposable("Project Structure")
    private lateinit var projectStructure: SdkFixtures.ProjectStructureEditors
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var intellijErlang: IntellijErlangSdkType
    private val pages = mutableListOf<SdksPage>()

    private lateinit var elixirHome: String
    private lateinit var erlangA: String
    private lateinit var erlangB: String

    private val store: SdkVersionsStore get() = SdkVersionsStore.getInstance()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        intellijErlang = IntellijErlangSdkType()
        SdkType.EP_NAME.point.registerExtension(intellijErlang, testRootDisposable)
        SdksService.getInstance()!!.resetForTests()
        elixirHome = asStored(elixirInstall("1.18.4", "27"))
        erlangA = asStored(install("27", "27.3.4"))
        erlangB = asStored(install("27", "27.3.5"))
    }

    override fun tearDown() = runAll(
        { pages.toList().forEach(SdksPage::cancel) },
        { Disposer.dispose(dialog) },
        { table.restore() },
        { SdksService.getInstance()!!.resetForTests() },
        { super.tearDown() },
    )

    /** (a): the plugin's type. P and P2 renamed in the table and the model's copy; U and R not. */
    fun testAMoveRenamesThePluginsElixirSdks() = assertAMoveRenames(stage())

    /** (b): as (a), with E of intellij-erlang's type. */
    fun testAMoveOfIntellijErlangsTypeRenamesThePluginsElixirSdks() = assertAMoveRenames(stage(intellijErlang))

    fun testAMoveOfIntellijErlangsTypeTellsOnceAfterTheDialogClosesNamingEachElixirSdkRenamed() {
        val staged = stage(intellijErlang)
        val newHome = asStored(install("26", "26.2.5"))
        val pNew = pluginsName(newHome)
        val (eName, oldP, oldP2) = Triple(staged.e.name, staged.p.name, staged.p2!!.name)
        val renamed = renamedNotices()

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, pNew)
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

            assertEquals("nothing while the dialog is open", emptyList<String>(), renamed())
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEquals(
            listOf("Erlang SDK '$eName' moved to 26.2.5, so '$oldP' is now '$pNew' and '$oldP2' is now '$pNew (2)'."),
            renamed(),
        )
    }

    fun testAMoveOfThePluginsOwnTypeTellsNothing() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val renamed = renamedNotices()

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, pluginsName(newHome))
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEquals(emptyList<String>(), renamed())
    }

    fun testAMoveRenameReachesTheRecord() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, newName)

            assertEquals("a project still on P's old name finds it", newName, SdkRenames.getInstance().follow(staged.oldP))
        }
    }

    /** (c): a second Apply of the model alone keeps P's new name: its copy holds it. */
    fun testASecondApplyOfTheModelKeepsTheNewName() = assertASecondApplyKeepsTheNewName { projectStructure.applyTheModel() }

    /** (c): a second Apply, after a Name typed on U's page, keeps P's new name: P's editor holds it too. */
    fun testASecondApplyKeepsTheNewName() = assertASecondApplyKeepsTheNewName { applyAgainAfterTyping(it.u) }

    /**
     * (c)'s roots: after a Name typed on P's and U's pages, the second Apply, as Project Structure's applies the editors that
     * read modified and then the model, leaves the code paths of P and U on E's new home, in the table and in the copy.
     */
    fun testASecondApplyKeepsTheNewRoots() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            moveAndApply(staged.e, newHome)
            for ((label, sdk) in listOf("P" to staged.p, "U" to staged.u)) {
                assertTrue("precondition: $label's code paths followed the move", rootsUnder(copyOf(sdk), newHome) > 0)
            }
            editorOf(staged.p).setNewSdkName(MINE)

            applyAgainAfterTyping(staged.u)

            for ((label, sdk) in listOf("P" to staged.p, "U" to staged.u)) {
                for ((which, held) in listOf("table" to sdk, "copy" to copyOf(sdk))) {
                    assertEquals("$label's $which roots under Erlang A after the second Apply", 0, rootsUnder(held, erlangA))
                    assertTrue("$label's $which roots under the new home after the second Apply", rootsUnder(held, newHome) > 0)
                }
            }
        }
    }

    /**
     * (c)'s roots with a second SDK dialog open over Project Structure's model, as a facet's SDK dialog is: its editors are
     * its own, in its own tree. After the move, a Name typed on P's page in that dialog and its OK leave P's code paths on
     * E's new home, in the table and in the copy.
     */
    fun testADialogOverProjectStructuresModelKeepsTheNewRoots() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val facetDialog = SdkFixtures.ProjectStructureEditors(
            projectStructure.model,
            SdkFixtures.openEditors(project, projectStructure.model, dialog),
        )
        // The dialog shows P's page beside its own list, as `MasterDetailsComponent` does.
        Splitter().apply {
            firstComponent = SdkFixtures.editorTree(facetDialog.editors)
            secondComponent = facetDialog.pageOf(staged.p)
        }

        inADialog {
            moveAndApply(staged.e, newHome)
            assertTrue("precondition: P's code paths followed the move", rootsUnder(copyOf(staged.p), newHome) > 0)

            facetDialog.editorOf(staged.p).setNewSdkName(MINE)
            facetDialog.apply()

            for ((which, held) in listOf("table" to staged.p, "copy" to copyOf(staged.p))) {
                assertEquals("P's $which roots under Erlang A after the dialog's OK", 0, rootsUnder(held, erlangA))
                assertTrue("P's $which roots under the new home after the dialog's OK", rootsUnder(held, newHome) > 0)
            }
        }
    }

    /** (d), guard: E renamed with its home unchanged renames no Elixir SDK. */
    fun testARenameWithTheHomeUnchangedRenamesNothing() {
        val staged = stage()
        val before = staged.elixirs.map(Sdk::getName)

        inADialog {
            editorOf(staged.e).setNewSdkName(E_RENAMED)
            projectStructure.apply()

            assertEquals(E_RENAMED, staged.e.name)
            assertEquals(before, staged.elixirs.map(Sdk::getName))
        }
    }

    /** (e): P2 gets P's new name with ` (2)`. */
    fun testTwoOnOnePairStayDistinct() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, pluginsName(newHome))

            assertEquals("P2", "${pluginsName(newHome)} (2)", staged.p2!!.name)
        }
    }

    /**
     * R picked onto E on its page, whose editor applies after E's in the same Apply, so R stores E at its new home: R is
     * renamed with P and P2.
     */
    fun testAnSdkPickedOntoTheMovedErlangIsRenamedWhenItsPageAppliesAfterTheMove() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            pickInField(comboOf(staged.r), copyOf(staged.e))
            SdkFixtures.moveHome(copyOf(staged.e), newHome)
            editorOf(staged.r).apply()
            projectStructure.applyTheModel()

            assertEquals("R is paired at the new home", newHome, storedErlangHome(staged.r))
            awaitRename(staged.r, "${pluginsName(newHome)} (3)")
        }
    }

    /** As the row above, with E also renamed in that Apply: R stores E under its new name, and is renamed with P and P2. */
    fun testAnSdkPickedOntoTheRenamedMovedErlangIsRenamedWhenItsPageAppliesAfterTheMove() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            pickInField(comboOf(staged.r), copyOf(staged.e))
            SdkFixtures.commit(copyOf(staged.e)) { name = E_RENAMED }
            SdkFixtures.moveHome(copyOf(staged.e), newHome)
            editorOf(staged.r).apply()
            projectStructure.applyTheModel()

            assertEquals("R is paired with E as it is now", E_RENAMED to newHome, storedErlangName(staged.r) to storedErlangHome(staged.r))
            awaitRename(staged.r, "${pluginsName(newHome)} (3)")
        }
    }

    /**
     * In one Apply, E renamed and moved, and a new Erlang SDK added at E's old home under E's old name: P and P2 stay paired
     * with the new one, so they keep their names.
     */
    fun testAMoveLeavesTheSdksANewErlangTakesOverUnderTheOldNameAndHome() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val oldP2 = staged.p2!!.name

        inADialog {
            SdkFixtures.commit(copyOf(staged.e)) { name = E_RENAMED }
            projectStructure.model.addSdk(SdkFixtures.erlangSdk(staged.e.name, erlangA))
            moveAndApply(staged.e, newHome)

            assertEquals("precondition: E is renamed and moved", E_RENAMED to newHome, staged.e.name to staged.e.homePath)
            assertEquals("P stays at the old home", erlangA, storedErlangHome(staged.p))
            assertEquals("P", staged.oldP, staged.p.name)
            assertEquals("P2", oldP2, staged.p2.name)
        }
    }

    /**
     * P stores E's name with a home E no longer has: E renamed and moved in one Apply re-pairs P by the old name, and P takes
     * the name for E's new home.
     */
    fun testARenamedMoveRenamesAnSdkStoringAStaleHome() {
        val stale = asStored(install("27", "27.3.6"))
        val staged = stage { SdkFixtures.commit(it.p, SdkFixtures.storedPairing(it.p, it.e.name, stale).apply { setNamedByPlugin(true) }) }
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            assertEquals("precondition: P stores a stale home", stale, storedErlangHome(staged.p))
            SdkFixtures.commit(copyOf(staged.e)) { name = E_RENAMED }
            moveAndApply(staged.e, newHome)

            assertEquals("P is re-paired at the new home", newHome, storedErlangHome(staged.p))
            awaitRename(staged.p, pluginsName(newHome))
        }
    }

    /** P's Name typed on its open page while the rename waits for the new home's version: P keeps the typed Name. */
    fun testANameTypedWhileTheRenameWaitsIsKept() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        // P's typed Name leaves P out, so P2 takes the name without ` (2)`.
        val newName = pluginsName(newHome)

        inADialog {
            store.forgetInstallation(newHome)
            val release = SdkFixtures.holdReadOf(newHome, testRootDisposable)
            moveAndApply(staged.e, newHome)
            assertEquals("precondition: the rename waits", staged.oldP, staged.p.name)

            editorOf(staged.p).setNewSdkName(MINE)
            release()

            awaitRename(staged.p2!!, newName)
            assertEquals("P's editor", MINE, editorOf(staged.p).actualSdkName)
            assertEquals("P in the table", staged.oldP, staged.p.name)
        }
    }

    /**
     * P's suppress checkbox ticked on its open page while the rename waits for the new home's version: P is renamed, and its
     * page keeps the tick, still to apply.
     */
    fun testAnEditMadeWhileTheRenameWaitsIsKept() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)

        inADialog {
            store.forgetInstallation(newHome)
            val release = SdkFixtures.holdReadOf(newHome, testRootDisposable)
            moveAndApply(staged.e, newHome)
            assertEquals("precondition: the rename waits", staged.oldP, staged.p.name)

            val suppress = suppressOf(staged.p)
            suppress.isSelected = true
            release()

            awaitRename(staged.p, newName)
            assertEquals("P's editor", newName, editorOf(staged.p).actualSdkName)
            assertTrue("P's page keeps the tick", suppress.isSelected)
            assertTrue("P's page still has the tick to apply", editorOf(staged.p).isModified)
        }
    }

    /**
     * P's home typed on its open page while the rename waits for E's new home, and still unread when that is read, then
     * applied: P is saved under its name for its new home on E's new home.
     */
    fun testAHomeTypedWhileTheRenameWaitsIsNamedForItsVersion() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newElixirHome = asStored(SdkFixtures.elixirHome("1.19.5"))

        inADialog {
            store.forgetInstallation(newHome)
            val releaseErlang = SdkFixtures.holdReadOf(newHome, testRootDisposable)
            val releaseElixir = SdkFixtures.holdReadOf(newElixirHome, testRootDisposable)
            moveAndApply(staged.e, newHome)
            val page = projectStructure.pageOf(staged.p)
            showBesideTabs(page)
            homeField(page).text = newElixirHome
            settle()
            releaseErlang()
            SdkFixtures.waitUntil("E's new home is read") { store.otpVersion(newHome) != null }
            settle()
            assertNull("precondition: P's new home is still unread", store.elixirVersions(newElixirHome))

            // The Apply reads the home off the EDT and waits for it.
            AppExecutorUtil.getAppScheduledExecutorService().schedule(releaseElixir, 500, TimeUnit.MILLISECONDS)
            projectStructure.apply()

            assertEquals("P", nameFor(newElixirHome, newHome), staged.p.name)
        }
    }

    /**
     * R picked onto E and applied after E's move, then picked back onto F on its open page while the rename waits for the new
     * home's version: R's page keeps the name F gives it.
     */
    fun testAPickMovedOffWhileTheRenameWaitsIsKept() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)

        inADialog {
            store.forgetInstallation(newHome)
            val release = SdkFixtures.holdReadOf(newHome, testRootDisposable)
            val rCombo = comboOf(staged.r)
            pickInField(rCombo, copyOf(staged.e))
            SdkFixtures.moveHome(copyOf(staged.e), newHome)
            editorOf(staged.r).apply()
            projectStructure.applyTheModel()
            assertEquals("precondition: the rename waits", staged.oldP, staged.p.name)

            pickInField(rCombo, copyOf(staged.f))
            SdkFixtures.waitUntil("R's Name follows the pick back") { editorOf(staged.r).actualSdkName == staged.oldR }
            release()

            awaitRename(staged.p, newName)
            assertEquals("R's page", staged.oldR, editorOf(staged.r).actualSdkName)
        }
    }

    /** (f), guard: P's Name typed to `mine`, then applied with E's move: P is `mine`. */
    fun testATypedNameIsKept() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            editorOf(staged.p).setNewSdkName(MINE)
            moveAndApply(staged.e, newHome)

            assertEquals(MINE, staged.p.name)
            assertEquals("P's copy", MINE, copyOf(staged.p).name)
        }
    }

    /** Guard: an Elixir SDK on E without the plugin's marker keeps its name, even one the plugin's naming gave it. */
    fun testAnUnmarkedSdkIsNotRenamed() {
        val staged = stage(markP = false)
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            moveAndApply(staged.e, newHome)

            assertEquals(staged.oldP, staged.p.name)
            assertEquals("P's copy", staged.oldP, copyOf(staged.p).name)
        }
    }

    /** (g): E's new home is unread when the pass runs, so P is renamed once it is read. */
    fun testAMoveToAnUnreadHome() {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)

        inADialog {
            store.forgetInstallation(newHome)
            moveAndApply(staged.e, newHome)

            awaitRename(staged.p, newName)
            assertEquals("P's copy", newName, copyOf(staged.p).name)
        }
    }

    /**
     * P's home uninstalled, so no read can find its version, when E's move is applied: the rename waits for it once, then
     * renames P2 for the new Erlang and P under the name for a home whose version is unread.
     */
    fun testAMoveWithAHomeThatNeverReadsStillRenames() {
        val gone = "$elixirHome-uninstalled"
        val staged = stage { SdkFixtures.commit(it.p) { homePath = gone } }
        val newHome = asStored(install("26", "26.2.5"))

        inADialog {
            moveAndApply(staged.e, newHome)

            awaitRename(staged.p2!!, pluginsName(newHome))
            assertEquals("P", nameFor(gone, newHome), staged.p.name)
        }
    }

    /**
     * (g), outside any dialog: P is renamed once the home is read, and nothing holds the home after. The store forgets a
     * home nothing holds, so the name is read before.
     */
    fun testADeferredRenameReleasesItsHomesOnceItHasRun() {
        PairingRepairs.getInstance().resetForTests()
        PairingRepairs.getInstance().ensureStarted()
        val staged = stageTable()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)
        store.forgetInstallation(newHome)

        SdkFixtures.moveHome(staged.e, newHome)

        awaitRename(staged.p, newName)
        SdkFixtures.awaitUnwatched("the rename's homes are released once it has run", newHome)
    }

    /**
     * On Settings, P's home typed on the Elixir SDKs page and followed there, then E's move applied on the Erlang page
     * before the Elixir SDKs page applies: P takes the name for its new home on E's new home, as on Project Structure.
     */
    fun testOnSettingsAFollowedHomeEditFollowsTheMove() {
        val staged = stageOnSettings()
        val newHome = asStored(install("26", "26.2.5"))
        val newElixirHome = asStored(elixirInstall("1.19.5", "28"))
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        val pCopy = SdksPage.copy(staged.p)
        elixirPage.view(pCopy)
        elixirPage.typeHome(pCopy, newElixirHome)
        SdkFixtures.waitUntil("P's Name follows its home") { elixirPage.nameShown(pCopy) == nameFor(newElixirHome, erlangA) }

        moveOnTheErlangPage(staged.e, newHome)
        elixirPage.apply()

        assertEquals(nameFor(newElixirHome, newHome), staged.p.name)
        assertMarked(staged.p)
    }

    /**
     * On Settings, P's home typed on the Elixir SDKs page, then its saved one again, then E's move applied on the Erlang
     * page: nothing of P's waits on its page, so P itself is renamed, which Cancel keeps.
     */
    fun testOnSettingsAHomeTypedAndTypedBackLeavesTheSdkToTheMove() {
        val staged = stageOnSettings()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        val pCopy = SdksPage.copy(staged.p)
        elixirPage.view(pCopy)
        for (home in listOf(asStored(elixirInstall("1.19.5", "28")), elixirHome)) {
            elixirPage.typeHome(pCopy, home)
            SdkFixtures.waitUntil("P's Name follows $home") { elixirPage.nameShown(pCopy) == nameFor(home, erlangA) }
        }

        moveOnTheErlangPage(staged.e, newHome)
        // P2 waits on no page: once it is renamed, so is P.
        awaitRename(staged.p2!!, "$newName (2)")
        elixirPage.cancel()

        assertEquals(newName, staged.p.name)
    }

    /**
     * On Settings, R picked onto E on the Elixir SDKs page and followed there, then E's move applied on the Erlang page
     * before the Elixir SDKs page applies: R takes the name for E's new home.
     */
    fun testOnSettingsAPickOntoTheMovedErlangFollowsTheMove() {
        val staged = stageOnSettings()
        val newHome = asStored(install("26", "26.2.5"))
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        val rCopy = SdksPage.copy(staged.r)
        elixirPage.view(rCopy)
        elixirPage.pickErlang(staged.r, staged.e)
        SdkFixtures.waitUntil("R's Name follows the pick") { elixirPage.nameShown(rCopy) == "${pluginsName(erlangA)} (3)" }

        moveOnTheErlangPage(staged.e, newHome)
        elixirPage.apply()

        assertEquals(staged.e.name, storedErlangName(staged.r))
        assertEquals("${pluginsName(newHome)} (3)", staged.r.name)
        assertMarked(staged.r)
    }

    /**
     * Guard: on Settings, P's Name typed and P2 picked onto F on the Elixir SDKs page, then E's move applied on the Erlang
     * page before the Elixir SDKs page applies: P keeps the typed Name, and P2 the name its pick gave it.
     */
    fun testOnSettingsAPendingEditOnTheSdksPageWins() {
        val staged = stageOnSettings()
        val newHome = asStored(install("26", "26.2.5"))
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        val pCopy = SdksPage.copy(staged.p)
        val p2 = staged.p2!!
        val p2Copy = SdksPage.copy(p2)
        elixirPage.rename(pCopy, MINE)
        elixirPage.view(p2Copy)
        elixirPage.pickErlang(p2, staged.f)
        SdkFixtures.waitUntil("P2's Name follows the pick") { elixirPage.nameShown(p2Copy) == "${pluginsName(erlangB)} (2)" }

        moveOnTheErlangPage(staged.e, newHome)
        elixirPage.apply()

        assertEquals(MINE, staged.p.name)
        assertEquals(staged.f.name, storedErlangName(p2))
        assertEquals("${pluginsName(erlangB)} (2)", p2.name)
    }

    /**
     * On Settings, R's Name typed on the Elixir SDKs page, then E moved to F's home on the Erlang page, which applies first:
     * P and P2 are renamed for F's home past the name R still holds in the table, R's own name for it.
     */
    fun testOnSettingsARenameTakesNoNameAnotherSdkHolds() {
        val staged = stageOnSettings()
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        elixirPage.rename(SdksPage.copy(staged.r), MINE)

        moveOnTheErlangPage(staged.e, erlangB)

        assertEquals("R in the table", staged.oldR, staged.r.name)
        assertEquals("P", "${staged.oldR} (2)", staged.p.name)
        assertEquals("P2", "${staged.oldR} (3)", staged.p2!!.name)
    }

    /**
     * On Settings, R picked onto E on the Elixir SDKs page and followed there, then E moved to F's home on the Erlang page,
     * which applies first: R holds its saved name in the table until the Elixir SDKs page applies, so P and P2 are renamed
     * for F's home past it, and R's row takes it.
     */
    fun testOnSettingsARenameTakesNoNameAnSdkRenamedOnItsPageStillHolds() {
        val staged = stageOnSettings()
        val elixirPage = SdksPage(ElixirSdksConfigurable(), pages)
        val rCopy = SdksPage.copy(staged.r)
        elixirPage.view(rCopy)
        elixirPage.pickErlang(staged.r, staged.e)
        SdkFixtures.waitUntil("R's Name follows the pick") { elixirPage.nameShown(rCopy) == "${pluginsName(erlangA)} (3)" }

        moveOnTheErlangPage(staged.e, erlangB)

        assertEquals("R in the table", staged.oldR, staged.r.name)
        assertEquals("P", "${staged.oldR} (2)", staged.p.name)
        assertEquals("P2", "${staged.oldR} (3)", staged.p2!!.name)
        assertEquals("R's row", staged.oldR, elixirPage.nameShown(rCopy))
    }

    /** [erlang]'s home typed to [newHome] on Settings' Erlang SDKs page, which is then applied. */
    private fun moveOnTheErlangPage(erlang: Sdk, newHome: String) {
        val erlangPage = SdksPage(ErlangSdksConfigurable(), pages)
        erlangPage.typeHome(SdksPage.copy(erlang), newHome)
        erlangPage.apply()
        settle()
    }

    private fun assertMarked(sdk: Sdk) =
        assertTrue("the plugin still names ${sdk.name}", (sdk.sdkAdditionalData as SdkAdditionalData).isNamedByPlugin())

    private fun rootsUnder(sdk: Sdk, home: String): Int = SdkFixtures.codePathsUnder(sdk, home).size

    private fun copyOf(sdk: Sdk): Sdk = projectStructure.copyOf(sdk)

    private fun editorOf(sdk: Sdk): SdkEditor = projectStructure.editorOf(sdk)

    /** The Erlang SDK field on [sdk]'s page. */
    private fun comboOf(sdk: Sdk): ComboBox<*> = erlangSdkField(projectStructure.pageOf(sdk))

    /** The suppress checkbox on [sdk]'s page. */
    private fun suppressOf(sdk: Sdk): JBCheckBox = suppressCheckBox(projectStructure.pageOf(sdk))

    /** [staged]'s E moved to a new home and applied: the plugin's names follow, the user's and F's pairing stay. */
    private fun assertAMoveRenames(staged: ErlangMoveTable) {
        val newHome = asStored(install("26", "26.2.5"))
        val pNew = pluginsName(newHome)

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, pNew)

            assertEquals("E is at the new home", newHome, staged.e.homePath)
            assertEquals("P's copy in the model", pNew, copyOf(staged.p).name)
            assertEquals("P's editor", pNew, editorOf(staged.p).actualSdkName)
            assertEquals("P2 in the table", "$pNew (2)", staged.p2!!.name)
            assertEquals("U keeps the user's name", WORK, staged.u.name)
            assertEquals("R, paired with F, keeps its name", staged.oldR, staged.r.name)
            assertEquals("P is paired at the new home", newHome, storedErlangHome(staged.p))
            assertMarked(staged.p)
        }
    }

    /**
     * The text of each "Elixir SDK renamed" notice published with no project from now on, as they stand when called, an
     * information notice with no links.
     */
    private fun renamedNotices(): () -> List<String> {
        val notified = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it }
        return {
            synchronized(notified) { notified.filter { it.groupId == "Elixir SDK renamed" } }.map { notice ->
                assertEquals(NotificationType.INFORMATION, notice.type)
                assertEquals("no links", emptyList<AnAction>(), notice.actions)
                StringUtil.unescapeXmlEntities(notice.content)
            }
        }
    }

    /** [erlang]'s copy moved to [newHome], as its editor's Apply writes a browse, then applied as Project Structure's Apply does. */
    private fun moveAndApply(erlang: Sdk, newHome: String) {
        SdkFixtures.moveHome(copyOf(erlang), newHome)
        projectStructure.apply()
    }

    /**
     * [sdk] renamed [name], which a row works out while the new home's version is known. The rename waits for a version read
     * when a page took the home up before the Apply and is still reading it.
     */
    private fun awaitRename(sdk: Sdk, name: String) =
        SdkFixtures.waitUntil("${sdk.name} is renamed $name") { sdk.name == name }

    /** [U_TYPED] typed on [u]'s page, then applied as Project Structure's Apply does. */
    private fun applyAgainAfterTyping(u: Sdk) {
        editorOf(u).setNewSdkName(U_TYPED)
        projectStructure.apply()
    }

    /** E's move applied, then [secondApply], each leaving P under the plugin's name for the new home. */
    private fun assertASecondApplyKeepsTheNewName(secondApply: (ErlangMoveTable) -> Unit) {
        val staged = stage()
        val newHome = asStored(install("26", "26.2.5"))
        val newName = pluginsName(newHome)

        inADialog {
            moveAndApply(staged.e, newHome)
            awaitRename(staged.p, newName)

            secondApply(staged)

            assertEquals("P after the second Apply", newName, staged.p.name)
        }
    }

    /** The plugin's name for an Elixir SDK at the staged home on the Erlang at [erlangHome]. */
    private fun pluginsName(erlangHome: String): String = nameFor(elixirHome, erlangHome)

    /** [ErlangMoveTable.stage]'s table with P2, E of [erlangType] and P marked when [markP], its renames forgotten. */
    private fun stageTable(erlangType: SdkType = ErlangSdkType.instance, markP: Boolean = true): ErlangMoveTable {
        val pName = pluginsName(erlangA)
        assertTrue("precondition: the plugin's name names the Erlang: '$pName'", "(Erlang 27.3.4)" in pName)
        val staged = ErlangMoveTable.stage(elixirHome, erlangA, erlangB, withP2 = true, erlangType, markP)
        SdkFixtures.clearRenames()
        return staged
    }

    /**
     * [stageTable], then [beforeReset] run on it, then Project Structure open over a model reset to hold it, an editor on each
     * copy in its tree.
     */
    private fun stage(
        erlangType: SdkType = ErlangSdkType.instance,
        markP: Boolean = true,
        beforeReset: (ErlangMoveTable) -> Unit = {},
    ): ErlangMoveTable {
        val fake = ProjectStructureFake.install(project, testRootDisposable)
        val staged = stageTable(erlangType, markP).also(beforeReset)
        projectStructure = fake.openEditors(project, dialog)
        // Opening the pages hands their holds over; a sweep still pending would forget a home a row seeds after this.
        SdkFixtures.watchSettles("the sweep the pages' holds asked for runs")
        return staged
    }

    /** [stageTable] on a small IDE, the SDK pages' model built afresh. */
    private fun stageOnSettings(): ErlangMoveTable {
        SdkFixtures.asSmallIde(testRootDisposable)
        return stageTable().also { SdksService.getInstance()!!.resetForTests() }
    }

    private companion object {
        const val MINE = "mine"
        const val U_TYPED = "work2"
        const val E_RENAMED = "E renamed"
    }
}
