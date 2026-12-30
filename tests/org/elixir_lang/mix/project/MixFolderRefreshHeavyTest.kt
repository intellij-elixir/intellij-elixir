package org.elixir_lang.mix.project

import com.intellij.openapi.components.service
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.runBlocking
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.read
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.isMixProject
import org.elixir_lang.mix.Project.refreshUmbrellaApps
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project.found.ReopenedFolder
import org.elixir_lang.mix.project.found.moduleFile
import org.elixir_lang.mix.project.found.moduleNamed
import org.elixir_lang.mix.project.found.modulesXml
import org.elixir_lang.mix.project.found.umbrellaElixirSdk
import org.elixir_lang.sdk.choice.pairedForNext
import org.elixir_lang.sdk.choice.picking
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Named
import org.elixir_lang.validContentRoots
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories

/** What the plugin's own refreshes of Mix folders find, and what they leave as it is. */
class MixFolderRefreshHeavyTest : UmbrellaHeavyTestCase() {
    fun testTheUmbrellaAppsRefreshKeepsSdkAndDependencies() =
        assertKeepsSdkAndDependencies { project, folder -> refreshUmbrellaApps(project, listOf(folder.inIde(""))) }

    fun testTheScanAtOpenKeepsSdkAndDependencies() = assertKeepsSdkAndDependencies { project, _ ->
        runBlocking { findOtpApps(project, read { project.validContentRoots() }, alsoIn = emptyList()) }
    }

    /** As the opener and the directory configurator scan. */
    fun testTheScanOfAnOpenedFolderKeepsSdkAndDependencies() =
        assertKeepsSdkAndDependencies { project, folder -> runBlocking { findOtpApps(project, folder.inIde("")) } }

    /** `extra` is written during the save, as the opener would make its module. */
    fun testAnImportIntoAnOpenProjectKeepsSdkAndDependencies() {
        val picked = runInEdtAndGet { pairedForNext("Import Elixir", "Import Erlang", testRootDisposable) }

        assertKeepsSdkAndDependencies({ project -> assertEquals(Named(picked.name), read { ElixirSdkAssignment.entry(moduleNamed(project, "extra")) }) }) { project, folder ->
            folder.write("extra/mix.exs" to mixExs("extra"))
            runInEdtAndWait {
                val builder = Builder()
                builder.setProjectRoot(folder.inIde(""))
                builder.list = builder.list.filter { it.name == "extra" }
                builder.plannedSdks = picking(picked, folder = folder.path.resolve("extra"))
                builder.commit(project, null, DefaultModulesProvider.createForProject(project), null)
            }
        }
    }

    fun testADependencyFetchedAsAnUmbrellaOpensLeavesItsModulesTheirSdk() {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        folder.write("apps/beta/mix.exs" to betaDependingOn("phoenix", "plug"))
        val refreshed = DuringSave.ofNextOpened(testRootDisposable, moduleFile(folder, "beta")) { project ->
            refreshUmbrellaApps(project, listOf(folder.inIde("")))
            assign(project, sdk)
            fetch(folder, "plug")
            folder.inIde("deps/plug/mix.exs")
        }

        folder.opened { project ->
            refreshed.get(15, TimeUnit.SECONDS)
            readChangedSettings(project)

            assertEquals(MODULES.associateWith { sdk.name }, sdks(project))
            awaitBetasDependencies(project, "beta's dependencies", "alpha", "phoenix", "plug")
        }
    }

