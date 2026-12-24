package org.elixir_lang.mix.project

import com.intellij.compiler.CompilerWorkspaceConfiguration
import com.intellij.configurationStore.saveSettings
import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationsManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.openapi.projectRoots.JavaSdk
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.CompilerProjectExtension
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vcs.checkout.CheckoutListener
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.projectImport.ProjectImportBuilder
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.closeProjectAsync
import com.intellij.testFramework.createTestOpenProjectOptions
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.runBlocking
import org.elixir_lang.configuration.ElixirCompilerSettings
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.Project.saveModules
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.SdkChoiceEntry
import org.elixir_lang.sdk.choice.SdkChoiceState
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.jdom.Element
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * A Mix project, opened as File > Open on a folder and as Get from VCS opens a checkout: the open attaches
 * no JDK and no earlier import's pick, asks nothing, and a notice names the modules with no Elixir SDK.
 */
class OpenProcessorHeavyTest : HeavyTestCase() {
    /** The open dispatches to `Dispatchers.EDT`, which a [runBlocking] on the EDT would never reach. */
    override fun runInDispatchThread(): Boolean = false

    private lateinit var jdk: Sdk
    private lateinit var elixir: Sdk
    private lateinit var recorded: RecordedChooser
    private var answer: (SdkChoiceState) -> SdkChoiceEntry? = { null }

    override fun setUp() {
        super.setUp()
        runInEdtAndWait {
            jdk = SdkFixtures.register(ProjectJdkImpl("Open JDK", JavaSdk.getInstance()), testRootDisposable)
            elixir = SdkFixtures.register(SdkFixtures.elixirSdk("Open Elixir", fakeHome("elixir/open")), testRootDisposable)
        }
        recorded = RecordedChooser(testRootDisposable) { state -> answer(state) }
    }

    fun testAnEarlierImportPickIsNotGivenToTheOpenedModule() {
        val builder = ProjectImportBuilder.EXTENSIONS_POINT_NAME.findExtensionOrFail(Builder::class.java)
        // As the import wizard's SDK step leaves it when the wizard is cancelled.
        builder.elixirSdk = elixir
        try {
            opened(::fileOpen) { project ->
                val module = module(project)
                assertEquals("the opened module's Elixir SDK", null, read { ElixirSdkLookup.resolve(module).sdk?.name })
            }
        } finally {
            builder.elixirSdk = null
        }
    }

    fun testANewestJdkIsNotMadeTheProjectSdk() = opened(::fileOpen) { project ->
        assertNoProjectSdk(project)
    }

    fun testGetFromVcsWithoutIdeaAttachesNoJdk() = opened(::getFromVcs) { project ->
        assertNoProjectSdk(project)
    }

    fun testTheOpenAsksNothingAndTheNoticeNamesTheModule() = opened(::fileOpen) { project ->
        assertAsksNothingAndNamesTheModule(project)
    }

    fun testTheOpenWritesNoSdk() {
        answer = { state -> state.entries.single { it.sdk.name == elixir.name } }
        opened(::fileOpen) { project ->
            assertEquals("the opened module's Elixir SDK", null, read { ElixirSdkLookup.resolve(module(project)).sdk?.name })
            assertNoProjectSdk(project)
        }
    }

    fun testGetFromVcsWithoutIdeaAsksNothingAndTheNoticeNamesTheModule() = opened(::getFromVcs) { project ->
        assertAsksNothingAndNamesTheModule(project)
    }

    fun testAProjectsFetchedDependenciesBelowTheFolderGetNoModule() = opened(
        ::fileOpen,
        "backend/mix.exs" to mixExs("backend"),
        "backend/deps/jason/mix.exs" to mixExs("jason"),
    ) { project ->
        assertEquals(setOf("test_app", "backend"), ModuleManager.getInstance(project).modules.map(Module::getName).toSet())
    }

    fun testAFolderWithAppsBelowAndNoMixExsGetsTheirBuildOutput() = opened(
        ::fileOpen,
        "apps/alpha/mix.exs" to mixExs("alpha"),
        "apps/beta/mix.exs" to mixExs("beta"),
        rootMixExs = false,
    ) { project ->
        for (app in listOf("alpha", "beta")) assertBuildsIn(project, app, "apps/$app")
        assertFalse("Clear output directory on rebuild", CompilerWorkspaceConfiguration.getInstance(project).CLEAR_OUTPUT_DIRECTORY)
    }

    fun testOnIntelliJIdeaANestedProjectBuildsInItsOwnFolder() =
        opened(::fileOpen, "backend/mix.exs" to mixExs("backend")) { project -> assertBuildsIn(project, "backend", "backend") }

    fun testOnIntelliJIdeaAnUmbrellaRootOwnsNoBuildOutput() = opened(
        ::fileOpen,
        "mix.exs" to UMBRELLA_MIX_EXS,
        "apps/alpha/mix.exs" to mixExs("alpha"),
        rootMixExs = false,
    ) { project ->
        assertOwnsNoBuildOutput(ModuleManager.getInstance(project).modules.single { it.name != "alpha" })
        assertBuildsIn(project, "alpha", "")
    }

