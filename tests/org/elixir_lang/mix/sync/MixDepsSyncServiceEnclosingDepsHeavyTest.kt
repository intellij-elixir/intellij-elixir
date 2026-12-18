package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.mix.project.mixExs
import java.io.File
import java.util.concurrent.Callable

/**
 * A module inside another module's Mix project that has a `deps`: the module takes that `deps` only where it is an app
 * of the umbrella there, as Mix does.
 */
class MixDepsSyncServiceEnclosingDepsHeavyTest : HeavyTestCase() {
    override fun tearDown() {
        runAll(
            { MixSyncTestHelpers.removeAllLibraries(project) },
            { super.tearDown() },
        )
    }

    fun testAProjectNestedInAProjectThatIsNotAnUmbrellaTakesNoneOfItsDeps() =
        nestedInAProjectThatIsNotAnUmbrella(::mixFileOf)

    fun testAProjectNestedInAProjectThatIsNotAnUmbrellaTakesNoneOfItsDepsOnAWholeSync() =
        nestedInAProjectThatIsNotAnUmbrella { _, _ -> SyncRequest.All }

    fun testAProjectNestedInAProjectThatIsNotAnUmbrellaTakesNoneOfItsDepsWhenTheyChange() =
        nestedInAProjectThatIsNotAnUmbrella { module, depsOwner ->
            // A change in the enclosing project's deps leaves the nested project as its own sync wired it.
            libraryEntriesAfter(module, SyncRequest.All)
            SyncRequest.DepsRoot(ReadAction.nonBlocking(Callable { depsOwner.findChild("deps")!! }).executeSynchronously())
        }

    fun testAFolderAnUmbrellasAppsLeavesOutTakesNoneOfItsDeps() = leftOutOfAnUmbrellasApps(::mixFileOf)

    fun testAFolderAnUmbrellasAppsLeavesOutTakesNoneOfItsDepsOnAWholeSync() =
        leftOutOfAnUmbrellasApps { _, _ -> SyncRequest.All }

    fun testAnAppOfAnUmbrellaWithNoDepsYetTakesNoneOfAnEnclosingProjectsDeps() =
        anAppOfAnUmbrellaInAnotherProject(::mixFileOf)

    fun testAnAppOfAnUmbrellaWithNoDepsYetTakesNoneOfAnEnclosingProjectsDepsOnAWholeSync() =
        anAppOfAnUmbrellaInAnotherProject { _, _ -> SyncRequest.All }

    fun testAnUmbrellaAppTakesTheUmbrellasDepsOverALeftoverDepsOfItsOwn() = anUmbrellaAppWithALeftoverDeps(::mixFileOf)

    fun testAnUmbrellaAppTakesTheUmbrellasDepsOverALeftoverDepsOfItsOwnOnAWholeSync() =
        anUmbrellaAppWithALeftoverDeps { _, _ -> SyncRequest.All }

    fun testAnAppBesideItsUmbrellaTakesTheUmbrellasDeps() = anAppBesideItsUmbrella(request = ::mixFileOf)

    fun testAnAppBesideItsUmbrellaTakesTheUmbrellasDepsOnAWholeSync() = anAppBesideItsUmbrella { _, _ -> SyncRequest.All }

    fun testAnAppBesideAnUmbrellaThatIsAModulesSecondRootTakesTheUmbrellasDeps() =
        anAppBesideItsUmbrella(behindAnotherRoot = true, request = ::mixFileOf)

    fun testAnAppBesideAnUmbrellaThatIsAModulesSecondRootTakesTheUmbrellasDepsOnAWholeSync() =
        anAppBesideItsUmbrella(behindAnotherRoot = true) { _, _ -> SyncRequest.All }

    fun testAnEventInTheDepsOfAnUmbrellaBesideItsAppsWiresTheApps() =
        anAppBesideItsUmbrella { _, umbrella -> SyncRequest.DepsRoot(child(umbrella, "deps")) }

    fun testAnEventInADepOfAnUmbrellaBesideItsAppsWiresTheApps() =
        anAppBesideItsUmbrella { _, umbrella -> SyncRequest.DepRoot(child(umbrella, "deps/phoenix")) }

    fun testProjectsSharingADepsFolderEachGetItsLibraries() = projectsSharingADepsFolder { SyncRequest.All }

    fun testProjectsSharingADepsFolderEachGetItsLibrariesWhenItChanges() =
        projectsSharingADepsFolder { hub -> SyncRequest.DepsRoot(child(hub, "deps")) }

    fun testProjectsSharingADepsFolderEachGetItsLibrariesWhenADepChanges() =
        projectsSharingADepsFolder { hub -> SyncRequest.DepRoot(child(hub, "deps/phoenix")) }

    fun testDeletingADepsFolderProjectsShareRemovesEachsLibraries() =
        deletingFromADepsFolderProjectsShare("deps") { hub -> SyncRequest.DeleteAll("${hub.url}/deps") }

    fun testDeletingADepOfADepsFolderProjectsShareRemovesEachsLibrary() =
        deletingFromADepsFolderProjectsShare("deps/phoenix") { hub -> SyncRequest.DeleteOne("phoenix", "${hub.url}/deps", hub.url) }

    fun testASubdirDepOfOneOfTwoProjectsInAModuleTakesItsOwnProjectsLibrary() =
        twoProjectsInAModuleWithASubdirDep { SyncRequest.All }

    fun testASubdirDepOfOneOfTwoProjectsInAModuleTakesItsOwnProjectsLibraryWhenItsMixExsChanges() =
        twoProjectsInAModuleWithASubdirDep { beta -> SyncRequest.MixFile(child(beta, "mix.exs")) }

