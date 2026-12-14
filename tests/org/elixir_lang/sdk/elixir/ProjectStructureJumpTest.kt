package org.elixir_lang.sdk.elixir

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.*
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.navigation.Place
import com.intellij.util.ui.UIUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.isAdd
import org.elixir_lang.sdk.erlang_dependent.*
import org.elixir_lang.sdk.wsl.wslCompat
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.JPanel

/**
 * An Elixir SDK added in Project Structure's Project or Module SDK field moves Project Structure to the new SDK's page; an add
 * anywhere else leaves it where it is.
 */
class ProjectStructureJumpTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var elixirHome: String
    private val asked = Asked()
    private val structure: ProjectStructureConfigurable get() = ProjectStructureConfigurable.getInstance(project)

    /** The window Project Structure shows in: the innermost modal dialog while it is open. */
    private val window = JPanel(BorderLayout())

    /** What the innermost modal dialog is; [window] unless a row stands another dialog over it. */
    private var innermost: Component? = window

    private var projectSdkBefore: Sdk? = null
    private var moduleSdkBefore: Sdk? = null
    private var moduleSdkInheritedBefore = false

    /** A project whose module is an Elixir module, with the Dependencies tab its Module SDK field is on. */
    override fun getProjectDescriptor(): LightProjectDescriptor = ElixirModuleProject

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        elixirHome = elixirInstall("1.18.4", "27")
        projectSdkBefore = ProjectRootManager.getInstance(project).projectSdk
        ModuleRootManager.getInstance(module).let {
            moduleSdkBefore = it.sdk
            moduleSdkInheritedBefore = it.isSdkInherited
        }
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        asked.recordMessages(testRootDisposable)
        ApplicationManager.getApplication().replaceService(
            InnermostModalDialog::class.java,
            object : InnermostModalDialog() {
                override fun find(): Component? = innermost
            },
            testRootDisposable,
        )
        SdkFixtures.detectsElixir(elixirHome, testRootDisposable)
    }

    override fun tearDown() = runAll(
        { if (structure.isUiInitialized) structure.disposeUIResources() },
        { structure.projectJdksModel.reset(project) },
        {
            WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = projectSdkBefore }
            if (moduleSdkInheritedBefore) ModuleRootModificationUtil.setSdkInherited(module)
            else ModuleRootModificationUtil.setModuleSdk(module, moduleSdkBefore)
        },
        { table.restore() },
        { super.tearDown() },
    )

    fun testADetectedElixirInTheProjectSdkFieldOpensItsPage() {
        val erlang = registeredErlang("Jump Erlang", "27.3.4")
        open()

        val field = projectField()
        field.pick(detected())

        val added = addedCopy()
        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the new SDK's node", added, shown())
        assertSame("the field holds it", added, field.selectedJdk)

        structure.apply()

        val saved = savedAtTheInstall()
        assertEquals("the project SDK", saved.name, ProjectRootManager.getInstance(project).projectSdk?.name)
        assertEquals("paired with the matching Erlang", erlang.name, SdkFixtures.storedErlangName(saved))
    }

    fun testAnElixirFromDiskInTheProjectSdkFieldOpensItsPage() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        homes(elixirHome)

        val field = projectField()
        field.pick(addFromDisk())

        val added = addedCopy()
        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the new SDK's node", added, shown())
        assertSame("the field holds it", added, field.selectedJdk)
    }

    fun testADetectedElixirInTheModuleSdkFieldOpensItsPage() {
        val erlang = registeredErlang("Jump Erlang", "27.3.4")
        noProjectSdk()
        answerTheYesNo(Messages.YES)
        open()

        val field = moduleField()
        field.pick(detected())

        val added = addedCopy()
        assertEquals("the yes/no came first", listOf("yes/no"), asked.events)
        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the new SDK's node", added, shown())
        assertSame("the field holds it", added, field.selectedJdk)

        // The page renamed the SDK after the field set it.
        withThePlatformsRenameErrors { structure.apply() }

        val saved = savedAtTheInstall()
        assertEquals("paired with the matching Erlang", erlang.name, SdkFixtures.storedErlangName(saved))
        assertEquals("Yes made it the project SDK", saved.name, ProjectRootManager.getInstance(project).projectSdk?.name)
        // The module follows the rename a turn later (IJPL-263294).
        val moduleSdkName = { ModuleRootManager.getInstance(module).sdk?.name }
        PlatformTestUtil.waitWithEventsDispatching({ "the module SDK stayed ${moduleSdkName()}" }, { moduleSdkName() == saved.name }, 10)
    }

    fun testAnElixirFromDiskInTheModuleSdkFieldOpensItsPage() {
        registeredErlang("Jump Erlang", "27.3.4")
        noProjectSdk()
        answerTheYesNo(Messages.NO)
        open()
        val field = moduleField()
        homes(elixirHome)

        field.pick(addFromDisk())

        val added = addedCopy()
        assertEquals("the yes/no came first", listOf("home", "yes/no"), asked.events)
        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the new SDK's node", added, shown())
        assertSame("the field holds it", added, field.selectedJdk)
        assertNull("No left the project SDK unset", structure.projectJdksModel.projectSdk)
    }

    fun testASecondOpeningOfProjectStructureStillJumps() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        close()
        open()

        projectField().pick(detected())

        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the new SDK's node", addedCopy(), shown())
    }

    fun testAnAddOnTheSdksPageStaysWhereItIs() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        homes(elixirHome)
        structure.select(structure.projectJdksModel.projectSdks.keys.first(), false)
        SdkFixtures.settle()

        structure.projectJdksModel.doAdd(window, Type.instance) {}
        SdkFixtures.settle()

        assertEquals(listOf("home"), asked.events)
        assertSame("SDKs", structure.jdkConfig, page())
        assertSame("the SDKs list's own add selects the new SDK", addedCopy(), shown())
    }

    /** A facet's SDK dialog over Modules is the innermost modal dialog and doesn't hold Project Structure. */
    fun testAnAddInADialogOverProjectStructureStaysWhereItIs() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        val field = moduleField()
        innermost = JPanel()

        field.pick(detected())

        assertSame("Modules", structure.modulesConfig, page())
    }

    fun testApplyWithNoMatchingErlangIsRefused() {
        open()

        projectField().pick(detected())

        assertSame("SDKs", structure.jdkConfig, page())
        val refused = runCatching { structure.apply() }.exceptionOrNull()
        assertTrue("$refused", refused is ConfigurationException && refused.messageHtml.toString().contains(SdkAdditionalData.ERLANG_SDK_NOT_CHOSEN))
    }

    fun testCancelOfProjectStructureLeavesTheTableAsItWas() {
        registeredErlang("Jump Erlang", "27.3.4")
        val tableBefore = ProjectJdkTable.getInstance().allJdks.toSet()
        open()

        projectField().pick(detected())
        assertSame("SDKs", structure.jdkConfig, page())
        close()

        assertEquals(tableBefore, ProjectJdkTable.getInstance().allJdks.toSet())
        assertNull(ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testCancelOfTheFolderChooserMakesNothing() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        homes()
        val sdksBefore = structure.projectJdksModel.projectSdks.keys.toSet()

        projectField().pick(addFromDisk())

        assertEquals(listOf("home"), asked.events)
        assertEquals(sdksBefore, structure.projectJdksModel.projectSdks.keys.toSet())
        assertSame("Project", structure.projectConfig, page())
    }

    /** The jump runs a turn after the add, by when Project Structure may have closed. */
    fun testProjectStructureClosedBeforeTheJumpSelectsNothing() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        val field = projectField()
        // Added before the arm's listener, so this close is queued before the jump.
        structure.projectJdksModel.addListener(object : SdkModel.Listener {
            override fun sdkAdded(sdk: Sdk) = ApplicationManager.getApplication().invokeLater(::close)
        }, testRootDisposable)

        field.pick(detected())

        assertFalse(structure.isUiInitialized)
    }

    /** A path set-up with no add after it, as an SDK page's home Browse makes, arms nothing an unrelated add later answers. */
    fun testAnArmWithNoAddIsEndedByTheNext() {
        registeredErlang("Jump Erlang", "27.3.4")
        open()
        val model = structure.projectJdksModel
        val unadded = SdkFixtures.elixirSdk("Jump never added", elixirInstall("1.17.3", "27"))
        Type.instance.setupSdkPaths(unadded, model)
        val field = projectField()
        field.pick(detected())
        assertSame("the next add jumps", structure.jdkConfig, page())

        structure.selectProjectGeneralSettings(false)
        SdkFixtures.settle()
        model.addSdk(unadded)
        SdkFixtures.settle()

        assertSame("the first arm ended", structure.projectConfig, page())
    }

    /** Project Structure open in [window], as File | Project Structure... opens it. */
    private fun open() {
        window.add(structure.createComponent()!!, BorderLayout.CENTER)
        structure.reset()
        SdkFixtures.settle()
    }

    /** Project Structure closed with Cancel. */
    private fun close() {
        structure.disposeUIResources()
        window.removeAll()
        structure.projectJdksModel.reset(project)
    }

    private fun page(): Any? = Place().also(structure::queryPlace).getPath(ProjectStructureConfigurable.CATEGORY)

    /** The SDK the SDKs list selects, whose page it shows. */
    private fun shown(): Any? = structure.jdkConfig.selectedObject

    /** The Project page's SDK field. */
    private fun projectField(): JdkComboBox {
        structure.selectProjectGeneralSettings(false)
        SdkFixtures.settle()
        return UIUtil.uiTraverser(window).filter(JdkComboBox::class.java).single()!!
    }

    /** The module's Module SDK field, on its Dependencies tab, whose page a headless tab strip leaves unparented. */
    private fun moduleField(): JdkComboBox {
        structure.select(module.name, null, false)
        SdkFixtures.settle()
        val moduleEditor = structure.context.modulesConfigurator.getModuleEditor(module)!!
        val dependencies = moduleEditor.getEditor(ClasspathEditor.getName())!!.createComponent()
        return UIUtil.uiTraverser(dependencies).filter(JdkComboBox::class.java).single()!!
    }

    /** The items an SDK field over Project Structure's model offers. */
    private fun items(): List<SdkListItem> =
        SdkListModelBuilder(project, structure.projectJdksModel, null, null, null).run {
            reloadActions()
            detectItems(window, testRootDisposable)
            SdkFixtures.settle()
            buildModel().items
        }

    /** The field's Detected Elixir item for the install. */
    private fun detected(): SdkListItem =
        items().single { it is SdkListItem.SuggestedItem && wslCompat.pathsEqualWslAware(elixirHome, it.homePath) }

    /** The field's "Add Elixir SDK from disk...". */
    private fun addFromDisk(): SdkListItem =
        items().single { it.isAdd() }

    /** The copy in Project Structure's model of the Elixir SDK made at the install. */
    private fun addedCopy(): Sdk =
        structure.projectJdksModel.projectSdks.entries
            .single { (original, _) -> original.sdkType === Type.instance && wslCompat.pathsEqualWslAware(elixirHome, original.homePath) }
            .value

    /** The table's Elixir SDK at the install. */
    private fun savedAtTheInstall(): Sdk = tableSdksAt(elixirHome).single()

    private fun homes(vararg homes: String) {
        ScriptedFileChooserFactory(asked, *homes).install(testRootDisposable)
    }

    private fun noProjectSdk() {
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
    }

    private fun answerTheYesNo(answer: Int) {
        TestDialogManager.setTestDialog({ asked.events += "yes/no"; answer }, testRootDisposable)
    }

    /** Picks [item] in this field, as a click in its popup does, and lets what it queued run. */
    private fun JdkComboBox.pick(item: SdkListItem) {
        // The item is no `JdkComboBoxItem`, which the property's setter is typed as; the combo wraps it.
        setSelectedItem(item)
        SdkFixtures.settle()
        // The dialog shows the page it is on, where an SDK's page preselects its Erlang.
        SdkFixtures.showBesideTabs(window)
    }

    private object ElixirModuleProject : LightProjectDescriptor() {
        override fun getModuleTypeId(): String = ELIXIR_MODULE_TYPE_ID
    }
}
