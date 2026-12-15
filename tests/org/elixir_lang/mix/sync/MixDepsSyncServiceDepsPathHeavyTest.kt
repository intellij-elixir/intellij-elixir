package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PsiTestUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.Callable

/** An umbrella whose `deps_path:` names `vendor`, or comes to, as each scan of the project publishes it. */
class MixDepsSyncServiceDepsPathHeavyTest : MixDepsSyncServiceHeavyTestBase() {
    /**
     * The old `deps` is left beside the new deps path, and what Mix fetched only there is no dependency now. The umbrella
     * is no module's, as one imported one module per app, so its `mix.exs` edit syncs nothing itself.
     */
    fun testADepsPathEditRemovesTheLibrariesOnlyTheOldDepsGave() {
        val umbrellaDir = createTempDir("umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), umbrellaMixExs("[apps_path: \"apps\"]"))
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        File(umbrellaDir, "deps/stale/lib").mkdirs()
        File(umbrellaDir, "vendor/phoenix/lib").mkdirs()
        FileUtil.writeToFile(
            File(umbrellaDir, "apps/alpha/mix.exs"),
            "defmodule Alpha.MixProject do\n  use Mix.Project\n\n  def project do\n" +
                "    [app: :alpha, version: \"0.1.0\", deps: [{:phoenix, \">= 0.0.0\"}]]\n  end\nend\n",
        )
        val umbrella = writtenFolder(umbrellaDir)
        PsiTestUtil.addContentRoot(createModule("alpha"), umbrella.findFileByRelativePath("apps/alpha")!!)
        synced()
        val stale = libraryNames().filter { it.startsWith("stale [") }
        assertNotEmpty(stale)

        WriteAction.runAndWait<Throwable> {
            VfsUtil.saveText(umbrella.findChild("mix.exs")!!, umbrellaMixExs("[apps_path: \"apps\", deps_path: \"vendor\"]"))
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        SdkFixtures.waitUntil("the libraries only the old deps gave go") { libraryNames().none(stale::contains) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        assertEquals(
            listOf("${umbrella.url}/vendor/phoenix/lib"),
            libraryNames().filter { it.startsWith("phoenix [") }.flatMap(::sourcesOf).filter { it.startsWith("${umbrella.url}/") },
        )
    }

    /**
     * Open's own sync runs only where the libraries need it, so the first scan, with no set before it, asks for none. The
     * project's own conditions have scanned by now, so the first scan is a new one's.
     */
    fun testTheFirstScanSyncsNothing() {
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        // A library a whole sync sweeps, as an older version named it with no scope.
        val gone = "gone"
        WriteAction.runAndWait<Throwable> {
            val model = libraryTable().modifiableModel
            model.createLibrary(gone, MixLibraryKind).modifiableModel.let {
                it.addRoot("${umbrellaAVf.url}/deps/gone/lib", OrderRootType.SOURCES)
                it.commit()
            }
            model.commit()
        }

        val conditions = conditions(scope())

        runSuspendOnPooledThread { conditions.rescan() }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertContainsElements(libraryNames(), gone)
    }

    /** The first scan published, and the libraries synced from each umbrella's `deps`. */
    private fun synced() {
        rescan()
        project.service<MixDepsSyncService>().enqueue(SyncRequest.All)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        // The scan the sync's own root changes asked for, so none is left to run after a change a test makes.
        rescan()
    }

    private fun umbrellaMixExs(project: String): String =
        "defmodule UmbrellaA.MixProject do\n  use Mix.Project\n\n  def project do\n    $project\n  end\nend\n"

    private fun libraryTable() = LibraryTablesRegistrar.getInstance().getLibraryTable(project)

    private fun libraryNames(): List<String> =
        ReadAction.nonBlocking(Callable { libraryTable().libraries.mapNotNull { it.name } }).executeSynchronously()

    private fun sourcesOf(library: String): List<String> =
        ReadAction.nonBlocking(Callable {
            libraryTable().getLibraryByName(library)?.getUrls(OrderRootType.SOURCES)?.toList().orEmpty()
        }).executeSynchronously()

    /** A scope for services standing in for the project's own, ended with the test. */
    private fun scope(): CoroutineScope =
        project.service<ElixirCoroutineService>().supervisedChildScope("MixDepsSyncServiceDepsPathHeavyTest").also { scope ->
            Disposer.register(testRootDisposable) { scope.cancel() }
        }

    /** New conditions for the project, as at open: nothing published until their first scan. */
    private fun conditions(scope: CoroutineScope): ProjectSdkConditions =
        ProjectSdkConditions(project, scope).also { Disposer.register(testRootDisposable, it) }
}
