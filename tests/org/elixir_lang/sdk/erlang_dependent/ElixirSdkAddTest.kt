package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.wsl.wslCompat
import java.util.concurrent.Callable
import java.util.function.Consumer
import javax.swing.JPanel
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** Adding an Elixir SDK through `ProjectSdksModel.doAdd`, as both families' SDK pages and every SDK combo's Add do. */
class ElixirSdkAddTest : PlatformTestCase() {
    private val asked = Asked()
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var elixirHome: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        elixirHome = elixirInstall("1.18.4", "27")
        asked.recordMessages(testRootDisposable)
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheElixirInstallIsAskedBeforeTheErlang() {
        val model = model(registeredErlang("Add first Erlang", "27.3.4"), registeredErlang("Add second Erlang", "26.2.5"))
        script(ScriptedErlangStep.pick("Add second Erlang"))

        add(model)

        assertEquals(listOf("home", "erlang"), asked.events)
    }

    fun testOneRegisteredErlangIsStillAsked() {
        val model = model(registeredErlang("Add only Erlang", "27.3.4"))
        val step = script(ScriptedErlangStep.pick("Add only Erlang"))

        add(model)

        assertEquals("one Erlang SDK is offered, not used silently", listOf("home", "erlang"), asked.events)
        assertEquals(listOf("Add only Erlang"), step.offered.single().mapNotNull { it.sdk?.name })
    }

    fun testNoErlangSdkOffersInstallsInTheStep() {
        val install = install("28", "28.1")
        val step = script(ScriptedErlangStep.pickInstall(install), installs = listOf(install))

        add(model())

        assertEquals(listOf("home", "erlang"), asked.events)
        assertEquals(listOf(install), step.offered.single().map { it.home })
    }

    fun testAnInstallPickedIsInTheTableAndTheModel() {
        val install = install("28", "28.1")
        script(ScriptedErlangStep.pickInstall(install), installs = listOf(install))
        val model = model()

        add(model)

        val registered = tableSdksAt(install).single()
        assertTrue("the model holds the registered SDK, so its Apply updates rather than adds it", registered in model.projectSdks.keys)
    }

    fun testTheNewSdkResolvesItsErlangWithNoModel() {
        val install = install("28", "28.1")
        script(ScriptedErlangStep.pickInstall(install), installs = listOf(install))

        val elixirSdk = addedSdk(model())

        // The wizard's, the import step's and the banner's combos look the pairing up with no model.
        val resolved = ReadAction.nonBlocking(Callable { ErlangSdkResolver.getInstance().resolveErlangSdk(elixirSdk, null) })
            .executeSynchronously()
        assertSame(tableSdksAt(install).single(), resolved)
    }

    fun testApplyingTheModelKeepsOneInstallPickedErlang() {
        val install = install("28", "28.1")
        script(ScriptedErlangStep.pickInstall(install), installs = listOf(install))
        val model = model()
        add(model)

        model.apply()

        assertEquals("applying updates the Erlang SDK already in the table", 1, tableSdksAt(install).size)
    }

    fun testPickingAPairedErlangMakesASecondUniquelyNamedModel() {
        val erlang = registeredErlang("Add shared Erlang", "27.3.4")
        val model = model(erlang)
        val pick = ScriptedErlangStep.pick("Add shared Erlang")
        val step = script(pick, pick, pick, homes = listOf(elixirHome, elixirHome, elixirHome))

        // Nothing uses the install between Adds, so the sweep the last Add's release started may forget it, and each Add
        // re-reads it. Its OTP major is seeded again once that sweep has run.
        val added = List(3) {
            SdkFixtures.watchSettles("the last Add's sweep runs before the seed")
            seedElixirVersions(elixirHome, "1.18.4", "27")
            addedSdk(model)
        }

        assertTrue(
            "the first add is only in the dialog's model, and pairing with its Erlang again is a second Model",
            step.offered[1].single { it.sdk?.name == "Add shared Erlang" }.pickable,
        )
        assertEquals(listOf(erlang.name, erlang.name, erlang.name), added.map { (it.sdkAdditionalData as SdkAdditionalData).getErlangSdkName() })
        assertEquals(
            listOf("Elixir 1.18.4-otp-27 (Erlang 27.3.4)", "Elixir 1.18.4-otp-27 (Erlang 27.3.4) (2)", "Elixir 1.18.4-otp-27 (Erlang 27.3.4) (3)"),
            added.map(Sdk::getName),
        )
    }

