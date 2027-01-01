package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.GeneralSettings
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.Notification
import com.intellij.notification.NotificationsManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.platform.ModuleAttachProcessor
import com.intellij.projectImport.ProjectAttachProcessor
import com.intellij.projectImport.ProjectOpenedCallback
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.isElixirModule
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.hold
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.mix.project.BaseModuleShape
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.found.moduleFile
import org.elixir_lang.mix.project.found.modulesXml
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.ENVIRONMENT
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.keepToolManagerSettings
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText

/** Create in a small IDE's New Project, with a project open and the leg's own `mix new`. */
class CreationTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var notices: MixNewNotices
    private lateinit var location: Path
    private val dialogs = mutableListOf<String>()
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdkFixtures.asSmallIde(testRootDisposable)
        ApplicationManager.getApplication().replaceService(ModuleShape::class.java, BaseModuleShape(), testRootDisposable)
        toolManager.install(testRootDisposable)
        disableMixDepsCheck(testRootDisposable)
        TestDialogManager.setTestDialog({ dialogs += it; Messages.OK }, testRootDisposable)
        notices = MixNewNotices(project, testRootDisposable)
        LegSdk.setUp(module, testRootDisposable)
        location = tempDir.createVirtualDir().toNioPath().resolve("my_app")
    }

    override fun tearDown() = runAll(
        { opened().forEach(PlatformTestUtil::forceCloseProjectWithoutSaving) },
        { LegSdk.tearDown(module) },
        { table.restore() },
        { super.tearDown() },
    )

    fun testCreateOpensTheProjectWithItsSdkAndNoNotice() = assertOpensOnePickedModule {}

    fun testASupervisedAppOpensWithItsSdkAndNoNotice() = assertOpensOnePickedModule { tick("--sup") }

    fun testAnUmbrellaOpensItsRootsModuleWithItsSdkAndNoNotice() {
        assertOpensOnePickedModule { tick("--umbrella") }
        assertTrue("no apps folder", location.resolve("apps").exists())
    }

    fun testAFailedMixNewOpensNothing() {
        val page = page()
        page.option("--module").text = "String"

        page.createAndWait()

        val notice = notices.said.single()
        assertTrue(notice, notice.startsWith("mix new failed "))
        assertTrue(notice, "Module name String is already taken, please choose another name" in notice)
        assertOpensNothing()
    }

    fun testACancelledMixNewOpensNothing() {
        val started = CompletableFuture<ProgressIndicator>()
        val cancelled = CountDownLatch(1)
        environment { started.complete(ProgressManager.getInstance().progressIndicator); cancelled.hold() }
        val page = pageOnMisesEnvironment()

        page.create()
        SdkFixtures.waitUntil("mix new has started") { started.isDone }
        cancelMixNew(started.get())
        cancelled.countDown()
        page.waitForEnd()

        assertEmpty(notices.said + notices.inProject)
        assertOpensNothing()
    }

    fun testAPinThatGivesNoSdkIsSaidAndRunsNoMixNew() {
        toolManager.pinsWhoseErlangIsGone()
        val page = page()
        SdkFixtures.waitUntil("mise's entry is picked") { page.row.heldPins != null }

        page.createAndWait()

        assertSaysThePinGaveNoSdk(notices)
        assertFalse("the folder was made", location.exists())
        assertOpensNothing()
    }

    fun testAUseMiseEntryMakesMiseTheProjectsToolManager() {
        keepToolManagerSettings(project, testRootDisposable)
        val host = toolManagerState(project).choice()
        environment {}
        val page = pageOnMisesEnvironment()

        page.createAndWait()

        assertEquals(listOf(true, toolManager.name, true), toolManagerState(opened().single()).choice())
        assertEquals("the open project's tool manager", host, toolManagerState(project).choice())
    }

    fun testAFolderWithAnIdeaGetsItsModuleAndPick() {
        location.resolve(".idea").createDirectories()

        page().createAndWait()

        assertEquals(mapOf("my_app" to LEG), sdks(opened().single()))
        assertNoNotice(opened().single())
    }

    fun testAFoldersModuleOfAnotherNameIsMadeElixirsAndGetsThePick() {
        location.resolve(".idea").createDirectories().resolve("modules.xml").writeText(modulesXml("other.iml"))
        location.resolve("other.iml").writeText(moduleFile(JAVA_MODULE))

        page().createAndWait()

        assertEquals(mapOf("other" to LEG), sdks(opened().single()))
        assertNoNotice(opened().single())
    }

    fun testAnUmbrellaOverAFolderWithAnIdeaAndAnAppGivesBothThePick() {
        location.resolve(".idea").createDirectories()
        location.resolve("apps/foo").createDirectories().resolve("mix.exs").writeText(mixExs("foo"))
        val page = page()
        page.tick("--umbrella")

        page.createAndWait()

        assertEquals(mapOf("my_app" to LEG, "foo" to LEG), sdks(opened().single()))
        assertNoNotice(opened().single())
    }

    fun testTheNewFolderIsTrustedAndNothingAsks() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val page = page()

        untrusted(location) {
            page.createAndWait()
            assertEquals("the trust questions asked", 0, question.asked)
            assertTrue("the folder isn't trusted", TrustedProjects.isProjectTrusted(location))
            assertEquals(mapOf("my_app" to LEG), sdks(opened().single()))
        }
    }

    fun testAnAttachedModuleGetsThePickAndTheHostKeepsItsToolManager() {
        keepToolManagerSettings(project, testRootDisposable)
        val host = toolManagerState(project).choice()
        attaching(ModuleAttachProcessor())
        environment {}
        val page = pageOnMisesEnvironment()

        page.createAndWait()

        assertEmpty(opened())
        val attached = ModuleManager.getInstance(project).modules.single { it != module }
        assertEquals(LEG, ElixirSdkLookup.resolve(attached).sdk?.name)
        assertEquals(host, toolManagerState(project).choice())
        assertEmpty(dialogs)
    }

    fun testCancelAtTheOpenQuestionOpensNothingAndKeepsTheFolder() {
        // The platform answers its own question in tests, so this says what its Cancel does: opened, with nothing attached.
        attaching(object : ProjectAttachProcessor() {
            @Suppress("UnstableApiUsage")
            override suspend fun attachToProjectAsync(
                project: Project,
                projectDir: Path,
                callback: ProjectOpenedCallback?,
                beforeOpen: (suspend (Project) -> Boolean)?,
            ): Boolean = true
        })

        page().createAndWait()

        assertEmpty(notices.said + notices.inProject)
        assertOpensNothing()
        assertTrue("the project's folder is gone", location.resolve("mix.exs").exists())
    }

    private fun page(): ShownPage = ShownPage(location, testRootDisposable)

    /** The page with mise's entry for the leg's SDK picked, and its environment box ticked. */
    private fun pageOnMisesEnvironment(): ShownPage {
        toolManager.pins(LegManifest.environment("ELIXIR_LANG_ELIXIR_PATH"), LegManifest.environment("ERLANG_SDK_HOME"))
        return page().also { page ->
            SdkFixtures.waitUntil("mise's entry is picked") { page.row.heldPins != null }
            page.panel.waitFor(ENVIRONMENT).doClick()
        }
    }

    /** mise's environment is empty, asked for with [asked] as a process starts. */
    private fun environment(asked: () -> Unit) = replaceToolManagerEnvironments(
        testRootDisposable,
        mapOf(
            toolManager.name to ToolManagerEnvironmentResolver { _, _ ->
                asked()
                ToolManagerEnvironment.Variables(emptyMap())
            },
        ),
    )

    /** "Attach" is the answer to where a project opens, and [processor] attaches it. */
    private fun attaching(processor: ProjectAttachProcessor) {
        val settings = GeneralSettings.getInstance()
        val before = settings.confirmOpenNewProject
        Disposer.register(testRootDisposable) { settings.confirmOpenNewProject = before }
        settings.confirmOpenNewProject = GeneralSettings.OPEN_PROJECT_SAME_WINDOW_ATTACH
        ExtensionTestUtil.maskExtensions(ProjectAttachProcessor.EP_NAME, listOf(processor), testRootDisposable)
    }

    private fun assertOpensOnePickedModule(answered: ShownPage.() -> Unit) {
        val page = page()
        page.answered()

        page.createAndWait()

        val opened = opened().single()
        assertTrue("${opened.basePath}", FileUtil.pathsEqual(opened.basePath, location.toString()))
        assertEquals(mapOf("my_app" to LEG), sdks(opened))
        assertNoNotice(opened)
    }

    private fun assertOpensNothing() {
        assertEmpty(opened())
        assertEquals(listOf(module), ModuleManager.getInstance(project).modules.toList())
        assertEmpty(dialogs)
    }

    /** No dialog, no notice of a module with no SDK, and nothing from `mix new`. */
    private fun assertNoNotice(opened: Project) {
        // Off the EDT, which posts them.
        onPooledThread { settleSdkNotices(opened) }
        val shown = NotificationsManager.getNotificationsManager().getNotificationsOfType(Notification::class.java, opened)
        assertEmpty(shown.filter { it.title == "Elixir SDK not valid" }.map { it.content })
        assertEmpty(notices.said + notices.inProject)
        assertEmpty(dialogs)
    }

    private fun opened(): List<Project> = ProjectManager.getInstance().openProjects.filter { it != project }

    /** Each module of [opened] by name, to its Elixir SDK's, or to why it has none. */
    private fun sdks(opened: Project): Map<String, String?> = ModuleManager.getInstance(opened).modules.associate { module ->
        val root = ModuleRootManager.getInstance(module).contentRoots.size
        module.name to if (module.isElixirModule() && root == 1) elixir(module) else "not Elixir's, with $root content roots"
    }

    private fun elixir(module: Module): String? = ElixirSdkLookup.resolve(module).sdk?.name

    private companion object {
        /** The name [LegSdk] gives the leg's Elixir SDK. */
        const val LEG = "leg"
    }
}
