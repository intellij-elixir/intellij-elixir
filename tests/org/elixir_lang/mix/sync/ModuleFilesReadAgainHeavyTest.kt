package org.elixir_lang.mix.sync

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleOrderEntry
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.libraries.Library
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.testFramework.runInEdtAndWait
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlinx.coroutines.runBlocking
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.read
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.DuringSave
import org.elixir_lang.mix.project.UmbrellaHeavyTestCase
import org.elixir_lang.mix.project.found.ReopenedFolder
import org.elixir_lang.mix.project.found.beforeTheNextOpenReadsSettings
import org.elixir_lang.mix.project.found.moduleNamed
import org.elixir_lang.mix.project.found.umbrellaElixirSdk
import org.elixir_lang.mix.sync.MixSyncTestHelpers.awaitMixDepsSyncs
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions

/** What the modules of an umbrella opened from disk still have once the platform has read their files again. */
class ModuleFilesReadAgainHeavyTest : UmbrellaHeavyTestCase() {
    /** The save at open writes the files before the sync gives `beta` its dependencies, and a refresh during it finds them. */
    fun testDependenciesLostInTheOpensSaveComeBack() {
        val folder = hub()
        val synced = CompletableFuture<Pair<Long, CompletableFuture<Unit>>>()
        val acted = DuringSave.ofNextOpened(testRootDisposable, moduleFile(folder, "beta")) { project ->
            folder.refreshed()
            // So that the first scan has asked for every sync it is going to.
            rescan(project)
            awaitBetasDependencies(project, "synced during the save", "alpha", "phoenix")
            synced.complete(requestsSinceTheOpen(project) to onceLost(project))
        }

        folder.opened { project ->
            await(acted)
            val (asked, lost) = synced.get()
            await(lost)

            awaitBetasDependencies(project, "beta's dependencies come back", "alpha", "phoenix")
            assertNoSyncAskedFor(project, asked + 1)
        }
    }

    fun testADependencyFetchedBeforeAnOpenReadsTheSettingsIsSynced() {
        val folder = hub()
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            assertEquals(setOf("alpha", "phoenix"), betasDependencies(project))
        }
        beforeTheNextOpenReadsSettings(testRootDisposable) {
            folder.write("apps/beta/mix.exs" to betaDependingOn("phoenix", "plug"), "deps/plug/lib/plug.ex" to "defmodule Plug do\nend\n")
            folder.refreshed()
        }

