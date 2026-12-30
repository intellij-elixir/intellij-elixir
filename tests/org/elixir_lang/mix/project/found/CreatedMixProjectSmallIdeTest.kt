package org.elixir_lang.mix.project.found

import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import java.nio.file.Path

/** Which Mix projects created in an open project get modules on a small IDE. */
class CreatedMixProjectSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testOnlyAProjectTheScanRuleLetsThroughGetsAModule() = assertOnlyAProjectTheScanRuleLetsThroughGetsAModule(tempPath())

    fun testAnAttachedUmbrellasAppsGetTheirModules() = assertAnAttachedUmbrellasAppsGetTheirModules(tempPath())

    private fun tempPath(): Path = createTempDir("created").toPath()
}