    fun testOnIntelliJIdeaAnUmbrellaRootWithTwoAppsPathsOwnsNoBuildOutput() = opened(
        ::fileOpen,
        "mix.exs" to mixExsReturning("if(System.get_env(\"CI\"), do: [apps_path: \"apps\"], else: [apps_path: \"src/apps\"])"),
        rootMixExs = false,
    ) { project -> assertOwnsNoBuildOutput(ModuleManager.getInstance(project).modules.single()) }

    fun testANewProjectTakesTheMixCompilerSettingForNewProjects() {
        val used = newProjectsUseMixCompiler(false)
        try {
            opened(::fileOpen) { project ->
                assertFalse("Use Mix compiler", ElixirCompilerSettings.getInstance(project).isUseMixCompilerEnabled)
            }
        } finally {
            newProjectsUseMixCompiler(used)
        }
    }

    /**
     * The opener's save of a new project before indexing makes its data folder, under the sandbox's system folder, with
     * the sandbox outside the user home as on Windows CI. The save writes the project's cache file there, holding the
     * state of [CacheFileState].
     */
    fun testANewProjectsFirstSaveLogsNothingWithTheSandboxOutsideTheUserHome() {
        // VFS lets tests read the sandbox's system folder below the user home.
        PlatformTestUtil.withSystemProperty<Throwable>("user.home", createTempDir("home").path) {
            val newProject =
                ProjectManagerEx.getInstanceEx().newProject(createTempDir("new_project").toPath(), createTestOpenProjectOptions())!!
            try {
                assertFalse("the data folder exists", newProject.getProjectDataPath("").exists())
                newProject.service<CacheFileState>()

                runBlocking { saveModules(newProject) }

                assertTrue("the cache file is on disk", newProject.getProjectDataPath("cache-state.xml").exists())
            } finally {
                runBlocking { newProject.closeProjectAsync() }
            }
        }
    }

    fun testANewProjectsModuleIsOnDiskOnceItOpens() = opened(::fileOpen) { project ->
        val dir = Path.of(project.basePath!!)
        assertTrue("test_app.iml is on disk", dir.resolve("test_app.iml").exists())
        val modulesXml = dir.resolve(".idea/modules.xml").takeIf(Path::exists)?.readText().orEmpty()
        assertTrue("modules.xml names test_app.iml: $modulesXml", $$"$PROJECT_DIR$/test_app.iml\"" in modulesXml)
    }

    fun testTheOpenedProjectHasNoProjectOutput() = opened(::fileOpen) { project ->
        assertEquals("the project's output", null, CompilerProjectExtension.getInstance(project)!!.compilerOutputUrl)
    }

    fun testOpeningTheMixExsOfAProjectWithItsIdeaLeavesItAsItWas() {
        val asked = askedAnsweringYes()

        opened(
            ::mixExsOpen,
            ".idea/modules.xml" to MODULES_XML,
            "test_app.iml" to TEST_APP_IML,
        ) { project ->
            assertEquals("the questions asked", emptyList<String>(), asked)
            assertEquals("the project's output", null, CompilerProjectExtension.getInstance(project)!!.compilerOutputUrl)
        }
    }

    fun testAStaleModuleFileWithNoIdeaIsReplacedWithoutAQuestion() {
        val asked = askedAnsweringYes()

        opened(::fileOpen, "test_app.iml" to TEST_APP_IML) { project ->
            assertEquals("the questions asked", emptyList<String>(), asked)
            assertEquals("test_app", module(project).name)
        }
    }

    fun testOnIntelliJIdeaTheOpenedModulesHaveTheirBuildSettings() = opened(::fileOpen) { project ->
        val build = VfsUtil.findFile(Path.of(project.basePath!!), false)!!
        read {
            val extension = CompilerModuleExtension.getInstance(module(project))!!
            assertBuildsUnder(extension, build, "test_app")
            assertFalse("the output is excluded", extension.isExcludeOutput)
        }
        assertFalse("Clear output directory on rebuild", CompilerWorkspaceConfiguration.getInstance(project).CLEAR_OUTPUT_DIRECTORY)
    }

    /**
     * A folder holding [files] by path and, when [rootMixExs], a `mix.exs`, opened by [open], given to
     * [body], then closed.
     */
    private fun opened(
        open: (Path) -> Project,
        vararg files: Pair<String, String>,
        rootMixExs: Boolean = true,
        body: (Project) -> Unit,
    ) {
        assertContainsElements(ProjectJdkTable.getInstance().allJdks.toList(), jdk, elixir)
        val dir = createTempDir("mix_open").toPath()
        for ((path, text) in listOfNotNull(("mix.exs" to MIX_EXS).takeIf { rootMixExs }) + files) {
            dir.resolve(path).createParentDirectories().writeText(text)
        }
        writtenFolder(dir.toFile())

        val project = open(dir)
        try {
            settleSdkNotices(project)
            body(project)
        } finally {
            runBlocking { project.closeProjectAsync() }
        }
    }

