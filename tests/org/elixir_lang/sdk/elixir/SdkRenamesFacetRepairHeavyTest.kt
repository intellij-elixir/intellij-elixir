package org.elixir_lang.sdk.elixir

import com.intellij.testFramework.common.runAll
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures

/** On a small IDE, a project opened with its facet on an Elixir SDK's old name. */
class SdkRenamesFacetRepairHeavyTest : SmallIdeFacetHeavyTestCase() {
    override fun setUp() {
        super.setUp()
        SdkFixtures.clearRenames()
    }

    override fun tearDown() = runAll(
        { SdkFixtures.clearRenames() },
        { super.tearDown() },
    )

    fun testAFacetNamingARenamedSdkIsRepaired() {
        models.register("Facet repair old")
        SdkFixtures.renameInTable("Facet repair old", "Facet repair new")
        FacetModelFixtures.nameFacet(module, "Facet repair old")

        runSuspendOnPooledThread { SdkRenamesRepair.repair(project) }

        assertEquals("Facet repair new", FacetModelFixtures.storedName(module))
    }

    /** At the rename the old name can only mean the SDK renamed, so an open project's facet follows it to the new name. */
    fun testAnOpenProjectsFacetFollowsARenameWhoseOldNameIsTakenAgain() {
        val renamed = models.register("Facet open old")
        FacetModelFixtures.nameFacet(module, "Facet open old")

        SdkFixtures.renameInTable("Facet open old", "Facet open new")
        models.register("Facet open old")

        assertEquals("Facet open new", FacetModelFixtures.storedName(module))
        assertSame("the facet supplies the renamed SDK", renamed, FacetModelFixtures.facet(module).sdk)
    }
}