    fun testASubdirDepInADepsFolderOutsideTheProjectTakesALibraryOfItsProject() {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(
            File(workspaceDir, "alpha"),
            "[app: :alpha, version: \"0.1.0\", deps_path: \"../shared\", deps: deps()]",
            "\n  def deps do\n    [{:foo, git: \"https://example.com/foo.git\", subdir: \"sd\"}]\n  end\n",
        )
        File(workspaceDir, "shared/foo/sd/lib").mkdirs()
        val workspace = writtenFolder(workspaceDir)
        val alpha = workspace.findChild("alpha")!!
        val module = createModule("alpha").also { PsiTestUtil.addContentRoot(it, alpha) }

        val entries = libraryEntriesAfter(module, SyncRequest.All)

        assertTrue("no library of alpha's: $entries", entries.any { it.endsWith(" [${contentRootToken(project, alpha.url)}]") })
    }

    fun testAPathDepIntoASubdirDepOfAnotherProjectTakesALibraryOfItsOwn() {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(
            File(workspaceDir, "other"),
            "[app: :other, version: \"0.1.0\", deps_path: \"../shared\", deps: deps()]",
            "\n  def deps do\n    [{:foo, git: \"https://example.com/foo.git\", subdir: \"sd\"}]\n  end\n",
        )
        File(workspaceDir, "shared/foo/sd/lib").mkdirs()
        writeMixExs(
            File(workspaceDir, "alpha"),
            "[app: :alpha, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, path: \"../shared/foo/sd\"}]\n  end\n",
        )
        val workspace = writtenFolder(workspaceDir)
        val other = workspace.findChild("other")!!
        val alpha = workspace.findChild("alpha")!!
        createModule("other").also { PsiTestUtil.addContentRoot(it, other) }
        val module = createModule("alpha").also { PsiTestUtil.addContentRoot(it, alpha) }

        val entries = libraryEntriesAfter(module, SyncRequest.All)

        assertTrue("no library of alpha's: $entries", entries.any { it.endsWith(" [${contentRootToken(project, alpha.url)}]") })
        assertFalse("a library of other's: $entries", entries.any { it.endsWith(" [${contentRootToken(project, other.url)}]") })
    }

    // Mix builds every dep, a `path:` one included, in the `_build` of the project that declares it.
    fun testAPathDepOfANestedProjectIntoTheEnclosingProjectsDepsTakesALibraryOfItsOwn() =
        aPathDepIntoAnotherProjectsDeps("outer/tools", "../deps/foo") { SyncRequest.All }

    fun testAPathDepIntoTheDepsOfAProjectBesideTakesALibraryOfItsOwn() =
        aPathDepIntoAnotherProjectsDeps("tools", "../outer/deps/foo") { SyncRequest.All }

    fun testAPathDepIntoTheDepsOfAProjectBesideTakesALibraryOfItsOwnWhenItsMixExsChanges() =
        aPathDepIntoAnotherProjectsDeps("tools", "../outer/deps/foo") { tools -> SyncRequest.MixFile(child(tools, "mix.exs")) }

    fun testAChangeInTheCheckoutAPathDepNamesUpdatesItsLibrary() {
        val (outer, toolsFolder, tools) = aPathDepIntoAnotherProjectsDeps("tools", "../outer/deps/foo")
        libraryEntriesAfter(tools, SyncRequest.All)
        val checkout = child(outer, "deps/foo")
        WriteAction.runAndWait<Throwable> { checkout.createChildDirectory(this, "src") }

        libraryEntriesAfter(tools, SyncRequest.DepRoot(checkout))

        assertEquals(
            listOf("${outer.url}/deps/foo/lib", "${outer.url}/deps/foo/src") to listOf("${toolsFolder.url}/_build/dev/lib/foo/ebin"),
            rootsOf(scopedDepLibraryName(contentRootToken(project, toolsFolder.url), "foo")).let { (sources, classes) -> sources?.sorted() to classes },
        )
    }

    fun testAFetchOfTheCheckoutAPathDepNamesGivesItsLibraryItsRoots() =
        aFetchOfTheCheckoutAPathDepNames("tools", "../outer/deps/foo", anotherFetched = true)

    // `outer` fetches its first dep after the open, so no deps folder exists at the whole sync.
    fun testAFirstFetchOfTheCheckoutAPathDepNamesGivesItsLibraryItsRoots() =
        aFetchOfTheCheckoutAPathDepNames("tools", "../outer/deps/foo", anotherFetched = false)

    fun testAFirstFetchOfTheCheckoutAPathDepOfANestedProjectNamesGivesItsLibraryItsRoots() =
        aFetchOfTheCheckoutAPathDepNames("outer/tools", "../deps/foo", anotherFetched = false)

    /** A folder made in `outer`'s deps, not named for its app, that `tools`' `path:` names, gives `foo`'s library its roots. */
    fun testAFolderNotNamedForItsAppMadeWhereAPathDepNamesGivesItsLibraryItsRoots() =
        aFetchOfTheCheckoutAPathDepNames("tools", "../outer/deps/foo_src", anotherFetched = false, checkout = "foo_src")

    /** A checkout made in `outer`'s deps holding, below it, the project `tools`' `path:` dep names gives `foo`'s library its roots. */
    fun testAFirstFetchOfACheckoutHoldingTheProjectAPathDepNamesGivesItsLibraryItsRoots() =
        aFetchOfTheCheckoutAPathDepNames("tools", "../outer/deps/mono/packages/foo", anotherFetched = false, checkout = "mono/packages/foo")

