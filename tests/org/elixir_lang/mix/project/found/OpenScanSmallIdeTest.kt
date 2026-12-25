package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.runInEdtAndGet
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures.Companion.storedName
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import java.nio.file.Path

/** Which Mix projects an open gives modules, in a project opened before on a small IDE. */
class OpenScanSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testAMixProjectAddedWhileClosedGetsItsModule() = assertAMixProjectAddedWhileClosedGetsItsModule(tempPath())

    fun testAProjectWhoseModuleFilesWereNotCommittedGetsItsModules() =
        assertUncommittedModuleFilesAreMadeAgain(tempPath()) { made ->
            assertNotNull("${made.name}'s Elixir facet", read { FacetManager.getInstance(made).getFacetByType(Facet.ID) })
        }

    fun testANewUmbrellaAppTakesItsUmbrellasFacetSdk() {
        val sdk = runInEdtAndGet { models.register("Umbrella Elixir", home = fakeHome("elixir/umbrella")) }

        assertANewUmbrellaAppTakes(
            tempPath(),
            { modules -> modules.forEach { ElixirSdkAssignment.assign(it, sdk) } },
        ) { beta -> assertEquals("beta's facet SDK", sdk.name, storedName(beta)) }
    }

    fun testANewUmbrellaAppInAModuleWithoutElixirTakesItsUmbrellasFacetSdk() {
        val sdk = runInEdtAndGet { models.register("Umbrella Elixir", home = fakeHome("elixir/umbrella")) }

        assertANewUmbrellaAppTakes(
            tempPath(),
            { modules ->
                modules.forEach { ElixirSdkAssignment.assign(it, sdk) }
                val hub = modules.first()
                val beta = "${hub.project.basePath}/apps/beta"
                val module = ModuleManager.getInstance(hub.project).newModule("$beta/beta.iml", "JAVA_MODULE")
                ModuleRootModificationUtil.updateModel(module) { it.addContentEntry(VfsUtil.createDirectories(beta)) }
            },
        ) { beta -> assertEquals("beta's facet SDK", sdk.name, storedName(beta)) }
    }

    fun testANewUmbrellaAppOfAnUmbrellaWithNoFacetSdkHasNone() = assertANewUmbrellaAppTakes(tempPath(), {}) { beta ->
        assertNotNull("beta's Elixir facet", read { FacetManager.getInstance(beta).getFacetByType(Facet.ID) })
        assertNull("beta's facet SDK", storedName(beta))
    }

    private fun tempPath(): Path = createTempDir("open_scan").toPath()
}
