package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.workspaceModel.ide.JpsProjectLoadingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.elixir_lang.mix.library.CONSOLIDATED_LIBRARY_BASE_NAME
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.reference.resolver.narrowedScope
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.DisposedMidScan
import org.elixir_lang.sdk.condition.HeldJpsLoad
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.CancellationException

/**
 * A project whose `deps_path:` names `vendor`, or comes to, as each scan of the project publishes it. Each row on `vendor`
 * has a twin on the `deps` a project with no `deps_path:` keeps its deps in.
 */
class MixDepsSyncServiceDepsPathHeavyTest : MixDepsSyncServiceHeavyTestBase() {
    /**
     * The old `deps` is left beside the new deps path, and what Mix fetched only there is no dependency now. The umbrella
     * is no module's, as one imported one module per app, so its `mix.exs` edit syncs nothing itself.
     */
    fun testADepsPathEditRemovesTheLibrariesOnlyTheOldDepsGave() = aDepsPathEdit({ createModule(it) }) {}

    /**
     * The scan that reads the edit ends in a [CancellationException] after reading the folders and before publishing them,
     * as the platform's read of a module disposed meanwhile does, so the scan it asks for must still see the deps path move.
     */
    fun testADepsPathEditAScanWasCancelledAfterReadingStillRemovesTheLibrariesOnlyTheOldDepsGave() =
        aDepsPathEdit({ elixirModule(it) }) { alpha ->
            val (elixir, _) = SdkFixtures.registerPaired(
                "Cancelled",
                SdkFixtures.erlangHomeWithEbin("27", "27.3.4"),
                SdkFixtures.elixirHome("1.18.4"),
                testRootDisposable,
            )
            ModuleRootModificationUtil.setModuleSdk(alpha, elixir)
            rescan()
            MixSyncTestHelpers.awaitMixDepsSyncs(project)
            val cancelled = DisposedMidScan(wslCompat, elixir.homePath!!)
            ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, cancelled, testRootDisposable)
        }

    /** [afterSynced] runs once the first sync is done, with the umbrella's one app's module, before `mix.exs` is edited. */
    private fun aDepsPathEdit(alphaModule: (String) -> Module, afterSynced: (Module) -> Unit) {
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
        val alpha = alphaModule("alpha").also { PsiTestUtil.addContentRoot(it, umbrella.findFileByRelativePath("apps/alpha")!!) }
        synced()
        val stale = libraryNames().filter { it.startsWith("stale [") }
        assertNotEmpty(stale)
        afterSynced(alpha)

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

    /** The folder the deps path left holds a dependency no project keeps there now, and the folder it moves to holds the rest. */
    fun testRemovingTheDepsPathRemovesTheLibrariesOnlyItGave() = aDepsPathEditedAway(null)

    fun testMovingTheDepsPathRemovesTheLibrariesOnlyTheOldGave() = aDepsPathEditedAway("other")

    /** `solo`, keeping its deps in `vendor`, whose `mix.exs` is edited to keep them in [after] (`deps` if null). */
    private fun aDepsPathEditedAway(after: String?) {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs("vendor"))
        File(soloDir, "vendor/stale/lib").mkdirs()
        File(soloDir, "${after ?: "deps"}/phoenix/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val stale = libraryNames().filter { it.startsWith("stale [") }
        assertNotEmpty(stale)

        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(solo.findChild("mix.exs")!!, soloMixExs(after)) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        SdkFixtures.waitUntil("the libraries only the old deps path gave go") { libraryNames().none(stale::contains) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        assertEquals(
            listOf("${solo.url}/${after ?: "deps"}/phoenix/lib"),
            sourcesOf(scopedDepLibraryName(contentRootToken(project, solo.url), "phoenix")),
        )
    }

    /**
     * An edit made while the IDE was closed, or one no scan saw, leaves the library its old deps path gave: the open
     * check asks for a sync, which the one full sync it asks for answers.
     */
    fun testADepsPathEditTheIdeDidNotSeeIsPrunedByOneFullSync() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs(null))
        File(soloDir, "deps/phoenix/lib").mkdirs()
        File(soloDir, "vendor/stale/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        assertFalse("a settled project needs no sync", needsResync())
        val stale = scopedDepLibraryName(contentRootToken(project, solo.url), "stale")
        seedLibrary(stale, "${solo.url}/vendor/stale/lib")

        assertTrue("a root outside everything the deps come from must trigger a full sync", needsResync())
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()
        service.enqueue(SyncRequest.All)
        drainDirectly(service)

        assertDoesntContain(libraryNames(), stale)
        assertFalse("one full sync must clear it", needsResync())
    }

    fun testRemovingAnUmbrellasDepsPathRemovesTheLibrariesOnlyItGave() {
        val umbrellaDir = createTempDir("umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), umbrellaMixExs("[apps_path: \"apps\", deps_path: \"vendor\"]"))
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        File(umbrellaDir, "vendor/stale/lib").mkdirs()
        FileUtil.writeToFile(
            File(umbrellaDir, "apps/alpha/mix.exs"),
            appMixExs("alpha", "deps: [{:phoenix, \">= 0.0.0\"}]"),
        )
        val umbrella = writtenFolder(umbrellaDir)
        PsiTestUtil.addContentRoot(createModule("alpha"), umbrella.findFileByRelativePath("apps/alpha")!!)
        synced()
        val stale = libraryNames().filter { it.startsWith("stale [") }
        assertNotEmpty(stale)

        WriteAction.runAndWait<Throwable> {
            VfsUtil.saveText(umbrella.findChild("mix.exs")!!, umbrellaMixExs("[apps_path: \"apps\"]"))
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        SdkFixtures.waitUntil("the libraries only the old deps path gave go") { libraryNames().none(stale::contains) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        assertEquals(
            listOf("${umbrella.url}/deps/phoenix/lib"),
            libraryNames().filter { it.startsWith("phoenix [") }.flatMap(::sourcesOf).filter { it.startsWith("${umbrella.url}/") },
        )
    }

    /** A `path:` dep's library roots are outside the deps folder by design, so they ask no sync. */
    fun testAPathDepOutsideTheDepsFolderAsksNoSync() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(File(dir, "solo/mix.exs"), aPathDepOn("solo", "../shared"))
        FileUtil.writeToFile(File(dir, "shared/mix.exs"), appMixExs("shared", ""))
        FileUtil.writeToFile(File(dir, "shared/lib/shared.ex"), "defmodule Shared do\nend\n")
        val folder = writtenFolder(dir)
        val solo = folder.findChild("solo")!!
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()

        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, solo.url), "shared"))
        assertFalse(needsResync())
    }

    /** A `deps:` written as a list in `project/0` gives its `path:` dep's library. */
    fun testAPathDepOfALiteralDepsListGetsItsLibrary() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(File(dir, "solo/mix.exs"), appMixExs("solo", "deps: [{:shared, path: \"../shared\"}]"))
        FileUtil.writeToFile(File(dir, "shared/mix.exs"), appMixExs("shared", ""))
        FileUtil.writeToFile(File(dir, "shared/lib/shared.ex"), "defmodule Shared do\nend\n")
        val folder = writtenFolder(dir)
        val solo = folder.findChild("solo")!!
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()

        assertEquals(
            listOf("${folder.url}/shared/lib"),
            sourcesOf(scopedDepLibraryName(contentRootToken(project, solo.url), "shared")),
        )
    }

    /** An app of a single-module umbrella declares a `path:` dep from its own folder, which only the app's `mix.exs` names. */
    fun testASingleModuleUmbrellaAppsPathDepAsksNoSync() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(File(dir, "umb/mix.exs"), umbrellaMixExs("[apps_path: \"apps\"]"))
        FileUtil.writeToFile(File(dir, "umb/apps/a/mix.exs"), aPathDepOn("a", "../../../shared"))
        FileUtil.writeToFile(File(dir, "shared/mix.exs"), appMixExs("shared", ""))
        FileUtil.writeToFile(File(dir, "shared/lib/shared.ex"), "defmodule Shared do\nend\n")
        val umb = writtenFolder(dir).findChild("umb")!!
        PsiTestUtil.addContentRoot(createModule("umb"), umb)
        synced()

        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, umb.url), "shared"))
        assertFalse(needsResync())
    }

    /** The `mix.exs` of [app], with a `path:` dep `shared` at [path]. */
    private fun aPathDepOn(app: String, path: String): String =
        appMixExs(app, "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:shared, path: \"$path\"}]\nend\n")

    private fun needsResync(): Boolean = runSuspendOnPooledThread { MixLibraryReconciler.needsResync(project) }

    /** The `mix.exs` of `solo`, keeping its deps in [depsPath] (`deps` if null) and declaring `phoenix`. */
    private fun soloMixExs(depsPath: String?): String =
        appMixExs("solo", depsPath?.let { "deps_path: \"$it\", " }.orEmpty() + "deps: [{:phoenix, \">= 0.0.0\"}]")

    /** A written `path:` to a project below a checkout in `deps`, as one app of a fetched umbrella, gives its library its sources. */
    fun testAWrittenPathBelowACheckoutInDepsGivesItsLibraryItsSources() = aWrittenPathBelowACheckout(null)

    fun testAWrittenPathBelowACheckoutInTheDepsPathGivesItsLibraryItsSources() = aWrittenPathBelowACheckout("vendor")

    /** `solo`, keeping its deps in [depsPath] (`deps` if null), with `{:local, path: "<deps>/mono/apps/local"}`. */
    private fun aWrittenPathBelowACheckout(depsPath: String?) {
        val deps = depsPath ?: "deps"
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", depsPath?.let { "deps_path: \"$it\", " }.orEmpty() + "deps: deps()")
                .replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"$deps/mono/apps/local\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(soloDir, "$deps/mono/mix.exs"), umbrellaMixExs("[apps_path: \"apps\"]"))
        FileUtil.writeToFile(File(soloDir, "$deps/mono/apps/local/mix.exs"), appMixExs("local", ""))
        FileUtil.writeToFile(File(soloDir, "$deps/mono/apps/local/lib/local.ex"), "defmodule Local do\nend\n")
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)

        synced()

        assertEquals(
            listOf("${solo.url}/$deps/mono/apps/local/lib"),
            sourcesOf(scopedDepLibraryName(contentRootToken(project, solo.url), "local")),
        )
    }

    /** Projects sharing a deps folder each read a `subdir:` dep from the subdirectory their own `mix.exs` names. */
    fun testProjectsSharingADepsPathEachReadASubdirDepFromTheirOwnSubdir() {
        val dir = createTempDir("w")
        for ((app, subdir) in listOf("p1" to "a", "p2" to "b")) {
            FileUtil.writeToFile(
                File(dir, "$app/mix.exs"),
                appMixExs(app, "deps_path: \"../vendor\", deps: deps()").replace(
                    "\nend\n",
                    "\n\n  defp deps, do: [{:foo, git: \"https://example.invalid/foo.git\", subdir: \"$subdir\"}]\nend\n",
                ),
            )
            FileUtil.writeToFile(File(dir, "vendor/foo/$subdir/mix.exs"), appMixExs("foo", ""))
            File(dir, "vendor/foo/$subdir/lib").mkdirs()
        }
        val folder = writtenFolder(dir)
        for (app in listOf("p1", "p2")) PsiTestUtil.addContentRoot(createModule(app), folder.findChild(app)!!)

        synced()

        assertEquals(
            listOf(listOf("${folder.url}/vendor/foo/a/lib"), listOf("${folder.url}/vendor/foo/b/lib")),
            listOf("p1", "p2").map { sourcesOf(scopedDepLibraryName(contentRootToken(project, folder.findChild(it)!!.url), "foo")) },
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
     * A `deps_path:` written in a case the disk doesn't use is the folder the disk has where the file system folds case, so
     * a dep fetched into it gets its library; where case is kept, that folder is another one, whose deps are no project's.
     */
    fun testADepsPathWrittenInAnotherCaseIsTheFolderTheDiskHasWhereCaseFolds() = writtenInAnotherCase("Vendor")

    /** Below a folder written in another case, before Mix makes the rest of the deps path. */
    fun testADepsPathBelowAFolderWrittenInAnotherCaseIsInTheFolderTheDiskHasWhereCaseFolds() =
        writtenInAnotherCase("Vendor/deps")

    /** A dep fetched into [depsPath], which starts with a `Vendor` the disk has as `vendor`. */
    private fun writtenInAnotherCase(depsPath: String) {
        val solo = solo(depsPath, made = false)
        File(solo.path, "vendor").mkdirs()
        VfsUtil.markDirtyAndRefresh(false, true, true, solo)
        synced()
        val onDisk = depsPath.replaceFirst("Vendor", "vendor")

        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(solo, "$onDisk/jason/lib") }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEquals(if (SystemInfoRt.isFileSystemCaseSensitive) emptyList() else listOf("${solo.url}/$onDisk/jason/lib"), jasonSources())
    }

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

    /** A written `path:` into the `deps` left beside the deps path, excluded as the import marks it, reaches its sources. */
    fun testAWrittenPathIntoTheDepsLeftBesideTheDepsPathReachesItsSources() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps_path: \"vendor\", deps: deps()")
                .replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"deps/local\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local/mix.exs"), appMixExs("local", ""))
        FileUtil.writeToFile(File(soloDir, "deps/local/lib/local.ex"), "defmodule Local do\nend\n")
        File(soloDir, "vendor").mkdirs()
        val solo = writtenFolder(soloDir)
        val module = createModule("solo")
        PsiTestUtil.addContentRoot(module, solo)
        PsiTestUtil.addExcludedRoot(module, solo.findChild("deps")!!)

        synced()

        assertReaches(module, solo.findChild("mix.exs")!!, solo.findFileByRelativePath("deps/local/lib/local.ex")!!)
    }

    fun testDeletingTheDepsPathRemovesItsLibraries() = deletingFromTheDepsPath("vendor", "vendor")

    fun testDeletingDepsRemovesItsLibraries() = deletingFromTheDepsPath(null, "deps")

    /** A written `path:` into `deps`, to a folder not named for its app, gives its sources to the library named for its app, as Mix names it. */
    fun testAWrittenPathIntoDepsToAFolderNotNamedForItsAppGivesItsLibraryItsSources() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()

        synced()

        assertEquals(listOf("${solo.url}/deps/local_src/lib"), sourcesOf(scopedDepLibraryName(contentRootToken(project, solo.url), "local")))
    }

    /** Deleting a folder in `deps` not named for its app takes the library named for its app, which its sources gave. */
    fun testDeletingADepFolderNotNamedForItsAppRemovesItsLibrary() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()
        synced()
        val local = scopedDepLibraryName(contentRootToken(project, solo.url), "local")
        assertEquals(listOf("${solo.url}/deps/local_src/lib"), sourcesOf(local))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertFalse(local in libraryNames())
    }

    /** A library only a `_build` root holds, for a checkout no deps folder holds now, goes with the deps path that held it. */
    fun testRemovingTheDepsPathRemovesALibraryOnlyItsBuildFolderHolds() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs("vendor"))
        FileUtil.writeToFile(File(soloDir, "vendor/stale/mix.exs"), appMixExs("stale", "elixirc_paths: [\"code\"]"))
        File(soloDir, "_build/dev/lib/stale/ebin").mkdirs()
        File(soloDir, "deps/phoenix/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val stale = scopedDepLibraryName(contentRootToken(project, solo.url), "stale")
        assertContainsElements(libraryNames(), stale)

        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(solo.findChild("mix.exs")!!, soloMixExs(null)) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        SdkFixtures.waitUntil("the library only the old deps path gave goes") { stale !in libraryNames() }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), stale)
        assertFalse("one full sync must clear it", needsResync())
    }

    /** A checkout in `deps` no dependency declares keeps the library its folder names, so its `_build`-only roots ask no sync. */
    fun testAnUndeclaredCheckoutInDepsWithOnlyBuildRootsAsksNoSync() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs(null))
        FileUtil.writeToFile(File(soloDir, "deps/orphan/mix.exs"), appMixExs("orphan", "elixirc_paths: [\"code\"]"))
        File(soloDir, "_build/dev/lib/orphan/ebin").mkdirs()
        File(soloDir, "deps/phoenix/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()

        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, solo.url), "orphan"))
        assertFalse(needsResync())
    }

    /** A checkout in `deps` no dependency declares, writing an app other than its folder's name, is as settled. */
    fun testAnUndeclaredCheckoutInDepsWritingAnotherAppWithOnlyBuildRootsAsksNoSync() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs(null))
        FileUtil.writeToFile(File(soloDir, "deps/foo/mix.exs"), appMixExs("bar", "elixirc_paths: [\"code\"]"))
        File(soloDir, "_build/dev/lib/bar/ebin").mkdirs()
        File(soloDir, "deps/phoenix/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()

        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, solo.url), "bar"))
        assertFalse(needsResync())
    }

    /** A checkout a project does not declare, which another project sharing the deps folder does, keeps the library that project's app names. */
    fun testACheckoutAnotherProjectSharingTheDepsFolderDeclaresWithOnlyBuildRootsAsksNoSync() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(
            File(dir, "p1/mix.exs"),
            appMixExs("p1", "deps_path: \"../vendor\", deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:foo, git: \"https://example.invalid/foo.git\", subdir: \"pkg\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(dir, "p2/mix.exs"), appMixExs("p2", "deps_path: \"../vendor\""))
        FileUtil.writeToFile(File(dir, "vendor/foo/mix.exs"), appMixExs("x", ""))
        FileUtil.writeToFile(File(dir, "vendor/foo/pkg/mix.exs"), appMixExs("foo", ""))
        for (app in listOf("p1", "p2")) File(dir, "$app/_build/dev/lib/foo/ebin").mkdirs()
        val folder = writtenFolder(dir)
        for (app in listOf("p1", "p2")) PsiTestUtil.addContentRoot(createModule(app), folder.findChild(app)!!)
        synced()

        for (app in listOf("p1", "p2")) {
            assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, folder.findChild(app)!!.url), "foo"))
        }
        assertFalse(needsResync())
    }

    /**
     * Another project sharing the deps folder that declares a `path:` dep at the checkout does not fetch it, so the sync still
     * names the checkout's library for the app its own `mix.exs` writes.
     */
    fun testACheckoutAnotherProjectSharingTheDepsFolderDeclaresAsAPathDepAsksNoSync() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(
            File(dir, "p1/mix.exs"),
            appMixExs("p1", "deps_path: \"../vendor\", deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:x, path: \"../vendor/foo\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(dir, "p2/mix.exs"), appMixExs("p2", "deps_path: \"../vendor\""))
        FileUtil.writeToFile(File(dir, "vendor/foo/mix.exs"), appMixExs("foo", ""))
        File(dir, "p2/_build/dev/lib/foo/ebin").mkdirs()
        val folder = writtenFolder(dir)
        for (app in listOf("p1", "p2")) PsiTestUtil.addContentRoot(createModule(app), folder.findChild(app)!!)
        synced()

        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, folder.findChild("p2")!!.url), "foo"))
        assertFalse(needsResync())
    }

    /**
     * A checkout the project fetches itself, from a `subdir:` whose app is not the one the checkout's own `mix.exs` writes, gives
     * its library the subdirectory's app, so a build-only library the checkout's own app named is stale and one full sync removes it.
     */
    fun testABuildOnlyLibraryNamedForAFetchedCheckoutsOwnAppIsRemovedByOneFullSync() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:foo, git: \"https://example.invalid/foo.git\", subdir: \"pkg\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(soloDir, "deps/foo/mix.exs"), appMixExs("x", ""))
        FileUtil.writeToFile(File(soloDir, "deps/foo/pkg/mix.exs"), appMixExs("foo", ""))
        for (app in listOf("foo", "x")) File(soloDir, "_build/dev/lib/$app/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val stale = scopedDepLibraryName(contentRootToken(project, solo.url), "x")
        seedLibrary(stale, "${solo.url}/_build/dev/lib/x/ebin")

        assertTrue("a build-only library no dep names, beside a fetched checkout writing its app, must trigger a full sync", needsResync())
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()
        service.enqueue(SyncRequest.All)
        drainDirectly(service)

        assertDoesntContain(libraryNames(), stale)
        assertContainsElements(libraryNames(), scopedDepLibraryName(contentRootToken(project, solo.url), "foo"))
        assertFalse("one full sync must clear it", needsResync())
    }

    /** The sources a consolidated library keeps are no dependency's, so they are no stranded root. */
    fun testAConsolidatedLibrarysKeptSourcesAskNoSync() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), soloMixExs(null))
        File(soloDir, "deps/phoenix/lib").mkdirs()
        File(soloDir, "consolidated_sources").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        seedLibrary(scopedDepLibraryName(contentRootToken(project, solo.url), CONSOLIDATED_LIBRARY_BASE_NAME), "${solo.url}/consolidated_sources")

        assertFalse(needsResync())
    }

    /** A library only `_build` holds, in a content root whose `mix.exs` is gone, is removed by the one full sync the open check asks for. */
    fun testABuildOnlyLibraryOfARootWithNoMixExsIsPrunedByOneFullSync() {
        val soloDir = createTempDir("solo")
        File(soloDir, "_build/dev/lib/ghost/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        val ghost = scopedDepLibraryName(contentRootToken(project, solo.url), "ghost")
        seedLibrary(ghost, "${solo.url}/_build/dev/lib/ghost/ebin")

        assertTrue("a library only `_build` holds, that no dep names, must trigger a full sync", needsResync())
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()
        service.enqueue(SyncRequest.All)
        drainDirectly(service)

        assertDoesntContain(libraryNames(), ghost)
        assertFalse("one full sync must clear it", needsResync())
    }

    /** The library named for a deleted checkout's folder is not another dependency's, a live one that shares the name. */
    fun testDeletingAPathDepInDepsKeepsAnotherDependencysLibraryNamedForItsFolder() {
        val dir = createTempDir("w")
        FileUtil.writeToFile(
            File(dir, "solo/mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:foo, path: \"deps/foo_src\"}, {:foo_src, path: \"../foo_src\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(dir, "solo/deps/foo_src/mix.exs"), appMixExs("foo", "elixirc_paths: [\"code\"]"))
        File(dir, "solo/_build/dev/lib/foo/ebin").mkdirs()
        FileUtil.writeToFile(File(dir, "foo_src/mix.exs"), appMixExs("foo_src", ""))
        FileUtil.writeToFile(File(dir, "foo_src/lib/foo_src.ex"), "defmodule FooSrc do\nend\n")
        val solo = writtenFolder(dir).findChild("solo")!!
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val token = contentRootToken(project, solo.url)
        val kept = scopedDepLibraryName(token, "foo_src")
        assertContainsElements(libraryNames(), kept, scopedDepLibraryName(token, "foo"))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/foo_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "foo"))
        assertContainsElements(libraryNames(), kept)
    }

    /** A `path:` into `deps` whose `mix.exs` writes its `app:` as an attribute is built, so imported, as the app its tuple declares. */
    fun testAPathDepInDepsWritingItsAppAsAnAttributeIsImportedAsItsDeclaredApp() {
        val solo = soloWithAnAttributeAppPathDep()
        synced()

        val token = contentRootToken(project, solo.url)
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "local"))
        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "local_src"))
    }

    /** An older import also gave that checkout a library named for its folder, with no root, which no sync removes. */
    fun testDeletingAPathDepInDepsWritingItsAppAsAnAttributeRemovesEveryLibraryOfIt() {
        val solo = soloWithAnAttributeAppPathDep()
        val token = contentRootToken(project, solo.url)
        val olderImports = scopedDepLibraryName(token, "local_src")
        seedLibrary(olderImports, null)
        synced()
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "local"), olderImports)

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "local"), olderImports)
    }

    /**
     * A written `path:` into `deps` whose checkout holds none of the folders a library takes sources from gives its library
     * only its `_build` roots, so the deleted folder names no root, and the library is found by the app the project declares.
     */
    fun testDeletingAPathDepInDepsWithNoSourceFolderRemovesItsLibrary() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"deps/local_src\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/code/local.ex"), "defmodule Local do\nend\n")
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val local = scopedDepLibraryName(contentRootToken(project, solo.url), "local")
        assertContainsElements(libraryNames(), local)

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), local)
    }

    /** A written `path:` spelt with `..` segments, absolute, names the checkout it normalises to. */
    fun testDeletingAPathDepWrittenAbsoluteWithDotSegmentsRemovesItsLibrary() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"${FileUtil.toSystemIndependentName(soloDir.path)}/deps/../deps/local_src\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/code/local.ex"), "defmodule Local do\nend\n")
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val local = scopedDepLibraryName(contentRootToken(project, solo.url), "local")
        assertContainsElements(libraryNames(), local)

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), local)
    }

    /** A library of a project below the deleted checkout does not stand for the checkout's own, which holds none of its roots. */
    fun testDeletingAPathDepHoldingAnotherPathDepsFolderRemovesBothLibraries() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:local, path: \"deps/local_src\"}, {:inner, path: \"deps/local_src/apps/inner\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/code/local.ex"), "defmodule Local do\nend\n")
        FileUtil.writeToFile(File(soloDir, "deps/local_src/apps/inner/mix.exs"), appMixExs("inner", ""))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/apps/inner/lib/inner.ex"), "defmodule Inner do\nend\n")
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val token = contentRootToken(project, solo.url)
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "local"), scopedDepLibraryName(token, "inner"))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "local"), scopedDepLibraryName(token, "inner"))
    }

    /** A `path:` dep below the deleted checkout whose library holds only `_build` roots goes with it, as one whose library holds roots in the checkout does. */
    fun testDeletingAPathDepHoldingAnotherPathDepWithOnlyBuildRootsRemovesBothLibraries() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:local, path: \"deps/local_src\"}, {:inner, path: \"deps/local_src/apps/inner\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/code/local.ex"), "defmodule Local do\nend\n")
        FileUtil.writeToFile(File(soloDir, "deps/local_src/apps/inner/mix.exs"), appMixExs("inner", "elixirc_paths: [\"code\"]"))
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        File(soloDir, "_build/dev/lib/inner/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val token = contentRootToken(project, solo.url)
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "local"), scopedDepLibraryName(token, "inner"))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "local"), scopedDepLibraryName(token, "inner"))
    }

    /** A `path:` dep below the deleted checkout does not stand for the checkout's own library, which no dependency declares. */
    fun testDeletingACheckoutHoldingOnlyADeclaredPathDepBelowItRemovesBothLibraries() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:inner, path: \"deps/mono/packages/inner\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(soloDir, "deps/mono/mix.exs"), appMixExs("mono", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/mono/packages/inner/mix.exs"), appMixExs("inner", "elixirc_paths: [\"code\"]"))
        File(soloDir, "_build/dev/lib/mono/ebin").mkdirs()
        File(soloDir, "_build/dev/lib/inner/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val token = contentRootToken(project, solo.url)
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "mono"), scopedDepLibraryName(token, "inner"))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/mono")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "mono"), scopedDepLibraryName(token, "inner"))
    }

    /** The same where the `path:` dep below the checkout holds source roots in it, which are the only roots the deleted checkout held. */
    fun testDeletingACheckoutHoldingOnlyADeclaredPathDepWithSourcesBelowItRemovesBothLibraries() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace(
                "\nend\n",
                "\n\n  defp deps, do: [{:inner, path: \"deps/mono/packages/inner\"}]\nend\n",
            ),
        )
        FileUtil.writeToFile(File(soloDir, "deps/mono/mix.exs"), appMixExs("mono", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/mono/packages/inner/mix.exs"), appMixExs("inner", ""))
        FileUtil.writeToFile(File(soloDir, "deps/mono/packages/inner/lib/inner.ex"), "defmodule Inner do\nend\n")
        File(soloDir, "_build/dev/lib/mono/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val token = contentRootToken(project, solo.url)
        assertContainsElements(libraryNames(), scopedDepLibraryName(token, "mono"), scopedDepLibraryName(token, "inner"))

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/mono")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), scopedDepLibraryName(token, "mono"), scopedDepLibraryName(token, "inner"))
    }

    /** A checkout in `deps` that a dependency, not the project, declares by a written `path:` is found by the app that dependency declares. */
    fun testDeletingAPathDepDeclaredByADependencyRemovesItsLibrary() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(File(soloDir, "mix.exs"), aPathDepOn("solo", "deps/parent").replace(":shared", ":parent"))
        FileUtil.writeToFile(
            File(soloDir, "deps/parent/mix.exs"),
            aPathDepOn("parent", "../local_src").replace(":shared", ":local"),
        )
        FileUtil.writeToFile(File(soloDir, "deps/parent/lib/parent.ex"), "defmodule Parent do\nend\n")
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", "elixirc_paths: [\"code\"]"))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/code/local.ex"), "defmodule Local do\nend\n")
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        synced()
        val local = scopedDepLibraryName(contentRootToken(project, solo.url), "local")
        assertContainsElements(libraryNames(), local)

        WriteAction.runAndWait<Throwable> { solo.findFileByRelativePath("deps/local_src")!!.delete(this) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertDoesntContain(libraryNames(), local)
    }

    /** A deletion spelt in another case than its library's roots takes that library where case folds. */
    fun testADeletionSpeltInAnotherCaseTakesTheLibraryNamedForItsAppWhereCaseFolds() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()
        synced()
        val deletion = SyncRequest.DeleteOne("Local_src", "${solo.url}/deps", solo.url)

        val plan = MixSyncTestHelpers.runSuspendOnPooledThread { buildSyncPlan(project, coalesceRequests(listOf(deletion))) }

        assertEquals(if (SystemInfoRt.isFileSystemCaseSensitive) emptyList() else listOf("local"), plan.deleteOnes.map { it.depName })
    }

    fun testADeletionPlansNoLibraryNamedForTheCheckoutFolderWhereTheProjectHoldsNone() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()
        synced()

        assertEquals(listOf("local"), deletionPlans(solo, "local_src"))
    }

    fun testADeletionPlansNoLibraryForADeclaredPathDepWhereTheProjectHoldsNone() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()

        assertEquals(emptyList<String>(), deletionPlans(solo, "local_src"))
    }

    fun testADeletionPlansTheFolderNamedLibraryAnOlderVersionNamedAfterTheRootsUrl() {
        val solo = aWrittenPathIntoDepsToAFolderNotNamedForItsApp()
        synced()
        // A full sync removes this name, so it is added after one
        seedLibrary(scopedDepLibraryName(solo.url, "local_src"), null)

        assertEquals(listOf("local", "local_src"), deletionPlans(solo, "local_src"))
    }

    /** The apps whose libraries deleting [solo]'s `deps/`[folder] removes. */
    private fun deletionPlans(solo: VirtualFile, folder: String): List<String> {
        val deletion = SyncRequest.DeleteOne(folder, "${solo.url}/deps", solo.url)
        val plan = MixSyncTestHelpers.runSuspendOnPooledThread { buildSyncPlan(project, coalesceRequests(listOf(deletion))) }

        return plan.deleteOnes.map { it.depName }
    }

    /** `solo`, whose `{:local, path: "deps/local_src"}` names a folder in `deps` whose `mix.exs` writes `app: :local`. */
    private fun aWrittenPathIntoDepsToAFolderNotNamedForItsApp(): VirtualFile {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"deps/local_src\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(soloDir, "deps/local_src/mix.exs"), appMixExs("local", ""))
        FileUtil.writeToFile(File(soloDir, "deps/local_src/lib/local.ex"), "defmodule Local do\nend\n")
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        return solo
    }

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

    /** A `path:` dep on a Mix project imported as a module of its own, in a folder not named for its app. */
    fun testAPathDepOnAnotherModulesProjectInASubfolderReachesItsSources() = pathDepOnAnotherModule("shared/checkout/sd")

    /** A `path:` dep on a Mix project beside the caller, imported as a module of its own. */
    fun testAPathDepOnAnotherModulesProjectReachesItsSources() = pathDepOnAnotherModule("slicedep")

    /** A `path:` dep on a Mix project outside every content root, through its library. */
    fun testAPathDepOutsideEveryContentRootReachesItsSources() = pathDepOnAnotherModule("slicedep", imported = false)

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

    /**
     * `caller_app` with a `path:` dep on the Mix project at [folder], each imported as its own module, as File > Open does,
     * unless not [imported].
     */
    private fun pathDepOnAnotherModule(folder: String, imported: Boolean = true) {
        val dir = createTempDir("poncho")
        FileUtil.writeToFile(
            File(dir, "caller_app/mix.exs"),
            appMixExs("caller_app", "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:slicedep, path: \"../$folder\"}]\nend\n"),
        )
        FileUtil.writeToFile(File(dir, "$folder/mix.exs"), appMixExs("slicedep", ""))
        FileUtil.writeToFile(File(dir, "$folder/lib/slicedep.ex"), "defmodule SliceDep do\nend\n")
        val root = writtenFolder(dir)
        val caller = createModule("caller_app")
        PsiTestUtil.addContentRoot(caller, root.findChild("caller_app")!!)
        if (imported) {
            createModule("slicedep").also {
                PsiTestUtil.addContentRoot(it, root.findFileByRelativePath(folder)!!)
                PsiTestUtil.addSourceRoot(it, root.findFileByRelativePath("$folder/lib")!!)
            }
        }

        synced()

        assertReaches(caller, root.findFileByRelativePath("caller_app/mix.exs")!!, root.findFileByRelativePath("$folder/lib/slicedep.ex")!!)
    }

    /** [source] is in the scope a file of [module], its [mixExs], resolves in. */
    private fun assertReaches(module: Module, mixExs: VirtualFile, source: VirtualFile) =
        ReadAction.runBlocking<Throwable> {
            assertTrue(
                "${module.name} reaches ${source.path}: ${ModuleRootManager.getInstance(module).orderEntries.map { it.presentableName }}",
                narrowedScope(PsiManager.getInstance(project).findFile(mixExs)!!, project).contains(source),
            )
        }

    /** `solo`, declaring `{:local, path: "deps/local_src"}`, whose `mix.exs` writes `app: @app`, built at `_build/dev/lib/local`. */
    private fun soloWithAnAttributeAppPathDep(): VirtualFile {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            appMixExs("solo", "deps: deps()").replace("\nend\n", "\n\n  defp deps, do: [{:local, path: \"deps/local_src\"}]\nend\n"),
        )
        FileUtil.writeToFile(
            File(soloDir, "deps/local_src/mix.exs"),
            "defmodule Local.MixProject do\n  use Mix.Project\n  @app :local\n  def project, do: [app: @app, version: \"0.1.0\", elixirc_paths: [\"code\"]]\nend\n",
        )
        File(soloDir, "_build/dev/lib/local/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(createModule("solo"), solo)
        return solo
    }

    private fun seedLibrary(name: String, source: String?) =
        WriteAction.runAndWait<Throwable> {
            val model = libraryTable().modifiableModel
            model.createLibrary(name, MixLibraryKind).modifiableModel.let {
                if (source != null) it.addRoot(source, OrderRootType.SOURCES)
                it.commit()
            }
            model.commit()
        }

    private fun jasonSources(): List<String> = libraryNames().filter { it.startsWith("jason [") }.flatMap(::sourcesOf)

    /** A scope for services standing in for the project's own, ended with the test. */
    private fun scope(): CoroutineScope =
        project.service<ElixirCoroutineService>().supervisedChildScope("MixDepsSyncServiceDepsPathHeavyTest").also { scope ->
            Disposer.register(testRootDisposable) { scope.cancel() }
        }

    /** New conditions for the project, as at open: nothing published until their first scan. */
    private fun conditions(scope: CoroutineScope): ProjectSdkConditions =
        ProjectSdkConditions(project, scope).also { Disposer.register(testRootDisposable, it) }
}
