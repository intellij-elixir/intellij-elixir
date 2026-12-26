package org.elixir_lang.tool_manager

import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.scanAfter
import org.elixir_lang.sdk.choice.settingsChanges
import org.elixir_lang.sdk.choice.shown
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.trust.untrusted
import java.nio.file.Path
import javax.swing.JComponent

/** Settings > Languages & Frameworks > Elixir > Tool Managers: the project's tool manager, chosen by the user. */
class ToolManagerConfigurableTest : HeavyTestCase() {
    private val a = FakeToolManager("a", "A")
    private val b = FakeToolManager("b", "B")
    private lateinit var configurable: ToolManagerConfigurable

    override fun setUp() {
        super.setUp()
        FakeToolManager.install(testRootDisposable, a, b)
        replaceToolManagerEnvironments(
            testRootDisposable,
            mapOf(a.name to ToolManagerEnvironmentResolver { _, _ -> ToolManagerEnvironment.Variables(emptyMap()) }),
        )
    }

    override fun tearDown() {
        try {
            if (::configurable.isInitialized) configurable.disposeUIResources()
        } finally {
            super.tearDown()
        }
    }

    fun testUndecidedSelectsNothingAndApplyWritesNothing() {
        val changes = settingsChanges(project, testRootDisposable) {}
        val page = page()

        assertEquals(emptyList<String>(), page.selected())
        assertFalse(configurable.isModified)
        configurable.apply()

        assertEquals(listOf(false, null), toolManagerState(project).choice().take(2))
        assertEquals("settings changes", 0, changes.size)
    }

    fun testSelectingNoneWhileUndecidedChoosesIt() {
        val page = page()

        page.waitFor(NONE).doClick()
        assertTrue(configurable.isModified)
        configurable.apply()

        assertEquals(listOf(true, null, false), toolManagerState(project).choice())
        configurable.reset()
        assertEquals(listOf(NONE), page.selected())
    }

    fun testResetWhileUndecidedSelectsNothingAgain() {
        val page = page()

        page.waitFor("A").doClick()
        configurable.reset()

        assertEquals(emptyList<String>(), page.selected())
        assertFalse(configurable.isModified)
    }

    /** The tool managers' buttons, None included, that are selected. */
    private fun JComponent.selected(): List<String> = listOf(NONE, "A", "B").filter { waitFor(it).isSelected }

    fun testSelectingNoneAfterAnotherChoosesNone() {
        val page = page()

        page.waitFor("A").doClick()
        page.waitFor(NONE).doClick()
        assertTrue(configurable.isModified)
        configurable.apply()

        assertEquals(listOf(true, null, false), toolManagerState(project).choice())
    }

    fun testAToolManagerThatIsNotInstalledIsDisabledWithNotFound() {
        b.installed = false
        val page = page()

        page.waitFor(NOT_FOUND) { it == NOT_FOUND }
        assertFalse(page.waitFor("B").isEnabled)
        assertTrue(page.waitFor("A").isEnabled)
    }

    fun testTheChosenToolManagerStaysSelectedWhenNotInstalled() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))
        a.installed = false
        val page = page()

        page.waitFor(NOT_FOUND) { it == NOT_FOUND }
        val shown = page.waitFor("A")
        assertEquals(listOf(true, false), listOf(shown.isSelected, shown.isEnabled))
        assertFalse(configurable.isModified)
    }

    fun testChoosingAToolManagerLeavesItsEnvironmentOff() {
        val page = page()

        page.waitFor("A").doClick()
        configurable.apply()

        assertEquals(listOf(true, a.name, false), toolManagerState(project).choice())
    }

    fun testTurningOnTheChosenToolManagersEnvironmentSavesIt() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))
        val page = page()

        page.waitFor(ENVIRONMENT_A).doClick()
        assertTrue(configurable.isModified)
        configurable.apply()

        assertEquals(listOf(true, a.name, true), toolManagerState(project).choice())
    }

    fun testTheEnvironmentIsEnabledOnlyWhileItsToolManagerIsSelected() {
        val page = page()
        val environment = page.waitFor(ENVIRONMENT_A)
        assertFalse("with nothing chosen", environment.isEnabled)

        page.waitFor("A").doClick()
        assertTrue("with A", environment.isEnabled)

        page.waitFor("B").doClick()
        assertFalse("with B", environment.isEnabled)

        page.waitFor(NONE).doClick()
        assertFalse("with None again", environment.isEnabled)
    }

    fun testChoosingNoneTurnsTheEnvironmentOff() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = true))
        val page = page()

        page.waitFor(NONE).doClick()
        configurable.apply()

        assertEquals(listOf(true, null, false), toolManagerState(project).choice())
        assertFalse(toolManagerState(project).appliesEnvironment(a.name))
    }

    fun testAnUntrustedProjectShowsTheSavedChoice() {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = true))

        untrusted(project) {
            val page = page()

            assertEquals(listOf(true, true), listOf(page.waitFor("A").isSelected, page.waitFor(ENVIRONMENT_A).isSelected))
        }
    }

    fun testAnUntrustedProjectShowsTheTrustNote() {
        untrusted(project) {
            page().waitFor(TRUST_NOTE) { it == TRUST_NOTE }
        }
    }

    fun testATrustedProjectShowsNoTrustNote() {
        val page = page()

        page.waitFor("A")
        assertNull(page.shown { it == TRUST_NOTE })
    }

    fun testApplyInAnUntrustedProjectStoresTheChoiceAndRunsNoToolManager() {
        untrusted(project) {
            chooseAAndApply()

            assertEquals(listOf(true, a.name, false), toolManagerState(project).choice())
            assertEquals(emptyList<Path>(), a.asked.toList())
        }
    }

    fun testTrustingAfterAnUntrustedApplyRunsTheChosenToolManager() {
        untrusted(project) { chooseAAndApply() }

        SdkFixtures.waitUntil("A is asked once the project is trusted") { a.asked.isNotEmpty() }
    }

    /** Chooses A on the page and applies it, then waits for the scan that the choice starts. */
    private fun chooseAAndApply() {
        PsiTestUtil.addContentRoot(elixirModule("app"), tempDir.createVirtualDir())
        val waitForScan = scanAfter(project, testRootDisposable)

        page().waitFor("A").doClick()
        waitForScan(configurable::apply)
    }

    /** The page, as Settings opens it: made, then reset to the saved settings. */
    private fun page(): JComponent {
        configurable = ToolManagerConfigurable(project)
        return configurable.createComponent().also { configurable.reset() }
    }
}

private const val NONE = "None"
private const val NOT_FOUND = "not found"
private const val ENVIRONMENT_A = "Use A's environment for Mix and the build"
private const val TRUST_NOTE = "This project isn't trusted, so A or B won't run until you trust it."