    /** Where a small IDE keeps the module file of the project's own folder. */
    fun testARefreshKeepsTheSdkOfAModuleWhoseFileIsInTheIdeaFolder() {
        val scans = mapOf<String, (Project, ReopenedFolder) -> Unit>(
            "the scan of an opened folder" to { project, folder -> runBlocking { findOtpApps(project, folder.inIde("")) } },
            "the scan at open" to { project, folder -> runBlocking { findOtpApps(project, listOf(folder.inIde("")), alsoIn = emptyList()) } },
        )
        val sdk = umbrellaElixirSdk(testRootDisposable)

        val kept = scans.mapValues { (_, scan) ->
            val folder = ReopenedFolder(createTempDir("idea_folder").toPath().toRealPath(), "hub")
            folder.write(
                ".idea/modules.xml" to modulesXml(".idea/hub.iml"),
                ".idea/hub.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
                "mix.exs" to mixExs("hub"),
            )
            folder.opened { project ->
                val hub = moduleNamed(project, "hub")
                val refreshed = project.service<DuringSave>().act(folder.path.resolve(".idea/hub.iml")) {
                    scan(project, folder)
                    runInEdtAndWait { ModuleRootModificationUtil.setModuleSdk(hub, sdk) }
                }
                runInEdtAndWait { ModuleRootModificationUtil.updateModel(hub) { it.contentEntries.single().addExcludeFolder("${it.contentEntries.single().url}/tmp") } }
                runBlocking { saveModules(project) }
                refreshed.get(15, TimeUnit.SECONDS)
                readChangedSettings(project)
                read { ModuleRootManager.getInstance(hub).sdk?.name }
            }
        }

        assertEquals(scans.mapValues { sdk.name }, kept)
    }

    fun testAnAppMadeOutsideTheIdeIsStillFound() {
        val folder = hub()
        folder.opened { project ->
            // One file of gamma is known, so the IDE holds a partial list of its folder.
            folder.write("apps/gamma/README.md" to "gamma")
            folder.inIde("apps/gamma/README.md")
            folder.write("apps/gamma/mix.exs" to mixExs("gamma"), "apps/delta/mix.exs" to mixExs("delta"))

            refreshUmbrellaApps(project, listOf(folder.inIde("")))

            val found = listOf("gamma", "delta").filter { isMixProject(folder.inIde("").findFileByRelativePath("apps/$it")) }
            assertEquals(listOf("gamma", "delta"), found)
        }
    }

    fun testAnImportFindsWhatWasBuiltOutsideTheIde() {
        val found = listOf(true, false).associateWith { listed ->
            val folder = hub()
            folder.path.resolve("_build/dev/lib/phoenix").createDirectories()
            val lib = folder.inIde("_build/dev/lib")
            if (listed) lib.children
            assertNull("x before it is built", lib.findChild("x"))
            folder.path.resolve("_build/dev/lib/x/ebin").createDirectories()

            findOtpApps(null, folder.inIde(""), EmptyProgressIndicator())

            lib.findChild("x")?.findChild("ebin") != null
        }

        assertEquals("by whether the folder was listed before", mapOf(true to true, false to true), found)
    }

    fun testAnImportOffersTheModuleFilesOnDisk() {
        val folder = hub()
        folder.write("apps/alpha/alpha.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID))
        writtenFolder(folder.path.toFile())
        folder.write("apps/beta/beta.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID))
        Files.delete(folder.path.resolve("apps/alpha/alpha.iml"))

        val apps = imported(folder)
        val offered = apps.filter { app -> app.root.findChild("${app.name}.iml") != null }

        assertEquals(listOf("beta"), offered.map(OtpApp::name))
    }

    /** The apps an import of [folder] finds. */
    private fun imported(folder: ReopenedFolder): List<OtpApp> = runInEdtAndGet {
        Builder().run {
            setProjectRoot(folder.inIde(""))
            list
        }
    }

    /** [refresh] made in the save at open, once the module files are on disk and before the SDK and the dependencies are given, costs neither. */
    private fun assertKeepsSdkAndDependencies(also: (Project) -> Unit = {}, refresh: (Project, ReopenedFolder) -> Unit) {
        val folder = hub()
        val sdk = umbrellaElixirSdk(testRootDisposable)
        val refreshed = DuringSave.ofNextOpened(testRootDisposable, moduleFile(folder, "beta")) { project ->
            refresh(project, folder)
            assign(project, sdk)
            awaitBetasDependencies(project, "synced during the save", "alpha", "phoenix")
        }

        folder.opened { project ->
            refreshed.get(15, TimeUnit.SECONDS)
            readChangedSettings(project)

            assertEquals(
                MODULES.associateWith { sdk.name } to setOf("alpha", "phoenix"),
                sdks(project) to betasDependencies(project),
            )
            also(project)
        }
    }
}
