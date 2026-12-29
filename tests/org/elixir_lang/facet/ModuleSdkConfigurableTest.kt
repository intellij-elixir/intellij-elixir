package org.elixir_lang.facet

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import org.elixir_lang.Facet
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.NONE
import org.elixir_lang.sdk.choice.PROJECT_SDK
import org.elixir_lang.sdk.choice.anotherMachine
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.sdk.choice.isAdd
import org.elixir_lang.sdk.choice.openPopup
import org.elixir_lang.sdk.choice.shown
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.restoreOnDisk
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ModuleSdkStatus
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.elixir.summaryHtml
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.sdk.erlang_dependent.pickInField
import org.elixir_lang.sdk.erlang_dependent.shownInField
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.WslCompatService
import java.awt.Component
import java.awt.Container
import javax.swing.JLabel

/**
 * Tests the Settings -> Elixir per-module SDK panel ([org.elixir_lang.facet.Configurable]): the SDK
 * chooser is populated, the status line under it renders the shared [ModuleSdkStatus] text, and
 * applying a selection writes the module's Facet SDK.
 */
class ModuleSdkConfigurableTest : PlatformTestCase() {

    override fun setUp() {
        super.setUp()
        FacetModelFixtures().onSmallIde(project, testRootDisposable)
        SdksService.getInstance()!!.resetForTests()
        ensureElixirFacet()
    }

    override fun tearDown() {
        runAll(
            {
                WriteAction.run<Throwable> {
                    FacetManager.getInstance(module).getFacetByType(Facet.ID)?.let { it.sdk = null }
                }
            },
            { SdksService.getInstance()!!.resetForTests() },
            { SdkVersionsStore.getInstance().clearForTests() },
            { super.tearDown() },
        )
    }

    private fun ensureElixirFacet() {
        val facetManager = FacetManager.getInstance(module)
        if (facetManager.getFacetByType(Facet.ID) == null) {
            FacetUtil.addFacet(module, FacetType.findInstance(Type::class.java))
        }
    }

    private fun model() = SdksService.getInstance()!!.getModel()

    private fun registerElixirSdk(name: String): Sdk {
        val sdk = SdkFixtures.register(ProjectJdkImpl(name, ElixirSdkType.instance), testRootDisposable)
        SdksService.getInstance()!!.resetForTests()
        return sdk
    }

    private fun setFacetSdk(sdk: Sdk?) {
        WriteAction.run<Throwable> {
            FacetManager.getInstance(module).getFacetByType(Facet.ID)!!.sdk = sdk
        }
    }

    /**
     * Concrete per-module configurable mirroring [org.elixir_lang.facet.configurable.Project], for a project on [machine],
     * closed with the test as Settings closes its pages.
     */
    @Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
    private fun moduleConfigurable(machine: EelDescriptor = project.getEelDescriptor()): Configurable = object : Configurable(module, machine) {
        override fun applySdk(sdk: Sdk?) = setFacetSdk(sdk)
    }.also { Disposer.register(testRootDisposable) { it.disposeUIResources() } }

    private fun descendants(root: Component): List<Component> {
        val out = mutableListOf<Component>()
        fun visit(c: Component) {
            out.add(c)
            if (c is Container) c.components.forEach(::visit)
        }
        visit(root)
        return out
    }

    fun testTheFieldListsNoneAndTheElixirSdksOnly() {
        val erlang = SdkFixtures.register(ProjectJdkImpl("Elixir Module Test Not Elixir", ErlangSdkType.instance), testRootDisposable)
        projectSdkUntil(project, registerElixirSdk("Elixir Module Test Projects"), testRootDisposable)

        val rows = moduleConfigurable().createComponent().sdkField().rows

        assertEquals("None first", NONE, rows.first())
        assertContainsElements(rows, "Elixir Module Test Projects")
        assertDoesntContain(rows, erlang.name, PROJECT_SDK)
    }

    fun testTheFieldsPopupOffersAnElixirSdkFromDiskAndADetectedInstall() {
        val home = SdkFixtures.elixirHome("1.18.4")
        SdkFixtures.detectsElixir(home, testRootDisposable)

        val items = moduleConfigurable().createComponent().sdkField().openPopup()

        assertTrue("one add action, Elixir's", items.filterIsInstance<SdkListItem.ActionItem>().single().isAdd())
        assertEquals(home, items.filterIsInstance<SdkListItem.SuggestedItem>().single().homePath)
    }

