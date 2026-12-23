package org.elixir_lang.tool_manager

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.storedErlangHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangName
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.wslCompat

/**
 * "Configure from the tool manager" with no Erlang pinned:
 * the Elixir install's own SDKs decide. With none, a new one's page opens; with one, it is used as it is; with
 * several, none is.
 */
class ToolManagerErlangAskTest : HeavyTestCase() {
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

    fun testWithNoSdkOnTheInstallTheNewOnesPageOpens() {
        val erlang = registeredErlang("Tool manager registered Erlang", install("27", "27.3.4"))
        dialog = sdkDialog(erlang, testRootDisposable)

        configure(erlang = null)

        assertEquals(listOf(true), dialog.opened.map { it.made })
        val assigned = assignedSdk() ?: throw AssertionError("the new SDK is assigned")
        assertEquals(erlang.name, storedErlangName(assigned))
    }

    fun testACancelledPageRegistersAndAssignsNothing() {
        registeredErlang("Tool manager cancelled Erlang", install("27", "27.3.4"))
        val moduleSdkBefore = assignedSdk()

        configure(erlang = null)

        assertEmpty(elixirSdksOnTheInstall())
        assertEquals(moduleSdkBefore, assignedSdk())
    }

    fun testWithOneSdkOnTheInstallItIsUsed() {
        val existing = SdkFixtures.commitPairing(
            SdkFixtures.register(SdkFixtures.elixirSdk("Tool manager existing Elixir", elixirHome)),
            registeredErlang("Tool manager existing's Erlang", install("27", "27.3.4")),
        )
        registeredErlang("Tool manager other Erlang", install("26", "26.2.5"))

        configure(erlang = null)

        assertEmpty(dialog.opened)
        assertEquals(listOf(existing.name), elixirSdksOnTheInstall().map { it.name })
        assertEquals(existing.name, assignedSdk()?.name)
    }

    fun testWithSeveralSdksOnTheInstallNothingIsRegisteredAssignedOrAsked() {
        val onTheInstall = twoSdksOnTheInstall(elixirHome, "Tool manager")
        val recorded = RecordedChooser(testRootDisposable)
        val moduleSdkBefore = assignedSdk()

        configure(erlang = null)

        assertEmpty(recorded.chooserAsked)
        assertEmpty(dialog.opened)
        assertSameElements(elixirSdksOnTheInstall().map { it.name }, onTheInstall.map { it.name })
        assertEquals(moduleSdkBefore, assignedSdk())
    }

    fun testAPinnedErlangThatFailsToRegisterLeavesTheModule() {
        pairedElixir("Tool manager existing Elixir", elixirHome, registeredErlang("Tool manager existing's Erlang", install("27", "27.3.4")))
        val moduleSdkBefore = assignedSdk()

        // Installed by the tool manager's account, but with no `erl` to run.
        configure(erlang = pinnedAt(SdkFixtures.fakeHome("erlang/tool-manager-no-erl")))

        assertEmpty(dialog.opened)
        assertEquals(moduleSdkBefore, assignedSdk())
    }

    fun testModulesOnOneInstallShareOnePageWhenItIsCancelled() {
        registeredErlang("Tool manager once Erlang", install("27", "27.3.4"))

        configure(null, module, createModule("Tool manager another module"))

        assertSize(1, dialog.opened)
        assertEmpty(elixirSdksOnTheInstall())
    }

    fun testALaterModulesPinIsUsedWhenAnEarlierModuleOnTheInstallHasNone() {
        val pin = install("26", "26.2.5")
        val unpinned = elixirModule("Tool manager unpinned module")
        val pinned = elixirModule("Tool manager pinned module")

        configureAndWait(project, linkedMapOf(unpinned to onTheInstall(erlang = null), pinned to onTheInstall(pinnedAt(pin))))

        assertEmpty(dialog.opened)
        assertPairedWith(pin, unpinned, pinned)
    }

    fun testAPinThatFailsToRegisterDoesntTakeAnotherModulesPin() {
        val pin = install("26", "26.2.5")
        val first = elixirModule("Tool manager first pin module")
        val pinned = elixirModule("Tool manager second pin module")
        // Installed by the tool manager's account, but with no `erl` to run.
        val failing = pinnedAt(SdkFixtures.fakeHome("erlang/tool-manager-first-pin-no-erl"))

        configureAndWait(project, linkedMapOf(first to onTheInstall(failing), pinned to onTheInstall(pinnedAt(pin))))

        assertEmpty(dialog.opened)
        assertNull(assignedSdk(first))
        assertPairedWith(pin, pinned)
    }

    private fun onTheInstall(erlang: ToolEntry?): ToolManagerVersions = versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = erlang)

    private fun pinnedAt(home: String): ToolEntry = ToolEntry("26.2.5", home, true)

    /** Each of [modules] is assigned the install's one Elixir SDK, paired with the Erlang SDK at [erlangHome]. */
    private fun assertPairedWith(erlangHome: String, vararg modules: Module) {
        val sdk = elixirSdksOnTheInstall().singleOrNull() ?: throw AssertionError("one SDK on the install: ${elixirSdksOnTheInstall()}")
        assertTrue("paired with the pin: ${storedErlangHome(sdk)}", wslCompat.pathsEqualWslAware(storedErlangHome(sdk), erlangHome))
        modules.forEach { assertEquals(it.name, sdk.name, assignedSdk(it)?.name) }
    }

    /** [modules] share one tool manager config, so all name one Elixir install. */
    private fun configure(erlang: ToolEntry?, vararg modules: Module = arrayOf(module)) {
        val shared = onTheInstall(erlang)
        configureAndWait(project, modules.associateWith { shared })
    }

    private fun elixirSdksOnTheInstall(): List<Sdk> = elixirSdksAt(elixirHome)

    private fun assignedSdk(module: Module = this.module): Sdk? =
        ReadAction.computeBlocking<Sdk?, Throwable> { ElixirSdkLookup.resolve(module).sdk }
}
