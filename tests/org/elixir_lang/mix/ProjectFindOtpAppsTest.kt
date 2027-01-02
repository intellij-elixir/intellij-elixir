package org.elixir_lang.mix

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.project.mixProject
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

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

    fun testAProjectsDepsPathBelowTheFolderHoldsNoApps() {
        addMixExsReturning("folder/backend", """[app: :backend, deps_path: "vendor"]""")
        addMixExs("folder/backend/vendor/jason", "jason")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testALeftoverDepsBesideAProjectsDepsPathHoldsNoApps() {
        addMixExsReturning("folder/backend", """[app: :backend, deps_path: "vendor"]""")
        addMixExs("folder/backend/deps/old", "old")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testAnUmbrellaAppsDepsPathBesideItHoldsNoApps() {
        addMixExsReturning("umbrella", """[apps_path: "apps"]""")
        addMixExsReturning("umbrella/apps/a", """[app: :a, deps_path: "../vendor"]""")
        addMixExs("umbrella/apps/vendor/jason", "jason")

        assertEquals(listOf("/", "/apps/a"), appPaths("umbrella"))
    }

    /** A deps path the walk reaches before the app naming it, as `apps/b` before `apps/z`, holds no apps. */
    fun testAnUmbrellaAppsDepsPathTheWalkReachesFirstHoldsNoApps() {
        addMixExsReturning("umbrella", """[apps_path: "apps"]""")
        addMixExsReturning("umbrella/apps/z", """[app: :z, deps_path: "../b"]""")
        addMixExs("umbrella/apps/b/jason", "jason")

        assertEquals(listOf("/", "/apps/z"), appPaths("umbrella"))
    }

    /**
     * Mix reads a dependency's deps from the top project's deps folder and never the dependency's own `deps_path:`, so a
     * checkout in `zhost`'s deps path, `avend`, holds none of the apps its `deps_path:` names, which `zhost` does not
     * hold.
     */
    fun testADepsPathACheckoutWritesHoldsNoneOfItsHoldersApps() = aCheckoutWritingADepsPath(hostFirst = false)

    /** The same where the walk reaches the project holding the checkout first. */
    fun testWhichDepsPathsCountDoesNotHangOnWalkOrder() = aCheckoutWritingADepsPath(hostFirst = true)

    /** `ahost` sorts and measures before `avend` and `apps`, `zhost` after, which is the order the walk reaches them in. */
    private fun aCheckoutWritingADepsPath(hostFirst: Boolean) {
        val host = if (hostFirst) "ahost" else "zhost"
        addMixExsReturning("w/$host", """[app: :$host, deps_path: "../avend"]""")
        addMixExs("w/apps/main", "main")
        addMixExsReturning("w/avend/pkg", """[app: :pkg, deps_path: "../../apps"]""")

        assertEquals(listOf("/$host", "/apps/main").sorted(), appPaths("w"))
    }

    /** The walk reaches `avend/pkg` before `zapps`, which only `pkg` names, and `pkg` is no app. */
    fun testADepsPathACheckoutTheWalkReachesFirstHoldsNoneOfItsHoldersApps() {
        addMixExsReturning("w/avend/pkg", """[app: :pkg, deps_path: "../../zapps"]""")
        addMixExs("w/zapps/main", "main")
        addMixExsReturning("w/zhost", """[app: :zhost, deps_path: "../avend"]""")

        assertEquals(listOf("/zapps/main", "/zhost"), appPaths("w"))
    }

    /** Each is under the other's deps path, so neither is held by a project that is itself kept. */
    fun testTwoProjectsWhoseDepsPathsNameEachOtherAreBothApps() {
        addMixExsReturning("w/a", """[app: :a, deps_path: "../b"]""")
        addMixExsReturning("w/b", """[app: :b, deps_path: "../a"]""")

        assertEquals(listOf("/a", "/b"), appPaths("w"))
    }

    /** `zhost` holds `c`, `c` holds `b`, `b` holds `a`: `c` and `a` are checkouts, `b` is held only by `c`. */
    fun testADepsPathChainKeepsEveryOtherProject() {
        addMixExsReturning("w/zhost", """[app: :zhost, deps_path: "../a1"]""")
        addMixExsReturning("w/a1/c", """[app: :c, deps_path: "../../b1"]""")
        addMixExsReturning("w/b1/b", """[app: :b, deps_path: "../../c1"]""")
        addMixExs("w/c1/a", "a")

        assertEquals(listOf("/b1/b", "/zhost"), appPaths("w"))
    }

    fun testTheRootsOwnDepsPathIsNotWalked() {
        addMixExsReturning("folder", """[app: :root, deps_path: "vendor"]""")
        addMixExs("folder/vendor/pkg", "pkg")

        assertEquals(listOf("/"), appPaths("folder"))
    }

    /** A deps path in `İ` holds none of the apps in `i`, which NTFS keeps apart. */
    fun testADepsPathInDottedCapitalIHoldsNoAppsInI() {
        addMixExsReturning("umbrella", """[apps_path: "apps"]""")
        addMixExsReturning("umbrella/apps/a", """[app: :a, deps_path: "../\u0130"]""")
        addMixExs("umbrella/apps/i/jason", "jason")

        assertEquals(listOf("/", "/apps/a", "/apps/i/jason"), appPaths("umbrella"))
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

    fun testATestFixturesMixExsIsNotAnApp() {
        addMixExs("proj", "proj")
        addMixExs("proj/test/fixtures/x", "x")

        assertEquals(listOf("/"), appPaths("proj"))
    }

    fun testAPrivTemplatesMixExsIsNotAnApp() {
        addMixExs("proj", "proj")
        addMixExs("proj/priv/templates/gen", "gen")

        assertEquals(listOf("/"), appPaths("proj"))
    }

    fun testNoCanonicallyMarkedFolderOfAMixProjectHoldsAnApp() {
        val unknownPaths = "[app: :proj, elixirc_paths: Paths.all()]"
        val rows = listOf(
            "lib", "web", "spec", "test", ".elixir_ls", "assets/node_modules/phoenix", "assets/node_modules/phoenix_html",
            "cover", "doc", "logs",
        ).map { it to unknownPaths } + ("dev" to """[app: :proj, elixirc_paths: ["lib", "dev"]]""")

        val held = rows.withIndex().filter { (index, row) ->
            val (folder, keywords) = row
            addMixExsReturning("proj$index", keywords)
            addMixExs("proj$index/$folder/x", "x")
            appPaths("proj$index") != listOf("/")
        }.map { (_, row) -> row.first }

        assertEquals("the marked folders an app is found in", emptyList<String>(), held)
    }

    /** The fixture's folder is its module's source root. */
    fun testAScannedRootInsideASourceFolderIsWalked() {
        addMixExs("folder/backend", "backend")

        val sourceRoot = rootOf("")
        assertTrue("$sourceRoot is a source root", sourceRoot in ModuleRootManager.getInstance(module).sourceRoots)
        assertEquals(listOf("/folder/backend"), appPaths(""))
        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    fun testAppsUnderLibOfARootThatIsNoMixProjectAreFound() {
        addMixExs("folder/lib/a", "a")
        addMixExs("folder/lib/b", "b")

        assertEquals(listOf("/lib/a", "/lib/b"), appPaths("folder"))
    }

    fun testAnUmbrellaAppNamedWebIsAnApp() {
        addMixExsReturning("umbrella", "[apps_path: Paths.apps()]")
        addMixExs("umbrella/apps/web", "web")

        assertEquals(listOf("/", "/apps/web"), appPaths("umbrella"))
    }

    fun testAnUmbrellaAppNamedAssetsIsAnApp() {
        myFixture.addFileToProject("umbrella/mix.exs", UMBRELLA_MIX_EXS)
        addMixExs("umbrella/apps/assets", "assets")

        assertEquals(listOf("/", "/apps/assets"), appPaths("umbrella"))
    }

    fun testNestedTestsAndConfigHoldNoApp() {
        addMixExs("repo/api", "api")
        addMixExs("repo/api/tests/e2e", "e2e")
        addMixExs("repo/api/config/x", "x")

        assertEquals(listOf("/api"), appPaths("repo"))
    }

    fun testAProjectsAssetsHoldNoApp() {
        addMixExs("proj", "proj")
        addMixExs("proj/assets/x", "x")
        addMixExs("repo/api", "api")
        addMixExs("repo/api/assets/x", "x")

        assertEquals(listOf("/") to listOf("/api"), appPaths("proj") to appPaths("repo"))
    }

    fun testAPlainRootsAssetsHoldNoApp() {
        addMixExs("folder/backend", "backend")
        addMixExs("folder/assets/x", "x")

        assertEquals(listOf("/backend"), appPaths("folder"))
    }

    /** An umbrella compiles and tests nothing of its own, so its `test` is a folder like any other. */
    fun testAMixProjectInAnUmbrellasOwnTestIsAnApp() {
        myFixture.addFileToProject("umbrella/mix.exs", UMBRELLA_MIX_EXS)
        addMixExs("umbrella/test/x", "x")

        assertEquals(listOf("/", "/test/x"), appPaths("umbrella"))
    }

    fun testAProjectThatCompilesItsOwnFolderStillHoldsApps() {
        addMixExsReturning("proj", """[app: :proj, elixirc_paths: ["."]]""")
        addMixExs("proj/inner", "inner")

        assertEquals(listOf("/", "/inner"), appPaths("proj"))
    }

    fun testAppsComeInNameOrderIgnoringCase() {
        addMixExs("folder/x", "gamma")
        addMixExs("folder/y", "beta")
        addMixExs("folder/z", "Alpha")

        assertEquals(listOf("Alpha", "beta", "gamma"), appsUnder(rootOf("folder")).map { it.name })
    }

    fun testAppsOfOneNameComeInRootPathOrder() {
        addMixExs("folder/b", "app")
        addMixExs("folder/a", "App")

        assertEquals(listOf("/a", "/b"), appPathsInScanOrder("folder"))
    }

    fun testANestedProjectNeedsAProjectsFiles() {
        val found = mapOf(
            "formatter" to listOf(".formatter.exs", "lib/a.ex"),
            "gitignore" to listOf(".gitignore", "lib/a.ex"),
            "lock" to listOf("mix.lock", "lib/a.ex"),
            "readme" to listOf("README.md", "lib/a.ex"),
            "readme_in_lower_case" to listOf("readme.txt", "lib/a.ex"),
            "with_apps" to listOf("README.md", "apps/a/a.ex"),
        )
        val leftOut = mapOf(
            "bare" to emptyList(),
            "no_folder" to listOf("README.md", ".formatter.exs", ".gitignore", "mix.lock", "src/a.erl"),
            "no_file" to listOf("lib/a.ex", "apps/a/a.ex", "config/config.exs"),
            "lib_a_file" to listOf("README.md", "lib"),
        )
        for ((name, files) in found + leftOut) {
            for (file in files + "mix.exs") myFixture.addFileToProject("repo/$name/$file", if (file == "mix.exs") mixExs(name) else "")
        }

        assertEquals(found.keys.map { "/$it" }.sorted(), appPaths("repo"))
    }

    fun testAnUmbrellaBringsItsBareApps() {
        for (umbrella in listOf("hub", "hub/apps/inner", "fixture", "fixture/apps/inner")) {
            myFixture.addFileToProject("repo/$umbrella/mix.exs", UMBRELLA_MIX_EXS)
            myFixture.addFileToProject("repo/$umbrella/apps/a/mix.exs", mixExs("a"))
        }
        // `hub`, and the one in `fixture`, which has neither, are projects by their own files.
        for (umbrella in listOf("hub", "fixture/apps/inner")) myFixture.addFileToProject("repo/$umbrella/README.md", "")

        assertEquals(
            listOf("/fixture/apps/inner", "/fixture/apps/inner/apps/a", "/hub", "/hub/apps/a", "/hub/apps/inner", "/hub/apps/inner/apps/a"),
            appPaths("repo"),
        )
        assertEquals("scanned itself", listOf("/", "/apps/a", "/apps/inner", "/apps/inner/apps/a"), appPaths("repo/fixture"))
    }

    fun testAnUmbrellaBringsABareAppItLinksTo() {
        val dir = FileUtil.createTempDirectory("linked_app", null)
        for ((path, text) in mixProject("hub", mixExs = UMBRELLA_MIX_EXS) + listOf("shared/alpha/mix.exs" to mixExs("alpha"), "shared/beta/mix.exs" to mixExs("beta"))) {
            FileUtil.writeToFile(File(dir, path), text)
        }
        Files.createSymbolicLink(Files.createDirectory(dir.toPath().resolve("hub/apps")).resolve("alpha"), Path.of("../../shared/alpha"))

        assertEquals(listOf("/hub", "/shared/alpha"), appPathsInScanOrder(writtenFolder(dir)).sorted())
    }

    fun testABareProjectScannedItselfIsFound() {
        myFixture.addFileToProject("repo/bare/mix.exs", mixExs("bare"))

        assertEquals(listOf("/"), appPaths("repo/bare"))
    }

    private fun addMixExs(directory: String, app: String) = addMixProject(directory, mixExs(app))

    private fun addMixExsReturning(directory: String, keywords: String) = addMixProject(directory, mixExsReturning(keywords))

    /** The Mix project in [directory]: its `mix.exs` alone in a folder a test scans, the files `mix new` writes in one below that. */
    private fun addMixProject(directory: String, mixExs: String) {
        val files = mixProject(directory, mixExs = mixExs)
        for ((path, text) in if ('/' in directory) files else files.take(1).toTypedArray()) myFixture.addFileToProject(path, text)
    }

    private fun rootOf(rootDirectory: String): VirtualFile = myFixture.tempDirFixture.getFile(rootDirectory)!!

    /** The apps the scan finds under [root], in its order: the same in an open project as in an import, before there is one. */
    private fun appsUnder(root: VirtualFile): List<OtpApp> {
        val imported = Project.findOtpApps(null, root, EmptyProgressIndicator())
        assertEquals("in the open project", imported, Project.findOtpApps(project, root, EmptyProgressIndicator()))
        return imported
    }

    /** Each app's path relative to [rootDirectory], so `/` is the app at the root, in the scan's order. */
    private fun appPathsInScanOrder(rootDirectory: String): List<String> = appPathsInScanOrder(rootOf(rootDirectory))

    private fun appPathsInScanOrder(root: VirtualFile): List<String> =
        appsUnder(root).map { it.root.path.removePrefix(root.path).ifEmpty { "/" } }

    /** Each app's path relative to [rootDirectory], so `/` is the app at the root. */
    private fun appPaths(rootDirectory: String): List<String> = appPathsInScanOrder(rootDirectory).sorted()
}
