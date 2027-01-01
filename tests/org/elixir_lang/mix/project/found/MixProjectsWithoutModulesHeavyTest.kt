package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.project.Project
import org.elixir_lang.Facet
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.mix.project.mixProject
import java.nio.file.Path
import kotlin.io.path.readText

/** What an open on IntelliJ IDEA does with the Mix projects that have no module in a project opened before, which was never asked about them. */
class MixProjectsWithoutModulesHeavyTest : HeavyTestCase() {
    /** An open dispatches to `Dispatchers.EDT`, which a `runBlocking` on the EDT would never reach. */
    override fun runInDispatchThread(): Boolean = false

    fun testAnUnseenMixExsAtAModulesRootGivesItTheFacetAndIsNotListed() {
        val folder = javaModules("java")
        folder.write(*mixProject("java"), *mixProject("java/backend"))

        folder.opened { project ->
            assertEquals(mapOf("java" to listOf("java")), folder.modules(project))
            assertTrue("java has the facet", hasFacet(project, "java"))
            assertIsAnElixirModuleWithItsMixFoldersMarked(moduleNamed(project, "java"))
            assertTrue("java's file has the facet", "<facet type=\"Elixir\"" in folder.path.resolve("java/java.iml").readText())
        }
    }

    fun testWithOnlyModulesRootsToGiveTheFacetALaterMixProjectIsNew() {
        val folder = javaModules("java")
        folder.write(*mixProject("java"))
        folder.modulesOnceOpened()

        folder.write(*mixProject("java/backend"))

        assertEquals(mapOf("java" to listOf("java"), "backend" to listOf("java/backend")), folder.modulesOnceOpened())
    }

    fun testAFacetRemovedByHandStaysRemoved() {
        val folder = javaModules("java", "tools")
        folder.write(*mixProject("java"), *mixProject("java/backend"))
        folder.opened { project -> FacetUtil.deleteFacet(read { FacetManager.getInstance(moduleNamed(project, "java")).getFacetByType(Facet.ID) }) }

        folder.write(*mixProject("tools"))

        folder.opened { project ->
            assertTrue("tools has the facet", hasFacet(project, "tools"))
            assertFalse("java has the facet again", hasFacet(project, "java"))
        }
    }

    fun testAModuleUntickedAtImportGetsNoFacet() {
        val folder = javaModules("java", "tools")
        folder.write(*mixProject("java/backend"))
        folder.opened { project ->
            folder.write(*mixProject("java"))
            importTicked(project, folder.inIde(""), "backend")
        }

        folder.write(*mixProject("tools"), *mixProject("java/extra"))

        folder.opened { project ->
            assertTrue("tools has the facet", hasFacet(project, "tools"))
            assertFalse("java has the facet", hasFacet(project, "java"))
        }
    }

    /** A folder cloned with its `.idea`, holding the Java modules [names], each in the folder of its name. */
    private fun javaModules(vararg names: String): ReopenedFolder = ReopenedFolder(createTempDir("without_modules").toPath()).apply {
        write(
            ".idea/modules.xml" to modulesXml(*names.map { "$it/$it.iml" }.toTypedArray()),
            *names.map { "$it/$it.iml" to moduleFile(JAVA_MODULE) }.toTypedArray(),
        )
    }

    private fun hasFacet(project: Project, module: String): Boolean =
        read { FacetManager.getInstance(moduleNamed(project, module)).getFacetByType(Facet.ID) != null }
}
