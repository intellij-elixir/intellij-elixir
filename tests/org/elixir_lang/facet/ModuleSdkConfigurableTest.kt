package org.elixir_lang.facet

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.common.runAll
import org.elixir_lang.Facet
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.restoreOnDisk
import org.elixir_lang.sdk.elixir.ModuleSdkStatus
import org.elixir_lang.sdk.elixir.summaryHtml
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import java.awt.Component
import java.awt.Container
import javax.swing.JComboBox
import javax.swing.JLabel

/**
 * Tests the Settings -> Elixir per-module SDK panel ([org.elixir_lang.facet.Configurable]): the SDK
 * chooser is populated, the status line under it renders the shared [ModuleSdkStatus] text, and
 * applying a selection writes the module's Facet SDK.
 */
class ModuleSdkConfigurableTest : PlatformTestCase() {

    override fun setUp() {
        super.setUp()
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
     * Concrete per-module configurable mirroring [org.elixir_lang.facet.configurable.Project], closed with the test as
     * Settings closes its pages.
     */
    private fun moduleConfigurable(): Configurable = object : Configurable(module) {
        override fun initSdk(): Sdk? = Facet.sdk(module)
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

    fun testChooserIsPopulated() {
        registerElixirSdk("Elixir Module Test A")

        val component = moduleConfigurable().createComponent()

        val combo = descendants(component).filterIsInstance<JComboBox<*>>().single()
        val names = (0 until combo.itemCount).mapNotNull { (combo.getItemAt(it) as? Sdk)?.name }
        assertTrue("chooser should contain the registered SDK; got $names", "Elixir Module Test A" in names)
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

    fun testDisposeUIResourcesDetachesSdkChooser() {
        val configurable = moduleConfigurable()
        val component = configurable.createComponent()
        val combo = descendants(component).filterIsInstance<JComboBox<*>>().single()

        // Sanity: while the panel is live, the chooser tracks additions to the shared model.
        val before = combo.itemCount
        SdksService.getInstance()!!.getModel().addSdk(ProjectJdkImpl("Elixir Detach A", ElixirSdkType.instance))
        assertEquals(before + 1, combo.itemCount)

        configurable.disposeUIResources()

        // After disposal the chooser's Model must be detached from the shared, app-lifetime
        // ProjectSdksModel - otherwise one listener (pinning the combo) accumulates per module
        // per Settings open.
        SdksService.getInstance()!!.getModel().addSdk(ProjectJdkImpl("Elixir Detach B", ElixirSdkType.instance))
        assertEquals(
            "chooser must not receive updates after disposeUIResources",
            before + 1,
            combo.itemCount,
        )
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
        SdksService.getInstance()!!.getModel().addSdk(erlang)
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

    private fun listed(component: Component): List<String> {
        val combo = descendants(component).filterIsInstance<JComboBox<*>>().single()
        return (0 until combo.itemCount).mapNotNull { (combo.getItemAt(it) as? Sdk)?.name }
    }

    private fun homedElixirSdk(name: String): Sdk = SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4"))

    fun testListsAnSdkOnTheProjectsMachine() {
        val sdk = SdkFixtures.register(homedElixirSdk("Elixir Module Test Homed"), testRootDisposable)
        SdksService.getInstance()!!.resetForTests()

        val names = listed(moduleConfigurable().createComponent())

        assertContainsElements(names, sdk.name)
    }

    fun testListsAnSdkOnTheProjectsMachineThatTheModelGains() {
        val component = moduleConfigurable().createComponent()
        val sdk = homedElixirSdk("Elixir Module Test Gained")

        SdksService.getInstance()!!.getModel().addSdk(sdk)

        assertContainsElements(listed(component), sdk.name)
    }

    fun testListsAnSdkTheSharedModelHasNotTakenInYet() {
        SdksService.getInstance()!!.getModel()
        val sdk = homedElixirSdk("Elixir Module Test Not Yet Held")
        // The table's listener takes it into the shared model only on a later EDT pass, so nothing here waits.
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(sdk, testRootDisposable) }

        try {
            assertContainsElements(listed(moduleConfigurable().createComponent()), sdk.name)
        } finally {
            SdkFixtures.waitForRegistrationFills()
        }
    }

    fun testApplyWritesFacetSdk() {
        registerElixirSdk("Elixir Module Test C")

        val configurable = moduleConfigurable()
        val component = configurable.createComponent()

        val combo = descendants(component).filterIsInstance<JComboBox<*>>().single()
        combo.selectedItem = SdksService.getInstance()!!.getModel().findSdk("Elixir Module Test C")
        configurable.apply()

        assertEquals("Elixir Module Test C", Facet.sdk(module)?.name)
    }
}
