package org.elixir_lang.facet.configurable

import com.intellij.facet.FacetManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.util.ui.UIUtil
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.facet.sdkField
import org.elixir_lang.facet.sdks.SdksPage
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable
import org.elixir_lang.facet.sdks.settingsScripted
import org.elixir_lang.facet.shown
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.NONE
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.choice.isAdd
import org.elixir_lang.sdk.choice.openPopup
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.elixirPairedBy
import org.elixir_lang.sdk.condition.erlang
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.unpaired
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.pickInField
import org.elixir_lang.sdk.erlang_dependent.registeredErlang
import org.elixir_lang.sdk.erlang_dependent.tableSdksAt
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import java.awt.Component
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.SwingUtilities

/** The small IDEs' Settings > Elixir page. */
class ProjectTest : SmallIdeFacetHeavyTestCase() {
    private fun applyPick(pick: Sdk?) {
        val page = OnePage()
        page.field.pick(pick)
        page.page.apply()
    }

    /** Picks [sdk]'s copy, or the "None" row. */
    private fun SdkComboBox.pick(sdk: Sdk?) {
        if (sdk == null) selectedItem = model.listModel.findNoneSdkItem() else pickInField(this, SdksPage.copy(sdk))
    }

    private val facet: Facet? get() = FacetManager.getInstance(module).getFacetByType(Facet.ID)

    fun testAPickAddsTheFacetAndNamesIt() {
        val pick = working("pick")

        applyPick(pick)

        assertEquals("Elixir facet", facet?.name)
        assertEquals(pick.name, FacetModelFixtures.storedName(module))
    }

    fun testAnSdkAddedOnItsPageAndNotYetAppliedOpensNothingAndIsNamed() {
        val dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
        val page = OnePage()
        val erlang = erlang("its Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))
        val added = SdkFixtures.commitPairing(SdkFixtures.elixirSdk("not yet applied", SdkFixtures.elixirHome("1.18.4")), erlang)

        SdksService.getInstance()!!.getModel().addSdk(added)
        page.field.pick(added)
        SdkFixtures.settle()
        page.page.apply()

        assertEmpty("no page opens", dialog.opened)
        assertEquals("not yet applied", FacetModelFixtures.storedName(module))
    }

    /**
     * [pick], which can't run whatever [edit] writes to the shared model, is refused saying [why], and the module
     * keeps its SDK.
     */
    private fun assertRefused(pick: Sdk, why: String, edit: () -> Unit = {}) {
        FacetModelFixtures.assign(module, models.register("own"))
        edit()
        val page = OnePage()
        page.field.pick(pick)

        assertThrows(ConfigurationException::class.java, "SDK '${pick.name}' is invalid. $why") { page.page.apply() }

        assertEquals("own", FacetModelFixtures.storedName(module))
        assertTrue("the pick is still to apply", page.page.isModified)
    }

    fun testAPickWithNoErlangSdkIsRefused() = assertRefused(unpaired("pick"), "An Erlang SDK must be chosen.")

    fun testAPickNamingAnErlangSdkThatIsGoneIsRefused() =
        assertRefused(elixirPairedBy("pick") { SdkFixtures.commitPairing(it, "gone Erlang") }, "An Erlang SDK must be chosen.")

    fun testAPickWhoseErlangSdkHasNoFilesIsRefused() {
        val (pick, erlang) = paired("pick")
        deleteOnDisk(erlang.homePath!!)

        assertRefused(pick, "Its Erlang SDK '${erlang.name}' has no files.")
    }

    fun testAPickWhoseHomeIsGoneIsRefused() {
        val pick = working("pick")
        deleteOnDisk(pick.homePath!!)

        assertRefused(pick, "Its home doesn't exist.")
    }

    fun testAPickPairedElsewhereWhileThePageIsOpenIsTaken() {
        val page = OnePage()
        val pick = unpaired("pick")
        SdkFixtures.settle()
        page.field.pick(pick)
        SdkFixtures.commitPairing(pick, erlang("its Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4")))

        page.page.apply()

        assertEquals("pick", FacetModelFixtures.storedName(module))
    }

    fun testAPickWhoseErlangSdkIsDeletedWhileThePageIsOpenIsRefused() {
        val page = OnePage()
        val (pick, erlang) = paired("pick")
        SdkFixtures.settle()
        page.field.pick(pick)
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(erlang) }

