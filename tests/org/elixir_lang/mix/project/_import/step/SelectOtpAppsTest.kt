package org.elixir_lang.mix.project._import.step

import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.ImportWizard
import org.elixir_lang.mix.project._import.mixProjectIn
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.reroot
import org.elixir_lang.sdk.withProjectStructure

/** Which of the Mix projects found the import offers, and which of them Next takes. */
class SelectOtpAppsTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var workspace: VirtualFile

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        FakeToolManager().install(testRootDisposable)
        disableMixDepsCheck(testRootDisposable)
        workspace = tempDir.createVirtualDir("workspace")
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    fun testAMixProjectWithAModuleIsGreyedAndUnticked() {
        moduleAt("alpha", app("alpha"))
        moduleAt("another_name", app("beta"))
        app("gamma")

        val wizard = import().listApps()

        assertEquals(listOf("alpha", "beta", "gamma"), wizard.listed.sorted())
        assertEquals("greyed", listOf("alpha", "beta"), wizard.greyed.sorted())
        assertEquals("ticked", listOf("gamma"), wizard.ticked)
    }

    fun testAModuleRemovedOrRerootedInProjectStructureIsReadUnapplied() {
        val removed = moduleAt("alpha", app("alpha"))
        val moved = moduleAt("beta", app("beta"))
        val gamma = app("gamma")

        withProjectStructure {
            remove(removed)
            structure.reroot(moved, gamma)
            val wizard = import().listApps()

            assertEquals("greyed", listOf("gamma"), wizard.greyed)
            assertEquals("ticked", listOf("alpha", "beta"), wizard.ticked.sorted())
        }
    }

    fun testSelectAllDoesNotImportOneAgain() {
        moduleAt("alpha", app("alpha"))
        app("beta")
        val wizard = import().listApps()

        wizard.selectAll()

        assertTrue(wizard.apps.validate())
        assertEquals(listOf("beta"), wizard.selected)
    }

    fun testNoneLeftIsRefused() {
        moduleAt("alpha", app("alpha"))
        val wizard = import().listApps()

        val asItOpens = refusal(wizard)
        wizard.selectAll()

        assertEquals(listOf("Nothing found to import", "Nothing found to import"), listOf(asItOpens, refusal(wizard)))
    }

    fun testAGreyedRowsNameIsNoConflict() {
        moduleAt("shared", app("shared", "one"))
        app("shared", "two")
        val wizard = import().listApps()

        assertTrue("as it opens", wizard.apps.validate())
        wizard.selectAll()
        assertTrue("after Select All", wizard.apps.validate())
    }

    fun testInProjectStructureAMixProjectOfAnyModuleIsGreyed() {
        val java = moduleAt("java", app("alpha"), JAVA_MODULE)
        emptyModuleIn(app("beta"))
        val gamma = app("gamma")
        app("delta")

        withProjectStructure {
            add("gamma", ELIXIR_MODULE_TYPE_ID, gamma, empty = true)
            val wizard = import().listApps()
            assertEquals("greyed", listOf("alpha", "beta", "gamma"), wizard.greyed.sorted())
            assertEquals("ticked", listOf("delta"), wizard.ticked)

            remove(java)

            assertEquals("greyed once it is removed", listOf("beta", "gamma"), import().listApps().greyed.sorted())
        }
    }

    fun testTwoTickedAppsOfOneNameAreRefused() {
        app("shared", "one")
        app("shared", "two")

        assertFalse(import().listApps().apps.validate())
    }

    fun testAMixProjectAtAJavaModulesRootCanBeTicked() {
        moduleAt("java", app("alpha"), JAVA_MODULE)
        emptyModuleIn(app("beta"))

        val wizard = import().listApps()

        assertEmpty(wizard.greyed)
        assertEquals(listOf("alpha", "beta"), wizard.ticked.sorted())
    }

    /** The import of the workspace into the open project. */
    private fun import() = ImportWizard(project, workspace, testRootDisposable)

    /** What Next on the found apps is refused with. */
    private fun refusal(wizard: ImportWizard): String? = try {
        wizard.apps.validate()
        null
    } catch (e: ConfigurationException) {
        e.messageHtml.toString()
    }

    /** The Mix app [name] in the workspace's [folder]. */
    private fun app(name: String, folder: String = name): VirtualFile =
        mixProjectIn(VfsTestUtil.createDir(workspace, folder), name)
}
