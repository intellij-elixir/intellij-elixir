package org.elixir_lang.mix.sync

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import java.io.File
import java.util.concurrent.Callable

/**
 * One module whose content root is an umbrella with its apps under `apps_path: "packages"`: the deps an app declares
 * are the module's, whichever `mix.exs` the sync starts from, and an app one of them names `in_umbrella:` is the module itself.
 */
class MixDepsSyncServiceAppsPathHeavyTest : HeavyTestCase() {
    private lateinit var umbrella: VirtualFile

    override fun setUp() {
        super.setUp()
        val umbrellaDir = createTempDir("packages_umbrella")
        FileUtil.writeToFile(
            File(umbrellaDir, "mix.exs"),
            "defmodule PackagesUmbrella.MixProject do\n  use Mix.Project\n\n  def project do\n    [apps_path: \"packages\"]\n  end\nend\n",
        )
        File(umbrellaDir, "deps/phoenix/lib").mkdirs()
        File(umbrellaDir, "_build/dev/lib/phoenix/ebin").mkdirs()
        FileUtil.writeToFile(
            File(umbrellaDir, "packages/child_app/mix.exs"),
            "defmodule ChildApp.MixProject do\n  use Mix.Project\n\n" +
                "  def project do\n    [app: :child_app, version: \"0.1.0\", deps: deps()]\n  end\n\n" +
                "  def deps do\n    [{:phoenix, \">= 0.0.0\"}, {:sibling_app, in_umbrella: true}]\n  end\nend\n",
        )
        FileUtil.writeToFile(
            File(umbrellaDir, "packages/sibling_app/mix.exs"),
            "defmodule SiblingApp.MixProject do\n  use Mix.Project\n\n  def project do\n    [app: :sibling_app, version: \"0.1.0\"]\n  end\nend\n",
        )
        umbrella = writtenFolder(umbrellaDir)
        PsiTestUtil.addContentRoot(createModule("umbrella"), umbrella)
    }

    override fun tearDown() {
        runAll(
            { MixSyncTestHelpers.removeAllLibraries(project) },
            { super.tearDown() },
        )
    }

    fun testASyncOfTheUmbrellasMixFileWiresTheDepsItsAppsDeclare() {
        assertPhoenixWiredAfter(SyncRequest.MixFile(umbrella.findChild("mix.exs")!!))
    }

    fun testASyncOfAnAppsMixFileWiresTheDepsItDeclares() {
        assertPhoenixWiredAfter(SyncRequest.MixFile(umbrella.findFileByRelativePath("packages/child_app/mix.exs")!!))
    }

    fun testAnAppExcludedInTheUmbrellasEntryWiresNoDeps() {
        PsiTestUtil.addExcludedRoot(umbrellaModule(), umbrella.findFileByRelativePath("packages/child_app")!!)

        val entries = libraryEntriesAfter(SyncRequest.MixFile(umbrella.findChild("mix.exs")!!))

        assertDoesntContain(entries, scopedDepLibraryName(contentRootToken(project, umbrella.url), "phoenix"))
    }

    fun testAnInUmbrellaDepOnAnotherAppUnderTheAppsPathLinksNoModule() {
        assertPhoenixWiredAfter(SyncRequest.MixFile(umbrella.findChild("mix.exs")!!))

        val moduleDeps = ReadAction.nonBlocking(Callable {
            ModuleRootManager.getInstance(umbrellaModule()).orderEntries.filterIsInstance<ModuleOrderEntry>().map { it.moduleName }
        }).executeSynchronously()

        assertEmpty("sibling_app is an app of this module, not a module of its own: $moduleDeps", moduleDeps)
    }

    private fun assertPhoenixWiredAfter(request: SyncRequest) {
        assertContainsElements(libraryEntriesAfter(request), scopedDepLibraryName(contentRootToken(project, umbrella.url), "phoenix"))
    }

    private fun libraryEntriesAfter(request: SyncRequest): List<String> {
        val service = project.service<MixDepsSyncService>()
        service.clearPendingForTesting()

        service.enqueue(request)
        MixSyncTestHelpers.drainDirectly(service)

        return ReadAction.nonBlocking(Callable {
            ModuleRootManager.getInstance(umbrellaModule()).orderEntries.filterIsInstance<LibraryOrderEntry>().mapNotNull { it.libraryName }
        }).executeSynchronously()
    }

    private fun umbrellaModule() =
        ModuleManager.getInstance(project).findModuleByName("umbrella") ?: error("no module umbrella")
}