        assertThrows(ConfigurationException::class.java, "An Erlang SDK must be chosen.") { page.page.apply() }

        assertNull(FacetModelFixtures.storedName(module))
    }

    /** The Elixir SDKs page after [edit], its Apply refused for another SDK: Settings goes on to apply its other pages. */
    private fun refusedSdksPage(edit: (SdksPage) -> Unit) {
        val other = unpaired("other")
        val sdks = SdksPage(ElixirSdksConfigurable(), mutableListOf())
        Disposer.register(testRootDisposable, sdks::cancel)
        edit(sdks)
        sdks.rename(other, "renamed")
        assertThrows(ConfigurationException::class.java, "An Erlang SDK must be chosen.") { sdks.apply() }
    }

    fun testAPickWhoseRepairWasRefusedIsRefused() {
        val pick = unpaired("pick")
        val erlang = erlang("its Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))

        assertRefused(pick, "An Erlang SDK must be chosen.") { refusedSdksPage { it.pickErlang(pick, erlang) } }
    }

    fun testAWorkingPickWithARefusedBrokenEditIsTaken() {
        val pick = working("pick")
        val gone = erlang("gone Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4"))
        deleteOnDisk(gone.homePath!!)
        refusedSdksPage { it.pickErlang(pick, gone) }

        applyPick(pick)

        assertEquals(pick.name, FacetModelFixtures.storedName(module))
    }

    fun testARefusedPickKeepsEveryOtherPickFromBeingWritten() {
        val web = elixirModule("web")
        val page = ListedPage()
        page.pick(module, working("pick"))
        page.pick(web, unpaired("broken"))

        assertThrows(ConfigurationException::class.java, "SDK 'broken' is invalid.") { page.page.apply() }

        assertEquals(listOf(null, null), listOf(module, web).map(FacetModelFixtures::storedName))
    }

    fun testAnEntryAlreadyOnABrokenSdkDoesntStopAnothersPick() {
        val web = elixirModule("web")
        FacetModelFixtures.assign(web, unpaired("broken"))
        val pick = working("pick")
        val page = ListedPage()
        page.select(web)

        page.pick(module, pick)
        page.page.apply()

        assertEquals(listOf(pick.name, "broken"), listOf(module, web).map(FacetModelFixtures::storedName))
    }

    /** An Elixir SDK that can run, "[name] Elixir". */
    private fun working(name: String): Sdk = paired(name).first

    /** The page of the one module. */
    private inner class OnePage {
        val page = Project(project)
        val field: SdkComboBox

        init {
            Disposer.register(testRootDisposable) { page.disposeUIResources() }
            field = page.createComponent().sdkField()
        }

        fun pickInPopup(matches: (SdkListItem) -> Boolean) {
            field.selectedItem = field.openPopup().single(matches)
        }
    }

    /** An Elixir install that a from-disk pick browses to and each popup detects; the SDKs made of it go after the test. */
    private fun installOnDisk(): String {
        SdkFixtures.asSmallIde(testRootDisposable)
        val table = SdkFixtures.TableSnapshot()
        Disposer.register(testRootDisposable) { table.restore() }
        val home = elixirInstall("1.18.4", "27")
        SdkFixtures.detectsElixir(home, testRootDisposable)
        ScriptedFileChooserFactory(Asked(), home).install(testRootDisposable)
        return home
    }

    private fun assertItsPagesOkGivesTheFieldTheSdk(pick: (SdkListItem) -> Boolean) {
        val home = installOnDisk()
        val erlang = registeredErlang("made's Erlang", "27.3.4")
        val shown = OnePage()
        val over = mutableListOf<Component?>()
        settingsScripted(mutableListOf(), testRootDisposable) { parent, page ->
            over += parent
            val copy = page.selected!!
            assertEquals("the field holds it meanwhile", copy.name, shown.field.shown)
            page.pickErlang(copy, SdksPage.copy(erlang))
            page.apply()
            page.cancel()
            true
        }

        shown.pickInPopup(pick)
        SdkFixtures.settle()

        assertTrue("one page, over the panel", SwingUtilities.isDescendingFrom(shown.field, over.single()))
        val saved = tableSdksAt(home).single()
        assertEquals(saved.name, shown.field.shown)
        assertNull("nothing is written before Apply", FacetModelFixtures.storedName(module))
        assertTrue("there is a change to apply", shown.page.isModified)

        shown.page.apply()

        assertEquals(saved.name, FacetModelFixtures.storedName(module))
    }

    fun testAnSdkAddedFromDiskIsSavedOnItsPageAndWrittenAtApply() = assertItsPagesOkGivesTheFieldTheSdk { it.isAdd() }

    fun testADetectedInstallIsSavedOnItsPageAndWrittenAtApply() = assertItsPagesOkGivesTheFieldTheSdk { it is SdkListItem.SuggestedItem }

    fun testAnSdkAddedUnderTheNameOfTheModulesDeletedOneAndRenamedOnItsPageIsGiven() {
        val home = installOnDisk()
        FacetModelFixtures.nameFacet(module, ElixirSdkType.instance.suggestSdkName(null, home))
        val erlang = registeredErlang("made's Erlang", "27.3.4")
        val shown = OnePage()
        settingsScripted(mutableListOf(), testRootDisposable) { _, page ->
            val copy = page.selected!!
            assertEquals("precondition: the new SDK has the deleted one's name", FacetModelFixtures.storedName(module), copy.name)
            page.pickErlang(copy, SdksPage.copy(erlang))
            page.rename(copy, "renamed")
            page.apply()
            page.cancel()
            true
        }

        shown.pickInPopup { it is SdkListItem.SuggestedItem }
        SdkFixtures.settle()

        assertEquals("renamed", shown.field.shown)

        shown.page.apply()

        assertEquals("renamed", FacetModelFixtures.storedName(module))
    }

    private fun assertItsPagesCancelPutsTheFieldBack(before: Sdk?, modified: Boolean, pick: (SdkListItem) -> Boolean) {
        installOnDisk()
        val shown = OnePage()
        if (modified) shown.field.pick(before)
        val fieldShowed = shown.field.shown
        val held = SdksService.getInstance()!!.getModel().projectSdks.toMap()
        val table = ProjectJdkTable.getInstance().allJdks.toList()
        var opened = 0
        settingsScripted(mutableListOf(), testRootDisposable) { _, page ->
            opened++
            page.cancel()
            false
        }

        shown.pickInPopup(pick)
        SdkFixtures.settle()

        assertEquals("one page opened", 1, opened)
        assertEquals(fieldShowed, shown.field.shown)
        assertEquals(modified, shown.page.isModified)
        assertEquals("the shared model", held, SdksService.getInstance()!!.getModel().projectSdks)
        assertEquals("the table", table, ProjectJdkTable.getInstance().allJdks.toList())
    }

    fun testAnSdkAddedFromDiskAndCancelledPutsBackTheModulesOwn() {
        FacetModelFixtures.assign(module, models.register("own"))

        assertItsPagesCancelPutsTheFieldBack(before = null, modified = false) { it.isAdd() }
    }

    fun testADetectedInstallCancelledPutsBackAnEarlierPick() {
        FacetModelFixtures.assign(module, models.register("own"))

        assertItsPagesCancelPutsTheFieldBack(models.register("picked"), modified = true) { it is SdkListItem.SuggestedItem }
    }

    /** What the page picked before its new SDK opens nothing: the SDK leaves with nobody's page to save it. */
    private fun assertNoPageOpensAndNoSdkIsLeft(beforeItOpens: (OnePage) -> Unit) {
        val home = installOnDisk()
        val dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
        val page = OnePage()

        page.pickInPopup { it is SdkListItem.SuggestedItem }
        assertTrue("precondition: the shared model has it", sharedSdksAt(home).isNotEmpty())
        beforeItOpens(page)
        SdkFixtures.settle()

        assertEmpty("no page opens", dialog.opened)
        assertEmpty("the shared model", sharedSdksAt(home))
    }

    /** The shared model's SDKs at [home]. */
    private fun sharedSdksAt(home: String): List<Sdk> =
        SdksService.getInstance()!!.getModel().sdks.filter { wslCompat.pathsEqualWslAware(home, it.homePath) }

    fun testAPickChangedBeforeItsPageOpensLeavesNoSdk() {
        val picked = models.register("picked")

        assertNoPageOpensAndNoSdkIsLeft {
            it.field.pick(picked)
            SdkFixtures.settle()
            assertEquals("picked", it.field.shown)
        }
    }

    fun testSettingsClosedBeforeThePageOpensLeavesNoSdk() = assertNoPageOpensAndNoSdkIsLeft { it.page.disposeUIResources() }

    /** The shared model takes a table SDK in only on a later pass, and Reset reads the module's entry before it. */
    fun testAnSdkTheModuleNamesThatTheTableGainsOpensNoPage() {
        val dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
        FacetModelFixtures.nameFacet(module, "gained")
        val page = OnePage()
        val table = SdkFixtures.TableSnapshot()
        Disposer.register(testRootDisposable) { table.restore() }

        val gained = ProjectJdkImpl("gained", ElixirSdkType.instance)
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(gained) }
        page.page.reset()

        SdkFixtures.waitUntil("the field shows the SDK the table gained") { page.field.shown == "gained" }
        SdkFixtures.settle()
        assertEmpty("no page opens", dialog.opened)
        assertFalse("nothing to apply", page.page.isModified)
    }

    fun testNoSdkClearsTheName() {
        FacetModelFixtures.assign(module, models.register("before"))

        applyPick(null)

        assertNotNull(facet)
        assertNull(FacetModelFixtures.storedName(module))
    }

    fun testNoSdkAddsNoFacet() {
        applyPick(null)

        assertNull(facet)
    }

    /** The page of the one module, whose pins mise offers. */
    private inner class OfferedPage {
        val page = Project(project)
        val field: SdkComboBox
        val button: JButton

        init {
            val mise = offeringMise()
            Disposer.register(testRootDisposable) { page.disposeUIResources() }
            val component = page.createComponent()
            field = component.sdkField()
            button = UIUtil.findComponentsOfType(component, JButton::class.java).single { it.text == "Configure from ${mise.name}" }
        }

        fun waitForTheJob() = SdkFixtures.waitUntil("the button is enabled again") { button.isEnabled }
    }

    private fun offeringMise(module: Module = this.module): FakeToolManager {
        val table = SdkFixtures.TableSnapshot()
        Disposer.register(testRootDisposable) { table.restore() }
        val mise = FakeToolManager().install(testRootDisposable)
        mise.pinsTheOffer()
        PsiTestUtil.addContentRoot(module, tempDir.createVirtualDir())
        FacetModelFixtures.facet(module)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        // The analyser hears every scan only once it exists; tests run no startup activity, which starts the service.
        val analyser = ToolManagerSdkAnalyser.getInstance(project)
        ToolManagerSdkCheckerService.getInstance(project)
        SdkFixtures.waitUntil("mise's offer") {
            analyser.latestAnalysisResult?.tmAssignments?.get(module.name)?.elixir?.installed == true
        }
        return mise
    }

    fun testConfigureFromToolManagerListsAndSelectsTheSdk() {
        val other = models.register("Facet other")
        val offered = OfferedPage()
        val field = offered.field
        val button = offered.button
        field.pick(other)
        button.doClick()

        assertEquals("back on the SDK the module has, none", NONE, field.shown)
        assertFalse("disabled while it configures", button.isEnabled)
        assertFalse("no SDK can be picked while it configures", field.isEnabled)
        offered.waitForTheJob()
        assertTrue("an SDK can be picked again", field.isEnabled)

        val configured = checkNotNull(facet?.sdk) { "the module was given no SDK" }
        assertEquals("the field lists the new SDK and shows it", configured.name, field.shown)
    }

    fun testApplyWhileTheModuleIsConfiguredLeavesItsSdkToThat() {
        FacetModelFixtures.facet(module).configuration.sdkName = "Facet removed"
        val offered = OfferedPage()

        offered.button.doClick()
        offered.page.apply()
        offered.waitForTheJob()

        assertNotNull("the module was given its pins' SDK", facet?.sdk)
    }

    /** The page of a project with more than one module, which lists them. */
    private inner class ListedPage {
        val page = Project(project)
        private val component: JComponent

        init {
            Disposer.register(testRootDisposable) { page.disposeUIResources() }
            // As Settings does, inside a read action.
            component = ReadAction.computeBlocking<JComponent, Throwable> { page.createComponent() }
        }

        @Suppress("UNCHECKED_CAST")
        private val list: JBList<Module> = UIUtil.findComponentOfType(component, JBList::class.java) as JBList<Module>

        val listed: List<String> get() = (0 until list.model.size).map { list.model.getElementAt(it).name }

        /** The panel shown once [module] is selected. */
        fun select(module: Module): List<JComponent> {
            list.setSelectedValue(module, false)
            return UIUtil.findComponentsOfType(component, JComponent::class.java)
                .filter { shown -> generateSequence<Component>(shown, Component::getParent).all(Component::isVisible) }
        }

        fun lines(module: Module): List<String> =
            select(module).filterIsInstance<JBLabel>().mapNotNull { it.text }.filter { it.startsWith("umbrella: ") || Regex("\\w+ uses .*").matches(it) }

        fun field(module: Module): SdkComboBox = select(module).filterIsInstance<SdkComboBox>().single()

        fun pick(module: Module, sdk: Sdk?) = field(module).pick(sdk)
    }

    /** The umbrella `hub` in [folder], with the apps `alpha` and `beta`; hub first. */
    private fun umbrella(folder: VirtualFile = tempDir.createVirtualDir()): List<Module> {
        val hub = elixirModule("hub")
        val apps = listOf(elixirModule("beta"), elixirModule("alpha"))
        stageUmbrella(folder, hub, apps)
        return listOf(hub) + apps.reversed()
    }

    fun testOnlyTopLevelMixProjectsAreListed() {
        umbrella()
        elixirModule("web")

        assertEquals(setOf("hub", "web", module.name), ListedPage().listed.toSet())
    }

    fun testANestedProjectThatIsNoAppIsListed() {
        val folder = tempDir.createVirtualDir()
        umbrella(folder)
        PsiTestUtil.addContentRoot(elixirModule("tool"), VfsTestUtil.createDir(folder, "tool").also { mixExs(it, "tool") })

        assertEquals(setOf("hub", "tool", module.name), ListedPage().listed.toSet())
    }

    fun testTheUmbrellasPanelNamesItsApps() {
        val (hub) = umbrella()
        val page = ListedPage()

        assertEquals(listOf("umbrella: alpha, beta use hub's SDK"), page.lines(hub))
        assertEquals("a project with no apps", emptyList<String>(), page.lines(module))
        assertFalse("nothing to apply", page.page.isModified)
    }

    fun testNoSdkClearsEachAppsName() {
        val modules = umbrella()
        val before = models.register("before")
        modules.forEach { FacetModelFixtures.assign(it, before) }
        val page = ListedPage()

        page.pick(modules[0], null)
        page.page.apply()

        assertEquals(listOf(null, null, null), modules.map(FacetModelFixtures::storedName))
    }

    /** The umbrella `hub` on [hubs], as `beta` is, and `alpha` split from it, on "own"; hub first. */
    private fun splitUmbrella(hubs: Sdk): List<Module> {
        val modules = umbrella()
        val (hub, alpha, beta) = modules
        FacetModelFixtures.assign(hub, hubs)
        FacetModelFixtures.assign(beta, hubs)
        FacetModelFixtures.assign(alpha, models.register("own"))
        return modules
    }

    fun testTheUmbrellasApplyWritesEachAppsFacet() {
        val modules = splitUmbrella(models.register("hub's"))
        val hub = modules.first()
        val pick = working("pick")
        val page = ListedPage()

        page.pick(hub, pick)

        SdkFixtures.waitUntil("Apply is said to give alpha hub's, which can run") {
            page.lines(hub) == listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own; Apply gives it hub's")
        }
        assertTrue("there is a change to apply", page.page.isModified)

        page.page.apply()

        assertEquals(List(3) { pick.name }, modules.map(FacetModelFixtures::storedName))
        assertNull("no other module's", FacetModelFixtures.storedName(module))
        assertFalse("nothing more to apply", page.page.isModified)
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK"), page.lines(hub))
    }

    /** Settings applies every panel shown, and the user may have come to set another project's SDK. */
    fun testAnUnchangedSplitUmbrellaIsLeftAsItIs() {
        val hubs = working("Hub")
        val modules = splitUmbrella(hubs)
        val hub = modules.first()
        val pick = working("pick")
        val page = ListedPage()

        SdkFixtures.waitUntil("the status line says hub's SDK runs") {
            page.select(hub).filterIsInstance<JBLabel>().any { "Erlang: <b>" in it.text.orEmpty() }
        }

        page.pick(module, pick)
        page.page.apply()

        assertEquals(pick.name, FacetModelFixtures.storedName(module))
        assertEquals(listOf(hubs.name, "own", hubs.name), modules.map(FacetModelFixtures::storedName))
        assertFalse("nothing to apply", page.page.isModified)
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
    }

    fun testAnUmbrellasBrokenPickIsRefusedAndSaidToGiveNothing() {
        val modules = splitUmbrella(models.register("hub's"))
        val hub = modules.first()
        val page = ListedPage()

        page.pick(hub, unpaired("broken"))

        SdkFixtures.waitUntil("the status line says it can't run") {
            page.select(hub).filterIsInstance<JBLabel>().any { "Missing Erlang SDK" in it.text.orEmpty() }
        }
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
        assertThrows(ConfigurationException::class.java, "SDK 'broken' is invalid. An Erlang SDK must be chosen.") { page.page.apply() }
        assertEquals(listOf("hub's", "own", "hub's"), modules.map(FacetModelFixtures::storedName))
    }

    /** `hub` and `beta` on an SDK and `alpha` split from them on none it could lose, as [alphas] leaves it. */
    private fun assertClearingTheUmbrellaClearsAlpha(alphas: (Module) -> Unit) {
        val modules = umbrella()
        val (hub, alpha, beta) = modules
        val hubs = models.register("hub's")
        listOf(hub, beta).forEach { FacetModelFixtures.assign(it, hubs) }
        alphas(alpha)
        val page = ListedPage()

        page.pick(hub, null)
        page.page.apply()

        assertEquals(listOf(null, null, null), modules.map(FacetModelFixtures::storedName))
    }

    fun testClearingAnUmbrellaWithAnAppOnNoSdkIsTaken() = assertClearingTheUmbrellaClearsAlpha {}

    fun testClearingAnUmbrellaWithAnAppNamingADeletedSdkClearsTheName() =
        assertClearingTheUmbrellaClearsAlpha { FacetModelFixtures.nameFacet(it, "deleted") }

    fun testAnAppGivenAnSdkElsewhereIsNamedUnderItsUmbrellasField() {
        val modules = umbrella()
        val (hub, alpha) = modules
        val hubs = models.register("hub's")
        val own = models.register("own")
        modules.forEach { FacetModelFixtures.assign(it, hubs) }
        val page = ListedPage()
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK"), page.lines(hub))

        FacetModelFixtures.assign(alpha, own)

        SdkFixtures.waitUntil("the lines name alpha") {
            page.lines(hub) == listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own")
        }
        assertFalse("nothing to apply", page.page.isModified)
    }

    /** Settings can be open in an editor tab, with the project behind it changing. */
    fun testAModuleRemovedWhileThePageIsOpenLeavesItsFieldAsItIs() {
        val web = elixirModule("web")
        FacetModelFixtures.assign(web, models.register("web's"))
        val page = ListedPage()
        val field = page.field(web)

        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(web) }
        SdksService.getInstance()!!.getModel().addSdk(ProjectJdkImpl("added", ElixirSdkType.instance))
        SdkFixtures.settle()

        assertEquals("web's", field.shown)
    }

    fun testAnUmbrellasRootRemovedWhileThePageIsOpenLeavesItsFieldAndLinesAsTheyAre() {
        val (hub) = splitUmbrella(models.register("hub's"))
        val page = ListedPage()
        val field = page.field(hub)
        val lines = page.lines(hub)

        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(hub) }
        SdksService.getInstance()!!.getModel().addSdk(ProjectJdkImpl("added", ElixirSdkType.instance))
        SdkFixtures.settle()

        assertEquals("hub's", field.shown)
        assertEquals(lines, page.lines(hub))
    }

    fun testAPickForAnUmbrellasRootSinceRemovedIsNotWritten() {
        val (hub, alpha, beta) = splitUmbrella(models.register("hub's"))
        val pick = paired("pick").first
        val page = ListedPage()
        val field = page.field(hub)

        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(hub) }
        field.pick(pick)
        page.page.apply()

        assertEquals(listOf("own", "hub's"), listOf(alpha, beta).map(FacetModelFixtures::storedName))
    }

    fun testAPickForAModuleSinceRemovedIsNotWritten() {
        val web = elixirModule("web")
        val page = ListedPage()
        page.pick(web, paired("pick").first)

        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(web) }
        page.page.apply()

        assertFalse("nothing to apply", page.page.isModified)
    }

    fun testAnAppRemovedWhileItsUmbrellasPageIsOpenLeavesTheUmbrellasLinesAndPicks() {
        val (hub, alpha, beta) = splitUmbrella(models.register("hub's"))
        val pick = paired("pick").first
        val page = ListedPage()
        page.select(hub)

        WriteAction.run<Throwable> { ModuleManager.getInstance(project).disposeModule(alpha) }
        SdksService.getInstance()!!.getModel().addSdk(ProjectJdkImpl("added", ElixirSdkType.instance))
        SdkFixtures.settle()

        assertEquals(listOf("umbrella: beta uses hub's SDK"), page.lines(hub))
        page.pick(hub, pick)
        page.page.apply()
        assertEquals(List(2) { pick.name }, listOf(hub, beta).map(FacetModelFixtures::storedName))
    }

    /** The field still shows the SDK removed, which nobody picked. */
    fun testAnUmbrellaWhoseSdkIsRemovedOnItsOwnPageIsLeftAsItIs() {
        val modules = splitUmbrella(models.register("hub's"))
        val hub = modules.first()
        val page = ListedPage()
        page.select(hub)

        SdksService.getInstance()!!.run { apply(removed = listOf(getModel().findSdk("hub's")!!)) }
        page.page.apply()

        assertEquals(listOf("hub's", "own", "hub's"), modules.map(FacetModelFixtures::storedName))
        assertFalse("nothing to apply", page.page.isModified)
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
    }

    /** An Elixir SDK and an Erlang SDK can share a name, and the field lists only the Elixir one. */
    fun testAnUnchangedUmbrellaWhoseSdkSharesItsNameWithAnErlangSdkIsLeftAsItIs() {
        val modules = umbrella()
        val shared = models.register("shared")
        modules.forEach { FacetModelFixtures.assign(it, shared) }
        val model = SdksService.getInstance()!!.getModel()
        // The model finds an SDK by name in its map's order, which a hash of 0 comes first in.
        val copy = model.projectSdks.remove(shared)
        model.addSdk(object : ProjectJdkImpl("shared", ErlangSdkType.instance) {
            override fun hashCode() = 0
        })
        model.projectSdks[shared] = copy
        assertSame("precondition: the name finds the Erlang SDK", ErlangSdkType.instance, model.findSdk("shared")!!.sdkType)
        val page = ListedPage()
        page.select(modules.first())

        assertFalse("nothing to apply", page.page.isModified)
        page.page.apply()
        assertEquals(listOf("shared", "shared", "shared"), modules.map(FacetModelFixtures::storedName))
    }

    /** Making the umbrella whole would take alpha's working SDK, and the user came to set another project's. */
    fun testAnUnchangedSplitUmbrellaWithNoSdkIsLeftAsItIs() {
        val modules = umbrella()
        val (hub, alpha) = modules
        FacetModelFixtures.assign(alpha, models.register("own"))
        val pick = working("pick")
        val page = ListedPage()

        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
        assertFalse("nothing to apply", page.page.isModified)

        page.pick(module, pick)
        page.page.apply()

        assertEquals(pick.name, FacetModelFixtures.storedName(module))
        assertEquals(listOf(null, "own", null), modules.map(FacetModelFixtures::storedName))
    }

    fun testAnUnchangedUmbrellaNamingADeletedSdkKeepsTheName() {
        val modules = umbrella()
        modules.forEach { FacetModelFixtures.nameFacet(it, "deleted") }
        val pick = working("pick")
        val page = ListedPage()
        page.select(modules[0])

        page.pick(module, pick)
        page.page.apply()

        assertEquals(listOf("deleted", "deleted", "deleted"), modules.map(FacetModelFixtures::storedName))
    }

    fun testChangingASplitUmbrellaToNoSdkIsRefused() {
        val modules = splitUmbrella(models.register("hub's"))
        val hub = modules.first()
        val page = ListedPage()

        page.pick(hub, null)

        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
        assertTrue("there is a change to refuse", page.page.isModified)
        assertThrows(ConfigurationException::class.java, "No Elixir SDK to give alpha.") { page.page.apply() }
        assertEquals(listOf("hub's", "own", "hub's"), modules.map(FacetModelFixtures::storedName))
    }

    fun testConfigureFromToolManagerGivesTheUmbrellasAppsTheSdk() {
        val modules = umbrella()
        offeringMise(modules.first())
        val page = ListedPage()

        page.select(modules.first()).filterIsInstance<JButton>().single { it.text.startsWith("Configure from") }.doClick()

        SdkFixtures.waitUntil("hub is configured") { FacetModelFixtures.storedName(modules.first()) != null }
        assertEquals("one SDK for hub and its apps", 1, modules.map(FacetModelFixtures::storedName).distinct().size)
    }
}