        folder.opened { project -> awaitBetasDependencies(project, "beta gets plug", "alpha", "phoenix", "plug") }
    }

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

    fun testABranchsModuleFilesGetTheirDependenciesBack() = assertABranchsModuleFilesGetTheirDependenciesBack {}

    /** The changed `mix.exs` asks for a sync of its own, which ends before the platform reads the module files. */
    fun testABranchsModuleFilesGetTheirDependenciesBackBesideAChangedMixExs() =
        assertABranchsModuleFilesGetTheirDependenciesBack { folder ->
            folder.write("apps/beta/mix.exs" to betaDependingOn("phoenix").replace("0.1.0", "0.2.0"))
        }

    /** A branch without the dependencies or an SDK in its module files, and with [otherChange], checked out. */
    private fun assertABranchsModuleFilesGetTheirDependenciesBack(otherChange: (ReopenedFolder) -> Unit) {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        val files = MODULES.map { moduleFile(folder, it) }
        val atOpen = CompletableFuture<Map<Path, String>>()
        DuringSave.ofNextOpened(testRootDisposable, moduleFile(folder, "beta")) { atOpen.complete(files.associateWith { it.readText() }) }

        folder.opened { project ->
            awaitMixDepsSyncs(project)
            pick(project, sdk)
            assertTrue("the module files naming the SDK: ${namesOnDisk(folder, sdk.name)}", isPickSaved(project, folder, sdk))
            // Withdraws the open's notice, so that the one the branch brings is told.
            rescan(project)
            val lost = onceLost(project)
            val told = notifiedOn(project.messageBus, testRootDisposable) { it.content }

            for ((file, text) in await(atOpen)) file.writeText(text)
            otherChange(folder)
            folder.refreshed()

            await(lost)
            awaitBetasDependencies(project, "beta's dependencies come back", "alpha", "phoenix")
            assertEquals("the SDK the branch says", emptyMap<String, String>(), sdks(project))
            await({ "the notice names the modules: $told" }) { synchronized(told) { told.any { "hub" in it && "no Elixir SDK" in it } } }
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
            await(picked)
            assertTrue("the pick is saved after the sync: ${namesOnDisk(folder, sdk.name)}", isPickSaved(project, folder, sdk))
            val asked = requestsSinceTheOpen(project)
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

            await(acted)
            assertFalse("the second save ended during the first", overlapped)
        }
    }

    fun testWhatIsRemovedByHandStaysRemoved() {
        val folder = hub()
        folder.opened { project ->
            awaitMixDepsSyncs(project)

            fun readAgainThenRemove(message: String, remove: () -> Unit, vararg left: String) {
                runBlocking { saveModules(project) }
                writeAgain(moduleFile(folder, "beta"))
                folder.refreshed()
                readChangedSettings(project)
                val asked = requestsSinceTheOpen(project)

                runInEdtAndWait { remove() }

                assertNoSyncAskedFor(project, asked)
                assertEquals(message, left.toSet(), betasDependencies(project))
            }

            readAgainThenRemove("less its entry for alpha", {
                ModuleRootModificationUtil.updateModel(moduleNamed(project, "beta")) { model ->
                    model.removeOrderEntry(model.orderEntries.single { it is ModuleOrderEntry })
                }
            }, "phoenix")
            readAgainThenRemove("less phoenix's library", {
                val table = LibraryTablesRegistrar.getInstance().getLibraryTable(project)
                WriteAction.run<Throwable> { table.removeLibrary(table.libraries.single { it.name.orEmpty().startsWith("phoenix") }) }
            })
        }
    }

    fun testAnAppsEntryComesBackBesideALibraryOfItsName() {
        val folder = hub()
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            runInEdtAndWait {
                val library = WriteAction.compute<Library, Throwable> { LibraryTablesRegistrar.getInstance().getLibraryTable(project).createLibrary("alpha") }
                ModuleRootModificationUtil.addDependency(moduleNamed(project, "beta"), library)
            }
            runBlocking { saveModules(project) }
            val file = moduleFile(folder, "beta")
            val lost = onceBetaLacksAlpha(project)

            file.writeText(file.readText().lines().filterNot { "module-name=\"alpha\"" in it }.joinToString("\n"))
            folder.refreshed()

            await(lost)
            await({ "beta's entry for the app alpha comes back" }) { "alpha" in betasApps(project) }
        }
    }

    fun testALibraryFileABranchTakesAwayComesBack() {
        val folder = hub()
        folder.opened { project ->
            awaitMixDepsSyncs(project)
            runBlocking { saveModules(project) }
            val file = libraryFiles(folder).single()

            val gone = onceModules(project) { "phoenix" !in betasDependencies(project) }
            Files.delete(file)
            folder.refreshed()
            await(gone)

            awaitBetasDependencies(project, "phoenix's library comes back", "alpha", "phoenix")
        }
    }

    private fun rescan(project: Project) = runBlocking { project.service<ProjectSdkConditions>().rescan() }

    private fun pick(project: Project, sdk: Sdk) = runInEdtAndWait {
        writeAnswer(project, SdkRowsAnswer(null, MODULES.associate { moduleNamed(project, it) to RowPick.Own(sdk) }, null))
    }

    /** Done at the first change of [project]'s modules from now on after which `beta` lacks one of its dependencies. */
    private fun onceLost(project: Project): CompletableFuture<Unit> = onceModules(project) { betasDependencies(project) != setOf("alpha", "phoenix") }

    /** Done at the first change of [project]'s modules from now on after which there is a `beta` and [holds] does. */
    private fun onceModules(project: Project, holds: () -> Boolean): CompletableFuture<Unit> = CompletableFuture<Unit>().also { done ->
        project.messageBus.connect(testRootDisposable).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) {
                if (ModuleManager.getInstance(project).findModuleByName("beta") != null && holds()) done.complete(Unit)
            }
        })
    }

    /** The apps `beta` depends on. */
    private fun betasApps(project: Project): Array<String> = read { ModuleRootManager.getInstance(moduleNamed(project, "beta")).dependencyModuleNames }

    /** Done at the first change of [project]'s modules from now on after which `beta` has no entry for the app `alpha`. */
    private fun onceBetaLacksAlpha(project: Project): CompletableFuture<Unit> = onceModules(project) { "alpha" !in betasApps(project) }

    /** How many syncs [project] has asked for, the one its open asks for included. */
    private fun requestsSinceTheOpen(project: Project): Long {
        val service = project.service<MixDepsSyncService>()
        await({ "the open's sync" }) { service.tookBackModuleDeps }
        return service.requests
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
    private fun isPickSaved(project: Project, folder: ReopenedFolder, sdk: Sdk, timeoutMillis: Long = HANG_LIMIT.inWholeMilliseconds): Boolean =
        holdsWithin(timeoutMillis) { namesOnDisk(folder, sdk.name) == MODULES }.also { if (it) runBlocking { saveModules(project) } }

    /** The modules whose files on disk hold [text]. */
    private fun namesOnDisk(folder: ReopenedFolder, text: String): List<String> =
        MODULES.filter { module -> moduleFile(folder, module).let { Files.exists(it) && text in it.readText() } }

    private fun libraryFiles(folder: ReopenedFolder): List<Path> = folder.path.resolve(".idea/libraries").let { libraries ->
        if (Files.isDirectory(libraries)) Files.list(libraries).use { files -> files.filter { "phoenix" in it.fileName.toString() }.toList() } else emptyList()
    }
}
