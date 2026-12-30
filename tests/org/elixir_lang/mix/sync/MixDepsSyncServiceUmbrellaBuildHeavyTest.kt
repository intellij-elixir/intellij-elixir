package org.elixir_lang.mix.sync

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.writtenFolder
import java.io.File

/**
 * An umbrella imported one module per app, so in no content root, in whose `_build` Mix builds its apps, their deps and
 * its consolidated protocols.
 */
class MixDepsSyncServiceUmbrellaBuildHeavyTest : MixDepsSyncServiceHeavyTestBase() {
    private lateinit var umbrella: VirtualFile
    private lateinit var alpha: VirtualFile

    fun testAnAppGetsTheUmbrellasConsolidatedLibrary() {
        umbrellaOfAlpha("", "_build/dev/consolidated")
        synced()

        assertEquals(listOf("${umbrella.url}/_build/dev/consolidated"), consolidatedOfAlpha())
    }

    fun testTheUmbrellasConsolidatedFolderMadeAfterASyncIsAddedToItsAppsLibrary() {
        umbrellaOfAlpha("", "_build/dev")
        synced()

        made("_build/dev/consolidated")

        assertEquals(listOf("${umbrella.url}/_build/dev/consolidated"), consolidatedOfAlpha())
    }

    fun testAnAppsConsolidatedFolderMadeAfterASyncIsAddedToItsLibrary() {
        umbrellaOfAlpha("", "_build/dev/lib/alpha")
        synced()

        made("_build/dev/lib/alpha/consolidated")

        assertEquals(listOf("${umbrella.url}/_build/dev/lib/alpha/consolidated"), consolidatedOfAlpha())
    }

    /** Each app compiled on its own leaves its own copy in the umbrella's `_build`; an app's library takes only its own. */
    fun testAnAppGetsOnlyItsOwnConsolidatedFolderInTheUmbrellasBuild() {
        umbrellaOfAlpha("", "_build/dev/lib/alpha/consolidated", "_build/dev/lib/beta/consolidated")
        synced()

        assertEquals(listOf("${umbrella.url}/_build/dev/lib/alpha/consolidated"), consolidatedOfAlpha())
    }

    /** Mix refuses an umbrella app whose folder isn't named for it, so the folder names an app whose `app:` can't be read. */
    fun testAnAppNamedThroughAnAttributeGetsOnlyItsOwnConsolidatedFolder() {
        umbrellaOfAlpha("", "_build/dev/lib/alpha/consolidated", "_build/dev/lib/beta/consolidated", app = "@app")
        synced()

        assertEquals(listOf("${umbrella.url}/_build/dev/lib/alpha/consolidated"), consolidatedOfAlpha())
    }

    fun testADepBuiltInTheUmbrellasBuildGetsItsClassRoot() {
        umbrellaOfAlpha(JASON, "deps/jason/lib", "_build/dev/lib")
        synced()

        made("_build/dev/lib/jason/ebin")

        assertEquals(listOf("${umbrella.url}/_build/dev/lib/jason/ebin"), classesOf("jason"))
    }

    /** `local` is beside the umbrella, in no content root, and Mix builds it in the umbrella's `_build`. */
    fun testAPathDepBuiltInTheUmbrellasBuildGetsItsClassRoot() {
        umbrellaOfAlpha("{:local, path: \"../../../local\"}", "_build/dev/lib")
        val local = File(umbrella.parent.path, "local")
        FileUtil.writeToFile(File(local, "mix.exs"), appMixExs("local", ""))
        File(local, "lib").mkdirs()
        writtenFolder(local)
        synced()
        assertNotEmpty(libraryNames().filter { it.startsWith("local [") })

        made("_build/dev/lib/local/ebin")

        assertEquals(listOf("${umbrella.url}/_build/dev/lib/local/ebin"), classesOf("local"))
    }

    fun testTheUmbrellasBuildDeletedAndMadeAgainResyncsItsDeps() {
        umbrellaOfAlpha(JASON, "deps/jason/lib", "_build/dev/lib/jason/ebin")
        synced()
        val ebin = "${umbrella.url}/_build/dev/lib/jason/ebin"
        assertEquals(listOf(ebin), classesOf("jason"))

        WriteAction.runAndWait<Throwable> { umbrella.findChild("_build")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        assertEmpty(classesOf("jason"))

        // Made on disk, then found, so the listener hears only `_build` made.
        File(umbrella.path, "_build/dev/lib/jason/ebin").mkdirs()
        VfsUtil.markDirtyAndRefresh(false, true, true, umbrella)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEquals(listOf(ebin), classesOf("jason"))
    }

    /** A fetch into the umbrella's deps re-plans its apps' consolidated library, as a whole sync plans it. */
    fun testAFetchIntoTheUmbrellasDepsPlansItsAppsConsolidatedLibrary() =
        plansAlphasConsolidatedLibrary { SyncRequest.DepsRoot(umbrella.findChild("deps")!!) }

    /** As above, for one dep fetched into it. */
    fun testADepFetchedIntoTheUmbrellasDepsPlansItsAppsConsolidatedLibrary() =
        plansAlphasConsolidatedLibrary { SyncRequest.DepRoot(umbrella.findFileByRelativePath("deps/jason")!!) }

    private fun plansAlphasConsolidatedLibrary(request: () -> SyncRequest) {
        umbrellaOfAlpha(JASON, "deps/jason/lib", "_build/dev/consolidated")

        val plan = MixSyncTestHelpers.runSuspendOnPooledThread { buildSyncPlan(project, coalesceRequests(listOf(request()))) }

        assertEquals(listOf(alpha.url), plan.consolidatedPlans.map { it.contentRootUrl })
    }

    /**
     * An umbrella with one app, `alpha`, its own module, its `app:` written as [app], declaring [deps], with [folders]
     * under the umbrella. The umbrella sits in a folder of its own, so a `path:` dep can be beside it.
     */
    private fun umbrellaOfAlpha(deps: String, vararg folders: String, app: String = ":alpha") {
        val umbrellaDir = File(createTempDir("build"), "umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), umbrellaMixExs("[apps_path: \"apps\"]"))
        FileUtil.writeToFile(
            File(umbrellaDir, "apps/alpha/mix.exs"),
            "defmodule Alpha.MixProject do\n  use Mix.Project\n\n  @app :alpha\n\n  def project do\n" +
                "    [app: $app, version: \"0.1.0\", deps: deps()]\n  end\n\n  defp deps, do: [$deps]\nend\n",
        )
        folders.forEach { File(umbrellaDir, it).mkdirs() }
        umbrella = writtenFolder(umbrellaDir)
        alpha = umbrella.findFileByRelativePath("apps/alpha")!!
        PsiTestUtil.addContentRoot(createModule("alpha"), alpha)
    }

    /** [path] made under the umbrella, a folder at a time, and the syncs that asks for run. */
    private fun made(path: String) {
        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(umbrella, path) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    private fun consolidatedOfAlpha(): List<String> = urlsOf(consolidatedLibraryName(project, alpha.url), OrderRootType.CLASSES)

    private fun classesOf(dep: String): List<String> =
        libraryNames().filter { it.startsWith("$dep [") }.flatMap { urlsOf(it, OrderRootType.CLASSES) }

    private companion object {
        const val JASON = "{:jason, \">= 0.0.0\"}"
    }
}
