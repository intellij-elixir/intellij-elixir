package org.elixir_lang.mix.sync

import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExsReturning
import java.io.File

/** A `path:` or `in_umbrella:` dependency's library: its name, its roots and the modules that depend on it. */
class MixDepsSyncServicePathDepHeavyTest : HeavyTestCase() {
    private lateinit var workspace: VirtualFile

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

    /** A module for each of [folders], which is its one content root. */
    private fun modules(vararg folders: String): List<Module> =
        folders.map { folder -> createModule(folder.replace('/', '_')).also { PsiTestUtil.addContentRoot(it, child(folder)) } }
            // The syncs the new files and roots asked for.
            .also { MixSyncTestHelpers.awaitMixDepsSyncs(project) }

    private fun child(path: String): VirtualFile = workspace.findFileByRelativePath(path) ?: error("no $path")

    private fun sync(request: SyncRequest) {
        project.service<MixDepsSyncService>().enqueue(request)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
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

    private fun urlsOf(library: String, type: OrderRootType): List<String> =
        read { libraryTable().getLibraryByName(library)?.getUrls(type)?.toList().orEmpty() }

    private fun libraryEntriesOf(module: Module): List<String> =
        read { ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>().mapNotNull { it.libraryName } }

    private fun moduleEntriesOf(module: Module): List<String> = read { ModuleRootManager.getInstance(module).dependencyModuleNames.toList() }

    private companion object {
        const val SHARED = "{:shared, path: \"../shared\"}"
    }
}
