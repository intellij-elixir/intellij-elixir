package org.elixir_lang.tool_manager

import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.toolManagerState
import javax.swing.JPanel

/** What a click on "Use mise" does. */
class UseToolManagerTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        toolManager.install(testRootDisposable)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    private fun use(environment: Boolean, target: PinsTarget) {
        val job = UseToolManager.use(project, toolManager, environment, listOf(target), JPanel(), "Use mise")
        SdkFixtures.waitUntil("the flow ends", timeoutMillis = 30_000) { job.isCompleted }
    }

    fun testItChoosesTheToolManagerOnceAndConfiguresTheTargets() {
        val app = elixirModule("app")
        val pins = toolManager.pinsTheOffer()
        val changes = settingsChanges(project, testRootDisposable) {}

        use(environment = true, PinsTarget.OfModule(app, pins))

        assertEquals(listOf(true, toolManager.name, true), toolManagerState(project).choice())
        assertEquals("times the settings changed", 1, changes.size)
        assertSame(elixirSdksAt(pins.elixir!!.installPath).single(), ModuleRootManager.getInstance(app).sdk)
    }

    fun testATargetThatIsntInstalledChoosesTheToolManagerAndMakesNothing() {
        val app = elixirModule("app")
        val pins = toolManager.pinsAnUninstalledErlang()

        val told = cantRunNotices(project) { use(environment = false, PinsTarget.OfModule(app, pins)) }

        assertEmpty(told)
        assertTrue(ToolManagerSettings.getInstance(project).isChosen(toolManager))
        assertEmpty(elixirSdksAt(pins.elixir!!.installPath))
    }
}
