package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.sdk.condition.rescan
import java.io.File
import java.util.concurrent.Callable

/**
 * Abstract base class for heavy (multi-module) tests of [MixDepsSyncService].
 *
 * Provides a shared four-module umbrella topology:
 * ```
 *   module_umbrella_a  content-root: umbrella_a/
 *   module_umbrella_b  content-root: umbrella_b/
 *   module_child_a     content-root: umbrella_a/apps/child_a/
 *   module_child_b     content-root: umbrella_b/apps/child_b/
 * ```
 *
 * Each umbrella has `deps/phoenix/lib/`, `_build/dev/lib/phoenix/ebin/`,
 * `_build/dev/consolidated/`, and a child app with `mix.exs` declaring `{:phoenix, ">= 0.0.0"}`.
 *
 * [drainDirectly] and [runSuspendOnPooledThread] delegate to [MixSyncTestHelpers].
 * [tearDown] removes all [org.elixir_lang.mix.library.Kind]-bearing libraries to prevent
 * cross-test leakage.
 */
abstract class MixDepsSyncServiceHeavyTestBase : HeavyTestCase() {

    protected lateinit var umbrellaAVf: VirtualFile
    protected lateinit var umbrellaBVf: VirtualFile
    protected lateinit var childAMixExs: VirtualFile
    protected lateinit var childBMixExs: VirtualFile
    protected lateinit var childAVf: VirtualFile
    protected lateinit var childBVf: VirtualFile

    override fun setUp() {
        super.setUp()

        val umbrellaADir = createTempDir("umbrella_a")
        val umbrellaBDir = createTempDir("umbrella_b")
        createUmbrellaStructure(umbrellaADir, "UmbrellaA", "child_a")
        createUmbrellaStructure(umbrellaBDir, "UmbrellaB", "child_b")

        umbrellaAVf = writtenFolder(umbrellaADir)
        umbrellaBVf = writtenFolder(umbrellaBDir)

        childAVf = umbrellaAVf.findFileByRelativePath("apps/child_a")
            ?: error("umbrella_a/apps/child_a not found in VFS after refresh")
        childBVf = umbrellaBVf.findFileByRelativePath("apps/child_b")
            ?: error("umbrella_b/apps/child_b not found in VFS after refresh")
        childAMixExs = umbrellaAVf.findFileByRelativePath("apps/child_a/mix.exs")
            ?: error("umbrella_a/apps/child_a/mix.exs not found in VFS after refresh")
        childBMixExs = umbrellaBVf.findFileByRelativePath("apps/child_b/mix.exs")
            ?: error("umbrella_b/apps/child_b/mix.exs not found in VFS after refresh")

        val moduleUmbrellaA = createModule("module_umbrella_a")
        val moduleUmbrellaB = createModule("module_umbrella_b")
        val moduleChildA = createModule("module_child_a")
        val moduleChildB = createModule("module_child_b")

        PsiTestUtil.addContentRoot(moduleUmbrellaA, umbrellaAVf)
        PsiTestUtil.addContentRoot(moduleUmbrellaB, umbrellaBVf)
        PsiTestUtil.addContentRoot(moduleChildA, childAVf)
        PsiTestUtil.addContentRoot(moduleChildB, childBVf)
    }

    override fun tearDown() {
        runAll(
            { MixSyncTestHelpers.removeAllLibraries(project) },
            { super.tearDown() },
        )
    }

    /**
     * Creates the full umbrella directory + file structure on disk:
     * ```
     * <umbrellaDir>/
     *   mix.exs
     *   deps/phoenix/lib/
     *   _build/dev/lib/phoenix/ebin/
     *   _build/dev/consolidated/
     *   apps/<childAppName>/
     *     mix.exs  (declares {:phoenix, ">= 0.0.0"})
     * ```
     */
    protected fun createUmbrellaStructure(umbrellaDir: File, moduleName: String, childAppName: String) {
        FileUtil.writeToFile(
            File(umbrellaDir, "mix.exs"),
            "defmodule ${moduleName}.MixProject do\n  use Mix.Project\n\n  def project do\n    [apps_path: \"apps\"]\n  end\nend\n"
        )
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        File(umbrellaDir, "_build/dev/lib/phoenix/ebin").mkdirs()
        File(umbrellaDir, "_build/dev/consolidated").mkdirs()
        File(umbrellaDir, "apps/$childAppName").mkdirs()
        val childModule = childAppName.split("_")
            .joinToString("") { it.replaceFirstChar(Char::uppercase) }
        FileUtil.writeToFile(
            File(umbrellaDir, "apps/$childAppName/mix.exs"),
            "defmodule ${childModule}.MixProject do\n" +
                "  use Mix.Project\n\n" +
                "  def project do\n" +
                "    [app: :$childAppName, version: \"0.1.0\", deps: deps()]\n" +
                "  end\n\n" +
                "  def deps do\n" +
                "    [{:phoenix, \">= 0.0.0\"}]\n" +
                "  end\nend\n"
        )
    }

    /**
     * Calls [MixDepsSyncService.drain] directly on a pooled thread (bypassing the 250 ms
     * debounce) while pumping the IDE event queue from the EDT test thread so that
     * [com.intellij.openapi.application.edtWriteAction] blocks can execute.
     * Delegates to [MixSyncTestHelpers.drainDirectly].
     */
    protected fun drainDirectly(service: MixDepsSyncService) = MixSyncTestHelpers.drainDirectly(service)

    /**
     * Runs a suspending [block] on a pooled thread while the EDT (test thread) continues
     * pumping its event queue. Delegates to [MixSyncTestHelpers.runSuspendOnPooledThread].
     */
    protected fun <T> runSuspendOnPooledThread(block: suspend () -> T): T =
        MixSyncTestHelpers.runSuspendOnPooledThread(block = block)

    protected fun appMixExs(app: String, project: String): String =
        "defmodule ${app.replaceFirstChar(Char::uppercase)}.MixProject do\n  use Mix.Project\n\n  def project do\n" +
            "    [app: :$app, version: \"0.1.0\"${if (project.isEmpty()) "" else ", $project"}]\n  end\nend\n"

    /** The first scan published, and the libraries synced from each umbrella's `deps`. */
    protected fun synced() {
        rescan()
        project.service<MixDepsSyncService>().enqueue(SyncRequest.All)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        // The scan the sync's own root changes asked for, so none is left to run after a change a test makes.
        rescan()
    }

    protected fun umbrellaMixExs(project: String): String =
        "defmodule UmbrellaA.MixProject do\n  use Mix.Project\n\n  def project do\n    $project\n  end\nend\n"

    protected fun libraryTable() = LibraryTablesRegistrar.getInstance().getLibraryTable(project)

    protected fun libraryNames(): List<String> =
        ReadAction.nonBlocking(Callable { libraryTable().libraries.mapNotNull { it.name } }).executeSynchronously()

    protected fun sourcesOf(library: String): List<String> = urlsOf(library, OrderRootType.SOURCES)

    protected fun urlsOf(library: String, type: OrderRootType): List<String> =
        ReadAction.nonBlocking(Callable { libraryTable().getLibraryByName(library)?.getUrls(type)?.toList().orEmpty() })
            .executeSynchronously()
}
