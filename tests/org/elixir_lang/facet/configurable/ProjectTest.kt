package org.elixir_lang.facet.configurable

import com.intellij.facet.FacetManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.ui.UIUtil
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.facet.sdk.ComboBox
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import javax.swing.JButton

/** The small IDEs' Settings > Elixir page, applied with its one module's SDK combo set to a pick. */
class ProjectTest : SmallIdeFacetHeavyTestCase() {
    private fun applyPick(pick: Sdk?) {
        val page = Project(project)
        Disposer.register(testRootDisposable) { page.disposeUIResources() }
        val combo = UIUtil.findComponentsOfType(page.createComponent(), ComboBox::class.java).single()

        combo.selectedItem = pick?.let { SdksService.getInstance()!!.getModel().findSdk(it.name) }
        page.apply()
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
        val combo: ComboBox
        val button: JButton

        init {
            val mise = offeringMise()
            Disposer.register(testRootDisposable) { page.disposeUIResources() }
            val component = page.createComponent()
            combo = UIUtil.findComponentsOfType(component, ComboBox::class.java).single()
            button = UIUtil.findComponentsOfType(component, JButton::class.java).single { it.text == "Configure from ${mise.name}" }
        }

        fun waitForTheJob() = SdkFixtures.waitUntil("the button is enabled again") { button.isEnabled }
    }

    private fun offeringMise(): FakeToolManager {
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
        val combo = offered.combo
        val button = offered.button
        combo.selectedItem = (0 until combo.itemCount).map(combo::getItemAt).single { it?.name == other.name }
        button.doClick()

        assertNull("back on the SDK the module has, none", combo.selectedItem)
        assertFalse("disabled while it configures", button.isEnabled)
        assertFalse("no SDK can be picked while it configures", combo.isEnabled)
        offered.waitForTheJob()
        assertTrue("an SDK can be picked again", combo.isEnabled)

        val configured = checkNotNull(facet?.sdk) { "the module was given no SDK" }
        val listed = (0 until combo.itemCount).map(combo::getItemAt).singleOrNull { it?.name == configured.name }
        assertNotNull("the combo lists the new SDK", listed)
        assertSame("the combo selects it", listed, combo.selectedItem)
    }

    fun testApplyWhileTheModuleIsConfiguredLeavesItsSdkToThat() {
        FacetModelFixtures.facet(module).configuration.sdkName = "Facet removed"
        val offered = OfferedPage()

        offered.button.doClick()
        offered.page.apply()
        offered.waitForTheJob()

        assertNotNull("the module was given its pins' SDK", facet?.sdk)
    }
}
