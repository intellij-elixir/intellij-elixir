package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.workspaceModel.ide.JpsProjectLoadingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.HeldJpsLoad
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.Callable

/**
 * A project whose `deps_path:` names `vendor`, or comes to, as each scan of the project publishes it. Each row on `vendor`
 * has a twin on the `deps` a project with no `deps_path:` keeps its deps in.
 */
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

    /** A content root with no `mix.exs`, added after the first scan, moves no project's deps, so it syncs nothing. */
    fun testAContentRootAddedAfterTheFirstScanSyncsNothing() {
        solo("vendor")
        synced()
        rescan()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        // A library a whole sync sweeps, as an older version named it with no scope.
        seedLibrary("gone", "${umbrellaAVf.url}/deps/gone/lib")

        PsiTestUtil.addContentRoot(createModule("plain"), writtenFolder(createTempDir("plain")))
        rescan()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertContainsElements(libraryNames(), "gone")
    }

    /** A folder made above the deps path, as a fetch makes `vendor` for `vendor/deps`, gives the deps in it their libraries. */
    fun testAFolderMadeAboveTheDepsPathAddsItsDepsLibraries() {
        val solo = solo("vendor/deps", made = false)
        synced()

        File(solo.path, "vendor/deps/jason/lib").mkdirs()
        VfsUtil.markDirtyAndRefresh(false, true, true, solo)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEquals(listOf("${solo.url}/vendor/deps/jason/lib"), jasonSources())
    }

    fun testDeletingAFolderAboveTheDepsPathRemovesItsLibraries() = deletingFromTheDepsPath("vendor/deps", "vendor")

    /**
     * A folder removed above a deps path two projects share, and above only one of them, removes the libraries the other
     * took from it, as its `deps_path:` still names it.
     */
    fun testDeletingAFolderAboveASharedDepsPathAndOneOfItsProjectsRemovesTheOthersLibraries() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(File(dir, "inner/p1/mix.exs"), appMixExs("p1", "deps_path: \"../deps\", deps: [{:jason, \">= 0.0.0\"}]"))
        FileUtil.writeToFile(File(dir, "p2/mix.exs"), appMixExs("p2", "deps_path: \"../inner/deps\", deps: [{:jason, \">= 0.0.0\"}]"))
        File(dir, "inner/deps/jason/lib").mkdirs()
        val folder = writtenFolder(dir)
        PsiTestUtil.addContentRoot(createModule("p1"), folder.findFileByRelativePath("inner/p1")!!)
        PsiTestUtil.addContentRoot(createModule("p2"), folder.findChild("p2")!!)
        synced()
        assertContainsElements(jasonSources(), "${folder.url}/inner/deps/jason/lib")

        WriteAction.runAndWait<Throwable> { folder.findChild("inner")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEmpty(libraryNames().filter { it.startsWith("jason [") && it.endsWith("/p2]") })
    }

    fun testDeletingTheDepsPathRemovesItsLibraries() = deletingFromTheDepsPath("vendor", "vendor")

    fun testDeletingDepsRemovesItsLibraries() = deletingFromTheDepsPath(null, "deps")

    fun testDeletingADepFromTheDepsPathRemovesItsLibrary() = deletingFromTheDepsPath("vendor", "vendor/jason")

    fun testDeletingADepFromDepsRemovesItsLibrary() = deletingFromTheDepsPath(null, "deps/jason")

    fun testCreatingADepInTheDepsPathAddsItsLibrary() = creatingInTheDepsPath("vendor", "jason/lib")

    fun testCreatingADepInDepsAddsItsLibrary() = creatingInTheDepsPath(null, "jason/lib")

    fun testASourceFolderMadeInADepInTheDepsPathResyncsIt() = creatingInTheDepsPath("vendor", "jason/src", "jason/lib")

    fun testASourceFolderMadeInADepInDepsResyncsIt() = creatingInTheDepsPath(null, "jason/src", "jason/lib")

    fun testADepFetchedIntoTheDepsPathBeforeTheFirstScanGetsItsLibraryOnceItPublishes() = fetchedBeforeTheFirstScan("vendor")

    fun testADepFetchedIntoDepsBeforeTheFirstScanGetsItsLibraryOnceItPublishes() = fetchedBeforeTheFirstScan(null)

    /** An umbrella app's own `deps` is a leftover, as Mix keeps the app's deps in the umbrella's. */
    fun testDeletingAnUmbrellaAppsLeftoverDepsRemovesItsLibraries() {
        val umbrellaDir = createTempDir("umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), umbrellaMixExs("[apps_path: \"apps\"]"))
        FileUtil.writeToFile(File(umbrellaDir, "apps/alpha/mix.exs"), appMixExs("alpha", ""))
        File(umbrellaDir, "apps/alpha/deps/old/lib").mkdirs()
        val umbrella = writtenFolder(umbrellaDir)
        val alpha = umbrella.findFileByRelativePath("apps/alpha")!!
        PsiTestUtil.addContentRoot(createModule("alpha"), alpha)
        synced()
        val old = scopedDepLibraryName(contentRootToken(project, alpha.url), "old")
        seedLibrary(old, "${alpha.url}/deps/old/lib")

        WriteAction.runAndWait<Throwable> { alpha.findChild("deps")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), old)
    }

    /** One batch of changes the listener hears raises a request for each change it matches. */
    fun testTheListenerEnqueuesARequestPerMatchingChangeInABatch() {
        val solo = solo("vendor", "jason/lib")
        synced()
        File(solo.path, "vendor/jason/src").mkdirs()
        File(solo.path, "mix.exs").appendText("\n")
        val batch = MixSyncTestHelpers.heardVfsEvents(testRootDisposable) { VfsUtil.markDirtyAndRefresh(false, true, true, solo) }
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()

        MixDepsBulkFileListener(project).after(batch.toMutableList())

        assertEquals(2, service.pendingCount)
    }

    /** [deleted], under a project keeping its deps in [depsPath] (`deps` if null), takes the libraries it gave. */
    private fun deletingFromTheDepsPath(depsPath: String?, deleted: String) {
        val solo = solo(depsPath, "jason/lib")
        synced()
        assertEquals(listOf("${solo.url}/${depsPath ?: "deps"}/jason/lib"), jasonSources())

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath(deleted)!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEmpty(libraryNames().filter { it.startsWith("jason [") })
    }

    /** [created] in the folder a project keeps its deps in, [depsPath] (`deps` if null), gives its library its sources. */
    private fun creatingInTheDepsPath(depsPath: String?, created: String, vararg existing: String) {
        val solo = solo(depsPath, *existing)
        synced()
        val deps = "${solo.url}/${depsPath ?: "deps"}"

        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(solo, "${depsPath ?: "deps"}/$created") }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertSameElements(jasonSources(), (existing.toList() + created).map { "$deps/$it" })
    }

    /**
     * A dep fetched while nothing has published where the project keeps its deps, as at open, waits for that, and the
     * deps sync is not idle meanwhile. The project's own deps sync and conditions have published by now, so, once those
     * have nothing left to publish, new ones stand in for them, whose first scan waits for a JPS load held until after
     * the fetch.
     */
    private fun fetchedBeforeTheFirstScan(depsPath: String?) {
        val solo = solo(depsPath)
        rescan()
        val jps = HeldJpsLoad()
        project.registerOrReplaceServiceInstance(JpsProjectLoadingManager::class.java, jps, testRootDisposable)
        val scope = scope()
        project.registerOrReplaceServiceInstance(MixDepsSyncService::class.java, MixDepsSyncService(project, scope), testRootDisposable)
        val conditions = conditions(scope)
        project.registerOrReplaceServiceInstance(ProjectSdkConditions::class.java, conditions, testRootDisposable)
        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(solo, "${depsPath ?: "deps"}/jason/lib") }

        jps.release()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEquals(listOf("${solo.url}/${depsPath ?: "deps"}/jason/lib"), jasonSources())
    }

    /**
     * A project, its own module, declaring `jason`, keeping its deps in [depsPath] (`deps` if null), which exists and holds
     * [depFolders] unless not [made].
     */
    private fun solo(depsPath: String?, vararg depFolders: String, made: Boolean = true): VirtualFile {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", depsPath?.let { "deps_path: \"$it\", " }.orEmpty() + "deps: [{:jason, \">= 0.0.0\"}]"),
        )
        if (made) {
            val deps = File(soloDir, depsPath ?: "deps").apply { mkdirs() }
            depFolders.forEach { File(deps, it).mkdirs() }
        }
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        return solo
    }

    private fun appMixExs(app: String, project: String): String =
        "defmodule ${app.replaceFirstChar(Char::uppercase)}.MixProject do\n  use Mix.Project\n\n  def project do\n" +
            "    [app: :$app, version: \"0.1.0\"${if (project.isEmpty()) "" else ", $project"}]\n  end\nend\n"

    private fun seedLibrary(name: String, source: String) =
        WriteAction.runAndWait<Throwable> {
            val model = libraryTable().modifiableModel
            model.createLibrary(name, MixLibraryKind).modifiableModel.let {
                it.addRoot(source, OrderRootType.SOURCES)
                it.commit()
            }
            model.commit()
        }

    private fun jasonSources(): List<String> = libraryNames().filter { it.startsWith("jason [") }.flatMap(::sourcesOf)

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
