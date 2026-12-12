package org.elixir_lang.mix

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.mixExs

/** Which folders below a scanned folder hold its apps. */
class ProjectFindOtpAppsTest : PlatformTestCase() {
    /**
     * A directory whose name starts with `.` holds tooling state, such as `.claude/worktrees/<name>/` checkouts of
     * the same project, so a `mix.exs` below one is not an app of the project. Counting it would make a project
     * with one app read as an umbrella.
     */
    fun testMixExsBelowAHiddenDirectoryIsNotAnApp() {
        addMixExs("proj", "proj")
        addMixExs("proj/.claude/worktrees/a", "proj")
        addMixExs("proj/.claude/worktrees/b", "proj")

        assertEquals(listOf("/"), appPaths("proj"))
    }

    fun testAnyHiddenDirectoryIsSkipped() {
        addMixExs("proj", "proj")
        addMixExs("proj/.anything/nested", "nested")

        assertEquals(listOf("/"), appPaths("proj"))
    }

    fun testAnUmbrellasChildAppsAreStillFound() {
        addMixExs("umbrella", "umbrella")
        addMixExs("umbrella/apps/a", "a")
        addMixExs("umbrella/apps/b", "b")

        assertEquals(listOf("/", "/apps/a", "/apps/b"), appPaths("umbrella"))
    }

    fun testAProjectRootThatIsItselfHiddenStillFindsItsApp() {
        addMixExs(".hidden_proj", "hidden_proj")

        assertEquals(listOf("/"), appPaths(".hidden_proj"))
    }

    fun testAProjectsFetchedDependenciesBelowTheFolderAreNotApps() {
        addMixExs("folder/backend", "backend")
        addMixExs("folder/backend/deps/dep", "dep")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testTheFoldersOwnDependenciesAreNotAppsWhenItHoldsNoMixExs() {
        addMixExs("folder/backend", "backend")
        addMixExs("folder/deps/dep", "dep")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testAFolderOpenedInsideAProjectsDependenciesFindsTheirApps() {
        addMixExs("folder/backend", "backend")
        addMixExs("folder/backend/deps/dep", "dep")

        assertEquals(listOf("/dep"), appPaths("folder/backend/deps"))
    }

    fun testAFolderNamedAssetsFindsItsOwnApp() {
        addMixExs("assets", "assets")

        assertEquals(listOf("/"), appPaths("assets"))
    }

    fun testAProjectsBuildOutputBelowTheFolderIsNotAnApp() {
        addMixExs("folder/backend", "backend")
        addMixExs("folder/backend/_build/dev/lib/dep", "dep")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testAppsComeInNameOrderIgnoringCase() {
        addMixExs("folder/x", "gamma")
        addMixExs("folder/y", "beta")
        addMixExs("folder/z", "Alpha")

        assertEquals(listOf("Alpha", "beta", "gamma"), appsUnder("folder").map { it.name })
    }

    fun testAppsOfOneNameComeInRootPathOrder() {
        addMixExs("folder/b", "app")
        addMixExs("folder/a", "App")

        assertEquals(listOf("/a", "/b"), appPathsInScanOrder("folder"))
    }

    private fun addMixExs(directory: String, app: String) {
        myFixture.addFileToProject("$directory/mix.exs", mixExs(app))
    }

    private fun rootOf(rootDirectory: String): VirtualFile = myFixture.tempDirFixture.getFile(rootDirectory)!!

    /** The apps the scan finds under [rootDirectory], in its order. */
    private fun appsUnder(rootDirectory: String): List<OtpApp> = Project.findOtpApps(rootOf(rootDirectory), EmptyProgressIndicator())

    /** Each app's path relative to [rootDirectory], so `/` is the app at the root, in the scan's order. */
    private fun appPathsInScanOrder(rootDirectory: String): List<String> {
        val rootPath = rootOf(rootDirectory).path

        return appsUnder(rootDirectory).map { it.root.path.removePrefix(rootPath).ifEmpty { "/" } }
    }

    /** Each app's path relative to [rootDirectory], so `/` is the app at the root. */
    private fun appPaths(rootDirectory: String): List<String> = appPathsInScanOrder(rootDirectory).sorted()
}
