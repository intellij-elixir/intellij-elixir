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

    fun testConfigureFromToolManagerListsAndSelectsTheSdk() {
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
        val page = Project(project)
        Disposer.register(testRootDisposable) { page.disposeUIResources() }
        val component = page.createComponent()
        val combo = UIUtil.findComponentsOfType(component, ComboBox::class.java).single()

        UIUtil.findComponentsOfType(component, JButton::class.java)
            .single { it.text == "Configure from ${mise.name}" }
            .doClick()

        val configured = checkNotNull(facet?.sdk) { "the module was given no SDK" }
        val listed = (0 until combo.itemCount).map(combo::getItemAt).singleOrNull { it?.name == configured.name }
        assertNotNull("the combo lists the new SDK", listed)
        assertSame("the combo selects it", listed, combo.selectedItem)
    }
}