    fun testAModuleWithNoSdkShowsNoneAndIsUnmodified() {
        val configurable = moduleConfigurable()

        val field = configurable.createComponent().sdkField()

        assertEquals(NONE, field.shown)
        assertFalse(configurable.isModified)
    }

    fun testAFacetNamingADeletedSdkShowsThatNameAsInvalidAndIsUnmodified() {
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Deleted")
        val configurable = moduleConfigurable()

        val field = configurable.createComponent().sdkField()

        assertEquals("invalid Elixir Module Test Deleted", field.shown)
        assertFalse(configurable.isModified)
    }

    fun testAFacetNamingAnSdkByItsOldNameShowsThatSdkAndIsUnmodified() {
        registerElixirSdk("Elixir Module Test New Name")
        SdkRenames.getInstance().record("Elixir Module Test Old Name", "Elixir Module Test New Name")
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Old Name")
        val configurable = moduleConfigurable()

        val field = configurable.createComponent().sdkField()

        assertEquals("Elixir Module Test New Name", field.shown)
        assertFalse(configurable.isModified)
    }

    fun testAnSdkRenamedToADeletedOnesNameAndNotAppliedLeavesThatNameInvalid() {
        val other = registerElixirSdk("Elixir Module Test Other")
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Deleted")
        SdkFixtures.commit(model().projectSdks[other]!!) { name = "Elixir Module Test Deleted" }

        val field = moduleConfigurable().createComponent().sdkField()

        assertEquals("invalid Elixir Module Test Deleted", field.shown)
    }

    fun testAnSdkRenamedOnItsPageAndNotAppliedIsWrittenUnderTheTablesName() {
        val sdk = registerElixirSdk("Elixir Module Test Renamed")
        val copy = model().projectSdks[sdk]!!
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        // As a refused Apply of the SDKs page leaves it.
        SdkFixtures.commit(copy) { name = "Elixir Module Test Unapplied" }

        pickInField(field, copy)
        configurable.apply()

        assertEquals(sdk.name, FacetModelFixtures.storedName(module))
        assertFalse("nothing more to apply", configurable.isModified)
    }

    fun testAPickedSdkRemovedOnItsPagePutsTheFieldBackOnTheModulesOwn() {
        val own = registerElixirSdk("Elixir Module Test Own")
        val picked = registerElixirSdk("Elixir Module Test Picked")
        setFacetSdk(own)
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        val copy = model().projectSdks[picked]!!
        pickInField(field, copy)
        assertTrue("precondition: a pick is a change", configurable.isModified)

        model().removeSdk(copy)

        assertEquals(own.name, field.shown)
        assertDoesntContain(field.rows, picked.name)
        assertFalse(configurable.isModified)
    }

    fun testTheModulesOwnSdkRemovedOnItsPageShowsAsInvalidAndIsUnmodified() {
        val own = registerElixirSdk("Elixir Module Test Own Removed")
        setFacetSdk(own)
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()

        model().removeSdk(model().projectSdks[own]!!)

        assertEquals("invalid ${own.name}", field.shown)
        assertFalse(configurable.isModified)
    }

    fun testAnSdkGivenElsewhereShowsInAnUneditedFieldAndTheOldOneIsThenAChange() {
        val old = registerElixirSdk("Elixir Module Test Old")
        val new = registerElixirSdk("Elixir Module Test New")
        setFacetSdk(old)
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()

        setFacetSdk(new)

        SdkFixtures.waitUntil("the field shows the SDK the module was given") { field.shown == new.name }
        assertFalse("nothing to apply", configurable.isModified)

        pickInField(field, model().projectSdks[old]!!)
        assertTrue("the old SDK is a change", configurable.isModified)
        configurable.apply()

        assertEquals(old.name, FacetModelFixtures.storedName(module))
    }

    fun testAnSdkGivenElsewhereLeavesAnEditedFieldItsPick() {
        val old = registerElixirSdk("Elixir Module Test Old")
        val new = registerElixirSdk("Elixir Module Test New")
        val picked = registerElixirSdk("Elixir Module Test Picked")
        setFacetSdk(old)
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        pickInField(field, model().projectSdks[picked]!!)

        setFacetSdk(new)
        SdkFixtures.settle()

        assertEquals(picked.name, field.shown)
        assertTrue("the pick is still to apply", configurable.isModified)
        pickInField(field, model().projectSdks[new]!!)
        assertFalse("the SDK the module was given is no change", configurable.isModified)

        pickInField(field, model().projectSdks[picked]!!)
        configurable.apply()

        assertEquals(picked.name, FacetModelFixtures.storedName(module))
    }

