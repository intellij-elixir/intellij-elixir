package org.elixir_lang.status_bar_widget

import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.moduleEvent
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ModuleRootModificationUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.namingMissing
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.restoreOnDisk
import org.elixir_lang.sdk.condition.widgetScope
import org.elixir_lang.sdk.condition.widgetSetting
import org.elixir_lang.junit.notifiedOn
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.openapi.wm.impl.status.TextPanel
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.module.Module
import com.intellij.icons.AllIcons
import org.elixir_lang.sdk.SdkFixtures
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.annotations.RequiresEdt
import java.util.concurrent.Callable
import org.elixir_lang.Facet
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.Type
import org.elixir_lang.sdk.ProcessOutput
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** The widget factory's availability, the SDK lookup, and its popup. */
class ElixirSdkStatusWidgetTest : PlatformTestCase() {

    override fun setUp() {
        super.setUp()
        ensureElixirFacet()
    }

    override fun tearDown() {
        try {
            ProcessOutput.isSmallIdeOverride = null
            WriteAction.run<Throwable> {
                ProjectRootManager.getInstance(project).projectSdk = null
            }
        } finally {
            super.tearDown()
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun ensureElixirFacet() {
        val facetManager = FacetManager.getInstance(module)
        if (facetManager.getFacetByType(Facet.ID) == null) {
            FacetUtil.addFacet(module, FacetType.findInstance(Type::class.java))
        }
    }

    private fun removeElixirFacet() {
        val facetManager = FacetManager.getInstance(module)
        val facet = facetManager.getFacetByType(Facet.ID) ?: return
        ApplicationManager.getApplication().runWriteAction {
            val model = facetManager.createModifiableModel()
            model.removeFacet(facet)
            model.commit()
        }
    }

    private fun createAndRegisterElixirSdk(name: String): Sdk {
        val sdk = ProjectJdkImpl(name, ElixirSdkType.instance)
        // Removed with testRootDisposable, after the module stops naming it.
        WriteAction.run<Throwable> {
            ProjectJdkTable.getInstance().addJdk(sdk, testRootDisposable)
        }
        return sdk
    }

    private fun setModuleSdk(sdk: Sdk) {
        ModuleRootModificationUtil.setModuleSdk(module, sdk)
    }

    private fun setFacetSdk(sdk: Sdk) {
        val facetManager = FacetManager.getInstance(module)
        val facet = facetManager.getFacetByType(Facet.ID) ?: error("No Elixir Facet on module")
        ApplicationManager.getApplication().runWriteAction {
            facet.sdk = sdk
        }
    }

    fun testWidgetFactoryNotAvailableWhenNoElixirModules() {
        removeElixirFacet()

        val factory = ElixirSdkStatusWidgetFactory()
        assertFalse(
            "Widget should not be available when the project has no Elixir modules",
            factory.isAvailable(project)
        )
    }

    /** A small IDE has no module SDK settings, so a module SDK left by IntelliJ IDEA cannot be fixed there. */
    fun testASmallIdeReadsOnlyTheFacet() {
        ProcessOutput.isSmallIdeOverride = true
        setModuleSdk(createAndRegisterElixirSdk("Elixir set in IntelliJ IDEA"))

        assertNull(resolvedSdk())
    }

    fun testIntelliJIdeaFallsThroughToTheModuleSdk() {
        ProcessOutput.isSmallIdeOverride = false
        val moduleSdk = createAndRegisterElixirSdk("Elixir set in IntelliJ IDEA")
        setModuleSdk(moduleSdk)

        assertEquals(moduleSdk, resolvedSdk())
    }

    /** A small IDE's facet must not override what the user set in Project Structure. */
    fun testIntelliJIdeaReadsTheModuleSdkBeforeTheFacet() {
        ProcessOutput.isSmallIdeOverride = false
        setFacetSdk(createAndRegisterElixirSdk("Elixir set in RubyMine"))
        val moduleSdk = createAndRegisterElixirSdk("Elixir set in IntelliJ IDEA")
        setModuleSdk(moduleSdk)

        assertEquals(moduleSdk, resolvedSdk())
    }

    fun testIntelliJIdeaReadsTheProjectSdkBeforeTheFacet() {
        ProcessOutput.isSmallIdeOverride = false
        setFacetSdk(createAndRegisterElixirSdk("Elixir set in RubyMine"))
        val projectSdk = SdkFixtures.makeProjectSdk(project, createAndRegisterElixirSdk("Elixir set in IntelliJ IDEA"))
        ModuleRootModificationUtil.updateModel(module) { it.inheritSdk() }

        assertEquals("the module SDK is <Project SDK>", projectSdk, resolvedSdk())
    }

    fun testIntelliJIdeaDoesNotFallBackToTheFacetForABrokenModuleSdk() {
        ProcessOutput.isSmallIdeOverride = false
        setFacetSdk(createAndRegisterElixirSdk("Elixir set in RubyMine"))
        namingMissing(module, "Elixir set in IntelliJ IDEA")

        assertNull("the module SDK the user set is broken, which is reported", resolvedSdk())
    }

    fun testIntelliJIdeaDoesNotFallBackToTheFacetForAModuleWithNoSdk() {
        ProcessOutput.isSmallIdeOverride = false
        setFacetSdk(createAndRegisterElixirSdk("Elixir set in RubyMine"))
        ModuleRootModificationUtil.updateModel(module) { it.inheritSdk() }

        assertNull("<Project SDK> with no project SDK is no SDK", resolvedSdk())
    }

    /** IntelliJ IDEA has no settings for the facet, so one a small IDE left can never be changed there. */
    @RequiresEdt
    fun testIntelliJIdeaNeverReadsTheFacet() {
        ProcessOutput.isSmallIdeOverride = false
        setFacetSdk(createAndRegisterElixirSdk("Elixir set in RubyMine"))
        val javaSdk = SdkFixtures.jdk("Java Mock", testRootDisposable)
        setModuleSdk(javaSdk)

        assertNull(resolvedSdk())
    }

    private fun resolvedSdk(): Sdk? =
        ReadAction.nonBlocking(Callable { ElixirSdkLookup.resolve(module).sdk }).executeSynchronously()

    // -------------------------------------------------------------------------
    // Smoke tests (regression)
    // -------------------------------------------------------------------------

    fun testWidgetIdConstant() {
        assertEquals("ElixirSdkStatus", ElixirEditorBasedSdkWidget.ID)
    }

    fun testThePopupsFirstItemAsksTheChooser() {
        val recorded = RecordedChooser(testRootDisposable)
        val first = ElixirEditorBasedSdkWidget(project, widgetScope()).popupActions().getChildren(null).first()
        ActionUtil.performAction(first, moduleEvent(first, project, module))

        recorded.assertChooserAskedFor(module)
    }
}

/** IntelliJ IDEA, the widget on: it shows the SDK conditions' answer and posts nothing. */
class ElixirSdkStatusWidgetConditionsTest : HeavyTestCase() {
    override fun setUp() {
        super.setUp()
        widgetSetting(on = true)
    }

    fun testAModuleWhoseElixirHomeIsGoneShowsItsSdkWithAWarningAndWhyAsItsTooltip() {
        val hub = elixirModule("hub")
        val (gone, _) = paired("Gone")
        on(hub, gone)
        val posted = notifiedOn(project.messageBus, testRootDisposable) { it.groupId }
        val (widget, label) = widgetOn(hub)
        assertEquals("precondition: its SDK's name", gone.name, label.text)
        val working = label.icon
        val home = gone.homePath!!

        deleteOnDisk(home)

        rescanUntil(widget, "the widget shows why: ${label.toolTipText}") {
            label.toolTipText == "hub's Elixir SDK '${gone.name}': its home doesn't exist."
        }
        assertEquals(gone.name, label.text)
        assertSame(AllIcons.General.Warning, label.icon)

        restoreOnDisk(home) { SdkFixtures.writeElixirApp(it, "1.18.4") }

        rescanUntil(widget, "the widget's label is back: ${label.toolTipText}") { label.icon === working }
        assertEquals(gone.name, label.text)
        assertEquals(
            "the widget posted nothing",
            emptySet<String>(),
            synchronized(posted) { posted.toSet() } - "Elixir SDK not valid",
        )
    }

    /** The tooltip says what the banner of the same file does. */
    fun testAnUmbrellaAppWithNoSdkNamesItsUmbrellaInItsTooltip() {
        val alpha = elixirModule("alpha")
        stageUmbrella(tempDir.createVirtualDir(), elixirModule("hub"), listOf(alpha))

        val (_, label) = widgetOn(alpha)

        assertEquals("hub has no Elixir SDK.", label.toolTipText)
        assertEquals("No Elixir SDK", label.text)
    }

    fun testAModuleWhoseErlangHomeIsGoneShowsAnErrorAndNotReady() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Gone")
        on(hub, elixir)
        val (widget, label) = widgetOn(hub)
        assertEquals("precondition: its SDK's name", elixir.name, label.text)

        deleteOnDisk(erlang.homePath!!)

        rescanUntil(widget, "the widget shows the Erlang SDK missing: ${label.toolTipText}") {
            label.toolTipText.orEmpty().startsWith("Elixir SDK: ${elixir.name} - Missing Erlang SDK")
        }
        assertEquals("Elixir: SDK Error", label.text)
        assertSame(AllIcons.General.Error, label.icon)
    }

    /**
     * The service's answer is unchanged by the rename, yet the tooltip names the Erlang SDK: the Elixir SDK's stored
     * Erlang name, rewritten to the new one, redraws the widget with no scan.
     */
    fun testAModuleWhosePairedErlangSdkIsRenamedShowsTheNewNameInItsTooltip() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Renamed")
        on(hub, elixir)
        val (widget, label) = widgetOn(hub)
        assertTrue(
            "precondition: the tooltip names ${erlang.name}: ${label.toolTipText}",
            StringUtil.removeHtmlTags(label.toolTipText.orEmpty()).contains("Erlang: ${erlang.name}"),
        )

        SdkFixtures.commit(erlang) { name = "Erlang Renamed" }

        SdkFixtures.waitUntil("the tooltip names the new name") {
            widget.flushUpdateInTests()
            StringUtil.removeHtmlTags(label.toolTipText.orEmpty()).contains("Erlang: Erlang Renamed")
        }
    }

    /** Scans again once [widget]'s own redraws for a change have run, and waits until, redrawn, it shows [shown]. */
    private fun rescanUntil(widget: ElixirEditorBasedSdkWidget, message: String, shown: () -> Boolean) {
        // The widget's redraws for the change run now, before the service answers it.
        widget.flushUpdateInTests()
        rescan()
        SdkFixtures.waitUntil(message) {
            widget.flushUpdateInTests()
            shown()
        }
    }

    /** A widget showing a file of [module]'s, open in an editor, once the service has answered, and its label. */
    private fun widgetOn(module: Module): Pair<ElixirEditorBasedSdkWidget, TextPanel.WithIconAndArrows> {
        val root = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(module, root)
        val file = VfsTestUtil.createFile(root, "hub.ex", "")
        val widget = ElixirEditorBasedSdkWidget(project, widgetScope()).also { Disposer.register(testRootDisposable, it) }
        FileEditorManager.getInstance(project).openFile(file, true)
        Disposer.register(testRootDisposable) { FileEditorManager.getInstance(project).closeFile(file) }
        widget.selectionChanged(file)
        rescan()
        val label = widget.component as TextPanel.WithIconAndArrows
        widget.flushUpdateInTests()
        return widget to label
    }
}
