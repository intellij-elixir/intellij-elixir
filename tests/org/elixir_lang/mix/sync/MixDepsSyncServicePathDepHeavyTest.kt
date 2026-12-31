package org.elixir_lang.mix.sync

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
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExsReturning
import java.io.File

/** A `path:` or `in_umbrella:` dependency's library: its name, its roots and the modules that depend on it. */
class MixDepsSyncServicePathDepHeavyTest : HeavyTestCase() {
    private lateinit var workspace: VirtualFile
    private val service get() = project.service<MixDepsSyncService>()

    override fun tearDown() {
        runAll(
            { MixSyncTestHelpers.removeAllLibraries(project) },
            { super.tearDown() },
        )
    }

    fun testTwoProjectsSharingAPathFolderGetTwoLibraries() {
        layOutShared()
        val (a, b) = modules("a", "b")

        sync(SyncRequest.All)

        assertEachHasItsSharedLibrary(a, b)
    }

    fun testAPathFolderThatIsItsOwnModuleIsALibraryOfEachConsumer() {
        layOutShared()
        val (a, b) = modules("a", "b", "shared")

        sync(SyncRequest.All)

        assertEachHasItsSharedLibrary(a, b)
        assertEquals("a's module dependencies", emptyList<String>(), moduleEntriesOf(a))
        assertEquals("b's module dependencies", emptyList<String>(), moduleEntriesOf(b))
    }

    fun testAnUmbrellaAppsPathDepIsNamedForTheUmbrella() {
        layOut(
            mapOf(
                "umb/mix.exs" to UMBRELLA_MIX_EXS,
                "umb/apps/web/mix.exs" to app("web", "{:x, path: \"../../vendor/x\"}"),
                "umb/vendor/x/mix.exs" to app("x"),
            ),
            "umb/vendor/x/lib", "umb/_build/dev/lib/x/ebin",
        )
        val (_, web) = modules("umb", "umb/apps/web")

        sync(SyncRequest.All)

        assertEquals("web's libraries", listOf(library("umb", "x")), libraryEntriesOf(web))
        assertRoots(library("umb", "x"), "umb/vendor/x/lib", "umb/_build/dev/lib/x/ebin")
        assertEquals("web's module dependencies", emptyList<String>(), moduleEntriesOf(web))
    }

    /** The names of a version that scoped a `path:` dependency's library to the folder above its parent. */
    fun testAnOldPathDepLibraryIsReplaced() {
        layOutShared()
        val (a) = modules("a", "b")
        val grandparent = child("shared").parent.parent
        val old = listOf(contentRootToken(project, grandparent.url), grandparent.url).map { scopedDepLibraryName(it, "shared") }
        old.forEach { seedSharedLibrary(it, a) }

        sync(SyncRequest.All)

        assertDoesntContain(libraryNames(), old)
        assertEquals("a's libraries", listOf(library("a", "shared")), libraryEntriesOf(a))
    }

    /** `tools`' `path:` dependency is a checkout of the umbrella's, so its old name is the umbrella's own library's. */
    fun testALibraryAnotherProjectNamesAsAnOldPathDepLibraryStays() {
        layOut(
            mapOf(
                "umb/mix.exs" to UMBRELLA_MIX_EXS,
                "umb/apps/web/mix.exs" to app("web", "{:foo, \"~> 1.0\"}"),
                "umb/deps/foo/mix.exs" to app("foo"),
                "tools/mix.exs" to app("tools", "{:foo, path: \"../umb/deps/foo\"}"),
            ),
            "umb/deps/foo/lib", "umb/_build/dev/lib/foo/ebin", "tools/_build/dev/lib/foo/ebin",
        )
        val (web, tools) = modules("umb/apps/web", "tools")
        val webName = web.name
        val foo = library("umb", "foo")
        fun assertStays(after: String) {
            assertRoots(foo, "umb/deps/foo/lib", "umb/_build/dev/lib/foo/ebin")
            assertContainsElements("web's libraries after $after", libraryEntriesOf(ModuleManager.getInstance(project).findModuleByName(webName)!!), foo)
        }
        sync(SyncRequest.All)
        assertStays("a whole sync")
        assertEquals("tools' libraries", listOf(library("tools", "foo")), libraryEntriesOf(tools))

        sync(SyncRequest.MixFile(child("tools/mix.exs")))
        assertStays("a sync of tools")
        sync(SyncRequest.All)
        assertStays("another whole sync")

        unload(webName)
        sync(SyncRequest.All)
        assertRoots(foo, "umb/deps/foo/lib", "umb/_build/dev/lib/foo/ebin")
        unload()
        assertStays("a whole sync with web's module unloaded")
    }

