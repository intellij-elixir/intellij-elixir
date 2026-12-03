package org.elixir_lang.tool_manager

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.jps.shared.tool_manager.ToolManagerSettingsState
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.TOOL_MANAGER_PROBE
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.keepToolManagerSettings
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.trust.untrusted
import java.nio.file.Files
import java.nio.file.Path

/**
 * The environment the plugin's processes get from the tool managers: the project's settings, and the opt-ins a wizard's
 * chooser ticked but has not adopted yet, since a wizard starts `mix` before it adopts them.
 */
class ToolManagerProcessEnvironmentTest : PlatformTestCase() {
    private lateinit var saved: ToolManagerSettingsState
    private lateinit var workDir: Path
    private val askedAbout = mutableListOf<Path>()

    override fun setUp() {
        super.setUp()
        FakeToolManager(MANAGER).install(testRootDisposable)
        saved = keepToolManagerSettings(project, testRootDisposable)
        workDir = Files.createTempDirectory("tool-manager-work-dir").toRealPath()
        replaceToolManagerEnvironments(
            testRootDisposable,
            mapOf(MANAGER to ToolManagerEnvironmentResolver { dir, _ ->
                askedAbout.add(dir)
                ToolManagerEnvironment.Variables(TOOL_MANAGER_PROBE)
            }),
        )
    }

    override fun tearDown() {
        try {
            workDir.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    fun testAPendingOptInAppliesItsManagersEnvironmentBeforeAnyProjectHasIt() {
        assertEquals(TOOL_MANAGER_PROBE, variables(toolManagerEnvironment(null, ToolManagerOptIns(MANAGER, environment = true))))
    }

    fun testAPendingOptInWithoutItsEnvironmentAppliesNone() {
        assertEquals(emptyMap<String, String>(), variables(toolManagerEnvironment(null, ToolManagerOptIns(MANAGER, environment = false))))
    }

    fun testWithNothingPendingTheProjectsOwnSettingsApply() {
        toolManagerState(project).choose(MANAGER, environment = true)

        assertEquals(TOOL_MANAGER_PROBE, variables(toolManagerEnvironment(project)))
    }

    fun testAPendingOptInAppliesOnTopOfTheProjectsSettings() {
        assertEquals(TOOL_MANAGER_PROBE, variables(toolManagerEnvironment(project, ToolManagerOptIns(MANAGER, environment = true))))
    }

    fun testAPendingOptInIsNotSaved() {
        variables(toolManagerEnvironment(project, ToolManagerOptIns(MANAGER, environment = true)))

        assertEquals(saved.choice(), toolManagerState(project).choice())
    }

    fun testTheToolManagerIsAskedAboutTheFolderGivenInsteadOfTheWorkingDirectory() {
        val folder = Files.createTempDirectory(workDir, "location")

        variables(toolManagerEnvironment(null, ToolManagerOptIns(MANAGER, environment = true), folder))

        assertEquals(listOf(folder), askedAbout)
    }

    fun testWithNoFolderGivenTheToolManagerIsAskedAboutTheWorkingDirectory() {
        variables(toolManagerEnvironment(null, ToolManagerOptIns(MANAGER, environment = true)))

        assertEquals(listOf(workDir), askedAbout)
    }

    fun testAnUntrustedProjectGetsNoToolManagerEnvironment() {
        toolManagerState(project).choose(MANAGER, environment = true)

        assertEquals(emptyMap<String, String>(), untrusted(project) { variables(toolManagerEnvironment(project)) })
    }

    fun testAnUntrustedProjectIgnoresPendingOptIns() {
        val pending = ToolManagerOptIns(MANAGER, environment = true)

        assertEquals(emptyMap<String, String>(), untrusted(project) { variables(toolManagerEnvironment(project, pending)) })
    }

    fun testAResolverMadeWhileTrustedAsksNoToolManagerOnceTheProjectIsUntrusted() {
        toolManagerState(project).choose(MANAGER, environment = true)
        val environment = toolManagerEnvironment(project)

        assertEquals(emptyMap<String, String>(), untrusted(project) { variables(environment) })
        assertEquals(emptyList<Path>(), askedAbout)
    }

    fun testAChoiceThatIsNotRegisteredGetsNoEnvironment() {
        FakeToolManager("other").install(testRootDisposable)
        toolManagerState(project).choose(MANAGER, environment = true)

        assertEquals(emptyMap<String, String>(), variables(toolManagerEnvironment(project)))
    }

    private fun variables(environment: ToolManagerEnvironmentResolver?): Map<String, String> =
        toolManagerVariables(environment, workDir, emptyMap())
}

private const val MANAGER = "fake"
