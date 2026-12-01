package org.elixir_lang.tool_manager

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.tool_manager.mise.MiseToolManager
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ToolManagerSettingsStorageTest : PlatformTestCase() {
    private lateinit var projectDir: Path

    override fun setUp() {
        super.setUp()
        projectDir = Files.createTempDirectory("tool-manager-settings").toRealPath()
    }

    override fun tearDown() {
        try {
            projectDir.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    fun testTheOptInSavedForTheWholeProjectMovesToTheUsersWorkspace() {
        val idea = projectDir.resolve(".idea").createDirectories()
        idea.resolve("elixir.xml").writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <project version="4">
              <component name="ElixirToolManagerSettings">
                <option name="enabledManagers">
                  <set>
                    <option value="mise" />
                  </set>
                </option>
              </component>
            </project>
            """.trimIndent()
        )

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        assertTrue(ToolManagerSettings.getInstance(project).isChosen(MiseToolManager()))

        PlatformTestUtil.saveProject(project, true)

        val elixirXml = idea.resolve("elixir.xml")
        assertFalse(elixirXml.exists() && elixirXml.readText().contains("ElixirToolManagerSettings"))
        val workspaceXml = idea.resolve("workspace.xml").readText()
        assertTrue(workspaceXml, workspaceXml.contains("""<component name="ElixirToolManagerSettings">"""))
        assertTrue(workspaceXml, workspaceXml.contains("""<option name="toolManager" value="mise" />"""))
        assertFalse(workspaceXml, workspaceXml.contains("enabledManagers"))
    }

    fun testAnOldEnabledToolManagerBecomesTheChoice() {
        settingsFile(
            """
            <option name="enabledManagers"><set><option value="mise" /></set></option>
            <option name="environmentManagers"><set><option value="mise" /></set></option>
            """
        )

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        assertEquals(listOf(true, "mise", true), toolManagerState(project).choice())
        PlatformTestUtil.saveProject(project, true)
        val workspaceXml = projectDir.resolve(".idea/workspace.xml").readText()
        assertTrue(workspaceXml, workspaceXml.contains("""<option name="toolManager" value="mise" />"""))
        assertFalse(workspaceXml, workspaceXml.contains("enabledManagers"))
        assertFalse(workspaceXml, workspaceXml.contains("environmentManagers"))
    }

    fun testTwoOldEnabledToolManagersLeaveItUndecided() {
        settingsFile("""<option name="enabledManagers"><set><option value="asdf" /><option value="mise" /></set></option>""")

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        assertEquals(listOf(false, null), toolManagerState(project).choice().take(2))
        assertFalse(ToolManagerSettings.getInstance(project).isChosen(MiseToolManager()))
    }

    fun testAnOldEnvironmentAloneLeavesItUndecided() {
        settingsFile("""<option name="environmentManagers"><set><option value="mise" /></set></option>""")

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        assertEquals(listOf(false, null, false), toolManagerState(project).choice())
    }

    fun testANameSavedWithoutAChoiceIsNotChosen() {
        settingsFile(
            """
            <option name="environment" value="true" />
            <option name="toolManager" value="mise" />
            """
        )

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        val settings = ToolManagerSettings.getInstance(project)
        val mise = MiseToolManager()
        assertEquals(listOf(false, null, false), listOf(settings.isChosen(mise), settings.chosen, settings.isEnvironmentEnabled(mise)))
    }

    fun testAChosenToolManagerSurvivesASaveAndALoad() {
        val opened = Disposer.newDisposable(testRootDisposable)
        val first = PlatformTestUtil.loadAndOpenProject(projectDir, opened)
        ToolManagerSettings.adopt(first, ToolManagerOptIns(MiseToolManager.NAME, environment = true))
        PlatformTestUtil.saveProject(first, true)
        Disposer.dispose(opened)

        val project = PlatformTestUtil.loadAndOpenProject(projectDir, testRootDisposable)

        assertEquals(listOf(true, "mise", true), toolManagerState(project).choice())
    }

    /** The project's `.idea/` file [name], holding the tool manager settings' [options]. */
    private fun settingsFile(options: String, name: String = "workspace.xml") {
        projectDir.resolve(".idea").createDirectories().resolve(name).writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <project version="4">
              <component name="ElixirToolManagerSettings">
                $options
              </component>
            </project>
            """.trimIndent()
        )
    }
}