    fun testOneModuleWithTwoProjectsReachingOneFolderGetsEachProjectsLibrary() {
        layOut(
            mapOf(
                "a/mix.exs" to app("a", SHARED),
                "b/mix.exs" to app("b", SHARED),
                "shared/mix.exs" to app("shared", "{:jason, \"~> 1.0\"}"),
            ),
            "shared/lib",
            *listOf("a", "b").flatMap { listOf("$it/deps/jason/lib", "$it/_build/dev/lib/shared/ebin", "$it/_build/dev/lib/jason/ebin") }.toTypedArray(),
        )
        val both = createModule("both")
        PsiTestUtil.addContentRoot(both, child("a"))
        PsiTestUtil.addContentRoot(both, child("b"))

        sync(SyncRequest.All)

        assertSameElements(
            libraryEntriesOf(both),
            listOf("a", "b").flatMap { listOf(library(it, "shared"), library(it, "jason")) },
        )
        for (project in listOf("a", "b")) {
            assertRoots(library(project, "shared"), "shared/lib", "$project/_build/dev/lib/shared/ebin")
            assertRoots(library(project, "jason"), "$project/deps/jason/lib", "$project/_build/dev/lib/jason/ebin")
        }
    }

    fun testADepsOwnInUmbrellaDepIsBuiltByTheTopProject() {
        layOut(
            mapOf(
                "a/mix.exs" to app("a", "{:web, path: \"../umb/apps/web\"}"),
                "umb/mix.exs" to UMBRELLA_MIX_EXS,
                "umb/apps/web/mix.exs" to app("web", "{:core, in_umbrella: true}"),
                "umb/apps/core/mix.exs" to app("core"),
            ),
            "umb/apps/web/lib", "umb/apps/core/lib", "a/_build/dev/lib/web/ebin", "a/_build/dev/lib/core/ebin",
        )
        val (a) = modules("a")

        sync(SyncRequest.All)

        assertContainsElements(libraryEntriesOf(a), library("a", "core"))
        assertRoots(library("a", "core"), "umb/apps/core/lib", "a/_build/dev/lib/core/ebin")
    }

    fun testAModuleDependencyAnEarlierVersionWroteForAPathDepIsTakenBack() {
        layOutShared()
        val (a, _, shared) = modules("a", "b", "shared")
        ModuleRootModificationUtil.addDependency(a, shared)

        sync(SyncRequest.All)

        assertEquals("a's module dependencies", emptyList<String>(), moduleEntriesOf(a))
        assertEquals("a's libraries", listOf(library("a", "shared")), libraryEntriesOf(a))
    }

    fun testAnInUmbrellaDepsModuleDependencyStays() {
        layOut(
            mapOf(
                "umb/mix.exs" to UMBRELLA_MIX_EXS,
                "umb/apps/web/mix.exs" to app("web", "{:core, in_umbrella: true}"),
                "umb/apps/core/mix.exs" to app("core"),
            ),
            "umb/apps/core/lib",
        )
        val (web, core) = modules("umb/apps/web", "umb/apps/core")
        ModuleRootModificationUtil.addDependency(web, core)

        sync(SyncRequest.All)

        assertEquals("web's module dependencies", listOf(core.name), moduleEntriesOf(web))
        assertEquals("web's libraries", emptyList<String>(), libraryEntriesOf(web))
    }

