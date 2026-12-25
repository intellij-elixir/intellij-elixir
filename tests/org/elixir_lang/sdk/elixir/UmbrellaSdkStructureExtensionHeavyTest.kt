package org.elixir_lang.sdk.elixir

import com.intellij.facet.FacetType
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.ClasspathEditor
import com.intellij.openapi.roots.ui.configuration.JdkComboBox
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.util.ui.UIUtil
import org.elixir_lang.facet.Type as ElixirFacetType
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.read
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.elixirPairedBy
import org.elixir_lang.sdk.condition.on
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.condition.unpaired
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Inherited
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Named
import org.elixir_lang.sdk.erlang_dependent.NO_ERLANG
import java.awt.BorderLayout
import javax.swing.JPanel

/**
 * Project Structure's Apply over the umbrella `hub`, its apps `alpha` and `beta`, and two modules outside it, `web` and
 * `tool`: an umbrella's apps take its Elixir SDK, and a pick that would split them or is broken is refused.
 */
class UmbrellaSdkStructureExtensionHeavyTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var hubFolder: VirtualFile
    private lateinit var hub: Module
    private lateinit var alpha: Module
    private lateinit var beta: Module
    private lateinit var web: Module
    private lateinit var tool: Module

    private val structure: ProjectStructureConfigurable get() = ProjectStructureConfigurable.getInstance(project)
    private val window = JPanel(BorderLayout())

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdkFixtures.clearRenames()
        // The fixture SDKs can't run Mix, so a deps check that starts in a slow test fails it.
        disableMixDepsCheck(testRootDisposable)
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val workspace = tempDir.createVirtualDir()
        hubFolder = VfsTestUtil.createDir(workspace, "hub")
        hub = elixirModule("hub")
        alpha = elixirModule("alpha")
        beta = elixirModule("beta")
        stageUmbrella(hubFolder, hub, listOf(alpha, beta))
        web = elixirModule("web").also { stageProject(it, workspace, "web") }
        tool = elixirModule("tool").also { stageProject(it, workspace, "tool") }
    }

    override fun tearDown() = runAll(
        { if (structure.isUiInitialized) structure.disposeUIResources() },
        { structure.projectJdksModel.reset(project) },
        { WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null } },
        { table.restore() },
        { super.tearDown() },
    )

    fun testHubsChangeReachesItsAppsAtApply() {
        umbrellaOn(works("Old"))
        val new = works("New")
        open()

        hub.pick(new)
        structure.apply()

        assertUmbrellaIs(Named(new.name))
    }

    fun testHubsChangeOverridesASplitAppAtApply() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        val new = works("New")
        open()

        hub.pick(new)
        structure.apply()

        assertUmbrellaIs(Named(new.name))
    }

    fun testHubsChangeToNoSdkClearsAnUnsplitUmbrella() {
        umbrellaOn(works("Old"))
        open()

        hub.pick(null)
        structure.apply()

        assertUmbrellaIs(Inherited)
    }

    fun testHubsChangeToTheProjectSdkReachesItsAppsAfterAnApplyOfTheSdksPage() {
        SdkFixtures.makeProjectSdk(project, works("Projects"))
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        val other = works("Other")
        open()
        rename(other, "Renamed Elixir")
        structure.apply()

        hub.pick(null)
        structure.apply()

        assertUmbrellaIs(Inherited)
    }

    fun testAlphasChangeIsRefusedWithTheUmbrellasSentence() {
        umbrellaOn(works("Old"))
        val new = works("New")
        open()

        alpha.pick(new)

        assertApplyRefused(CHANGE_IT_ON_HUB)
    }

    fun testAnUnrelatedApplyWithASplitAppUnopenedIsRefused() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        val webs = works("Webs")
        open()

        web.pick(webs)

        assertApplyRefused(CHANGE_IT_ON_HUB)
    }

    fun testHubsChangeToNoSdkIsRefusedWhileAnAppIsSplit() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        open()

        hub.pick(null)

        assertApplyRefused(NO_SDK_TO_GIVE_ALPHA)
    }

    fun testHubAndASplitAppChangedToNoSdkTogetherAreCleared() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        open()

        alpha.pick(null)
        hub.pick(null)
        structure.apply()

        assertUmbrellaIs(Inherited)
    }

    fun testHubsChangeToNoSdkAppliesWhileTheSplitAppHasNone() {
        val old = works("Old")
        listOf(hub, beta).forEach { on(it, old) }
        open()

        hub.pick(null)
        structure.apply()

        assertUmbrellaIs(Inherited)
    }

    fun testHubsChangeToNoSdkIsRefusedWhileAnAppPicksItsOwn() {
        umbrellaOn(works("Old"))
        val alphas = works("Alphas")
        open()

        alpha.pick(alphas)
        hub.pick(null)

        assertApplyRefused(NO_SDK_TO_GIVE_ALPHA)
    }

    fun testHubsChangeToNoSdkAppliesWhenTheSplitAppsSdkIsRemovedInTheSameDialog() {
        umbrellaOn(works("Old"))
        val alphas = works("Alphas")
        on(alpha, alphas)
        open()

        hub.pick(null)
        structure.projectJdksModel.removeSdk(copyOf(alphas))
        SdkFixtures.settle()
        structure.apply()

        assertUmbrellaIs(Inherited)
    }

    fun testAnAppAddedInTheDialogTakesItsSavedUmbrellasSdk() {
        val hubs = works("Hubs")
        umbrellaOn(hubs)
        open()

        val gate = addModule("gate", hubFolder, "apps/gate")
        structure.apply()

        assertUmbrellaIs(Named(hubs.name))
        assertEquals(Named(hubs.name), entry(gate))
    }

    fun testAModuleWithNoSdkMovedIntoTheUmbrellaTakesItsSdk() {
        val hubs = works("Hubs")
        val tools = works("Tools")
        umbrellaOn(hubs)
        open()

        web.moveTo(hubFolder, "apps/web")
        // The platform applies the modules only when a page has a change.
        tool.pick(tools)
        structure.apply()

        assertUmbrellaIs(Named(hubs.name))
        assertEquals(Named(hubs.name), entry(web))
    }

    fun testAnUmbrellaAddedInTheDialogGivesItsAppItsPick() {
        val new = works("New")
        open()

        val portal = addModule("portal", hubFolder.parent, "portal", UMBRELLA_MIX_EXS)
        val gate = addModule("gate", portal.pendingRoot(), "apps/gate")
        portal.setSdk(new)
        structure.apply()

        assertEquals(Named(new.name), entry(portal))
        assertEquals(Named(new.name), entry(gate))
    }

    fun testAModuleAddedInTheDialogIsRefusedABrokenPick() {
        val broken = unpaired("Lone Elixir")
        open()

        addModule("extra", hubFolder.parent, "extra").setSdk(broken)

        assertApplyRefused("SDK 'Lone Elixir' is invalid. $NO_ERLANG")
    }

    fun testAModuleAddedInTheDialogMayInheritABrokenProjectSdk() {
        SdkFixtures.makeProjectSdk(project, unpaired("Projects Elixir"))
        open()

        val extra = addModule("extra", hubFolder.parent, "extra")
        structure.apply()

        assertEquals(Inherited, entry(extra))
    }

    fun testHubsPickRemovedInTheSameDialogIsRefusedWhileAnAppIsSplit() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        val new = works("New")
        open()
        hub.pick(new)

        structure.projectJdksModel.removeSdk(copyOf(new))
        SdkFixtures.settle()

        assertApplyRefused(NO_SDK_TO_GIVE_ALPHA)
    }

    fun testARefusalNamesARenamedUmbrellaAndAppAsTheDialogShowsThem() {
        umbrellaOn(works("Old"))
        val new = works("New")
        open()

        alpha.pick(new)
        hub.rename("portal")
        alpha.rename("omega")

        assertApplyRefused("omega is an app of the umbrella portal, which builds with one Elixir SDK. Change it on portal.")
    }

    fun testARefusalWithNoSdkToGiveNamesARenamedAppAsTheDialogShowsIt() {
        umbrellaOn(works("Old"))
        on(alpha, works("Alphas"))
        open()

        hub.pick(null)
        alpha.rename("omega")

        assertApplyRefused("No Elixir SDK to give omega.")
    }

    /** The rename leaves `hub`'s saved entry on the old name until the repair, which waits for the dialog (IJPL-263294). */
    fun testRenamingHubsSdkThatIsAlsoTheProjectSdkStillRefusesASplitApp() = withThePlatformsRenameErrors {
        val hubs = works("Hubs")
        SdkFixtures.makeProjectSdk(project, hubs)
        umbrellaOn(hubs)
        on(alpha, works("Alphas"))
        val webs = works("Webs")

        SdkFixtures.inADialog {
            renameThenPickWebs(hubs, webs)

            assertApplyRefused(CHANGE_IT_ON_HUB)
        }
    }

    fun testRenamingHubsSdkWithItsPageOpenStillRefusesASplitApp() {
        val hubs = works("Hubs")
        umbrellaOn(hubs)
        on(alpha, works("Alphas"))
        val webs = works("Webs")

        SdkFixtures.inADialog {
            renameThenPickWebs(hubs, webs)

            assertApplyRefused(CHANGE_IT_ON_HUB)
        }
    }

    fun testABrokenPickInTheModuleSdkFieldIsRefusedWithUnpaired() =
        assertPickOnWebRefused(NO_ERLANG) { unpaired("Lone Elixir") }

    fun testABrokenPickInTheModuleSdkFieldIsRefusedWithNotFound() =
        assertPickOnWebRefused(NO_ERLANG) { elixirPairedBy("Orphan Elixir") { SdkFixtures.commitPairing(it, "Gone Erlang") } }

    fun testABrokenPickInTheModuleSdkFieldIsRefusedWithFilesGone() =
        assertPickOnWebRefused("Its Erlang SDK 'Emptied Erlang' has no files.") {
            val (elixir, erlang) = paired("Emptied")
            elixir.also { deleteOnDisk(erlang.homePath!!) }
        }

    fun testABrokenPickInTheModuleSdkFieldIsRefusedWithElixirHomeGone() =
        assertPickOnWebRefused("Its home doesn't exist.") { works("Uninstalled").also { deleteOnDisk(it.homePath!!) } }

    fun testAChangeToABrokenProjectSdkIsRefused() {
        SdkFixtures.makeProjectSdk(project, unpaired("Projects Elixir"))
        umbrellaOn(works("Hubs"))
        on(web, works("Webs"))
        open()

        web.pick(null)

        assertApplyRefused("SDK 'Projects Elixir' is invalid. $NO_ERLANG")
    }

    fun testAFieldAlreadyHoldingABrokenSdkAppliesUnchanged() {
        val broken = unpaired("Lone Elixir")
        on(tool, broken)
        val webs = works("Webs")
        open()
        assertEquals("the open field holds it", copyOf(broken), sdkField(tool).selectedJdk)

        web.pick(webs)
        structure.apply()

        assertEquals(Named(webs.name), entry(web))
        assertEquals(Named(broken.name), entry(tool))
    }

    fun testABrokenProjectSdkPickIsAppliedAndToldAfter() {
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }
        val broken = unpaired("Lone Elixir")
        val webs = works("Webs")
        open()

        projectField().selectedJdk = copyOf(broken)
        SdkFixtures.settle()
        web.pick(webs)
        structure.apply()
        close()
        rescan()

        assertEquals("the project SDK", broken.name, ProjectRootManager.getInstance(project).projectSdk?.name)
        assertContainsElements(synchronized(titles) { titles.toList() }, "Erlang SDK missing")
    }

    fun testAProjectSdkChangeMakesNoSplit() {
        SdkFixtures.makeProjectSdk(project, works("Old"))
        val new = works("New")
        val webs = works("Webs")
        open()

        projectField().selectedJdk = copyOf(new)
        SdkFixtures.settle()
        web.pick(webs)
        structure.apply()

        assertEquals("the project SDK", new.name, ProjectRootManager.getInstance(project).projectSdk?.name)
        assertUmbrellaIs(Inherited)
    }

    fun testAnAppThatReadsOnlyTheProjectSdkIsNeverRefused() {
        val gamma = doCreateRealModuleIn("gamma", project, ModuleTypeManager.getInstance().findByID("JAVA_MODULE"))
        stageProject(gamma, hubFolder, "apps/gamma")
        SdkFixtures.inheritingFacetModule(gamma)
        umbrellaOn(works("Hubs"))
        val webs = works("Webs")
        open()

        web.pick(webs)
        structure.apply()

        assertEquals(Named(webs.name), entry(web))
        assertEquals(Inherited, entry(gamma))
    }

    fun testAModuleThatIsntElixirsMovesToABrokenProjectSdk() {
        val java = doCreateRealModuleIn("java", project, ModuleTypeManager.getInstance().findByID("JAVA_MODULE"))
        SdkFixtures.makeProjectSdk(project, unpaired("Projects Elixir"))
        on(java, works("Javas"))
        open()

        java.pick(null)
        structure.apply()

        assertEquals(Inherited, entry(java))
    }

    fun testAnAppMovedOutOfTheUmbrellaTakesItsOwnPick() {
        val hubs = works("Hubs")
        umbrellaOn(hubs)
        val alone = works("Alone")
        open()

        alpha.moveTo(hubFolder.parent, "alone")
        alpha.pick(alone)
        structure.apply()

        assertEquals(Named(alone.name), entry(alpha))
        assertEquals(Named(hubs.name), entry(hub))
    }

    fun testAModuleMovedIntoTheUmbrellaTakesHubsChange() {
        umbrellaOn(works("Hubs"))
        on(web, works("Webs"))
        val new = works("New")
        open()

        web.moveTo(hubFolder, "apps/web")
        hub.pick(new)
        structure.apply()

        assertUmbrellaIs(Named(new.name))
        assertEquals(Named(new.name), entry(web))
    }

    fun testAModuleGivenTheElixirFacetIsRefusedABrokenProjectSdk() {
        val java = doCreateRealModuleIn("java", project, ModuleTypeManager.getInstance().findByID("JAVA_MODULE"))
        SdkFixtures.makeProjectSdk(project, unpaired("Projects Elixir"))
        on(java, works("Javas"))
        open()

        structure.context.modulesConfigurator.facetsConfigurator
            .createAndAddFacet(java, FacetType.findInstance(ElixirFacetType::class.java), null)
        java.pick(null)

        assertApplyRefused("SDK 'Projects Elixir' is invalid. $NO_ERLANG")
    }

    fun testRenamingHubsSdkWithItsPageOpenRefusesNothing() {
        val hubs = works("Hubs")
        umbrellaOn(hubs)
        val webs = works("Webs")

        SdkFixtures.inADialog {
            renameThenPickWebs(hubs, webs)
            structure.apply()

            assertUmbrellaIs(Named(RENAMED))
            assertEquals(Named(webs.name), entry(web))
        }
    }

    fun testRenamingHubsSdkThatIsAlsoTheProjectSdkRefusesNothing() = withThePlatformsRenameErrors {
        val hubs = works("Hubs")
        SdkFixtures.makeProjectSdk(project, hubs)
        umbrellaOn(hubs)
        val webs = works("Webs")

        SdkFixtures.inADialog {
            renameThenPickWebs(hubs, webs)
            structure.apply()

            assertEquals(Named(webs.name), entry(web))
        }
    }

    /** With `hub`'s page open, renames [hubs] on the SDKs page and applies, then has `web` pick [webs]. */
    private fun renameThenPickWebs(hubs: Sdk, webs: Sdk) {
        open()
        sdkField(hub)
        rename(hubs, RENAMED)
        structure.apply()

        web.pick(webs)
    }

    /** `web` picking the SDK [breaks] registers, before Project Structure opens, is refused for [reason]. */
    private fun assertPickOnWebRefused(reason: String, breaks: () -> Sdk) {
        val broken = breaks()
        open()

        web.pick(broken)

        assertApplyRefused("SDK '${broken.name}' is invalid. $reason")
    }

    /** Apply says [sentence] and writes no module's SDK. */
    private fun assertApplyRefused(sentence: String) {
        val before = entries()
        val refusal = try {
            structure.apply()
            null
        } catch (e: ConfigurationException) {
            e.localizedMessage
        }
        assertEquals("the refusal; the saved SDKs are ${entries()}", sentence, refusal)
        assertEquals("the saved SDKs", before, entries())
    }

    private fun assertUmbrellaIs(expected: Entry) =
        assertEquals(listOf(hub, alpha, beta).associate { it.name to expected }, entries() - setOf(web.name, tool.name))

    private fun entries(): Map<String, Entry> = listOf(hub, alpha, beta, web, tool).associate { it.name to entry(it) }

    private fun entry(module: Module): Entry = read { ElixirSdkAssignment.entry(module) }

    /** A working Elixir SDK "[name] Elixir". */
    private fun works(name: String): Sdk = paired(name).first

    private fun umbrellaOn(sdk: Sdk) = listOf(hub, alpha, beta).forEach { on(it, sdk) }

    /** [module]'s folder [path] under [parent], a Mix project named for it. */
    private fun stageProject(module: Module, parent: VirtualFile, path: String) {
        val folder = VfsTestUtil.createDir(parent, path)
        VfsTestUtil.createFile(folder, MIX_EXS, mixExs(module.name))
        PsiTestUtil.addContentRoot(module, folder)
    }

    /** Makes a new Mix project's folder, [path] under [parent], this module's one content root in Project Structure. */
    private fun Module.moveTo(parent: VirtualFile, path: String) {
        val folder = VfsTestUtil.createDir(parent, path)
        VfsTestUtil.createFile(folder, MIX_EXS, mixExs(name))
        pendingModel().apply {
            contentEntries.forEach(::removeContentEntry)
            addContentEntry(folder)
        }
    }

    /** Adds an Elixir module that inherits the project SDK in Project Structure, at a new Mix project, [path] under [parent]. */
    private fun addModule(name: String, parent: VirtualFile, path: String, mixExs: String = mixExs(name)): Module {
        val folder = VfsTestUtil.createDir(parent, path)
        VfsTestUtil.createFile(folder, MIX_EXS, mixExs)
        val module = structure.context.modulesConfigurator.moduleModel.newModule("${folder.path}/$name.iml", ELIXIR_MODULE_TYPE_ID)
        module.pendingModel().apply {
            inheritSdk()
            addContentEntry(folder)
        }
        return module
    }

    /** Sets this module's SDK in Project Structure, whose tree doesn't list a module [addModule] adds. */
    private fun Module.setSdk(sdk: Sdk) {
        pendingModel().sdk = copyOf(sdk)
    }

    private fun Module.pendingRoot(): VirtualFile = pendingModel().contentRoots.single()

    private fun Module.pendingModel(): ModifiableRootModel =
        structure.context.modulesConfigurator.getOrCreateModuleEditor(this).modifiableRootModelProxy

    /** Renames this module in Project Structure, as its page's Name field does. */
    private fun Module.rename(name: String) = structure.context.modulesConfigurator.moduleModel.renameModule(this, name)

    /** Project Structure open in [window], as File | Project Structure... opens it. */
    private fun open() {
        window.add(structure.createComponent()!!, BorderLayout.CENTER)
        structure.reset()
        SdkFixtures.settle()
    }

    private fun close() {
        structure.disposeUIResources()
        window.removeAll()
    }

    /** The Project page's SDK field. */
    private fun projectField(): JdkComboBox {
        structure.selectProjectGeneralSettings(false)
        SdkFixtures.settle()
        return UIUtil.uiTraverser(window).filter(JdkComboBox::class.java).single()!!
    }

    /** [module]'s Module SDK field, on its Dependencies tab, whose page a headless tab strip leaves unparented. */
    private fun sdkField(module: Module): JdkComboBox {
        structure.select(module.name, null, false)
        SdkFixtures.settle()
        val editor = structure.context.modulesConfigurator.getModuleEditor(module)!!
        val dependencies = editor.getEditor(ClasspathEditor.getName())!!.createComponent()
        return UIUtil.uiTraverser(dependencies).filter(JdkComboBox::class.java).single()!!
    }

    /** Picks [sdk] in this module's Module SDK field, "Project SDK" when null. */
    private fun Module.pick(sdk: Sdk?) {
        sdkField(this).selectedJdk = sdk?.let(::copyOf)
        SdkFixtures.settle()
    }

    /** Project Structure's copy of the table's [sdk]. */
    private fun copyOf(sdk: Sdk): Sdk = structure.projectJdksModel.projectSdks.getValue(sdk)

    /** Types [name] in the Name field of [sdk]'s page. */
    private fun rename(sdk: Sdk, name: String) {
        val copy = copyOf(sdk)
        structure.select(copy, false)
        SdkFixtures.settle()
        sdkListIn(structure.jdkConfig.tree, copy)!!.rename(copy, name)
    }

    private companion object {
        const val RENAMED = "Hubs renamed Elixir"
        const val CHANGE_IT_ON_HUB = "alpha is an app of the umbrella hub, which builds with one Elixir SDK. Change it on hub."
        const val NO_SDK_TO_GIVE_ALPHA = "No Elixir SDK to give alpha."
    }
}
