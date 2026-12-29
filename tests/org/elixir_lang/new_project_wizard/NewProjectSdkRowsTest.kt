package org.elixir_lang.new_project_wizard

import com.intellij.ide.JavaUiBundle
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.NewProjectWizardBaseStep
import com.intellij.ide.wizard.RootNewProjectWizardStep
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.ui.dsl.builder.panel
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.NO_SDK_MADE
import org.elixir_lang.sdk.choice.PROJECT_SDK
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.sdk.choice.addFromDisk
import org.elixir_lang.sdk.choice.erlangForNext
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.sdk.choice.shown
import org.elixir_lang.sdk.choice.waitForEntry
import org.elixir_lang.sdk.choice.waitForLine
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.popupMessage
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Path

/** The New Project wizard's SDK rows, asked as the wizard asks them, with no project. */
class NewProjectSdkRowsTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var wizardDisposable: com.intellij.openapi.Disposable
    private lateinit var dialogPanel: DialogPanel
    private lateinit var base: NewProjectWizardBaseStep
    private lateinit var step: Step
    private val toolManager = FakeToolManager()

    private val rows: SdkRows get() = step.rows.sdkRows
    private val projectRow: SdkRows.Row get() = rows.projectRow!!
    private val moduleRow: SdkRows.Row get() = rows.moduleRows.single()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        // The rows ask the tool managers about the location, and a real mise there answers from this machine's config.
        toolManager.install(testRootDisposable)
        // The platform's own detection skips, warning, when run synchronously as in tests.
        SdkFixtures.detectsElixir(null, testRootDisposable)
    }

    override fun tearDown() = runAll(
        { SdkDetectionContext.clear() },
        { table.restore() },
        { super.tearDown() },
    )

    fun testThePageOpensOnTheNewestWorkingElixirWhichTheModuleInherits() {
        pairedForNext(ELIXIR, "Row Erlang", testRootDisposable)

        wizard()

        assertEquals(listOf(ELIXIR, PROJECT_SDK), rows.rows.map { it.shown })
    }

    fun testTheModulesRowGoesByTheNameTyped() {
        toolManager.pinsAnUninstalledElixir()
        val line = "mise specifies Elixir 1.20.4-rc.0-otp-29, which isn't installed. Run `${toolManager.executable} install`, then Check again."
        wizard()
        rows.rowsPanel.waitForLine("demo: $line")

        base.name = "other"

        assertNotNull("its label", rows.rowsPanel.shown { it == "other:" })
        assertNotNull("what is said of it", rows.rowsPanel.shown { it == "other: $line" })
        assertEquals("other", moduleRow.combo.accessibleContext.accessibleName)
        assertEquals("Edit SDK for other", moduleRow.edit.accessibleContext.accessibleName)
    }

    fun testAPairingCommittedWhileThePageIsOpenSurvivesItsValidation() {
        val elixir = pairedForNext(ELIXIR, "Row Erlang 1", testRootDisposable)
        val repaired = erlangForNext("Row Erlang 2", testRootDisposable)
        wizard()

        SdkFixtures.commitPairing(elixir, repaired)
        validate()

        assertEquals("Row Erlang 2", storedErlangName(elixir))
    }

    fun testAnSdkRemovedFromTheTableWhileThePageIsOpenIsNotAddedBack() {
        val elixir = pairedForNext(ELIXIR, "Row Erlang", testRootDisposable)
        wizard()

        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(elixir) }
        SdkFixtures.settle()
        validate()

        assertNull(ProjectJdkTable.getInstance().findJdk(ELIXIR))
    }

    fun testCreateIsRefusedWithNoSdkOnTheRowsThatHoldNone() {
        wizard()

        val noSdk = JavaUiBundle.message("title.no.jdk.specified")
        assertEquals(listOf(noSdk), validate())
        assertEquals(listOf(noSdk, noSdk), rows.rows.map { popupMessage(it.combo) })
    }

    fun testCreateIsRefusedForAnUnpairedSdk() {
        SdkFixtures.register(SdkFixtures.elixirSdk("Row unpaired", elixirInstall("1.18.4", "27")), testRootDisposable)
        wizard()
        projectRow.pick("Row unpaired")

        assertEquals(listOf("Internal Erlang SDK is not configured. Set it before picking this Elixir SDK."), validate())
    }

    fun testWhyAnEntryMadeNoSdkGoesByTheNameTyped() {
        refusedAsItsEntryMakesNoSdk(folder())

        base.name = "other"

        assertEquals(listOf("Project SDK: $NO_SDK_MADE", "other: $NO_SDK_MADE"), rows.rows.map { popupMessage(it.combo) })
    }

    fun testWhyAnEntryMadeNoSdkGoesWithItsLocation() {
        val location = folder()
        refusedAsItsEntryMakesNoSdk(location)
        toolManager.answersOnlyIn(Path.of(location))

        base.path = folder()

        val noSdk = JavaUiBundle.message("title.no.jdk.specified")
        assertEquals("what each row lacks now", listOf(noSdk, noSdk), rows.rows.map { popupMessage(it.combo) })
    }

    /** Opens the wizard at [location], whose pins make no SDK, and has Create refused for it on both rows. */
    private fun refusedAsItsEntryMakesNoSdk(location: String) {
        toolManager.pinsWhoseErlangIsGone()
        wizard(location)
        SdkFixtures.waitUntil("both rows hold the entry") { rows.rows.all { it.holdsEntry } }

        assertEquals(listOf("Project SDK: $NO_SDK_MADE"), validate())
        assertEquals(listOf("Project SDK: $NO_SDK_MADE", "demo: $NO_SDK_MADE"), rows.rows.map { popupMessage(it.combo) })
    }

    fun testTheSdkAddMakesIsTheOneCreateTakes() {
        val erlang = erlangForNext("Row Erlang", testRootDisposable)
        ScriptedFileChooserFactory(Asked(), elixirInstall("1.18.4", "27")).install(testRootDisposable)
        val opened = ScriptedSdkDialog(save = { sdk -> SdkFixtures.commitPairing(sdk, erlang) }).install(testRootDisposable).opened
        val before = ProjectJdkTable.getInstance().allJdks.toSet()
        wizard()

        projectRow.addFromDisk()

        val made = ProjectJdkTable.getInstance().allJdks.single { it !in before }
        assertEquals("the new SDK's page opened on it as new", listOf(ScriptedSdkDialog.Opened(made.name, made = true)), opened)
        assertEmpty(validate())
        dialogPanel.apply()
        assertSame(made, step.plannedSdks?.projectSdk)
        assertEquals("Row Erlang", storedErlangName(made))
    }

    @Suppress("KotlinMisorderedAssertEqualsArguments")
    fun testALocationIsPublishedForDetectionUntilTheWizardCloses() {
        wizard("")
        assertNull("a blank location publishes nothing", SdkDetectionContext.resolve())

        val first = folder()
        base.path = first
        assertEquals(Path.of(first), SdkDetectionContext.resolve())

        val second = folder()
        base.path = second
        assertEquals(Path.of(second), SdkDetectionContext.resolve())

        Disposer.dispose(wizardDisposable)
        assertNull("closing the wizard clears it", SdkDetectionContext.resolve())
    }

    fun testALocationChangeLooksUpTheNewLocationsEnvironment() {
        val lookedUp = mutableListOf<String>()
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            object : WslCompatService by MockWslCompatService() {
                override fun String.canonicalizeWslPrefix(): String = also { lookedUp += it }
            },
            testRootDisposable,
        )
        wizard()

        val moved = folder()
        base.path = moved

        // Off WSL every location is local, so the list cannot show the move; the lookup the list follows can.
        assertContainsElements(lookedUp.map(FileUtil::toSystemIndependentName), FileUtil.toSystemIndependentName(moved))
    }

    fun testALocationChangeAsksTheToolManagersAboutTheNewLocation() {
        wizard()
        val moved = folder()
        toolManager.pinsTheOffer()

        base.path = moved

        waitForEntry(moduleRow)
        assertContainsElements(toolManager.asked, Path.of(moved))
    }

    fun testAtAnUntrustedLocationThePinsAreListed() {
        toolManager.pinsTheOffer()
        val parent = FileUtil.createTempDirectory("newProject", null)

        untrusted(parent.toPath()) {
            // The wizard makes the location's folder, so it need not exist yet.
            wizard(File(parent, "hello").path)

            waitForEntry(projectRow)
        }
    }

    private fun folder(): String = FileUtil.createTempDirectory("newProject", null).path

    /** Opens the wizard's page at [location], for a project named "demo". */
    private fun wizard(location: String = folder()) {
        wizardDisposable = Disposer.newDisposable(testRootDisposable)
        base = NewProjectWizardBaseStep(RootNewProjectWizardStep(WizardContext(null, wizardDisposable)))
        base.path = location
        base.name = "demo"
        step = Step(base)
        dialogPanel = panel {
            base.setupUI(this)
            step.setupUI(this)
        }.apply { registerValidators(wizardDisposable) }
    }

    private fun validate(): List<String> = dialogPanel.validateAll().map { it.message }

    private companion object {
        const val ELIXIR = "Row A"
    }
}