    /** `tools`' `path:` dep `helper` names, by a `path:` of its own, `foo` in `outer`'s deps, which `outer` then fetches. */
    fun testAFirstFetchOfTheCheckoutAPathDepsOwnPathDepNamesGivesItsLibraryItsRoots() {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(
            File(workspaceDir, "outer"),
            "[app: :outer, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, \">= 0.0.0\"}]\n  end\n",
        )
        writeMixExs(
            File(workspaceDir, "helper"),
            "[app: :helper, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, path: \"../outer/deps/foo\"}]\n  end\n",
        )
        writeMixExs(
            File(workspaceDir, "tools"),
            "[app: :tools, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:helper, path: \"../helper\"}]\n  end\n",
        )
        val workspace = writtenFolder(workspaceDir)
        val outer = workspace.findChild("outer")!!
        val toolsFolder = workspace.findChild("tools")!!
        createModule("outer").also { PsiTestUtil.addContentRoot(it, outer) }
        val tools = createModule("tools").also { PsiTestUtil.addContentRoot(it, toolsFolder) }
        val foo = scopedDepLibraryName(contentRootToken(project, toolsFolder.url), "foo")
        assertTrue("no library for foo: ${libraryEntriesAfter(tools, SyncRequest.All)}", foo in libraryEntriesOf(tools))
        WriteAction.runAndWait<Throwable> {
            val folder = VfsUtil.createDirectoryIfMissing(outer, "deps/foo/lib").parent
            VfsUtil.saveText(folder.createChildData(this, "mix.exs"), mixExs("foo"))
        }

        libraryEntriesAfter(tools, SyncRequest.DepsRoot(child(outer, "deps")))

        assertEquals(listOf("${outer.url}/deps/foo/lib"), rootsOf(foo).first)
    }

    /** After a whole sync, `outer` fetches the checkout `tools`' `path:` dep names, having fetched another if [anotherFetched]. */
    private fun aFetchOfTheCheckoutAPathDepNames(toolsPath: String, fooPath: String, anotherFetched: Boolean, checkout: String = "foo") {
        val (outer, toolsFolder, tools) = aPathDepIntoAnotherProjectsDeps(toolsPath, fooPath, outerFetched = false)
        if (anotherFetched) WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(outer, "deps/bar/lib") }
        val foo = scopedDepLibraryName(contentRootToken(project, toolsFolder.url), "foo")
        assertEquals(listOf(foo), libraryEntriesAfter(tools, SyncRequest.All))
        WriteAction.runAndWait<Throwable> {
            val folder = VfsUtil.createDirectoryIfMissing(outer, "deps/$checkout/lib").parent
            VfsUtil.saveText(folder.createChildData(this, "mix.exs"), mixExs("foo"))
        }

        libraryEntriesAfter(tools, SyncRequest.DepsRoot(child(outer, "deps")))

