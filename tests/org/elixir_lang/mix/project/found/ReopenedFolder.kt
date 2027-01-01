package org.elixir_lang.mix.project.found

import com.intellij.configurationStore.StoreReloadManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.impl.ProjectServiceContainerCustomizer
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ui.configuration.DefaultModulesProvider
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.StartupActivityTestUtil
import com.intellij.testFramework.closeProjectAsync
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.elixir_lang.isElixirModule
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.read
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.mix.Project.moduleFilePath
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project.MIX_EXS
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project.fileOpen
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.milliseconds

/** The folder [name] in [parent], opened as a project, closed, changed on disk and opened again, as between runs of the IDE. */
internal class ReopenedFolder(parent: Path, name: String = "work") {
    val path: Path = parent.resolve(name).createDirectories()

    /** Writes each of [files], to its path from the folder, on disk alone. */
    fun write(vararg files: Pair<String, String>) {
        for ((file, text) in files) path.resolve(file).normalize().createParentDirectories().writeText(text)
    }

    /** Links [link] to [target], a path from the folder [link] is in. */
    fun link(link: String, target: String) {
        Files.createSymbolicLink(path.resolve(link).createParentDirectories(), Path.of(target))
    }

    /** The file or folder at [path] from this folder, as the IDE holds it. */
    fun inIde(path: String): VirtualFile =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.path.resolve(path).normalize()) ?: error("no $path in ${this.path}")

    /** Has the IDE see what was written outside it, as when it is activated or by Reload All from Disk. */
    fun refreshed() = VfsUtil.markDirtyAndRefresh(false, true, true, inIde(""))

    fun delete(vararg files: String) = files.forEach { path.resolve(it).deleteExisting() }

    /** What [body] gives of the project [open] opens here, its startup activities and SDK notices done; saved as it closes. */
    fun <T> opened(open: (Path) -> Project = ::fileOpen, body: (Project) -> T): T {
        val project = open(path)
        try {
            @Suppress("DEPRECATION")
            StartupActivityTestUtil.waitForProjectActivitiesToComplete(project)
            settleSdkNotices(project)
            // A late event for a module file the open saved would put back a module that [body] removes.
            VfsUtil.markDirtyAndRefresh(false, false, false, *moduleFilesIn(project))
            readSettingsFoundChanged(project)
            return body(project)
        } finally {
            closeSaved(project)
        }
    }

    /** Each module, by name, to its content roots by path from the folder, "." for the folder itself, once opened. */
    fun modulesOnceOpened(): Map<String, List<String>> = opened(body = ::modules)

    fun modules(project: Project): Map<String, List<String>> = read {
        ModuleManager.getInstance(project).modules.associate { module ->
            module.name to ModuleRootManager.getInstance(module).contentRoots.map { it.toNioPath().relativeTo(path).invariantSeparatorsPathString.ifEmpty { "." } }
        }
    }

    /** The module files `modules.xml` names, as it writes them. */
    fun moduleFiles(): Set<String> =
        Regex("filepath=\"([^\"]+)\"").findAll(path.resolve(".idea/modules.xml").readText()).mapTo(sortedSetOf()) { it.groupValues[1] }
}

private fun moduleFilesIn(project: Project): Array<VirtualFile> =
    read { ModuleManager.getInstance(project).modules.mapNotNull { LocalFileSystem.getInstance().findFileByPath(moduleFilePath(it)) } }.toTypedArray()

/** Has the platform read the settings files a refresh found changed now, not 300 ms after the last save or refresh. */
@Suppress("JetBrainsInternalApiUsage") // Internal and test-only: nothing public says a reading has ended.
internal fun readSettingsFoundChanged(project: Project) {
    val settings = StoreReloadManager.getInstance(project)
    // While a refresh or a save runs, the platform reads nothing and doesn't say so.
    val unblocked = endsWithin(HANG_LIMIT) { while (settings.isReloadBlocked()) delay(10.milliseconds) }
    assertTrue("a refresh or a save still holds back the reading of settings files", unblocked)
    runBlocking { settings.reloadChangedStorageFiles() }
}

