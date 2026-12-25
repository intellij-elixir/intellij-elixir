package org.elixir_lang.facet.configurable

import com.intellij.facet.FacetManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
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
import org.elixir_lang.facet.shown
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.NONE
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.erlang_dependent.pickInField
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import java.awt.Component
import javax.swing.JButton
import javax.swing.JComponent

/** The small IDEs' Settings > Elixir page. */
class ProjectTest : SmallIdeFacetHeavyTestCase() {
    private fun applyPick(pick: Sdk?) {
        val page = Project(project)
        Disposer.register(testRootDisposable) { page.disposeUIResources() }
        val field = page.createComponent().sdkField()
        page.reset()

        field.pick(pick)
        page.apply()
    }

    /** Picks [sdk]'s copy, or the "None" row. */
    private fun SdkComboBox.pick(sdk: Sdk?) {
        if (sdk == null) selectedItem = model.listModel.findNoneSdkItem() else pickInField(this, SdksPage.copy(sdk))
    }

    private val facet: Facet? get() = FacetManager.getInstance(module).getFacetByType(Facet.ID)

    fun testAPickAddsTheFacetAndNamesIt() {
        val pick = models.register("pick")

        applyPick(pick)

        assertEquals("Elixir facet", facet?.name)
        assertEquals("pick", FacetModelFixtures.storedName(module))
    }

    fun testAPickNotYetInTheTableIsNamed() {
        val pick = ProjectJdkImpl("not yet applied", ElixirSdkType.instance)
        SdksService.getInstance()!!.getModel().addSdk(pick)

        applyPick(pick)

        assertEquals("not yet applied", FacetModelFixtures.storedName(module))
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
        val pick = models.register("pick")
        val page = ListedPage()

        page.pick(hub, pick)

        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own; Apply gives it hub's"), page.lines(hub))
        assertTrue("there is a change to apply", page.page.isModified)

        page.page.apply()

        assertEquals(listOf("pick", "pick", "pick"), modules.map(FacetModelFixtures::storedName))
        assertNull("no other module's", FacetModelFixtures.storedName(module))
        assertFalse("nothing more to apply", page.page.isModified)
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK"), page.lines(hub))
    }

    /** Settings applies every panel shown, and the user may have come to set another project's SDK. */
    fun testAnUnchangedSplitUmbrellaIsLeftAsItIs() {
        val hubs = paired("Hub").first
        val modules = splitUmbrella(hubs)
        val hub = modules.first()
        val pick = models.register("pick")
        val page = ListedPage()

        SdkFixtures.waitUntil("the status line says hub's SDK runs") {
            page.select(hub).filterIsInstance<JBLabel>().any { "Erlang: <b>" in it.text.orEmpty() }
        }

        page.pick(module, pick)
        page.page.apply()

        assertEquals("pick", FacetModelFixtures.storedName(module))
        assertEquals(listOf(hubs.name, "own", hubs.name), modules.map(FacetModelFixtures::storedName))
        assertFalse("nothing to apply", page.page.isModified)
        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
    }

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
        val pick = models.register("pick")
        val page = ListedPage()

        assertEquals(listOf("umbrella: alpha, beta use hub's SDK", "alpha uses own"), page.lines(hub))
        assertFalse("nothing to apply", page.page.isModified)

        page.pick(module, pick)
        page.page.apply()

        assertEquals("pick", FacetModelFixtures.storedName(module))
        assertEquals(listOf(null, "own", null), modules.map(FacetModelFixtures::storedName))
    }

    fun testAnUnchangedUmbrellaNamingADeletedSdkKeepsTheName() {
        val modules = umbrella()
        modules.forEach { FacetModelFixtures.nameFacet(it, "deleted") }
        val pick = models.register("pick")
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
