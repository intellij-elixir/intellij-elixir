package org.elixir_lang.tool_manager

import com.intellij.openapi.project.ProjectManager
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.trust.ProjectTrust
import org.elixir_lang.trust.untrusted

/** Which tool managers may run for a project: none untrusted, the chosen one, or before a choice, each for an offer. */
class ToolManagerUseTest : HeavyTestCase() {
    private val a = FakeToolManager("a", "A")
    private val b = FakeToolManager("b", "B")

    override fun setUp() {
        super.setUp()
        FakeToolManager.install(testRootDisposable, a, b)
    }

    fun testAnUntrustedProjectAnswersUntrustedNotNone() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = true))

        val use = untrusted(project) { ToolManagerUse.of(project) }

        assertEquals(ToolManagerUse.Untrusted, use)
        assertEquals(listOf(null, emptyList<ElixirToolManager>()), listOf(use.chosen, use.pinReaders))
    }

    fun testChoosingNoneAnswersNone() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false, enabled = false))

        val use = ToolManagerUse.of(project)

        assertEquals(ToolManagerUse.None, use)
        assertEquals(listOf(null, emptyList<ElixirToolManager>()), listOf(use.chosen, use.pinReaders))
    }

    fun testOnceChosenOnlyTheChosenToolManagerRuns() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(b.name, environment = false))

        val use = ToolManagerUse.of(project)

        assertEquals(listOf(b, listOf(b)), listOf(use.chosen, use.pinReaders))
    }

    fun testAChoiceThatIsNotRegisteredAnswersNone() {
        toolManagerState(project).choose("gone", environment = true)

        assertEquals(ToolManagerUse.None, ToolManagerUse.of(project))
    }

    fun testUndecidedLetsEveryToolManagerListPins() {
        val use = ToolManagerUse.of(project)

        assertEquals(listOf(null, listOf(a, b)), listOf(use.chosen, use.pinReaders))
    }

    fun testTheDefaultProjectIsTrusted() {
        assertTrue(ProjectTrust.isTrusted(ProjectManager.getInstance().defaultProject))
    }
}