/** Runs [body] with the settings files it changes unread until it ends, as an Update Project leaves them. */
internal fun holdingSettingsReads(project: Project, body: () -> Unit) {
    // Internal: nothing public holds the reading.
    @Suppress("JetBrainsInternalApiUsage") val reads = StoreReloadManager.getInstance(project)
    @Suppress("JetBrainsInternalApiUsage") reads.blockReloadingProjectOnExternalChanges()
    try {
        body()
    } finally {
        @Suppress("JetBrainsInternalApiUsage") reads.unblockReloadingProjectOnExternalChanges()
    }
}

/** Closes [project] with its settings and modules on disk, as an exit of the IDE leaves them. */
internal fun closeSaved(project: Project) = runBlocking {
    saveModules(project)
    project.closeProjectAsync()
}

internal fun moduleNamed(project: Project, name: String): Module =
    ModuleManager.getInstance(project).findModuleByName(name)
        ?: error("no module $name among ${ModuleManager.getInstance(project).modules.map(Module::getName)}")

/** Adds an Elixir module at [root], named for it, to [project], as the user does in New Module. */
internal fun addModule(project: Project, root: VirtualFile) = runInEdtAndWait {
    WriteAction.run<Throwable> {
        val module = ModuleManager.getInstance(project).newModule("${root.path}/${root.name}.iml", ELIXIR_MODULE_TYPE_ID)
        ModuleRootModificationUtil.addContentRoot(module, root)
    }
}

/** Removes the module [name], as Project Structure does. */
internal fun removeModule(project: Project, name: String) = runInEdtAndWait {
    ModuleManager.getInstance(project).disposeModule(moduleNamed(project, name))
}

/** Runs [act] as the next project opened before [disposable] goes hears of file changes, but can't read its settings yet. */
@Suppress("JetBrainsInternalApiUsage") // Internal and test-only: nothing public runs code that early in an open.
internal fun beforeTheNextOpenReadsSettings(disposable: Disposable, act: (Project) -> Unit) {
    val acted = AtomicBoolean()
    ProjectServiceContainerCustomizer.getEp().registerExtension(
        object : ProjectServiceContainerCustomizer {
            override fun serviceRegistered(project: Project) {
                if (!acted.compareAndSet(false, true)) return
                act(project)
                // Time for what a change starts in the background to read too early.
                Thread.sleep(200)
            }
        },
        disposable,
    )
}

/** An Elixir SDK for an umbrella's modules, there until [disposable] goes. */
internal fun umbrellaElixirSdk(disposable: Disposable): Sdk = runInEdtAndGet {
    SdkFixtures.register(SdkFixtures.elixirSdk("Umbrella Elixir", fakeHome("elixir/umbrella")), disposable)
}

/** Imports the Mix projects in [root] into [project], with only the apps [ticked]. */
internal fun importTicked(project: Project, root: VirtualFile, vararg ticked: String) = runInEdtAndWait {
    val builder = Builder()
    builder.setProjectRoot(root)
    builder.list = builder.list.filter { it.name in ticked }
    assertEquals("the ticked apps", ticked.toSet(), builder.list.filter(builder::isMarked).map { it.name }.toSet())
    builder.commit(project, null, DefaultModulesProvider.createForProject(project), null)
}

/** A `modules.xml` naming [files], each by its path from the project's folder. */
internal fun modulesXml(vararg files: String): String = files.joinToString(
    "\n",
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<project version=\"4\">\n  <component name=\"ProjectModuleManager\">\n    <modules>\n",
    "\n    </modules>\n  </component>\n</project>\n",
) { file -> $$"      <module fileurl=\"file://$PROJECT_DIR$/$$file\" filepath=\"$PROJECT_DIR$/$$file\" />" }

/** The file of a module of [type] rooted where the file is, [marks] in its content root. */
internal fun moduleFile(type: String, marks: String = ""): String = $$"""<?xml version="1.0" encoding="UTF-8"?>
<module type="$$type" version="4">
  <component name="NewModuleRootManager" inherit-compiler-output="true">
    <content url="file://$MODULE_DIR$">$$marks</content>
    <orderEntry type="sourceFolder" forTests="false" />
  </component>
</module>
"""

