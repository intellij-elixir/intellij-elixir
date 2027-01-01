package org.elixir_lang.mix.project.found

import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import java.nio.file.Path

/** What each answer does with the Mix projects that have no module, on a small IDE. */
class MixProjectsWithoutModulesSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testAddModulesMakesEachAModuleWithTheFacetAndLeavesTheOneAroundItsOwn() {
        val folder = webWithTwoMixProjects(tempPath())

        folder.opened { project ->
            answerOffer(project, ADD_MODULES)

            assertEquals(
                mapOf("web" to listOf("web"), "admin" to listOf("web/admin"), "web_elixir" to listOf("web/elixir")),
                folder.modules(project),
            )
            for (module in listOf("web", "admin", "web_elixir")) assertTrue("$module has the facet", hasFacet(project, module))
            assertNull("the notice", offered(project))
        }
    }

    fun testLeaveAsTheyAreMakesNothing() {
        val folder = webWithTwoMixProjects(tempPath())

        folder.opened { project ->
            answerOffer(project, LEAVE_AS_THEY_ARE)

            assertEquals(mapOf("web" to listOf("web")), folder.modules(project))
            assertTrue("web has the facet", hasFacet(project, "web"))
        }
        folder.opened { project -> assertNull("the notice at the reopen", offered(project)) }
    }

    private fun tempPath(): Path = createTempDir("without_modules").toPath()
}