    /** The module [app] of [project] builds in the `_build` of the project's folder [folder], "" for the opened one. */
    private fun assertBuildsIn(project: Project, app: String, folder: String) {
        val build = VfsUtil.findFile(Path.of(project.basePath!!).resolve(folder), false)!!
        val module = ModuleManager.getInstance(project).findModuleByName(app)!!
        read { assertBuildsUnder(CompilerModuleExtension.getInstance(module)!!, build, app) }
    }

    private fun assertOwnsNoBuildOutput(module: Module) = read {
        val extension = CompilerModuleExtension.getInstance(module)!!
        assertTrue("${module.name}'s own output: ${extension.compilerOutputUrl}", extension.isCompilerOutputPathInherited)
    }

    /** As File > Open on a folder ends. */
    private fun fileOpen(dir: Path): Project = fileOpenOn(dir, dir)

    /** As File > Open on the folder's `mix.exs` ends. */
    private fun mixExsOpen(dir: Path): Project = fileOpenOn(dir.resolve("mix.exs"), dir)

    /**
     * As File > Open on [target], in the project folder [dir], ends. File > Open runs the directory configurators on a
     * folder no other processor opens; the test options turn them off, and from 2026.3 the platform's processor keeps that.
     */
    private fun fileOpenOn(target: Path, dir: Path): Project = runBlocking {
        ProjectUtil.openOrImportAsync(target, createTestOpenProjectOptions().copy(projectRootDir = dir, runConfigurators = true))
    } ?: error("File > Open on $target opened no project")

    /**
     * Settings for New Projects' Use Mix compiler set to [use] and saved, as a new project takes it from the default
     * project's file; returns the setting it replaced.
     */
    private fun newProjectsUseMixCompiler(use: Boolean): Boolean {
        val defaultProject = ProjectManager.getInstance().defaultProject
        val settings = ElixirCompilerSettings.getInstance(defaultProject)
        val used = settings.isUseMixCompilerEnabled
        settings.isUseMixCompilerEnabled = use
        runBlocking { saveSettings(defaultProject, forceSavingAllSettings = true) }
        return used
    }

    /** The messages of the questions asked from here on, each answered Yes. */
    private fun askedAnsweringYes(): List<String> = mutableListOf<String>().also { asked ->
        TestDialogManager.setTestDialog({ message ->
            asked.add(message)
            Messages.YES
        }, testRootDisposable)
    }

    /** As Get from VCS hands a checkout to the checkout listeners, under the indicator of its background task. */
    private fun getFromVcs(dir: Path): Project {
        ProgressManager.getInstance().runProcess({
            CheckoutListener.EP_NAME.extensionList.firstOrNull { it.processCheckedOutDirectory(project, dir) }
                ?: error("no checkout listener opened $dir")
        }, EmptyProgressIndicator())
        return ProjectManager.getInstance().openProjects.firstOrNull { FileUtil.pathsEqual(it.basePath, dir.toString()) }
            ?: error("Get from VCS on $dir opened no project")
    }

    private fun assertAsksNothingAndNamesTheModule(project: Project) {
        assertEmpty("the chooser was asked", recorded.chooserAsked)
        val notices = NotificationsManager.getNotificationsManager().getNotificationsOfType(Notification::class.java, project)
        assertEquals(
            "the Elixir SDK notice",
            listOf("test_app has no Elixir SDK."),
            notices.filter { it.title == "Elixir SDK not valid" }.map { it.content },
        )
    }

    private fun module(project: Project): Module = ModuleManager.getInstance(project).modules.single()

    private fun assertNoProjectSdk(project: Project) =
        assertEquals("the project SDK", null, ProjectRootManager.getInstance(project).projectSdk?.name)
}

/**
 * State kept in a project's cache file, as the platform keeps the VCS update tree's state there for every opened project.
 * A project that is made but never opened has no such state of its own.
 */
@Service(Service.Level.PROJECT)
@State(name = "OpenProcessorHeavyTestCacheFileState", storages = [Storage(StoragePathMacros.CACHE_FILE)])
internal class CacheFileState : PersistentStateComponent<Element> {
    override fun getState(): Element = Element("state").setAttribute("saved", "true")

    override fun loadState(state: Element) = Unit
}

/** An `.idea` whose one module is `test_app.iml`, beside the project's `mix.exs`. */
private const val MODULES_XML = $$"""<?xml version="1.0" encoding="UTF-8"?>
<project version="4">
  <component name="ProjectModuleManager">
    <modules>
      <module fileurl="file://$PROJECT_DIR$/test_app.iml" filepath="$PROJECT_DIR$/test_app.iml" />
    </modules>
  </component>
</project>
"""

private const val TEST_APP_IML = $$"""<?xml version="1.0" encoding="UTF-8"?>
<module type="ELIXIR_MODULE" version="4">
  <component name="NewModuleRootManager" inherit-compiler-output="true">
    <content url="file://$MODULE_DIR$" />
    <orderEntry type="sourceFolder" forTests="false" />
  </component>
</module>
"""
