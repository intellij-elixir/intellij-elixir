package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project._import.mixExs as mixExsOf
import org.elixir_lang.mix.project.mixExsReturning

/** Writes in [folder] a `mix.exs` whose `project/0` returns [body]. */
private fun writeMixExs(folder: VirtualFile, body: String): VirtualFile =
    VfsTestUtil.createFile(folder, MIX_EXS, mixExsReturning(body))

/** The `project/0` of an umbrella whose apps are under `apps`, as `mix new --umbrella` writes it. */
private const val UMBRELLA = "[apps_path: \"apps\"]"

/** The folder [path] under [umbrella]'s, as the app [name], holding a `mix.exs` when [mixExs]. */
private fun stageApp(umbrella: VirtualFile, name: String, path: String = "apps/$name", mixExs: Boolean = true): VirtualFile =
    VfsTestUtil.createDir(umbrella, path).also { if (mixExs) mixExsOf(it, name) }

/** [folder] as the umbrella [root]'s, as `mix new --umbrella` writes it, with each of [apps] under its `apps`. */
internal fun stageUmbrella(folder: VirtualFile, root: Module, apps: List<Module>) {
    writeMixExs(folder, UMBRELLA)
    PsiTestUtil.addContentRoot(root, folder)
    for (app in apps) PsiTestUtil.addContentRoot(app, stageApp(folder, app.name))
}

/** An umbrella's apps as Mix finds them: the folders under its `apps_path:`, or those `apps:` names, holding a `mix.exs`. */
class UmbrellasTest : HeavyTestCase() {
    private lateinit var workspace: VirtualFile
    private lateinit var hubFolder: VirtualFile
    private lateinit var hub: Module

    override fun setUp() {
        super.setUp()
        workspace = tempDir.createVirtualDir()
        hubFolder = VfsTestUtil.createDir(workspace, "hub")
        hub = moduleAt("hub", hubFolder)
    }

    private fun umbrella(body: String = UMBRELLA) =
        writeMixExs(hubFolder, body).also { PsiDocumentManager.getInstance(project).commitAllDocuments() }

    /** A module [name] whose folder is [path] under [parent], the umbrella's by default, holding a `mix.exs` when [mixExs]. */
    private fun app(name: String, path: String = "apps/$name", mixExs: Boolean = true, parent: VirtualFile = hubFolder): Module =
        moduleAt(name, stageApp(parent, name, path, mixExs))

    /** A second umbrella, `other`, beside the hub, whose `project/0` returns [body]. */
    private fun otherUmbrella(body: String): Module =
        moduleAt("other", VfsTestUtil.createDir(workspace, "other").also { writeMixExs(it, body) })

    private val modules: List<Module> get() = ModuleManager.getInstance(project).modules.toList()

    private fun appsOfHub(): List<Module> = ReadAction.computeBlocking<List<Module>, Throwable> { Umbrellas.appsOf(hub, modules) }

    private fun roots(): Map<Module, Module> = ReadAction.computeBlocking<Map<Module, Module>, Throwable> { Umbrellas.rootsOf(modules) }

    /** The umbrella whose `project/0` returns [body] has no apps, `alpha` at [path] under it included. */
    private fun assertGroupsNothing(body: String, path: String = "apps/alpha") {
        umbrella(body)
        app("alpha", path)

        assertEmpty(appsOfHub())
        assertEmpty(roots().keys)
    }

    fun testAppsAreFoldersWithMixExs() {
        umbrella()
        val alpha = app("alpha")
        val beta = app("beta")

        assertEquals(listOf(alpha, beta), appsOfHub())
        assertEquals(mapOf(alpha to hub, beta to hub), roots())
    }

