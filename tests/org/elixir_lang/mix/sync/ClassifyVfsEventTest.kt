package org.elixir_lang.mix.sync

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.project.found.Umbrellas

/**
 * Tests for [classifyVfsEvent], [classifyByPath] and [classifyHeld].
 *
 * Verifies that the dep-watcher layer-2 classifier produces the correct path-shaped [SyncRequest]
 * type for every structural path pattern handled by [MixDepsBulkFileListener]. The classifier must
 * not perform project-model lookups; [MixDepsSyncService] resolves candidate content roots/modules
 * later under read access.
 *
 * VFS structures are created with [MixTestFixtures] so the same layouts are reusable across
 * test classes without duplicating setup code.
 */
class ClassifyVfsEventTest : PlatformTestCase() {

    // ------------------------------------------------------------------
    // classifyByPath - _build structural paths -> unresolved SyncRequest.BuildPath
    // ------------------------------------------------------------------

    fun testClassifyByPath_buildRoot_returnsAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        val build = myFixture.tempDirFixture.findOrCreateDir("my_app/_build")

        val result = classifyByPath(build, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
        assertEquals(root.path, (result as SyncRequest.BuildPath).contentRootCandidate.path)
    }

    fun testClassifyByPath_buildEnv_returnsAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        val env = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev")

        val result = classifyByPath(env, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
        assertEquals(root.path, (result as SyncRequest.BuildPath).contentRootCandidate.path)
    }

    fun testClassifyByPath_buildEnvConsolidated_returnsAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        MixTestFixtures.addBuildArtifacts(myFixture, "my_app", "dev", "phoenix")
        val consolidated = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/consolidated")

        val result = classifyByPath(consolidated, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
        assertEquals(root.path, (result as SyncRequest.BuildPath).contentRootCandidate.path)
    }

    /** A regular project consolidates into its own app's build directory. */
    fun testClassifyByPath_appConsolidated_returnsConsolidated() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        val consolidated = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib/my_app/consolidated")

        val result = classifyByPath(consolidated, published())

