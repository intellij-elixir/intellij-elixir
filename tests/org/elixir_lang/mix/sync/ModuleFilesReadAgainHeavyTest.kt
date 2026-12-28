package org.elixir_lang.mix.sync

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.testFramework.runInEdtAndWait
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText
import kotlinx.coroutines.runBlocking
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.DuringSave
import org.elixir_lang.mix.project.UmbrellaHeavyTestCase
import org.elixir_lang.mix.project.found.ReopenedFolder
import org.elixir_lang.mix.project.found.moduleNamed
import org.elixir_lang.mix.project.found.umbrellaElixirSdk
import org.elixir_lang.mix.sync.MixSyncTestHelpers.awaitMixDepsSyncs
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer

/** What the modules of an umbrella opened from disk still have once the platform has read their files again. */
class ModuleFilesReadAgainHeavyTest : UmbrellaHeavyTestCase() {
    fun testAPickOutlivesItsModuleFileReadAgain() {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            pick(project, sdk)
            isPickSaved(project, folder, sdk, 3_000)

            for (module in MODULES) writeAgain(moduleFile(folder, module))
            folder.refreshed()
            readChangedSettings(project)

            assertEquals(MODULES.associateWith { sdk.name }, sdks(project))
        }
    }

    fun testAPickIsOnDiskWhileTheProjectIsOpen() {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            pick(project, sdk)

            await({ "the module files naming the SDK: ${namesOnDisk(folder, sdk.name)}" }) { namesOnDisk(folder, sdk.name) == MODULES }
        }
    }

    fun testASyncsLibraryIsOnDiskWhileTheProjectIsOpen() {
        val folder = hub()
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            assertEquals(setOf("alpha", "phoenix"), betasDependencies(project))

            assertEquals("the module files naming phoenix", listOf("beta"), namesOnDisk(folder, "name=\"phoenix "))
            assertEquals("phoenix's library file", 1, libraryFiles(folder).size)
        }
    }

    fun testAPickDuringTheSyncsSaveOutlivesARefreshOnceBothAreSaved() {
        val folder = hub()
        fetch(folder, "plug")
        val sdk = umbrellaElixirSdk(testRootDisposable)
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            val picked = project.service<DuringSave>().act(moduleFile(folder, "beta")) { pick(project, sdk) }

            folder.write("apps/beta/mix.exs" to betaDependingOn("phoenix", "plug"))
            folder.refreshed()
            picked.get(15, TimeUnit.SECONDS)
            assertTrue("the pick is saved after the sync: ${namesOnDisk(folder, sdk.name)}", isPickSaved(project, folder, sdk))
            val asked = project.service<MixDepsSyncService>().requests
            folder.refreshed()

            readChangedSettings(project)
            assertEquals(MODULES.associateWith { sdk.name }, sdks(project))
            assertEquals(setOf("alpha", "phoenix", "plug"), betasDependencies(project))
            assertNoSyncAskedFor(project, asked)
        }
    }

    fun testTwoSavesOfAProjectDontOverlap() {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            var overlapped = true
            val acted = project.service<DuringSave>().act(moduleFile(folder, "beta")) {
                val second = CompletableFuture<Unit>().completeAsync { runBlocking { saveModules(project) } }
                overlapped = holdsWithin(3_000, second::isDone)
            }

            pick(project, sdk)

            acted.get(15, TimeUnit.SECONDS)
            assertFalse("the second save ended during the first", overlapped)
        }
    }

    private fun pick(project: Project, sdk: Sdk) = runInEdtAndWait {
        writeAnswer(project, SdkRowsAnswer(null, MODULES.associate { moduleNamed(project, it) to RowPick.Own(sdk) }, null))
    }

    /** That [project] has asked for [expected] syncs in all, once any its last change is to ask for has had the time. */
    private fun assertNoSyncAskedFor(project: Project, expected: Long) {
        Thread.sleep(1_000)
        awaitMixDepsSyncs(project)
        assertEquals("the syncs asked for", expected, project.service<MixDepsSyncService>().requests)
    }

    /**
     * Whether a save puts the pick of [sdk] in every module file, once that save has ended: a refresh that overlaps the
     * save can miss a change made to the same file.
     */
    private fun isPickSaved(project: Project, folder: ReopenedFolder, sdk: Sdk, timeoutMillis: Long = 10_000): Boolean =
        holdsWithin(timeoutMillis) { namesOnDisk(folder, sdk.name) == MODULES }.also { if (it) runBlocking { saveModules(project) } }

    /** The modules whose files on disk hold [text]. */
    private fun namesOnDisk(folder: ReopenedFolder, text: String): List<String> =
        MODULES.filter { module -> moduleFile(folder, module).let { Files.exists(it) && text in it.readText() } }

    private fun libraryFiles(folder: ReopenedFolder): List<Path> = folder.path.resolve(".idea/libraries").let { libraries ->
        if (Files.isDirectory(libraries)) Files.list(libraries).use { files -> files.filter { "phoenix" in it.fileName.toString() }.toList() } else emptyList()
    }
}