    /** Mix warns of a folder whose `mix.exs` is missing or no file, and leaves it out. */
    fun testFolderWithoutMixExsIsNoApp() {
        umbrella()
        val alpha = app("alpha")
        app("beta", mixExs = false)
        app("gamma", mixExs = false)
        VfsTestUtil.createDir(hubFolder, "apps/gamma/$MIX_EXS")

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    fun testStrayFileIsNoApp() {
        umbrella()
        val alpha = app("alpha")
        moduleAt("stray", VfsTestUtil.createFile(hubFolder, "apps/stray", ""))

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    /** Mix joins `apps_path:` to the umbrella's folder as written, so its apps may sit beside it. */
    fun testAppsBesideTheUmbrella() {
        umbrella("[apps_path: \"../apps\"]")
        val alpha = app("alpha", parent = workspace)

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    /** An umbrella that is not its module's first content root still has its apps. */
    fun testAnUmbrellaThatIsAModulesSecondContentRootHasItsApps() {
        PsiTestUtil.addContentRoot(hub, VfsTestUtil.createDir(workspace, "umbrella").also { writeMixExs(it, "[apps_path: \"../apps\"]") })
        val alpha = app("alpha", parent = workspace)

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    /** Mix lists every folder under `apps_path:` for `apps: nil`, as for no `apps:`. */
    fun testAppsNilListsEveryApp() {
        umbrella("[apps_path: \"apps\", apps: nil]")
        val alpha = app("alpha")

        assertEquals(listOf(alpha), appsOfHub())
    }

    fun testAppsKeyLimitsTheApps() {
        umbrella("[apps_path: \"apps\", apps: [:alpha]]")
        val alpha = app("alpha")
        app("beta")

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    /** `apps:` that isn't a list of atoms makes Mix raise, so the umbrella's apps aren't known. */
    fun testAppsNotAListGroupsNothing() = assertGroupsNothing("[apps_path: \"apps\", apps: :alpha]")

    fun testOtherAppsPath() {
        umbrella("[apps_path: \"components\"]")
        val alpha = app("alpha", "components/alpha")
        app("beta")

        assertEquals(listOf(alpha), appsOfHub())
        assertEquals(mapOf(alpha to hub), roots())
    }

    /** Each app goes to its umbrella, and an app two umbrellas list to the first of them in module order. */
    fun testRootsOfMapsEachAppToItsFirstUmbrella() {
        umbrella("[apps_path: \"../apps\"]")
        val alpha = app("alpha", parent = workspace)
        otherUmbrella("[apps_path: \"../apps\"]")
        val beta = app("beta", parent = workspace)

        assertEquals(mapOf(alpha to hub, beta to hub), roots())
    }

    /** An app that is itself an umbrella, as Mix loads one, is the outermost umbrella's, and so are its own apps. */
    fun testNestedUmbrellasAppsAreTheOutermosts() {
        umbrella()
        val innerFolder = stageApp(hubFolder, "inner", mixExs = false)
        writeMixExs(innerFolder, "[app: :inner, apps_path: \"apps\"]")
        val inner = moduleAt("inner", innerFolder)
        val leaf = app("leaf", parent = innerFolder)

        assertEquals(mapOf(inner to hub, leaf to hub), roots())
    }

    /** Two umbrellas each listing the other leave neither outermost, so neither is grouped. */
    fun testUmbrellasListingEachOtherGroupNothing() {
        umbrella("[apps_path: \"..\"]")
        otherUmbrella("[apps_path: \"..\"]")

        assertEmpty(roots().keys)
    }

    /** Mix reads an absolute `apps_path:` as written, which names no folder under the umbrella's. */
    fun testAbsoluteAppsPathGroupsNothing() = assertGroupsNothing("[apps_path: \"/apps\"]")

    fun testMissingAppsFolderHasNoApps() = assertGroupsNothing(UMBRELLA, "lib/alpha")

    fun testUnknownAppsPathGroupsNothing() = assertGroupsNothing("[apps_path: Path.join(\"a\", \"b\")]")

    /** Mix counts `apps_path: false` an umbrella with no apps. */
    fun testAppsPathFalseGroupsNothing() = assertGroupsNothing("[apps_path: false]")

    fun testNotUmbrella() = assertGroupsNothing("[app: :hub]")

    /** Each lookup asks every module's folder for its apps, so the hub's `mix.exs` is read once until it or a folder changes. */
    fun testAnUmbrellasAppsAreReadOnceAcrossLookups() {
        umbrella()
        val alpha = folderOf(app("alpha"))

        val (first, second) = withNoFolderChanging {
            val first = appFoldersOfHub()
            repeat(2) { ReadAction.computeBlocking<VirtualFile, Throwable> { Umbrellas.depsProjectOf(project, alpha) } }
            first to appFoldersOfHub()
        }

        assertSame(first, second)
    }

    fun testAnAppsPathEditIsSeenOnTheNextLookup() {
        umbrella()
        val alpha = folderOf(app("alpha"))
        val beta = folderOf(app("beta", path = "packages/beta"))
        assertEquals(setOf(alpha), appFoldersOfHub())

        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(hubFolder.findChild(MIX_EXS)!!, mixExsReturning("[apps_path: \"packages\"]")) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals(setOf(beta), appFoldersOfHub())
    }

    fun testANewAppFolderIsSeenOnTheNextLookup() {
        umbrella()
        val alpha = folderOf(app("alpha"))
        assertEquals(setOf(alpha), appFoldersOfHub())

        val gamma = stageApp(hubFolder, "gamma")

        assertEquals(setOf(alpha, gamma), appFoldersOfHub())
    }

    fun testADepsPathEditIsSeenOnTheNextLookup() {
        umbrella()
        assertEquals("${hubFolder.path}/deps", depsPathOfHub())

        WriteAction.runAndWait<Throwable> {
            VfsUtil.saveText(hubFolder.findChild(MIX_EXS)!!, mixExsReturning("[apps_path: \"apps\", deps_path: \"vendor\"]"))
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals("${hubFolder.path}/vendor", depsPathOfHub())
    }

    /** A `deps` beside a project whose `deps_path:` names another folder is no longer Mix's, but may hold old checkouts. */
    fun testADepsBesideADeclaredDepsPathIsALeftover() {
        umbrella("[app: :hub, deps_path: \"vendor\"]")

        assertEquals(
            Umbrellas.DepsFolders(mapOf("${hubFolder.path}/vendor" to listOf(hubFolder)), mapOf("${hubFolder.path}/deps" to hubFolder)),
            depsFoldersOf(hubFolder),
        )
    }

    fun testAnUmbrellaAppsOwnDepsIsALeftover() {
        umbrella()
        val alpha = folderOf(app("alpha"))

        assertEquals(
            Umbrellas.DepsFolders(mapOf("${hubFolder.path}/deps" to listOf(hubFolder)), mapOf("${alpha.path}/deps" to alpha)),
            depsFoldersOf(hubFolder, alpha),
        )
    }

    /** An umbrella imported one module per app is no folder asked about, but it made libraries from its old `deps`. */
    fun testADepsBesideAnUmbrellasDeclaredDepsPathIsALeftoverWhenOnlyItsAppIsAskedAbout() {
        umbrella("[apps_path: \"apps\", deps_path: \"vendor\"]")
        val alpha = folderOf(app("alpha"))

        assertEquals(
            Umbrellas.DepsFolders(
                mapOf("${hubFolder.path}/vendor" to listOf(hubFolder)),
                mapOf("${alpha.path}/deps" to alpha, "${hubFolder.path}/deps" to hubFolder),
            ),
            depsFoldersOf(alpha),
        )
    }

    fun testAProjectKeepingItsDepsInDepsHasNoLeftover() {
        umbrella("[app: :hub]")

        assertEquals(Umbrellas.DepsFolders(mapOf("${hubFolder.path}/deps" to listOf(hubFolder)), emptyMap()), depsFoldersOf(hubFolder))
    }

    /** A `deps` another project keeps its deps in is Mix's, whatever the project beside it declares. */
    fun testADepsAnotherProjectKeepsItsDepsInIsNoLeftover() {
        umbrella("[app: :hub, deps_path: \"vendor\"]")
        val other = folderOf(otherUmbrella("[app: :other, deps_path: \"../hub/deps\"]"))
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals(
            Umbrellas.DepsFolders(
                mapOf("${hubFolder.path}/vendor" to listOf(hubFolder), "${hubFolder.path}/deps" to listOf(other)),
                mapOf("${other.path}/deps" to other),
            ),
            depsFoldersOf(hubFolder, other),
        )
    }

    /** An absolute `deps_path:` names a folder on the machine Mix runs on, so only the `deps` beside the project is known. */
    fun testADepsBesideAnAbsoluteDepsPathIsALeftover() {
        umbrella("[app: :hub, deps_path: \"/vendor\"]")

        assertEquals(Umbrellas.DepsFolders(emptyMap(), mapOf("${hubFolder.path}/deps" to hubFolder)), depsFoldersOf(hubFolder))
    }

    /** Mix builds an umbrella's apps in the umbrella's `build_path`, which it gives them as their `deps_build_path`. */
    fun testAnUmbrellaAppBuildsInTheUmbrellasBuild() {
        umbrella()
        val alpha = folderOf(app("alpha"))

        assertEquals("${hubFolder.path}/_build", buildPathOf(alpha))
    }

    fun testAnAppOfAnUmbrellaThatIsAnAppBuildsInTheOutermostUmbrellasBuild() {
        umbrella()
        val innerFolder = stageApp(hubFolder, "inner", mixExs = false)
        writeMixExs(innerFolder, "[app: :inner, apps_path: \"apps\"]")
        moduleAt("inner", innerFolder)
        val leaf = folderOf(app("leaf", parent = innerFolder))

        assertEquals("${hubFolder.path}/_build", buildPathOf(leaf))
        assertEquals("${hubFolder.path}/_build", buildPathOf(innerFolder))
    }

    fun testAProjectOnItsOwnBuildsInItsOwnBuild() {
        umbrella("[app: :hub]")

        assertEquals("${hubFolder.path}/_build", buildPathOf(hubFolder))
    }

    /** A folder above a deps path makes it, unless it is also at or above the project keeping its deps there. */
    fun testAFolderAboveADepsPathMakesItForTheProjectsItIsNotAbove() {
        assertTrue(Umbrellas.makesDepsPath("/w/inner", "/w/inner/deps", "/w/p2"))
        assertFalse(Umbrellas.makesDepsPath("/w/inner", "/w/inner/deps", "/w/inner/p1"))
        assertFalse(Umbrellas.makesDepsPath("/w/inner/deps", "/w/inner/deps", "/w/p2"))
    }

    /**
     * A `deps_path:` below a folder written in another case than the disk's is in the folder the disk has where the file
     * system folds case, before Mix makes the rest of it.
     */
    fun testADepsPathBelowAFolderWrittenInAnotherCaseIsInTheFolderTheDiskHasWhereCaseFolds() {
        umbrella("[app: :hub, deps_path: \"Vendor/deps\"]")
        VfsTestUtil.createDir(hubFolder, "vendor")

        assertEquals(
            if (SystemInfoRt.isFileSystemCaseSensitive) "${hubFolder.path}/Vendor/deps" else "${hubFolder.path}/vendor/deps",
            depsPathOfHub(),
        )
    }

    /** The `deps` beside a `deps_path: "Deps"` is that folder where the file system folds case, so no leftover. */
    fun testADepsBesideADepsPathDifferingOnlyInCaseIsNoLeftoverWhereCaseFolds() {
        umbrella("[app: :hub, deps_path: \"Deps\"]")

        assertEquals(
            Umbrellas.DepsFolders(
                mapOf("${hubFolder.path}/Deps" to listOf(hubFolder)),
                if (SystemInfoRt.isFileSystemCaseSensitive) mapOf("${hubFolder.path}/deps" to hubFolder) else emptyMap(),
            ),
            depsFoldersOf(hubFolder),
        )
    }

    /** Two `deps_path:`s naming one folder in two cases, before it is there, are one deps path where case folds. */
    fun testDepsPathsNamingOneFolderInTwoCasesAreOneWhereCaseFolds() {
        umbrella("[app: :hub, deps_path: \"../Shared\"]")
        val other = folderOf(otherUmbrella("[app: :other, deps_path: \"../shared\"]"))
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals(
            if (SystemInfoRt.isFileSystemCaseSensitive) {
                mapOf("${workspace.path}/Shared" to listOf(hubFolder), "${workspace.path}/shared" to listOf(other))
            } else {
                mapOf("${workspace.path}/Shared" to listOf(hubFolder, other))
            },
            depsFoldersOf(hubFolder, other).depsPaths,
        )
    }

    /** A deps path one scan spells as the disk has it and the next as written is not moved where case folds. */
    fun testADepsPathSpeltInAnotherCaseIsNoMoveWhereCaseFolds() {
        fun scan(depsPath: String) = Umbrellas.MixFolders(mapOf(depsPath to listOf("/w/solo")), emptyMap(), setOf("/w/solo"), emptySet())

        assertEquals(SystemInfoRt.isFileSystemCaseSensitive, scan("/w/solo/Vendor/deps").depsMovedSince(scan("/w/solo/vendor/deps")))
    }

    /**
     * A `mix.exs` in a folder spelt in another case is that folder's where case folds, and in `i` is never one in `İ`,
     * which NTFS keeps apart.
     */
    fun testAMixExsInAFolderSpeltInAnotherCaseIsItsWhereCaseFolds() {
        assertEquals(SystemInfoRt.isFileSystemCaseSensitive, !Umbrellas.isMixExsOf(listOf("/w/Solo"), "/w/solo/$MIX_EXS"))
        assertFalse(Umbrellas.isMixExsOf(listOf("/w/\u0130"), "/w/i/$MIX_EXS"))
    }

    /** In a WSL distribution, whose file system tells case apart even on a Windows host, `Vendor` is not `vendor`. */
    fun testAFolderDifferingOnlyInCaseMakesNoDepsPathInAWslDistribution() {
        val solo = "//wsl.localhost/Ubuntu/home/u/solo"

        assertTrue(Umbrellas.makesDepsPath("$solo/vendor", "$solo/vendor/deps", solo))
        assertFalse(Umbrellas.makesDepsPath("$solo/Vendor", "$solo/vendor/deps", solo))
    }

    /** A folder in another case makes a deps path where case folds, and `i` never makes one in `İ`, which NTFS keeps apart. */
    fun testAFolderInAnotherCaseMakesADepsPathWhereCaseFolds() {
        assertEquals(SystemInfoRt.isFileSystemCaseSensitive, !Umbrellas.makesDepsPath("/w/I", "/w/i/deps", "/w/app"))
        assertFalse(Umbrellas.makesDepsPath("/w/i", "/w/\u0130/deps", "/w/app"))
    }

    private fun buildPathOf(folder: VirtualFile): String =
        ReadAction.computeBlocking<String, Throwable> { Umbrellas.buildPathOf(project, folder) }

    private fun depsFoldersOf(vararg folders: VirtualFile): Umbrellas.DepsFolders =
        ReadAction.computeBlocking<Umbrellas.DepsFolders, Throwable> { Umbrellas.depsFoldersOf(project, folders.asList()) }

    private fun depsPathOfHub(): String? =
        ReadAction.computeBlocking<String?, Throwable> { Umbrellas.depsPathOf(project, hubFolder) }

    private fun folderOf(module: Module): VirtualFile = ModuleRootManager.getInstance(module).contentRoots.single()

    /** What [read] answers in a run during which nothing in the process, this test or not, made or removed a folder. */
    private fun <T> withNoFolderChanging(read: () -> T): T {
        repeat(100) {
            val changes = VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount
            val answer = read()
            if (VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount == changes) return answer
        }
        throw AssertionError("a folder changed during each of 100 reads")
    }

    private fun appFoldersOfHub(): Set<VirtualFile> =
        ReadAction.computeBlocking<Set<VirtualFile>, Throwable> { Umbrellas.appFolders(project, hubFolder) }
}