        assertTrue("got $result", result is SyncRequest.Consolidated)
        assertEquals(root.path, (result as SyncRequest.Consolidated).contentRootCandidate.path)
    }

    fun testClassifyByPath_beamInAppConsolidated_returnsConsolidated() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        val beam = myFixture.tempDirFixture
            .createFile("my_app/_build/dev/lib/my_app/consolidated/Elixir.Enumerable.beam")

        val result = classifyByPath(beam, published())

        assertTrue("got $result", result is SyncRequest.Consolidated)
        assertEquals(root.path, (result as SyncRequest.Consolidated).contentRootCandidate.path)
    }

    fun testClassifyByPath_buildEnvLib_returnsAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        val lib = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib")

        val result = classifyByPath(lib, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
        assertEquals(root.path, (result as SyncRequest.BuildPath).contentRootCandidate.path)
    }

    // ------------------------------------------------------------------
    // classifyByPath - deps/<dep>/source -> SyncRequest.DepRoot
    // ------------------------------------------------------------------

    fun testClassifyByPath_depsDepLib_returnsDepRoot() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val depRoot = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        val libDir = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix/lib")

        val result = classifyByPath(libDir, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.DepRoot)
        assertEquals(depRoot.path, (result as SyncRequest.DepRoot).depRoot.path)
    }

    /** A source folder of a project below a dep's checkout, as a `subdir:` dep's is, re-syncs that checkout. */
    fun testClassifyByPath_sourceFolderOfAProjectInADep_returnsDepRoot() {
        val (checkout, lib) = aSourceFolderOfAProjectInADep()

        assertEquals(SyncRequest.DepRoot(checkout), classifyByPath(lib, published()))
    }

    fun testClassifyHeld_sourceFolderOfAProjectInADep_returnsDepRoot() {
        val (checkout, lib) = aSourceFolderOfAProjectInADep()

        assertEquals(SyncRequest.DepRoot(checkout), classifyHeld(lib.url, published()))
    }

    /** `deps/foo`, and the `lib` of the project in its `sd`. */
    private fun aSourceFolderOfAProjectInADep(): Pair<VirtualFile, VirtualFile> {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val checkout = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/foo")
        myFixture.tempDirFixture.createFile("my_app/deps/foo/sd/mix.exs", "")
        return checkout to myFixture.tempDirFixture.findOrCreateDir("my_app/deps/foo/sd/lib")
    }

    fun testClassifyByPath_depsDepSrc_returnsDepRoot() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val depRoot = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        val srcDir = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix/src")

        val result = classifyByPath(srcDir, published())

        assertNotNull(result)
        assertEquals(depRoot.path, (result as SyncRequest.DepRoot).depRoot.path)
    }

    // ------------------------------------------------------------------
    // classifyByPath - _build/<env>/lib/<dep>/ebin -> SyncRequest.DepRoot
    // ------------------------------------------------------------------

    fun testClassifyByPath_ebinPath_mapsToDepRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        MixTestFixtures.addBuildArtifacts(myFixture, "my_app", "dev", "phoenix")
        val ebin = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib/phoenix/ebin")

        val result = classifyByPath(ebin, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildDep)
        assertEquals(root.path, (result as SyncRequest.BuildDep).contentRootCandidate.path)
        assertEquals("phoenix", result.depName)
    }

    fun testClassifyByPath_ebinPath_multipleEnvs_mapsToCorrectDepRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        MixTestFixtures.addBuildArtifacts(myFixture, "my_app", "test", "phoenix")
        val ebin = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/test/lib/phoenix/ebin")

        val result = classifyByPath(ebin, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildDep)
        assertEquals(root.path, (result as SyncRequest.BuildDep).contentRootCandidate.path)
        assertEquals("phoenix", result.depName)
    }

    // ------------------------------------------------------------------
    // classifyByPath - _build/<env>/lib/<dep> -> SyncRequest.DepRoot
    // ------------------------------------------------------------------

    fun testClassifyByPath_buildEnvLibDep_mapsToDepRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib/phoenix")

        val depLibDir = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib/phoenix")

        val result = classifyByPath(depLibDir, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildDep)
        assertEquals(root.path, (result as SyncRequest.BuildDep).contentRootCandidate.path)
        assertEquals("phoenix", result.depName)
    }

    // ------------------------------------------------------------------
    // classifyByPath - unrelated paths -> null
    // ------------------------------------------------------------------

    fun testClassifyByPath_libSourceDir_returnsNull() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val libDir = myFixture.tempDirFixture.findOrCreateDir("my_app/lib")

        val result = classifyByPath(libDir, published())

        assertNull(result)
    }

    fun testClassifyByPath_configDir_returnsNull() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val configDir = myFixture.tempDirFixture.findOrCreateDir("my_app/config")

        val result = classifyByPath(configDir, published())

        assertNull(result)
    }

    fun testClassifyByPath_notUnderContentRoot_returnsUnresolvedBuildPath() {
        val unrelated = myFixture.tempDirFixture.findOrCreateDir("unrelated/_build")
        val root = myFixture.tempDirFixture.findOrCreateDir("unrelated")

        val result = classifyByPath(unrelated, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
        assertEquals(root.path, (result as SyncRequest.BuildPath).contentRootCandidate.path)
    }

    // ------------------------------------------------------------------
    // classifyVfsEvent - delete events
    // ------------------------------------------------------------------

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_deleteDepsDirItself_returnsDeleteAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val depsDir = myFixture.tempDirFixture.findOrCreateDir("my_app/deps")

        val event = VFileDeleteEvent(null, depsDir)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.DeleteAll)
        assertEquals(depsDir.url, (result as SyncRequest.DeleteAll).depsUrl)
    }

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_deleteSingleDepDir_returnsDeleteOne() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val depDir = myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")

        val event = VFileDeleteEvent(null, depDir)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.DeleteOne)
        result as SyncRequest.DeleteOne
        assertEquals("phoenix", result.depName)
        assertEquals(depDir.parent.url, result.depsUrl)
    }

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_deleteEbinDir_returnsDepRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")
        MixTestFixtures.addBuildArtifacts(myFixture, "my_app", "dev", "phoenix")
        val ebin = myFixture.tempDirFixture.findOrCreateDir("my_app/_build/dev/lib/phoenix/ebin")

        val event = VFileDeleteEvent(null, ebin)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildDep)
        assertEquals(root.path, (result as SyncRequest.BuildDep).contentRootCandidate.path)
        assertEquals("phoenix", result.depName)
    }

    // ------------------------------------------------------------------
    // classifyVfsEvent - create events
    // @Internal constructor is acceptable in tests for constructing synthetic events.
    // ------------------------------------------------------------------

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_createDepsDirItself_returnsDepsRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps")

        val event = VFileCreateEvent(null, root, "deps", true, null, null, null)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue("Expected DepsRoot for deps/ creation, got $result", result is SyncRequest.DepsRoot)
    }

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_createSingleDepDir_returnsDepRoot() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val depsDir = myFixture.tempDirFixture.findOrCreateDir("my_app/deps")
        myFixture.tempDirFixture.findOrCreateDir("my_app/deps/phoenix")

        val event = VFileCreateEvent(null, depsDir, "phoenix", true, null, null, null)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue("Expected DepRoot for deps/<dep> creation, got $result", result is SyncRequest.DepRoot)
    }

    // ------------------------------------------------------------------
    // classifyVfsEvent - content-change events -> mix.exs or path-shape requests
    // ------------------------------------------------------------------

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_contentChangeOnBuild_returnsAll() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val build = myFixture.tempDirFixture.findOrCreateDir("my_app/_build")

        val event = VFileContentChangeEvent(null, build, 0, 1)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue(result is SyncRequest.BuildPath)
    }

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_contentChangeOnMixExs_returnsUnresolvedMixFile() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
        val mixFile = root.findChild("mix.exs")!!

        val event = VFileContentChangeEvent(null, mixFile, 0, 1)
        val result = classifyVfsEvent(event, published())

        assertNotNull(result)
        assertTrue("Expected MixFile, not SyncModule: $result", result is SyncRequest.MixFile)
        assertEquals(mixFile.path, (result as SyncRequest.MixFile).mixFile.path)
    }

    @Suppress("UnstableApiUsage")
    fun testClassifyVfsEvent_contentChangeOnUnrelated_returnsNull() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val libDir = myFixture.tempDirFixture.findOrCreateDir("my_app/lib")

        val event = VFileContentChangeEvent(null, libDir, 0, 1)
        val result = classifyVfsEvent(event, published())

        assertNull(result)
    }

    // ------------------------------------------------------------------
    // A declared deps path, and the leftover `deps` beside it
    // ------------------------------------------------------------------

    fun testClassifyVfsEvent_deleteDepsPathItself_returnsDeleteAll() {
        val vendor = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor").also { vendorRoot() }
        val url = vendor.url

        assertEquals(SyncRequest.DeleteAll(url), classifyVfsEvent(heardDelete(vendor), published()))
    }

    fun testClassifyVfsEvent_deleteDepInDepsPath_returnsDeleteOne() {
        val jason = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason").also { vendorRoot() }
        val vendorUrl = jason.parent.url

        assertEquals(SyncRequest.DeleteOne("jason", vendorUrl), classifyVfsEvent(heardDelete(jason), published()))
    }

    fun testClassifyVfsEvent_deleteLeftoverDepsBesideDepsPath_returnsDeleteAll() {
        val deps = myFixture.tempDirFixture.findOrCreateDir("my_app/deps").also { vendorRoot() }
        val url = deps.url

        assertEquals(SyncRequest.DeleteAll(url), classifyVfsEvent(heardDelete(deps), published()))
    }

    fun testClassifyVfsEvent_createDepsPathItself_returnsDepsRoot() {
        val root = vendorRoot()

        val event = heardCreate(root, "vendor")

        assertEquals(SyncRequest.DepsRoot(root.findChild("vendor")!!), classifyVfsEvent(event, published()))
    }

    fun testClassifyVfsEvent_createDepInDepsPath_returnsDepRoot() {
        vendorRoot()
        val vendor = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor")

        val event = heardCreate(vendor, "jason")

        assertEquals(SyncRequest.DepRoot(vendor.findChild("jason")!!), classifyVfsEvent(event, published()))
    }

    /**
     * A deps path published as written, `Vendor/deps`, is the `vendor/deps` the VFS reports where the file system folds
     * case, as the temp file system keeps case and so can't spell it as the disk would.
     */
    fun testClassifyVfsEvent_createDepsPathInAnotherCase_returnsDepsRootWhereCaseFolds() {
        vendorRoot("Vendor/deps")
        val vendor = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor")

        val result = classifyVfsEvent(heardCreate(vendor, "deps"), published())

        assertEquals(if (SystemInfoRt.isFileSystemCaseSensitive) null else SyncRequest.DepsRoot(vendor.findChild("deps")!!), result)
    }

    fun testClassifyVfsEvent_deleteDepsPathInAnotherCase_returnsDeleteAllWhereCaseFolds() {
        val deps = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/deps").also { vendorRoot("Vendor/deps") }
        val url = deps.url

        val result = classifyVfsEvent(heardDelete(deps), published())

        assertEquals(if (SystemInfoRt.isFileSystemCaseSensitive) null else SyncRequest.DeleteAll(url), result)
    }

    fun testClassifyVfsEvent_createDepInLeftoverDeps_returnsNull() {
        vendorRoot()
        val deps = myFixture.tempDirFixture.findOrCreateDir("my_app/deps")

        assertNull(classifyVfsEvent(heardCreate(deps, "jason"), published()))
    }

    fun testClassifyByPath_depsPathDepLib_returnsDepRoot() {
        vendorRoot()
        val jason = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason")
        val lib = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason/lib")

        assertEquals(SyncRequest.DepRoot(jason), classifyByPath(lib, published()))
    }

    // ------------------------------------------------------------------
    // Before the first scan publishes which folders hold deps
    // ------------------------------------------------------------------

    fun testClassifyVfsEvent_unpublished_classifiesNoDeps() {
        MixTestFixtures.createMixRoot(myFixture, "my_app")
        val deps = myFixture.tempDirFixture.findOrCreateDir("my_app/deps")

        assertNull(classifyVfsEvent(heardCreate(deps, "phoenix"), null))
    }

    fun testClassifyVfsEvent_unpublished_classifiesBuild() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        assertEquals(SyncRequest.BuildPath(root), classifyVfsEvent(heardCreate(root, "_build"), null))
    }

    fun testClassifyHeld_createdDepInDepsPath_returnsDepRoot() {
        vendorRoot()
        val jason = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason")

        assertEquals(SyncRequest.DepRoot(jason), classifyHeld(jason.url, published()))
    }

    fun testClassifyHeld_createdSourceFolderOfADepInDepsPath_returnsDepRoot() {
        vendorRoot()
        val jason = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason")
        val lib = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor/jason/lib")

        assertEquals(SyncRequest.DepRoot(jason), classifyHeld(lib.url, published()))
    }

    fun testClassifyHeld_deletedDepInDepsPath_returnsDeleteOne() {
        vendorRoot()
        val vendor = myFixture.tempDirFixture.findOrCreateDir("my_app/vendor")

        assertEquals(SyncRequest.DeleteOne("jason", vendor.url), classifyHeld("${vendor.url}/jason", published()))
    }

    /** The delete event the VFS raises for [file], as the listener hears it once applied. */
    private fun heardDelete(file: VirtualFile): VFileDeleteEvent = heard { file.delete(this) }

    /** The create event the VFS raises for a folder [name] made in [parent], as the listener hears it once applied. */
    private fun heardCreate(parent: VirtualFile, name: String): VFileCreateEvent = heard { parent.createChildDirectory(this, name) }

    private inline fun <reified T : VFileEvent> heard(crossinline change: () -> Unit): T =
        MixSyncTestHelpers.heardVfsEvents(testRootDisposable) { WriteAction.runAndWait<Throwable> { change() } }
            .filterIsInstance<T>()
            .single()

    /** `my_app`, a content root. */
    private fun vendorRoot(depsPath: String = "vendor"): VirtualFile {
        val root = myFixture.tempDirFixture.findOrCreateDir("my_app")
        myFixture.tempDirFixture.createFile(
            "my_app/mix.exs",
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, deps_path: \"$depsPath\"]\nend\n",
        )
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        PsiTestUtil.addContentRoot(myFixture.module, root)
        return root
    }

    /** What a scan publishes now. */
    private fun published(): Umbrellas.MixFolders =
        Umbrellas.mixFoldersOf(project, ProjectRootManager.getInstance(project).contentRoots.asList())
}