    /** The platform keeps an invalid row listed once it has shown one. */
    fun testTheInvalidRowOfAnEntryReplacedElsewherePicksNothing() {
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Deleted")
        val new = registerElixirSdk("Elixir Module Test New")
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        val invalid = field.selectedItem
        setFacetSdk(new)
        SdkFixtures.waitUntil("the field shows the SDK the module was given") { field.shown == new.name }

        field.selectedItem = invalid

        assertEquals(new.name, field.shown)
        assertFalse(configurable.isModified)
    }

    fun testTheInvalidRowOfAnEntryReplacedByApplyUndoesALaterPick() {
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Deleted")
        val applied = registerElixirSdk("Elixir Module Test Applied")
        val later = registerElixirSdk("Elixir Module Test Later")
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        val invalid = field.selectedItem
        pickInField(field, model().projectSdks[applied]!!)
        configurable.apply()
        pickInField(field, model().projectSdks[later]!!)

        field.selectedItem = invalid

        assertEquals(applied.name, field.shown)
        assertFalse("nothing to apply", configurable.isModified)
    }

    fun testTheInvalidRowOfAnSdkTheTableHasAgainPicksThatSdk() {
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Again")
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        val invalid = field.selectedItem
        SdkFixtures.register(ProjectJdkImpl("Elixir Module Test Again", ElixirSdkType.instance), testRootDisposable)
        SdkFixtures.waitUntil("the field shows the SDK the table has again") { field.shown == "Elixir Module Test Again" }

        field.selectedItem = invalid

        assertEquals("Elixir Module Test Again", field.shown)
        assertFalse("nothing to apply", configurable.isModified)
    }

    /** A pass can put a fresh copy in place of the one the field holds. */
    fun testAPickSurvivesItsCopyBeingReplaced() {
        val sdk = registerElixirSdk("Elixir Module Test Replaced")
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()
        pickInField(field, model().projectSdks[sdk]!!)
        val fresh = sdk.clone()

        model().projectSdks[sdk] = fresh
        model().addSdk(ProjectJdkImpl("Elixir Module Test Any Change", ElixirSdkType.instance))

        assertSame("the field has the fresh copy", fresh, shownInField(field))
        assertTrue("the pick is still to apply", configurable.isModified)
    }

    fun testStatusLabelRendersSharedText() {
        val sdk = registerElixirSdk("Elixir Module Test B")
        setFacetSdk(sdk)

        val configurable = moduleConfigurable()
        val component = configurable.createComponent()
        configurable.reset()   // selects the module's Facet SDK

        val expected = "<html>${ModuleSdkStatus.of(sdk).summaryHtml()}</html>"
        // Awaited, not read once: the status is classified off the EDT.
        SdkFixtures.waitUntil(
            "status line should render the shared status text; expected: $expected",
        ) {
            descendants(component).filterIsInstance<JLabel>().any { it.text == expected }
        }
    }

    fun testTheStatusLineUnderADeletedSdkSaysItDoesntExist() {
        FacetModelFixtures.nameFacet(module, "Elixir Module Test Deleted")
        val component = moduleConfigurable().createComponent()

        awaitStatus(
            component,
            "the status line names the deleted SDK",
            "<html>${module.name}'s Elixir SDK 'Elixir Module Test Deleted' doesn't exist.</html>",
        )

        component.sdkField().run { selectedItem = model.listModel.findNoneSdkItem() }

        awaitStatus(component, "the status line says none is picked", "<html>No Elixir SDK configured</html>")
    }

    fun testADisposedPanelsFieldStopsFollowingTheModel() {
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()

        model().addSdk(ProjectJdkImpl("Elixir Detach A", ElixirSdkType.instance))
        assertContainsElements(field.rows, "Elixir Detach A")

        configurable.disposeUIResources()

        // One listener left on the shared, app-lifetime model would accumulate per module per Settings open.
        model().addSdk(ProjectJdkImpl("Elixir Detach B", ElixirSdkType.instance))
        assertDoesntContain(field.rows, "Elixir Detach B")
    }

    fun testADisposedPanelsFieldStopsFollowingTheModulesFacet() {
        val new = registerElixirSdk("Elixir Module Test New")
        val configurable = moduleConfigurable()
        val field = configurable.createComponent().sdkField()

        configurable.disposeUIResources()
        setFacetSdk(new)
        SdkFixtures.settle()

        assertEquals(NONE, field.shown)
    }

