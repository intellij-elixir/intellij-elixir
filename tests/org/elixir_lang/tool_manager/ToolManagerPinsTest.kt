package org.elixir_lang.tool_manager

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import javax.swing.JPanel

/** What a tool manager's pins make. */
class ToolManagerPinsTest : HeavyTestCase() {
    private lateinit var dialog: ScriptedSdkDialog
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var elixirHome: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        dialog = sdkDialog(erlang = null, testRootDisposable)
        elixirHome = elixirInstall("1.18.4", "27")
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    fun testAnErlangPinThatRegistersFindsTheModelPairedWithIt() {
        val pin = install("26", "26.2.5")

        val found = model(ToolEntry("26.2.5", pin, true)) as? PinsModel.Found ?: throw AssertionError("found")

        assertEmpty(dialog.opened)
        assertPairedWithErlangAt(found.sdk, pin)
        assertEquals(listOf(found.sdk.name), elixirSdksAt(elixirHome).map { it.name })
    }

    fun testWithNoErlangPinTheInstallsOneModelIsFound() {
        val existing = existingOnTheInstall()

        val found = model(erlang = null)

        assertEmpty(dialog.opened)
        assertEquals(PinsModel.Found(existing), found)
    }

    fun testWithNoErlangPinAndNoModelANewOnesPagePairsIt() {
        val erlang = registeredErlang("Pins page Erlang", install("27", "27.3.4"))
        dialog = sdkDialog(erlang, testRootDisposable)

        val found = model(erlang = null) as? PinsModel.Found ?: throw AssertionError("found")

        assertEquals(listOf(true), dialog.opened.map { it.made })
        assertEquals(erlang.name, storedErlangName(found.sdk))
        assertEquals(listOf(found.sdk.name), elixirSdksAt(elixirHome).map { it.name })
    }

    fun testWithNoErlangPinAndSeveralModelsTheyAreAllAnswered() {
        val onTheInstall = twoSdksOnTheInstall(elixirHome, "Pins")

        val several = model(erlang = null) as? PinsModel.Several ?: throw AssertionError("several")

        assertEmpty(dialog.opened)
        assertSameElements(several.sdks, onTheInstall)
    }

    fun testACancelledPageFindsNothingAndRegistersNothing() {
        registeredErlang("Pins cancelled Erlang", install("27", "27.3.4"))

        val cancelled = model(erlang = null)

        assertSize(1, dialog.opened)
        assertEquals(PinsModel.Cancelled, cancelled)
        assertEmpty(elixirSdksAt(elixirHome))
    }

    fun testAnSdkAddedToTheInstallWhileANewOneIsMadeIsFoundInstead() {
        lateinit var existing: Sdk

        val found = inBackground {
            ToolManagerPins.model(project, pins(erlang = null), JPanel()) { true.also { existing = existingOnTheInstall() } }
        }

        assertEmpty(dialog.opened)
        assertEquals(PinsModel.Found(existing), found)
    }

    fun testAnUninstalledErlangPinMatchesNoSdkOnTheInstall() {
        existingOnTheInstall()
        val pins = pins(erlang = ToolEntry("27.3", SdkFixtures.fakeHome("erlang/27.3"), false))

        assertEquals(PinsPlan.NotInstalled(PinnedTool.ERLANG, "27.3"), plan(pins))
        assertEquals(PinsModel.NotInstalled, model(pins))
    }

    fun testAnUninstalledElixirPinIsNamedBeforeAnUninstalledErlang() {
        val pins = versions(
            elixir = ToolEntry("1.19.0", SdkFixtures.fakeHome("elixir/1.19.0"), false),
            erlang = ToolEntry("27.3", SdkFixtures.fakeHome("erlang/27.3"), false),
        )

        assertEquals(PinsPlan.NotInstalled(PinnedTool.ELIXIR, "1.19.0"), plan(pins))
    }

    fun testAnInstalledErlangPinThatFailsToRegisterIsntReplacedByTheInstallsSdk() {
        existingOnTheInstall()

        assertEquals(PinsModel.Failed, model(ToolEntry("27.3.4", SdkFixtures.fakeHome("erlang/pins-no-erl"), true)))

        assertEmpty(dialog.opened)
    }

    /** The install's one Elixir SDK, paired with an Erlang no pin names. */
    private fun existingOnTheInstall(): Sdk =
        pairedElixir("Pins existing Elixir", elixirHome, registeredErlang("Pins existing's Erlang", install("27", "27.3.4")))

    private fun pins(erlang: ToolEntry?): ToolManagerVersions = versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = erlang)

    private fun plan(pins: ToolManagerVersions): PinsPlan? = inBackground { ToolManagerPins.plan(pins) }

    private fun model(erlang: ToolEntry?): PinsModel = model(pins(erlang))

    private fun model(pins: ToolManagerVersions): PinsModel = inBackground { ToolManagerPins.model(project, pins, JPanel()) }

    private fun <T> inBackground(action: suspend () -> T): T =
        runWithModalProgressBlocking(ModalTaskOwner.project(project), "Pins") { action() }
}