    fun testThePairingIsThePick() {
        val picked = registeredErlang("Add picked Erlang", "26.2.5")
        val model = model(registeredErlang("Add unpicked Erlang", "27.3.4"), picked)
        script(ScriptedErlangStep.pick("Add picked Erlang"))

        val data = addedSdk(model).sdkAdditionalData as SdkAdditionalData

        assertEquals("Add picked Erlang", data.getErlangSdkName())
        assertTrue(wslCompat.pathsEqualWslAware(picked.homePath, data.getErlangSdkHomePath()))
    }

    fun testCancelAtTheErlangStepCreatesNothing() {
        val install = install("28", "28.1")
        script(ScriptedErlangStep.cancel, installs = listOf(install))
        val model = model(registeredErlang("Add cancelled Erlang", "27.3.4"))
        val modelBefore = model.projectSdks.keys.toSet()

        assertNull("the callback is not called", add(model))

        assertEquals(listOf("home", "erlang"), asked.events)
        assertEquals(modelBefore, model.projectSdks.keys.toSet())
        assertEmpty(tableSdksAt(install))
    }

    fun testAMismatchedPickOffersAnotherElixirInstall() {
        val otp26Elixir = elixirInstall("1.17.3", "26")
        val model = model(registeredErlang("Add OTP 26 Erlang", "26.2.5"))
        script(ScriptedErlangStep.back(26), ScriptedErlangStep.pick("Add OTP 26 Erlang"), homes = listOf(elixirHome, otp26Elixir))

        val elixirSdk = addedSdk(model)

        assertEquals("the link goes back to the Elixir install", listOf("home", "erlang", "home", "erlang"), asked.events)
        assertTrue(wslCompat.pathsEqualWslAware(otp26Elixir, elixirSdk.homePath))
        assertEquals("Add OTP 26 Erlang", (elixirSdk.sdkAdditionalData as SdkAdditionalData).getErlangSdkName())
    }

    fun testTheSecondSdkOnAnInstallIsNamedWithItsErlang() {
        val model = model(registeredErlang("Add first install Erlang", "27.3.4"), registeredErlang("Add second install Erlang", "26.2.5"))
        model.addSdk(ProjectJdkImpl("Elixir 1.18.4-otp-27", ElixirSdkType.instance, elixirHome, null))
        script(ScriptedErlangStep.pick("Add second install Erlang"))

        assertEquals("Elixir 1.18.4-otp-27 (Erlang 26.2.5)", addedSdk(model).name)
        assertNotNull("the SDK already on the install keeps its name", model.findSdk("Elixir 1.18.4-otp-27"))
    }

    fun testTheFirstSdkOnAnInstallIsNamedAfterItsErlang() {
        val model = model(registeredErlang("Add only install Erlang", "27.3.4"))
        script(ScriptedErlangStep.pick("Add only install Erlang"))

        assertEquals("Elixir 1.18.4-otp-27 (Erlang 27.3.4)", addedSdk(model).name)
    }

    /** The step releases the homes it read as it returns, so a sweep can land before the new SDK is named. */
    fun testTheSdkIsNamedAfterItsErlangWhenASweepLandsAsTheStepReturns() {
        val model = model(registeredErlang("Add swept Erlang", "27.3.4"))
        script(ScriptedErlangStep.pick("Add swept Erlang")) { stepHolds ->
            Disposer.dispose(stepHolds)
            SdkFixtures.watchSettles("precondition: the sweep the step's release starts finishes")
        }

        assertEquals("Elixir 1.18.4-otp-27 (Erlang 27.3.4)", addedSdk(model).name)
    }

    fun testAModelNamedThroughTheErlangStepIsMarked() {
        val model = model(registeredErlang("Add marked Erlang", "27.3.4"))
        script(ScriptedErlangStep.pick("Add marked Erlang"))

        assertTrue((addedSdk(model).sdkAdditionalData as SdkAdditionalData).isNamedByPlugin())
    }