    /**
     * Unless `disposeUIResources` drops `rootPanel`, `createComponent` returns the cached panel, whose status updates
     * launch on the cancelled scope and never land.
     */
    fun testAPanelRebuiltAfterDisposalStillUpdatesItsStatusLine() {
        val sdk = registerElixirSdk("Elixir Module Test Rebuilt")
        setFacetSdk(sdk)
        val configurable = moduleConfigurable()
        configurable.createComponent()
        configurable.disposeUIResources()

        val rebuilt = configurable.createComponent()
        configurable.reset()

        val expected = "<html>${ModuleSdkStatus.of(sdk).summaryHtml()}</html>"
        SdkFixtures.waitUntil(
            "a panel rebuilt after disposal must still render its status; expected: $expected",
        ) {
            descendants(rebuilt).filterIsInstance<JLabel>().any { it.text == expected }
        }
    }

    /** An Erlang SDK added on a sibling page and not yet applied is in the dialog's model only. */
    fun testAnSdkPairedWithAnErlangSdkNotYetAppliedReadsReady() {
        val erlangHome = SdkFixtures.erlangHome("27", "27.3.4")
        LocalFileSystem.getInstance().refreshAndFindFileByPath(erlangHome)
        val erlang = SdkFixtures.erlangSdk("Elixir Module Test Unapplied Erlang", erlangHome)
        val elixir = SdkFixtures.commitPairing(
            SdkFixtures.register(SdkFixtures.elixirSdk("Elixir Module Test Paired", SdkFixtures.elixirHome("1.18.4")), testRootDisposable),
            erlang.name,
            erlangHome,
        )
        SdksService.getInstance()!!.resetForTests()
        model().addSdk(erlang)
        setFacetSdk(elixir)

        val configurable = moduleConfigurable()
        val component = configurable.createComponent()
        configurable.reset()

        awaitStatus(
            component,
            "the status line reads the dialog's Erlang SDK",
            "<html>Elixir: <b>${elixir.name}</b><br>Erlang: <b>${erlang.name}</b></html>",
        )
    }

    fun testAStatusReadThatEndsAfterALaterOneLeavesTheLatersLine() {
        val erlangHome = SdkFixtures.erlangHome("27", "27.3.4")
        LocalFileSystem.getInstance().refreshAndFindFileByPath(erlangHome)
        val erlang = SdkFixtures.erlangSdk("Elixir Module Test Taken Back Erlang", erlangHome)
        val elixir = SdkFixtures.commitPairing(
            SdkFixtures.register(homedElixirSdk("Elixir Module Test Slow Read"), testRootDisposable),
            erlang.name,
            erlangHome,
        )
        SdksService.getInstance()!!.resetForTests()
        model().addSdk(erlang)
        setFacetSdk(elixir)
        // Building the watch on this home can need a write action, which would wait for the read held below.
        SdkFixtures.awaitWatched("precondition: the watch is built", elixir.homePath!!)
        val held = RecordedReads.Held(erlang.homePath!!, 1)
        Disposer.register(testRootDisposable, held::release)
        val slow = object : WslCompatService by MockWslCompatService() {
            override fun findFileByPath(path: String, refresh: Boolean): VirtualFile? {
                if (path == held.path && !ApplicationManager.getApplication().isDispatchThread) held.arrive()
                return super.findFileByPath(path, refresh)
            }
        }
        ApplicationManager.getApplication().replaceService(WslCompatService::class.java, slow, testRootDisposable)
        val component = moduleConfigurable().createComponent()
        SdkFixtures.waitUntil("the first status read is at the Erlang SDK's home") { held.isReached }

        // As taking back its add on the Erlang SDKs page does.
        model().removeSdk(model().findSdk(erlang.name)!!)
        val missing = statusOf(elixir)
        awaitStatus(component, "the status line shows the Erlang SDK missing", missing)
        held.release()
        dispatchForAWhile()

        awaitStatus(component, "the status line still shows it missing", missing)
    }

    fun testThePickedSdksHomeDeletedAndRestoredWhileThePageIsOpenRedrawsItsStatusLine() {
        val (elixir, _) = paired("Elixir Module Test Gone")
        val component = openOn(elixir)
        val ready = statusOf(elixir)
        awaitStatus(component, "precondition: the SDK works", ready)
        val home = elixir.homePath!!

        deleteOnDisk(home)

        val gone = statusOf(elixir)
        assertFalse("precondition: a deleted home changes the status", gone == ready)
        awaitStatus(component, "the status line shows the home gone", gone)

        restoreOnDisk(home) { SdkFixtures.writeElixirApp(it, "1.18.4") }

        awaitStatus(component, "the status line shows the home back", ready)
    }