/** A Mix project added beside the opened one while it was closed gets its module, below [parent]. */
internal fun assertAMixProjectAddedWhileClosedGetsItsModule(parent: Path) {
    val folder = ReopenedFolder(parent)
    folder.write("mix.exs" to MIX_EXS)
    assertEquals(mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())

    folder.write(*mixProject("extra"))

    folder.opened { project ->
        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modules(project))
        assertIsAnElixirModuleWithItsMixFoldersMarked(moduleNamed(project, "extra"))
    }
}

/**
 * A project below [parent] cloned with its `modules.xml` and none of the module files it names: each that is a Mix
 * project's gets its content root back, as [assertMade] expects of it, in the file `modules.xml` names.
 */
internal fun assertUncommittedModuleFilesAreMadeAgain(parent: Path, assertMade: (Module) -> Unit) {
    val folder = ReopenedFolder(parent, "hub")
    folder.write(
        ".idea/modules.xml" to
            modulesXml(
                ".idea/docs.iml", ".idea/hub.iml", "apps/alpha/alpha.iml", "apps/beta/beta.iml",
                "apps/delta/another.iml", "apps/delta/delta_app.iml", "../shared/shared.iml",
            ),
        "mix.exs" to mixExsReturning("[app: :hub_umbrella, apps_path: \"apps\"]"),
        "apps/alpha/mix.exs" to mixExs("alpha"),
        "apps/beta/mix.exs" to mixExs("beta"),
        "apps/delta/mix.exs" to mixExs("delta_app"),
        "../shared/mix.exs" to mixExs("shared"),
    )
    val files = folder.moduleFiles()

    folder.opened { project ->
        assertEquals(
            mapOf(
                "docs" to emptyList(),
                "hub" to listOf("."),
                "alpha" to listOf("apps/alpha"),
                "beta" to listOf("apps/beta"),
                "another" to emptyList(),
                "delta_app" to listOf("apps/delta"),
                "shared" to listOf("../shared"),
            ),
            folder.modules(project),
        )
        for (app in listOf("alpha", "beta", "delta_app", "shared")) assertIsAnElixirModuleWithItsMixFoldersMarked(moduleNamed(project, app))
        for (made in listOf("hub", "alpha", "beta", "delta_app", "shared")) assertMade(moduleNamed(project, made))
    }
    assertEquals("the module files modules.xml names", files, folder.moduleFiles())
}

/** The umbrella `hub`, with the app `alpha`, below [parent]. */
internal fun umbrellaFolder(parent: Path): ReopenedFolder = ReopenedFolder(parent, "hub").apply {
    write("mix.exs" to UMBRELLA_MIX_EXS, "apps/alpha/mix.exs" to mixExs("alpha"))
}

/** [umbrellaFolder], where `hub` has a module and `alpha` is a folder of it, opened only before the seen Mix projects were listed. */
internal fun unseededUmbrellaKeptAsOneModule(parent: Path): ReopenedFolder = umbrellaFolder(parent).apply {
    write(".idea/modules.xml" to modulesXml("hub.iml"), "hub.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID))
}

/** What [given] gives `hub` and `alpha` of [umbrellaFolder], the new app `beta` has once the project opens again, as [assertTaken] expects. */
internal fun assertANewUmbrellaAppTakes(parent: Path, given: (List<Module>) -> Unit, assertTaken: (Module) -> Unit) {
    val folder = umbrellaFolder(parent)
    folder.opened { project ->
        runInEdtAndWait { WriteAction.run<Throwable> { given(listOf("hub", "alpha").map { moduleNamed(project, it) }) } }
    }

    folder.write("apps/beta/mix.exs" to mixExs("beta"))

    folder.opened { project -> assertTaken(moduleNamed(project, "beta")) }
}

internal fun assertIsAnElixirModuleWithItsMixFoldersMarked(module: Module) = read {
    assertTrue("${module.name} is an Elixir module", module.isElixirModule())
    val contentEntry = ModuleRootManager.getInstance(module).contentEntries.single()
    val isTestSource = contentEntry.sourceFolders.associate { it.url to it.isTestSource }
    assertEquals("${module.name}'s source folders", mapOf("${contentEntry.url}/lib" to false, "${contentEntry.url}/test" to true), isTestSource)
}
