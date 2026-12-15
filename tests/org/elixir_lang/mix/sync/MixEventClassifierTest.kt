package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.PlatformTestCase

/**
 * Unit tests for [MixEventClassifier].
 *
 * Covers the root-detection API shared by [org.elixir_lang.mix.DepsCheckerService] and the
 * dep-sync listener adapter in [MixDepsBulkFileListener].
 *
 * Tests for the fine-grained per-event `SyncRequest` mapping live in `DepsWatcherTest`.
 *
 * VFS setup uses [MixTestFixtures] so that the same project structures are reusable across
 * all Mix-related test classes without duplicating setup code.
 */
class MixEventClassifierTest : PlatformTestCase() {

    // ------------------------------------------------------------------
    // isDepsPathForRoot
    // ------------------------------------------------------------------

    fun testIsDepsPathForRoot_mixLock() {
        assertTrue(MixEventClassifier.isDepsPathForRoot("/project/mix.lock", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_mixLock_wrongRoot() {
        assertFalse(MixEventClassifier.isDepsPathForRoot("/other/mix.lock", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_depsSubdirectory() {
        assertTrue(MixEventClassifier.isDepsPathForRoot("/project/deps/phoenix/lib/phoenix.ex", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_depsSubdirectory_wrongRoot() {
        assertFalse(MixEventClassifier.isDepsPathForRoot("/other/deps/phoenix/lib/phoenix.ex", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_buildSubdirectory() {
        assertTrue(MixEventClassifier.isDepsPathForRoot("/project/_build/dev/lib/my_app.beam", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_buildSubdirectory_wrongRoot() {
        assertFalse(MixEventClassifier.isDepsPathForRoot("/other/_build/dev/lib/my_app.beam", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_unrelatedFile_lib() {
        assertFalse(MixEventClassifier.isDepsPathForRoot("/project/lib/my_app.ex", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_unrelatedFile_config() {
        assertFalse(MixEventClassifier.isDepsPathForRoot("/project/config/config.exs", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_depsRootItself() {
        // deps/ directory itself is included (non-strict ancestor => includes the path itself)
        assertTrue(MixEventClassifier.isDepsPathForRoot("/project/deps", "/project", "/project/deps"))
    }

    fun testIsDepsPathForRoot_buildRootItself() {
        assertTrue(MixEventClassifier.isDepsPathForRoot("/project/_build", "/project", "/project/deps"))
    }

    // ------------------------------------------------------------------
    // selectTopLevelMixRoots
    // ------------------------------------------------------------------

    fun testSelectTopLevelMixRoots_prefersUmbrellaRoot() {
        val (umbrellaRoot, appRoots) = MixTestFixtures.createUmbrellaRoot(myFixture, "umbrella", "app_one", "app_two")

        val result = selectTopLevelMixRoots(listOf(umbrellaRoot) + appRoots)

        assertEquals(1, result.size)
        assertTrue(FileUtil.pathsEqual(umbrellaRoot.path, result.single().path))
    }

    fun testSelectTopLevelMixRoots_keepsSeparateProjects() {
        val (appOne, appTwo) = MixTestFixtures.createSeparateRoots(myFixture, "app_one", "app_two")

        val result = selectTopLevelMixRoots(listOf(appOne, appTwo))

        val resultPaths = result.map { it.path }.toSet()
        assertEquals(setOf(appOne.path, appTwo.path), resultPaths)
    }

    fun testSelectTopLevelMixRoots_emptyList() {
        val result = selectTopLevelMixRoots(emptyList())
        assertTrue(result.isEmpty())
    }

    fun testSelectTopLevelMixRoots_singleRoot() {
        val app = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = selectTopLevelMixRoots(listOf(app))
        assertEquals(1, result.size)
        assertTrue(FileUtil.pathsEqual(app.path, result.single().path))
    }

    fun testSelectTopLevelMixRoots_excludesRootsWithoutMixExs() {
        val realApp = MixTestFixtures.createMixRoot(myFixture, "real_app")
        val noMixExs = myFixture.tempDirFixture.findOrCreateDir("no_mix_exs") // intentionally no mix.exs

        val result = selectTopLevelMixRoots(listOf(realApp, noMixExs))
        assertEquals(1, result.size)
        assertTrue(FileUtil.pathsEqual(realApp.path, result.single().path))
    }

    fun testSelectTopLevelMixRoots_keepsAProjectNestedInAnother() {
        val outer = MixTestFixtures.createMixRoot(myFixture, "outer")
        val nested = MixTestFixtures.createMixRoot(myFixture, "outer/tools")

        assertEquals(listOf(outer, nested), selectTopLevelMixRoots(listOf(outer, nested)))
    }

    fun testSelectTopLevelMixRoots_foldsAppsIntoAnUmbrellaThatIsNoRootOfTheirs() {
        val umbrella = myFixture.tempDirFixture.findOrCreateDir("per_app_umbrella")
        myFixture.tempDirFixture.createFile("per_app_umbrella/mix.exs", MixTestFixtures.umbrellaMixExs("PerAppUmbrella"))
        val appOne = MixTestFixtures.createMixRoot(myFixture, "per_app_umbrella/apps/app_one")
        val appTwo = MixTestFixtures.createMixRoot(myFixture, "per_app_umbrella/apps/app_two")

        assertEquals(listOf(umbrella), selectTopLevelMixRoots(listOf(appOne, appTwo)))
    }

    fun testFindAffectedMixRoots_anAppsMixExsTouchesTheUmbrellaItFoldsInto() {
        val umbrella = myFixture.tempDirFixture.findOrCreateDir("per_app_umbrella")
        myFixture.tempDirFixture.createFile("per_app_umbrella/mix.exs", MixTestFixtures.umbrellaMixExs("PerAppUmbrella"))
        val appOne = MixTestFixtures.createMixRoot(myFixture, "per_app_umbrella/apps/app_one")
        val appTwo = MixTestFixtures.createMixRoot(myFixture, "per_app_umbrella/apps/app_two")

        assertEquals(setOf(umbrella), findAffectedMixRoots(listOf(appOne, appTwo), listOf("${appOne.path}/mix.exs")))
        assertEquals(setOf(umbrella), findAffectedMixRoots(listOf(appOne, appTwo), listOf("${umbrella.path}/deps/phoenix/lib/phoenix.ex")))
    }

    fun testFindAffectedMixRoots_aLeftoverDepsOfAnUmbrellaAppTouchesNothing() {
        myFixture.tempDirFixture.findOrCreateDir("per_app_umbrella")
        myFixture.tempDirFixture.createFile("per_app_umbrella/mix.exs", MixTestFixtures.umbrellaMixExs("PerAppUmbrella"))
        val appOne = MixTestFixtures.createMixRoot(myFixture, "per_app_umbrella/apps/app_one")

        assertEquals(emptySet<VirtualFile>(), findAffectedMixRoots(listOf(appOne), listOf("${appOne.path}/deps/phoenix/lib/phoenix.ex")))
    }

    fun testFindAffectedMixRoots_aDeclaredDepsPathIsWhereDepsChange() {
        val root = myFixture.tempDirFixture.findOrCreateDir("vendored")
        myFixture.tempDirFixture.createFile(
            "vendored/mix.exs",
            "defmodule Vendored.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :vendored, deps_path: \"vendor\"]\nend\n",
        )

        assertEquals(setOf(root), findAffectedMixRoots(listOf(root), listOf("${root.path}/vendor/phoenix/lib/phoenix.ex")))
        assertEquals(emptySet<VirtualFile>(), findAffectedMixRoots(listOf(root), listOf("${root.path}/deps/phoenix/lib/phoenix.ex")))
    }

    // ------------------------------------------------------------------
    // findAffectedMixRoots(candidateRoots, eventPaths) - internal overload
    // ------------------------------------------------------------------

    fun testFindAffectedMixRoots_mixExsEventMatchesRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = findAffectedMixRoots(listOf(root), listOf("${root.path}/mix.exs"))

        assertEquals(setOf(root), result)
    }

    fun testFindAffectedMixRoots_mixLockEventMatchesRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = findAffectedMixRoots(listOf(root), listOf("${root.path}/mix.lock"))

        assertEquals(setOf(root), result)
    }

    fun testFindAffectedMixRoots_depsEventMatchesRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = findAffectedMixRoots(
            listOf(root),
            listOf("${root.path}/deps/phoenix/lib/phoenix.ex")
        )

        assertEquals(setOf(root), result)
    }

    fun testFindAffectedMixRoots_buildEventMatchesRoot() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = findAffectedMixRoots(
            listOf(root),
            listOf("${root.path}/_build/dev/lib/my_app.beam")
        )

        assertEquals(setOf(root), result)
    }

    fun testFindAffectedMixRoots_unrelatedEventsProduceEmptySet() {
        val root = MixTestFixtures.createMixRoot(myFixture, "my_app")

        val result = findAffectedMixRoots(
            listOf(root),
            listOf("${root.path}/lib/my_app.ex", "${root.path}/config/config.exs")
        )

        assertTrue(result.isEmpty())
    }

    fun testFindAffectedMixRoots_mixedBatchOnlyMatchingRootsReturned() {
        // Event touches app_a/deps but not app_b - only app_a should be returned.
        val (rootA, rootB) = MixTestFixtures.createSeparateRoots(myFixture, "batch_app_a", "batch_app_b")

        val result = findAffectedMixRoots(
            listOf(rootA, rootB),
            listOf("${rootA.path}/deps/phoenix", "${rootA.path}/lib/my_app.ex")
        )

        assertEquals(setOf(rootA), result)
        assertFalse(rootB in result)
    }

    fun testFindAffectedMixRoots_umbrellaEventOnlyTouchesTopLevelRoot() {
        val (umbrellaRoot, _) = MixTestFixtures.createUmbrellaRoot(myFixture, "umbrella_fam", "fam_app_one", "fam_app_two")
        val topLevel = listOf(umbrellaRoot)

        val result = findAffectedMixRoots(
            topLevel,
            listOf("${umbrellaRoot.path}/deps/ecto")
        )

        assertEquals(1, result.size)
        assertTrue(FileUtil.pathsEqual(umbrellaRoot.path, result.single().path))
    }

    fun testFindAffectedMixRoots_emptyEventListProducesEmptySet() {
        val root = MixTestFixtures.createMixRoot(myFixture, "empty_events_app")

        val result = findAffectedMixRoots(listOf(root), emptyList())

        assertTrue(result.isEmpty())
    }

    fun testFindAffectedMixRoots_emptyCandidateListProducesEmptySet() {
        val result = findAffectedMixRoots(
            emptyList(),
            listOf("/some/path/mix.exs")
        )

        assertTrue(result.isEmpty())
    }

    private fun selectTopLevelMixRoots(roots: List<VirtualFile>): List<VirtualFile> =
        ApplicationManager.getApplication().runReadAction(
            Computable { MixEventClassifier.selectTopLevelMixRoots(project, roots).keys.toList() }
        )

    private fun findAffectedMixRoots(candidateRoots: List<VirtualFile>, eventPaths: List<String>): Set<VirtualFile> =
        ApplicationManager.getApplication().runReadAction(
            Computable { MixEventClassifier.findAffectedMixRoots(project, candidateRoots, eventPaths) }
        )
}