    fun testThePickedSdksErlangHomeDeletedWhileThePageIsOpenRedrawsItsStatusLine() {
        val (elixir, erlang) = paired("Elixir Module Test Erlang Gone")
        val component = openOn(elixir)
        val ready = statusOf(elixir)
        awaitStatus(component, "precondition: the SDK works", ready)

        deleteOnDisk(erlang.homePath!!)

        val gone = statusOf(elixir)
        assertFalse("precondition: a deleted Erlang home changes the status", gone == ready)
        awaitStatus(component, "the status line shows the Erlang SDK missing", gone)
    }

    fun testTheStatusLineIsOfTheSdkInTheTableWhileItsEditIsRefused() {
        val (elixir, _) = paired("Elixir Module Test Refused Edit")
        SdksService.getInstance()!!.resetForTests()
        setFacetSdk(elixir)
        // As a refused Apply of the SDKs page leaves it.
        SdkFixtures.commit(model().projectSdks[elixir]!!) { homePath = SdkFixtures.fakeHome("refused") }

        val component = moduleConfigurable().createComponent()

        awaitStatus(component, "the status line is the table SDK's", statusOf(elixir))
    }

    /** A page showing the module's Facet SDK, set to [sdk]. */
    private fun openOn(sdk: Sdk): Component {
        SdksService.getInstance()!!.resetForTests()
        setFacetSdk(sdk)
        val configurable = moduleConfigurable()
        val component = configurable.createComponent()
        configurable.reset()
        return component
    }

    private fun statusOf(sdk: Sdk) = "<html>${ModuleSdkStatus.of(sdk).summaryHtml()}</html>"

    private fun awaitStatus(component: Component, message: String, expected: String) =
        SdkFixtures.waitUntil("$message; expected: $expected") {
            descendants(component).filterIsInstance<JLabel>().any { it.text == expected }
        }

    private fun homedElixirSdk(name: String): Sdk = SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4"))

    fun testThePageSaysWhyAnSdkOfAnotherMachineIsNotTakenUntilTheNextPick() {
        // With no home it is on no known machine, so every project lists it.
        val homeless = registerElixirSdk("Elixir Module Test Homeless")
        val machine = anotherMachine(testRootDisposable)
        val component = moduleConfigurable(machine).createComponent()
        val field = component.sdkField()
        val added = homedElixirSdk("Elixir <b>Module</b> Test Added").also(SdkFixtures::loadHome)
        val reason = SdkEnvironment.otherMachineReason(added, machine)
        val status = "<html>No Elixir SDK configured</html>"
        component.waitFor("the status") { it == status }

        model().doAdd(added) { field.reloadModel() }

        component.waitFor(reason) { it.trim() == reason }
        assertNull("the status line beside it", component.shown { it == status })
        assertFalse(added in model().projectSdks)

        pickInField(field, model().projectSdks[homeless]!!)

        assertNull("after a pick", component.shown { it.trim() == reason })
        component.waitFor("the pick's status") { it == statusOf(homeless) }
    }

    fun testListsAnSdkOnTheProjectsMachine() {
        val sdk = SdkFixtures.register(homedElixirSdk("Elixir Module Test Homed"), testRootDisposable)
        SdksService.getInstance()!!.resetForTests()

        assertContainsElements(moduleConfigurable().createComponent().sdkField().rows, sdk.name)
    }

    fun testListsAnSdkOnTheProjectsMachineThatTheModelGains() {
        val component = moduleConfigurable().createComponent()
        val sdk = homedElixirSdk("Elixir Module Test Gained")

        model().addSdk(sdk)

        assertContainsElements(component.sdkField().rows, sdk.name)
    }

    fun testListsAnSdkTheSharedModelHasNotTakenInYet() {
        model()
        val sdk = homedElixirSdk("Elixir Module Test Not Yet Held")
        // The table's listener takes it into the shared model only on a later EDT pass, so nothing here waits.
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(sdk, testRootDisposable) }

        try {
            assertContainsElements(moduleConfigurable().createComponent().sdkField().rows, sdk.name)
        } finally {
            SdkFixtures.waitForRegistrationFills()
        }
    }

    fun testApplyWritesFacetSdk() {
        registerElixirSdk("Elixir Module Test C")

        val configurable = moduleConfigurable()
        val component = configurable.createComponent()

        pickInField(component.sdkField(), model().findSdk("Elixir Module Test C")!!)
        configurable.apply()

        assertEquals("Elixir Module Test C", ElixirSdkLookup.facetSdk(module)?.name)
    }
}