    fun testAModuleDependencyAddedAgainAfterItWasTakenBackStays() {
        layOutShared()
        val (a, _, shared) = modules("a", "b", "shared")
        sync(SyncRequest.All)
        ModuleRootModificationUtil.addDependency(a, shared)

        sync(SyncRequest.All)

        assertEquals("a's module dependencies", listOf(shared.name), moduleEntriesOf(a))
    }

    fun testAModuleDependencyNoPathDepNamesStays() {
        layOutShared()
        val (a, b) = modules("a", "b", "shared")
        ModuleRootModificationUtil.addDependency(a, b)

        sync(SyncRequest.All)

        assertContainsElements("a's module dependencies", moduleEntriesOf(a), b.name)
    }

    /** `foo` is a checkout of `outer`'s, which no version made a module dependency of. */
    fun testAModuleDependencyOnTheProjectWhoseCheckoutAPathDepNamesStays() {
        layOut(
            mapOf(
                "outer/mix.exs" to app("outer", "{:foo, \"~> 1.0\"}"),
                "outer/deps/foo/mix.exs" to app("foo"),
                "a/mix.exs" to app("a", "{:foo, path: \"../outer/deps/foo\"}"),
            ),
            "outer/deps/foo/lib",
        )
        val (a, outer) = modules("a", "outer")
        ModuleRootModificationUtil.addDependency(a, outer)

        sync(SyncRequest.All)

        assertEquals("a's module dependencies", listOf(outer.name), moduleEntriesOf(a))
    }

    fun testAnOpenAsksForASyncUntilOneHasTakenBackTheModuleDependencies() {
        layOutShared()
        modules("a", "b", "shared")
        sync(SyncRequest.All)
        service.tookBackModuleDeps = false

        assertOnlyTheFirstOpenAsksForASync()
    }

    fun testAnOpenOfAProjectWithoutDepsAsksForOneSync() {
        layOut(mapOf("a/mix.exs" to app("a")))
        modules("a")

        assertOnlyTheFirstOpenAsksForASync()
    }

    private fun assertOnlyTheFirstOpenAsksForASync() {
        assertFalse(
            "the libraries disagree with the content roots",
            MixSyncTestHelpers.runSuspendOnPooledThread { MixLibraryReconciler.needsResync(project) },
        )
        assertEquals("the syncs each open asks for", listOf(1L, 0L), List(2) { syncsAnOpenAsksFor() })
    }

    private fun syncsAnOpenAsksFor(): Long {
        val before = service.requests
        MixSyncTestHelpers.runSuspendOnPooledThread { MixLibraryReconcileStartupActivity().execute(project) }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        return service.requests - before
    }

    fun testARemovalWhoseModuleIsGoneAtTheWriteIsMissed() {
        layOutShared()
        val (a, _, shared) = modules("a", "b", "shared")
        ModuleRootModificationUtil.addDependency(a, shared)
        val syncPlan = MixSyncTestHelpers.runSuspendOnPooledThread { buildSyncPlan(project, coalesceRequests(listOf(SyncRequest.All))) }
        val writePlan = MixSyncTestHelpers.runSuspendOnPooledThread { buildWritePlan(project, syncPlan) }
        WriteAction.runAndWait<Throwable> { ModuleManager.getInstance(project).disposeModule(a) }

        val stats = MixSyncTestHelpers.runSuspendOnPooledThread { applyWritePlan(project, writePlan) }

        assertEquals("the removals missed", 1, stats.missedRemovals)
        assertFalse("done after a miss", tookBackEveryModuleDep(syncPlan, stats))
        assertTrue("done with none missed", tookBackEveryModuleDep(syncPlan, stats.copy(missedRemovals = 0)))
    }