    fun testPathSetupKeepsTheMarkerAndTheSuppressFlag() {
        val erlang = registeredErlang("Add set up Erlang", "27.3.4")
        val elixirSdk = SdkFixtures.register(SdkFixtures.elixirSdk("Add set up Elixir", elixirHome))
        // A pairing that no longer resolves, so the set-up pairs with the Erlang it is handed.
        SdkFixtures.commit(
            elixirSdk,
            SdkAdditionalData(SdkFixtures.erlangSdk("Add gone Erlang", "/fake/erlang/gone"), elixirSdk).apply {
                setNamedByPlugin(true)
                setSuppressOtpMismatchWarning(true)
            },
        )
        elixirSdk.putUserData(Type.ERLANG_SDK_KEY, erlang)

        ElixirSdkType.instance.setupSdkPaths(elixirSdk)

        val data = SdkFixtures.persistedElixirData(elixirSdk)!!
        assertEquals("precondition: paired with the Erlang handed", erlang.name, data.getErlangSdkName())
        assertTrue("the suppress flag", data.isSuppressOtpMismatchWarning())
        assertTrue("the marker", data.isNamedByPlugin())
    }

    fun testOnProjectStructureTheErlangStepIsNotAsked() {
        onProjectStructure()
        val model = model(registeredErlang("Add skipped Erlang", "27.3.4"))
        script(ScriptedErlangStep.pick("Add skipped Erlang"))
        val tableBefore = ProjectJdkTable.getInstance().allJdks.toSet()

        val elixirSdk = addedSdk(model)

        assertEquals("the new SDK's page pairs it", listOf("home"), asked.events)
        assertTrue(wslCompat.pathsEqualWslAware(elixirHome, elixirSdk.homePath))
        assertNull(elixirSdk.sdkAdditionalData)
        assertEquals("Elixir 1.18.4-otp-27", elixirSdk.name)
        assertEquals(tableBefore, ProjectJdkTable.getInstance().allJdks.toSet())
    }

    fun testOnProjectStructureASecondSdkOnAnInstallGetsTheUniqueName() {
        onProjectStructure()
        val model = model(registeredErlang("Add second skipped Erlang", "27.3.4"))
        model.addSdk(ProjectJdkImpl("Elixir 1.18.4-otp-27", ElixirSdkType.instance, elixirHome, null))
        script(ScriptedErlangStep.pick("Add second skipped Erlang"))

        val elixirSdk = addedSdk(model)

        assertEquals(listOf("home"), asked.events)
        assertEquals("Elixir 1.18.4-otp-27 (2)", elixirSdk.name)
    }

    fun testOnASmallIdeTheErlangStepIsStillAsked() {
        SdkFixtures.asSmallIde(testRootDisposable)
        val model = model(registeredErlang("Add small IDE Erlang", "27.3.4"))
        script(ScriptedErlangStep.pick("Add small IDE Erlang"))

        val elixirSdk = addedSdk(model)

        assertEquals(listOf("home", "erlang"), asked.events)
        assertEquals("Add small IDE Erlang", (elixirSdk.sdkAdditionalData as SdkAdditionalData).getErlangSdkName())
    }

    fun testCancellingTheElixirSetupProgressLeavesTheErlangRegisteredAndUnpaired() {
        val install = install("28", "28.1")
        script(ScriptedErlangStep.pickInstall(install), installs = listOf(install))
        val model = model()

        // What the platform's callback does when its "Configuring SDK" progress is cancelled: adds nothing.
        ElixirSdkType.instance.showCustomCreateUI(model, JPanel(), null, Consumer {})

        val registered = tableSdksAt(install).single()
        assertTrue(registered in model.projectSdks.keys)
        assertTrue("no Elixir SDK was added", model.sdks.none { it.sdkType is ElixirSdkType })
    }

    private fun onProjectStructure() = ProjectStructureFake.install(project, testRootDisposable)

    /** The step answering [answers] with [installs] found, and every home chooser picking the next of [homes]. */
    private fun script(
        vararg answers: StepAnswer,
        installs: List<String> = emptyList(),
        homes: List<String> = listOf(elixirHome),
        beforeAnswer: (stepHolds: Disposable) -> Unit = {},
    ): ScriptedErlangStep {
        ScriptedFileChooserFactory(asked, *homes.toTypedArray()).install(testRootDisposable)
        return ScriptedErlangStep(asked, *answers, installs = installs, beforeAnswer = beforeAnswer).install(testRootDisposable)
    }

    /** The SDK the platform's callback was handed, or null when it was not called. */
    private fun add(model: ProjectSdksModel): Sdk? {
        var added: Sdk? = null
        model.doAdd(JPanel(), ElixirSdkType.instance) { added = it }
        return added
    }

    private fun addedSdk(model: ProjectSdksModel): Sdk = add(model) ?: throw AssertionError("the callback was handed no Elixir SDK")
}