        assertEquals(listOf("${outer.url}/deps/$checkout/lib") to listOf("${toolsFolder.url}/_build/dev/lib/foo/ebin"), rootsOf(foo))
    }

    fun testAFirstBuildOfAProjectWithAPathDepGivesItsLibraryItsClasses() =
        aBuildOfAPathDep("_build/dev/lib/foo/ebin") { toolsFolder -> SyncRequest.BuildPath(toolsFolder) }

    fun testABuildOfAPathDepGivesItsLibraryItsClasses() =
        aBuildOfAPathDep("lib/foo/ebin", built = "_build/dev") { toolsFolder -> SyncRequest.BuildDep(toolsFolder, "foo") }

    /** After a whole sync of `tools` before it built `foo`, [request] once [relativePath] is made in [built]. */
    private fun aBuildOfAPathDep(relativePath: String, built: String? = null, request: (VirtualFile) -> SyncRequest) {
        val (_, toolsFolder, tools) = aPathDepIntoAnotherProjectsDeps("tools", "../outer/deps/foo", toolsBuilt = false)
        if (built != null) WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(toolsFolder, built) }
        val foo = scopedDepLibraryName(contentRootToken(project, toolsFolder.url), "foo")
        libraryEntriesAfter(tools, SyncRequest.All)
        assertEquals(emptyList<String>(), rootsOf(foo).second)
        val folder = if (built != null) child(toolsFolder, built) else toolsFolder
        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(folder, relativePath) }

        libraryEntriesAfter(tools, request(toolsFolder))

        assertEquals(listOf("${toolsFolder.url}/_build/dev/lib/foo/ebin"), rootsOf(foo).second)
    }

    private fun aPathDepIntoAnotherProjectsDeps(toolsPath: String, fooPath: String, request: (VirtualFile) -> SyncRequest) {
        val (outer, toolsFolder, tools) = aPathDepIntoAnotherProjectsDeps(toolsPath, fooPath)
        val foo = scopedDepLibraryName(contentRootToken(project, toolsFolder.url), "foo")

        assertEquals(listOf(foo), libraryEntriesAfter(tools, request(toolsFolder)))
        assertEquals(listOf("${outer.url}/deps/foo/lib") to listOf("${toolsFolder.url}/_build/dev/lib/foo/ebin"), rootsOf(foo))
    }

    /**
     * `outer`, and the folder and module of a project at [toolsPath] whose `foo` is the `path:` [fooPath] to the checkout in
     * `outer`'s deps, fetched unless not [outerFetched], `outer` having built `foo`, and `tools` too unless not [toolsBuilt].
     */
    private fun aPathDepIntoAnotherProjectsDeps(
        toolsPath: String,
        fooPath: String,
        toolsBuilt: Boolean = true,
        outerFetched: Boolean = true,
    ): Triple<VirtualFile, VirtualFile, Module> {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(
            File(workspaceDir, "outer"),
            "[app: :outer, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, \">= 0.0.0\"}]\n  end\n",
        )
        if (outerFetched) File(workspaceDir, "outer/deps/foo/lib").mkdirs()
        File(workspaceDir, "outer/_build/dev/lib/foo/ebin").mkdirs()
        writeMixExs(
            File(workspaceDir, toolsPath),
            "[app: :tools, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, path: \"$fooPath\"}]\n  end\n",
        )
        if (toolsBuilt) File(workspaceDir, "$toolsPath/_build/dev/lib/foo/ebin").mkdirs()
        val workspace = writtenFolder(workspaceDir)
        val outer = workspace.findChild("outer")!!
        val toolsFolder = child(workspace, toolsPath)
        createModule("outer").also { PsiTestUtil.addContentRoot(it, outer) }
        val tools = createModule("tools").also { PsiTestUtil.addContentRoot(it, toolsFolder) }

        return Triple(outer, toolsFolder, tools)
    }

    /** [library]'s source and class roots. */
    private fun rootsOf(library: String): Pair<List<String>?, List<String>?> =
        ReadAction.nonBlocking(Callable {
            libraryTable().getLibraryByName(library)
                ?.let { it.getUrls(OrderRootType.SOURCES).toList() to it.getUrls(OrderRootType.CLASSES).toList() }
        }).executeSynchronously() ?: (null to null)

    // Mix checks a git dep out into `deps/<app>` and reads it from its `subdir:` there.
    private fun twoProjectsInAModuleWithASubdirDep(request: (VirtualFile) -> SyncRequest) {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(
            File(workspaceDir, "alpha"),
            "[app: :alpha, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, \">= 0.0.0\"}]\n  end\n",
        )
        File(workspaceDir, "alpha/deps/foo/lib").mkdirs()
        writeMixExs(
            File(workspaceDir, "beta"),
            "[app: :beta, version: \"0.1.0\", deps: deps()]",
            "\n  def deps do\n    [{:foo, git: \"https://example.com/foo.git\", subdir: \"sd\"}]\n  end\n",
        )
        File(workspaceDir, "beta/deps/foo/sd/lib").mkdirs()
        File(workspaceDir, "beta/_build/dev/lib/foo/ebin").mkdirs()
        val workspace = writtenFolder(workspaceDir)
        val alpha = workspace.findChild("alpha")!!
        val beta = workspace.findChild("beta")!!
        val module = createModule("workspace").also {
            PsiTestUtil.addContentRoot(it, alpha)
            PsiTestUtil.addContentRoot(it, beta)
        }

        val entries = libraryEntriesAfter(module, request(beta))

        val foo = { owner: VirtualFile -> scopedDepLibraryName(contentRootToken(project, owner.url), "foo") }
        assertContainsElements(entries, foo(alpha), foo(beta))
    }

    fun testUmbrellasListingEachOtherTakeTheirOwnDeps() {
        val workspaceDir = createTempDir("workspace")
        for (name in listOf("left", "right")) {
            writeMixExs(File(workspaceDir, name), "[apps_path: \"..\", deps: deps()]", "\n  def deps do\n    [{:phoenix, \">= 0.0.0\"}]\n  end\n")
            File(workspaceDir, "$name/deps/phoenix/lib").mkdirs()
        }
        val workspace = writtenFolder(workspaceDir)
        val left = moduleAt(workspace, "left")
        moduleAt(workspace, "right")

        assertContainsElements(libraryEntriesAfter(left, mixFileOf(left, workspace)), phoenixOf(workspace.findChild("left")!!))
    }

    fun testAnEditOfAnAppListedByTwoUmbrellasSyncsTheModuleWhoseEntryHoldsIt() {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(File(workspaceDir, "aaa_other"), "[apps_path: \"../umbrella/apps\"]")
        writeMixExs(File(workspaceDir, "umbrella"), "[apps_path: \"apps\"]")
        writeApp(File(workspaceDir, "umbrella/apps/alpha"), "alpha")
        val workspace = writtenFolder(workspaceDir)
        moduleAt(workspace, "aaa_other")
        val umbrella = moduleAt(workspace, "umbrella")

        val entries = libraryEntriesAfter(umbrella, SyncRequest.MixFile(child(workspace, "umbrella/apps/alpha/mix.exs")))

        assertTrue("phoenix is not wired: $entries", entries.any { it.startsWith("phoenix [") })
    }

    fun testALeftoverDepsOfAnUmbrellaAppGetsNoLibraryOnAWholeSync() = aLeftoverDepsGetsNoLibrary { SyncRequest.All }

    fun testALeftoverDepsOfAnUmbrellaAppGetsNoLibraryWhenTheAppsBuildChanges() =
        aLeftoverDepsGetsNoLibrary { alphaRoot -> SyncRequest.SyncRoot(alphaRoot.url) }

    fun testAWholeSyncRemovesALibraryALeftoverDepsOfAnUmbrellaAppWasGiven() =
        aLibraryALeftoverDepsWasGivenGoes(deleted = null) { SyncRequest.All }

    fun testAWholeSyncRemovesALibraryALeftoverDepsOfAnUmbrellaAppWasGivenOnceTheLeftoverIsGone() =
        aLibraryALeftoverDepsWasGivenGoes(deleted = "deps") { SyncRequest.All }

    fun testDeletingALeftoverDepsOfAnUmbrellaAppRemovesTheLibraryItWasGiven() =
        aLibraryALeftoverDepsWasGivenGoes(deleted = "deps") { alphaRoot -> SyncRequest.DeleteAll("${alphaRoot.url}/deps") }

    fun testDeletingADepOfALeftoverDepsOfAnUmbrellaAppRemovesTheLibraryItWasGiven() =
        aLibraryALeftoverDepsWasGivenGoes(deleted = "deps/phoenix") { alphaRoot ->
            SyncRequest.DeleteOne("phoenix", "${alphaRoot.url}/deps", alphaRoot.url)
        }

    /**
     * A library made from an umbrella app's leftover deps, as an older sync made it, goes on [request], once [deleted]
     * under the app is gone; [request] is what the file listener raises for that deletion.
     */
    private fun aLibraryALeftoverDepsWasGivenGoes(deleted: String?, request: (VirtualFile) -> SyncRequest) {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerApp(leftover = true)
        val leftover = aLibraryALeftoverDepsGave(alpha, alphaRoot)
        if (deleted != null) {
            FileUtil.delete(File(alphaRoot.path, deleted))
            writtenFolder(File(alphaRoot.path))
        }

        assertDoesntContain(libraryEntriesAfter(alpha, request(alphaRoot)), leftover)
        assertNull("the library is gone", libraryTable().getLibraryByName(leftover))
    }

    fun testAWholeSyncBeforeAnyFetchWiresAnUmbrellaAppToTheUmbrellasDepsInPlaceOfALibraryALeftoverDepsWasGiven() {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerAppWithNoDepsYet()
        val leftover = aLibraryALeftoverDepsGave(alpha, alphaRoot)

        val entries = libraryEntriesAfter(alpha, SyncRequest.All)

        assertContainsElements(entries, phoenixOf(alphaRoot.parent.parent))
        assertDoesntContain(entries, leftover)
    }

    /** A library made from the leftover deps of the umbrella app at [alphaRoot], as an older sync made it, on [alpha]. */
    private fun aLibraryALeftoverDepsGave(alpha: Module, alphaRoot: VirtualFile): String {
        val leftover = scopedDepLibraryName(contentRootToken(project, alphaRoot.url), "phoenix")
        WriteAction.runAndWait<Throwable> {
            val model = libraryTable().modifiableModel
            val library = model.createLibrary(leftover, MixLibraryKind)
            library.modifiableModel.let {
                it.addRoot("${alphaRoot.url}/deps/phoenix/lib", OrderRootType.SOURCES)
                it.commit()
            }
            model.commit()
            ModuleRootModificationUtil.addDependency(alpha, library)
        }
        return leftover
    }

    fun testAWholeSyncOfAnUmbrellaImportedOneModulePerAppGivesWhatAnAppsSyncGives() =
        aWholeSyncGivesWhatAnAppsSyncGives(leftover = false)

    fun testAWholeSyncOfAnUmbrellaImportedOneModulePerAppWithALeftoverDepsGivesWhatAnAppsSyncGives() =
        aWholeSyncGivesWhatAnAppsSyncGives(leftover = true)

    fun testAnEventInALeftoverDepsOfAnUmbrellaAppBuildsNoLibrary() =
        aLeftoverDepsGetsNoLibrary { alphaRoot -> SyncRequest.DepsRoot(child(alphaRoot, "deps")) }

    fun testAnEventInADepOfALeftoverDepsOfAnUmbrellaAppBuildsNoLibrary() =
        aLeftoverDepsGetsNoLibrary { alphaRoot -> SyncRequest.DepRoot(child(alphaRoot, "deps/phoenix")) }

    fun testAnEventInTheDepsOfAnUmbrellaImportedOneModulePerAppIsTaken() =
        anEventInTheUmbrellasDepsIsTaken { umbrella -> SyncRequest.DepsRoot(child(umbrella, "deps")) }

    fun testAnEventInADepOfAnUmbrellaImportedOneModulePerAppIsTaken() =
        anEventInTheUmbrellasDepsIsTaken { umbrella -> SyncRequest.DepRoot(child(umbrella, "deps/phoenix")) }

    fun testDeletingTheDepsOfAnUmbrellaImportedOneModulePerAppRemovesItsLibraries() =
        deletingTheUmbrellasDeps("deps") { umbrella -> SyncRequest.DeleteAll("${umbrella.url}/deps") }

    fun testDeletingADepOfAnUmbrellaImportedOneModulePerAppRemovesItsLibrary() =
        deletingTheUmbrellasDeps("deps/phoenix") { umbrella ->
            SyncRequest.DeleteOne("phoenix", "${umbrella.url}/deps", umbrella.url)
        }

    fun testAnUnfetchedDepOfAnUmbrellaImportedOneModulePerAppIsWiredToTheUmbrellas() {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerAppWithNoDepsYet()

        assertContainsElements(libraryEntriesAfter(alpha, mixFileOf(alpha, alphaRoot)), phoenixOf(alphaRoot.parent.parent))
    }

    fun testAFetchLeavesNoPlaceholderOfAnUmbrellaAppBehind() {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerAppWithNoDepsYet()
        val umbrella = alphaRoot.parent.parent
        libraryEntriesAfter(alpha, mixFileOf(alpha, alphaRoot))
        File(umbrella.path, "deps/phoenix/lib").mkdirs()
        writtenFolder(File(umbrella.path))

        val entries = libraryEntriesAfter(alpha, SyncRequest.DepsRoot(child(umbrella, "deps")))

        assertContainsElements(entries, phoenixOf(umbrella))
        assertDoesntContain(entries, phoenixOf(alphaRoot))
        assertDoesntContain(libraryNames(), phoenixOf(alphaRoot))
    }

    fun testADeclaredDepsPathIsWhereAProjectsLibrariesComeFrom() = aProjectWithADeclaredDepsPath(request = ::mixFileOf)

    fun testADeclaredDepsPathIsWhereAProjectsLibrariesComeFromOnAWholeSync() =
        aProjectWithADeclaredDepsPath { _, _ -> SyncRequest.All }

    fun testADeclaredDepsPathTwoFoldersDownIsWhereAProjectsLibrariesComeFrom() =
        aProjectWithADeclaredDepsPath("vendor/deps", ::mixFileOf)

    fun testADeclaredDepsPathTwoFoldersDownIsWhereAProjectsLibrariesComeFromOnAWholeSync() =
        aProjectWithADeclaredDepsPath("vendor/deps") { _, _ -> SyncRequest.All }

    fun testAnEventInADeclaredDepsPathTwoFoldersDownIsTaken() =
        aProjectWithADeclaredDepsPath("vendor/deps") { _, solo -> SyncRequest.DepsRoot(child(solo, "vendor/deps")) }

    fun testDeletingADeclaredDepsPathTwoFoldersDownRemovesItsLibraries() =
        deletingADeclaredDepsPath("vendor/deps") { solo -> SyncRequest.DeleteAll("${solo.url}/vendor/deps") }

    fun testDeletingADepOfADeclaredDepsPathTwoFoldersDownRemovesItsLibrary() =
        deletingADeclaredDepsPath("vendor/deps/phoenix") { solo ->
            SyncRequest.DeleteOne("phoenix", "${solo.url}/vendor/deps", "${solo.url}/vendor")
        }

    fun testDeletingADepsLeftBesideADeclaredDepsPathRemovesTheLibrariesItGaveAndKeepsTheDepsPaths() =
        deletingADepsLeftBesideADeclaredDepsPath("deps") { solo -> SyncRequest.DeleteAll("${solo.url}/deps") }

    fun testDeletingADepOfADepsLeftBesideADeclaredDepsPathRemovesTheLibrariesItGaveAndKeepsTheDepsPaths() =
        deletingADepsLeftBesideADeclaredDepsPath("deps/old") { solo -> SyncRequest.DeleteOne("old", "${solo.url}/deps", solo.url) }

    fun testAWholeSyncRemovesTheLibrariesADepsLeftBesideADeclaredDepsPathGave() =
        deletingADepsLeftBesideADeclaredDepsPath(null) { SyncRequest.All }

    /**
     * A project whose `deps_path:` moved from `deps` to `vendor`: the libraries the old `deps` gave go on [request], once
     * [deleted] under the project is gone, and those `vendor` gives stay, though both are scoped to the project.
     */
    private fun deletingADepsLeftBesideADeclaredDepsPath(deleted: String?, request: (VirtualFile) -> SyncRequest) {
        val soloDir = createTempDir("solo")
        writeApp(soloDir, "solo", "deps_path: \"vendor\", ")
        File(soloDir, "vendor/phoenix/lib").mkdirs()
        File(soloDir, "deps/old/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        val module = moduleAt(solo, ".")
        assertContainsElements(libraryEntriesAfter(module, SyncRequest.All), phoenixOf(solo))
        val old = scopedDepLibraryName(contentRootToken(project, solo.url), "old")
        WriteAction.runAndWait<Throwable> {
            val model = libraryTable().modifiableModel
            model.createLibrary(old, MixLibraryKind).modifiableModel.let {
                it.addRoot("${solo.url}/deps/old/lib", OrderRootType.SOURCES)
                it.commit()
            }
            model.commit()
        }
        if (deleted != null) {
            FileUtil.delete(File(soloDir, deleted))
            writtenFolder(soloDir)
        }

        libraryEntriesAfter(module, request(solo))

        assertDoesntContain(libraryNames(), old)
        assertContainsElements(libraryNames(), phoenixOf(solo))
    }

    /** [request] is what the file listener raises for the deletion. */
    private fun deletingADeclaredDepsPath(relativePath: String, request: (VirtualFile) -> SyncRequest) {
        val soloDir = createTempDir("solo")
        writeApp(soloDir, "solo", "deps_path: \"vendor/deps\", ")
        File(soloDir, "vendor/deps/phoenix/lib").mkdirs()
        val solo = writtenFolder(soloDir)
        val module = moduleAt(solo, ".")
        assertContainsElements(libraryEntriesAfter(module, SyncRequest.All), phoenixOf(solo))
        FileUtil.delete(File(soloDir, relativePath))
        writtenFolder(soloDir)

        libraryEntriesAfter(module, request(solo))

        assertDoesntContain(libraryNames(), phoenixOf(solo))
    }

    private fun aProjectWithADeclaredDepsPath(depsPath: String = "vendor", request: (Module, VirtualFile) -> SyncRequest) {
        val soloDir = createTempDir("solo")
        writeApp(soloDir, "solo", "deps_path: \"$depsPath\", ")
        File(soloDir, "$depsPath/phoenix/lib").mkdirs()
        File(soloDir, "_build/dev/lib/phoenix/ebin").mkdirs()
        val solo = writtenFolder(soloDir)
        val module = moduleAt(solo, ".")

        assertContainsElements(libraryEntriesAfter(module, request(module, solo)), phoenixOf(solo))
        val (sources, classes) = ReadAction.nonBlocking(Callable {
            libraryTable().getLibraryByName(phoenixOf(solo))
                ?.let { it.getUrls(OrderRootType.SOURCES).toList() to it.getUrls(OrderRootType.CLASSES).toList() }
        }).executeSynchronously() ?: (null to null)
        assertEquals(listOf("${solo.url}/$depsPath/phoenix/lib"), sources)
        assertEquals(listOf("${solo.url}/_build/dev/lib/phoenix/ebin"), classes)
    }

    // Mix joins `deps_path:` to the project's folder, so projects may share one deps folder.
    private fun projectsSharingADepsFolder(request: (VirtualFile) -> SyncRequest) {
        val (hub, modules) = projectsSharingADepsFolder()

        libraryEntriesAfter(modules.first(), request(hub))

        for (module in modules) {
            val library = phoenixOf(ModuleRootManager.getInstance(module).contentRoots.single())
            assertContainsElements(libraryEntriesOf(module), library)
            val sources = ReadAction.nonBlocking(Callable {
                libraryTable().getLibraryByName(library)?.getUrls(OrderRootType.SOURCES)?.toList()
            }).executeSynchronously()
            assertEquals("${module.name}'s phoenix", listOf("${hub.url}/deps/phoenix/lib"), sources)
        }
    }

    /** [request] is what the file listener raises for the deletion. */
    private fun deletingFromADepsFolderProjectsShare(relativePath: String, request: (VirtualFile) -> SyncRequest) {
        val (hub, modules) = projectsSharingADepsFolder()
        libraryEntriesAfter(modules.first(), SyncRequest.All)
        val libraries = modules.map { phoenixOf(ModuleRootManager.getInstance(it).contentRoots.single()) }
        assertContainsElements(libraryNames(), libraries)
        FileUtil.delete(File(hub.path, relativePath))
        writtenFolder(File(hub.path))

        libraryEntriesAfter(modules.first(), request(hub))

        assertEquals(emptyList<String>(), libraryNames().filter { it in libraries })
    }

    /** `hub`, whose deps folder `alpha` and `beta` inside it name as theirs, and a module for each. */
    private fun projectsSharingADepsFolder(): Pair<VirtualFile, List<Module>> {
        val hubDir = createTempDir("hub")
        writeApp(hubDir, "hub")
        File(hubDir, "deps/phoenix/lib").mkdirs()
        writeApp(File(hubDir, "alpha"), "alpha", "deps_path: \"../deps\", ")
        writeApp(File(hubDir, "beta"), "beta", "deps_path: \"../deps\", ")
        val hub = writtenFolder(hubDir)
        return hub to listOf(moduleAt(hub, "."), moduleAt(hub, "alpha"), moduleAt(hub, "beta"))
    }

    private fun anEventInTheUmbrellasDepsIsTaken(request: (VirtualFile) -> SyncRequest) {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerApp(leftover = false)
        val umbrella = alphaRoot.parent.parent

        assertContainsElements(libraryEntriesAfter(alpha, request(umbrella)), phoenixOf(umbrella))
    }

    private fun deletingTheUmbrellasDeps(relativePath: String, request: (VirtualFile) -> SyncRequest) {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerApp(leftover = false)
        val umbrella = alphaRoot.parent.parent
        assertContainsElements(libraryEntriesAfter(alpha, SyncRequest.All), phoenixOf(umbrella))
        FileUtil.delete(File(umbrella.path, relativePath))
        writtenFolder(File(umbrella.path))

        libraryEntriesAfter(alpha, request(umbrella))

        assertDoesntContain(libraryNames(), phoenixOf(umbrella))
    }

    private fun phoenixOf(depsOwner: VirtualFile) = scopedDepLibraryName(contentRootToken(project, depsOwner.url), "phoenix")

    private fun child(folder: VirtualFile, relativePath: String): VirtualFile =
        ReadAction.nonBlocking(Callable { folder.findFileByRelativePath(relativePath) ?: error("no $relativePath") })
            .executeSynchronously()

    /** An umbrella imported one module per app, before `mix deps.get` has made its `deps`. */
    private fun anUmbrellaImportedOneModulePerAppWithNoDepsYet(): Pair<Module, VirtualFile> {
        val umbrellaDir = createTempDir("umbrella")
        writeMixExs(umbrellaDir, "[apps_path: \"apps\"]")
        writeApp(File(umbrellaDir, "apps/alpha"), "alpha")
        val umbrella = writtenFolder(umbrellaDir)

        return moduleAt(umbrella, "apps/alpha") to umbrella.findFileByRelativePath("apps/alpha")!!
    }

    private fun aWholeSyncGivesWhatAnAppsSyncGives(leftover: Boolean) {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerApp(leftover)
        val beta = ModuleManager.getInstance(project).findModuleByName("beta")!!
        val appsSync = libraryEntriesAfter(alpha, mixFileOf(alpha, alphaRoot)) to libraryEntriesOf(beta)
        val appsSyncLibraries = libraryNames()
        MixSyncTestHelpers.removeAllLibraries(project)

        assertEquals("the entries", appsSync, libraryEntriesAfter(alpha, SyncRequest.All) to libraryEntriesOf(beta))
        assertEquals("the libraries", appsSyncLibraries, libraryNames())
    }

    private fun aLeftoverDepsGetsNoLibrary(request: (VirtualFile) -> SyncRequest) {
        val (alpha, alphaRoot) = anUmbrellaImportedOneModulePerApp(leftover = true)

        libraryEntriesAfter(alpha, request(alphaRoot))

        assertDoesntContain(libraryNames(), scopedDepLibraryName(contentRootToken(project, alphaRoot.url), "phoenix"))
    }

    /** Only the apps are modules, as an umbrella imported one module per app has them. */
    private fun anUmbrellaImportedOneModulePerApp(leftover: Boolean): Pair<Module, VirtualFile> {
        val umbrellaDir = createTempDir("umbrella")
        writeMixExs(umbrellaDir, "[apps_path: \"apps\"]")
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        File(umbrellaDir, "deps/stale/lib").mkdirs()
        writeApp(File(umbrellaDir, "apps/alpha"), "alpha")
        writeApp(File(umbrellaDir, "apps/beta"), "beta")
        if (leftover) File(umbrellaDir, "apps/alpha/deps/phoenix/lib").mkdirs()
        val umbrella = writtenFolder(umbrellaDir)
        moduleAt(umbrella, "apps/beta")

        return moduleAt(umbrella, "apps/alpha") to umbrella.findFileByRelativePath("apps/alpha")!!
    }

    private fun libraryTable() = LibraryTablesRegistrar.getInstance().getLibraryTable(project)

    private fun libraryNames(): List<String> =
        ReadAction.nonBlocking(Callable { libraryTable().libraries.mapNotNull { it.name }.sorted() }).executeSynchronously()

    private fun anUmbrellaAppWithALeftoverDeps(request: (Module, VirtualFile) -> SyncRequest) {
        val umbrellaDir = createTempDir("umbrella")
        writeMixExs(umbrellaDir, "[apps_path: \"apps\"]")
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        writeApp(File(umbrellaDir, "apps/alpha"), "alpha")
        File(umbrellaDir, "apps/alpha/deps/phoenix/lib").mkdirs()
        val umbrella = writtenFolder(umbrellaDir)
        moduleAt(umbrella, ".")
        val alpha = moduleAt(umbrella, "apps/alpha")
        val alphaRoot = umbrella.findFileByRelativePath("apps/alpha")!!

        val entries = libraryEntriesAfter(alpha, request(alpha, umbrella))
        assertContainsElements(entries, scopedDepLibraryName(contentRootToken(project, umbrella.url), "phoenix"))
        assertDoesntContain(entries, scopedDepLibraryName(contentRootToken(project, alphaRoot.url), "phoenix"))
    }

    // Mix joins `apps_path:` to the umbrella's folder, so an umbrella's apps may sit outside it.
    private fun anAppBesideItsUmbrella(behindAnotherRoot: Boolean = false, request: (Module, VirtualFile) -> SyncRequest) {
        val workspaceDir = createTempDir("workspace")
        writeMixExs(File(workspaceDir, "umbrella"), "[apps_path: \"../apps\"]")
        File(workspaceDir, "umbrella/deps/phoenix/lib").mkdirs()
        writeApp(File(workspaceDir, "apps/alpha"), "alpha")
        File(workspaceDir, "notes").mkdirs()
        val workspace = writtenFolder(workspaceDir)
        val umbrella = workspace.findChild("umbrella")!!
        if (behindAnotherRoot) {
            createModule("hub").also {
                PsiTestUtil.addContentRoot(it, workspace.findChild("notes")!!)
                PsiTestUtil.addContentRoot(it, umbrella)
            }
        } else {
            moduleAt(umbrella, ".")
        }
        val alpha = moduleAt(workspace, "apps/alpha")

        assertContainsElements(libraryEntriesAfter(alpha, request(alpha, umbrella)), phoenixOf(umbrella))
    }

    private fun nestedInAProjectThatIsNotAnUmbrella(request: (Module, VirtualFile) -> SyncRequest) {
        val hubDir = createTempDir("hub")
        writeMixExs(hubDir, "[app: :hub, version: \"0.1.0\"]")
        File(hubDir, "deps/phoenix/lib").mkdirs()
        writeApp(File(hubDir, "tools"), "tools")
        val hub = writtenFolder(hubDir)
        moduleAt(hub, ".")

        assertNotWiredToPhoenixOf(hub, moduleAt(hub, "tools"), request)
    }

    private fun leftOutOfAnUmbrellasApps(request: (Module, VirtualFile) -> SyncRequest) {
        val umbrellaDir = createTempDir("umbrella")
        writeMixExs(umbrellaDir, "[apps_path: \"apps\", apps: [:alpha]]")
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        writeApp(File(umbrellaDir, "apps/alpha"), "alpha")
        writeApp(File(umbrellaDir, "apps/beta"), "beta")
        val umbrella = writtenFolder(umbrellaDir)
        moduleAt(umbrella, ".")

        assertNotWiredToPhoenixOf(umbrella, moduleAt(umbrella, "apps/beta"), request)
    }

    private fun anAppOfAnUmbrellaInAnotherProject(request: (Module, VirtualFile) -> SyncRequest) {
        val outerDir = createTempDir("outer")
        writeMixExs(outerDir, "[app: :outer, version: \"0.1.0\"]")
        File(outerDir, "deps/phoenix/lib").mkdirs()
        writeMixExs(File(outerDir, "umbrella"), "[apps_path: \"apps\"]")
        writeApp(File(outerDir, "umbrella/apps/alpha"), "alpha")
        val outer = writtenFolder(outerDir)
        moduleAt(outer, ".")

        assertNotWiredToPhoenixOf(outer, moduleAt(outer, "umbrella/apps/alpha"), request)
    }

    private fun mixFileOf(module: Module, @Suppress("unused") depsOwner: VirtualFile): SyncRequest =
        SyncRequest.MixFile(
            ReadAction.nonBlocking(Callable { ModuleRootManager.getInstance(module).contentRoots.single().findChild("mix.exs")!! })
                .executeSynchronously()
        )

    private fun moduleAt(folder: VirtualFile, relativePath: String): Module {
        val root = if (relativePath == ".") folder else folder.findFileByRelativePath(relativePath) ?: error("no $relativePath")
        return createModule(root.name).also { PsiTestUtil.addContentRoot(it, root) }
    }

    private fun assertNotWiredToPhoenixOf(depsOwner: VirtualFile, module: Module, request: (Module, VirtualFile) -> SyncRequest) {
        val entries = libraryEntriesAfter(module, request(module, depsOwner))
        // The dep is still wired, to a library of the module's own until it is fetched.
        assertTrue("phoenix is wired: $entries", entries.any { it.startsWith("phoenix [") })
        assertDoesntContain(entries, scopedDepLibraryName(contentRootToken(project, depsOwner.url), "phoenix"))
    }

    private fun libraryEntriesAfter(module: Module, request: SyncRequest): List<String> {
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()

        service.enqueue(request)
        MixSyncTestHelpers.drainDirectly(service)

        return libraryEntriesOf(module)
    }

    private fun libraryEntriesOf(module: Module): List<String> =
        ReadAction.nonBlocking(Callable {
            ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>().mapNotNull { it.libraryName }
        }).executeSynchronously()

    private fun writeMixExs(folder: File, project: String, more: String = "") =
        FileUtil.writeToFile(
            File(folder, "mix.exs"),
            "defmodule Fixture.MixProject do\n  use Mix.Project\n\n  def project do\n    $project\n  end\n${more}end\n",
        )

    private fun writeApp(folder: File, app: String, more: String = "") =
        writeMixExs(
            folder,
            "[app: :$app, version: \"0.1.0\", ${more}deps: deps()]",
            "\n  def deps do\n    [{:phoenix, \">= 0.0.0\"}]\n  end\n",
        )
}