    // The layouts

    /** `a/` and `b/`, each depending on `../shared` and having built it. */
    private fun layOutShared() = layOut(
        mapOf("a/mix.exs" to app("a", SHARED), "b/mix.exs" to app("b", SHARED), "shared/mix.exs" to app("shared")),
        "shared/lib", "a/_build/dev/lib/shared/ebin", "b/_build/dev/lib/shared/ebin",
    )

    private fun layOut(files: Map<String, String>, vararg folders: String) {
        val directory = File(createTempDir("path_deps"), "workspace")
        files.forEach { (path, text) -> FileUtil.writeToFile(File(directory, path), text) }
        folders.forEach { File(directory, it).mkdirs() }
        workspace = writtenFolder(directory)
    }

    private fun app(name: String, vararg deps: String) = mixExsReturning("[app: :$name, version: \"0.1.0\", deps: [${deps.joinToString()}]]")

    /** A module for each of [folders], which is its one content root, in a project no sync has taken anything back in. */
    private fun modules(vararg folders: String): List<Module> =
        folders.map { folder -> createModule(folder.replace('/', '_')).also { PsiTestUtil.addContentRoot(it, child(folder)) } }
            // The syncs the new files and roots asked for.
            .also {
                MixSyncTestHelpers.awaitMixDepsSyncs(project)
                service.tookBackModuleDeps = false
            }

    private fun child(path: String): VirtualFile = workspace.findFileByRelativePath(path) ?: error("no $path")

    private fun sync(request: SyncRequest) {
        service.enqueue(request)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    @Suppress("UnstableApiUsage")
    private fun unload(vararg names: String) =
        MixSyncTestHelpers.runSuspendOnPooledThread { ModuleManager.getInstance(project).setUnloadedModules(names.toList()) }

    /** A library of `shared`'s sources named [name], which [module] depends on. */
    private fun seedSharedLibrary(name: String, module: Module) = WriteAction.runAndWait<Throwable> {
        val model = libraryTable().modifiableModel
        val library = model.createLibrary(name, MixLibraryKind)
        library.modifiableModel.let {
            it.addRoot(child("shared/lib"), OrderRootType.SOURCES)
            it.commit()
        }
        model.commit()
        ModuleRootModificationUtil.addDependency(module, library)
    }

    // What a sync leaves

    private fun assertEachHasItsSharedLibrary(a: Module, b: Module) {
        for ((folder, module) in listOf("a" to a, "b" to b)) {
            assertEquals("$folder's libraries", listOf(library(folder, "shared")), libraryEntriesOf(module))
            assertRoots(library(folder, "shared"), "shared/lib", "$folder/_build/dev/lib/shared/ebin")
        }
    }

    /** The library of [dep] in the project at [folder]. */
    private fun library(folder: String, dep: String): String = scopedDepLibraryName(contentRootToken(project, child(folder).url), dep)

    private fun assertRoots(library: String, source: String, classes: String) = assertEquals(
        library,
        listOf(child(source).url) to listOf(child(classes).url),
        urlsOf(library, OrderRootType.SOURCES) to urlsOf(library, OrderRootType.CLASSES),
    )

    private fun libraryTable() = LibraryTablesRegistrar.getInstance().getLibraryTable(project)

    private fun libraryNames(): List<String> = read { libraryTable().libraries.mapNotNull { it.name } }

    private fun urlsOf(library: String, type: OrderRootType): List<String> =
        read { libraryTable().getLibraryByName(library)?.getUrls(type)?.toList().orEmpty() }

    private fun libraryEntriesOf(module: Module): List<String> =
        read { ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>().mapNotNull { it.libraryName } }

    private fun moduleEntriesOf(module: Module): List<String> = read { ModuleRootManager.getInstance(module).dependencyModuleNames.toList() }

    private companion object {
        const val SHARED = "{:shared, path: \"../shared\"}"
    }
}
