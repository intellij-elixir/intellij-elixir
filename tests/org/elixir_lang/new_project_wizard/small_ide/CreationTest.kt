package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.GeneralSettings
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.Notification
import com.intellij.notification.NotificationsManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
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
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ModuleAttachListener
import com.intellij.projectImport.ProjectAttachProcessor
import com.intellij.projectImport.ProjectOpenedCallback
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.isElixirModule
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironment
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.hold
import org.elixir_lang.junit.logs.expectErrors
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.BaseModuleShape
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project._import.mixUmbrella
import org.elixir_lang.mix.project.found.CreatedMixProjects
import org.elixir_lang.mix.project.found.OpenScan
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.found.assertIsAnElixirModuleWithItsMixFoldersMarked
import org.elixir_lang.mix.project.found.moduleFile
import org.elixir_lang.mix.project.found.modulesXml
import org.elixir_lang.mix.project.found.settle
import org.elixir_lang.mix.project.found.startMakingModules
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.new_project_wizard.whenFilesAreRead
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.ENVIRONMENT
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.choice
import org.elixir_lang.sdk.choice.keepToolManagerSettings
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.toolManagerState
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.sdk.choice.working
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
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

    fun testAnSdkGoneSinceThePageCheckedItIsSaidInTheApplicationAndMakesNoFolder() {
        val gone = working("Create gone")
        deleteOnDisk(gone.homePath!!)
        val planned = PlannedSdks(projectSdk = null, picks = emptyMap(), sdk = gone, optIns = null)
        var ended = false

        Creation(location, NewProjectAnswer(planned, refusal = null, listOf("new", "."))).start { ended = true }
        SdkFixtures.waitUntil("Create has ended") { ended }

        assertEmpty(notices.inProject)
        val notice = notices.said.single()
        assertTrue(notice, notice.startsWith("Can't run 'mix new': Elixir SDK 'Create gone': its home doesn't exist."))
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

    fun testTheNewFolderIsTrustedAndNothingAsks() = assertTrustsTheNewFolder(page())

    fun testTheNewFolderOfARelativeLocationIsTrustedAndNothingAsks() =
        assertTrustsTheNewFolder(page().apply { step.setLocation(Path.of("").toAbsolutePath().relativize(location).toString()) })

    fun testAnAttachedModuleGetsThePickAndTheHostKeepsItsToolManager() {
        keepToolManagerSettings(project, testRootDisposable)
        val host = toolManagerState(project).choice()
        attaching(PyCharmsAttach())
        environment {}
        val page = pageOnMisesEnvironment()

        page.createAndWait()

        assertEmpty(opened())
        val attached = ModuleManager.getInstance(project).modules.single { it != module }
        assertEquals(LEG, elixir(attached))
        assertMixFoldersMarked(attached)
        assertEquals(host, toolManagerState(project).choice())
        assertEmpty(dialogs)
    }

    fun testAModuleAttachedWithNoEventGetsThePick() {
        val earlier = SdkFixtures.register(SdkFixtures.elixirSdk("earlier", tempDir.createVirtualDir().path), testRootDisposable)
        // As PyCharm 2026.3 attaches a folder whose earlier project it still has in its cache.
        attaching(object : ProjectAttachProcessor() {
            @Suppress("UnstableApiUsage")
            override suspend fun attachToProjectAsync(
                project: Project,
                projectDir: Path,
                callback: ProjectOpenedCallback?,
                beforeOpen: (suspend (Project) -> Boolean)?,
            ): Boolean {
                withContext(Dispatchers.EDT) {
                    val attached = moduleAt("my_app", writtenFolder(projectDir.toFile()))
                    WriteAction.run<Throwable> { ElixirSdkAssignment.assign(attached, earlier) }
                }
                return true
            }
        })

        page().createAndWait()

        assertEmpty(opened())
        assertEquals(mapOf("my_app" to LEG), attachedSdks())
    }

    fun testAnAttachedFoldersOwnModuleIsMadeElixirsWithItsFoldersMarked() {
        attaching(PyCharmsAttach())
        location.resolve(".idea").createDirectories().resolve("modules.xml").writeText(modulesXml("other.iml"))
        location.resolve("other.iml").writeText(moduleFile(JAVA_MODULE))

        page().createAndWait()

        assertEmpty(opened())
        val attached = ModuleManager.getInstance(project).modules.single { it != module }
        assertEquals("other" to LEG, attached.name to elixir(attached))
        assertMixFoldersMarked(attached)
    }

    fun testAProjectInTheHostsOwnFolderGetsThePickWhenAttached() = assertAttachesOnePickedModuleInTheHostsFolder {}

    fun testAProjectInTheHostsOwnFolderWhoseAppHasAnotherNameGetsThePickWhenAttached() =
        assertAttachesOnePickedModuleInTheHostsFolder { option("--app").text = "foo" }

    fun testAProjectAttachedAsTheHostsScanAtOpenEndsGetsThePick() = assertAttachesAsTheHostsScanAtOpenEnds()

    fun testAProjectAtALocationWithDotsAttachedAsTheHostsScanAtOpenEndsGetsThePick() {
        location = location.parent.resolve("../${location.parent.fileName}/my_app")
        assertAttachesAsTheHostsScanAtOpenEnds()
    }

    fun testAProjectOpenedInANewWindowAsTheHostsScanAtOpenEndsGetsAModuleInBoth() {
        var made: Set<String>? = null
        endTheScanAtOpenAsTheProjectOpens(attached = false) { made = attachedSdks().keys }

        page().createInTheHostsContent()

        assertEquals("made by the scan", emptySet<String>(), made)
        assertEquals(mapOf("my_app" to LEG), sdks(opened().single()))
        settle(project)
        assertEquals(setOf("my_app"), attachedSdks().keys)
    }

    fun testAProjectInTheHostsOwnFolderOpenedInANewWindowGetsAModuleInBoth() {
        hostHoldsTheLocation()

        page().createInTheHostsContent()

        assertEquals(mapOf("my_app" to LEG), sdks(opened().single()))
        settle(project)
        assertEquals(setOf("my_app"), attachedSdks().keys)
    }

    fun testAnotherNewProjectGetsItsModuleOnceTheNewOneIsAttached() {
        attaching(PyCharmsAttach())

        createAsAnotherIsWritten { createInTheHostsContent() }

        assertEquals(setOf("my_app", "other"), attachedSdks().keys)
        assertEquals(LEG, attachedSdks()["my_app"])
    }

    fun testAnotherNewProjectGetsItsModuleOnceMixNewFails() {
        createAsAnotherIsWritten {
            option("--module").text = "String"
            createAndWait()
        }

        assertEmpty(notices.inProject)
        val notice = notices.said.single()
        assertTrue(notice, notice.startsWith("mix new failed "))
        assertEquals(setOf("other"), attachedSdks().keys)
    }

    fun testAMixNewThatFailsHalfwayInTheHostsOwnFolderGetsNoModule() {
        hostHoldsTheLocation()
        // Where `mix new` makes a folder once it has written `mix.exs` and `lib`.
        location.createDirectories().resolve("test").writeText("")

        page().createAndWait()

        assertTrue("${notices.said}", notices.said.single().startsWith("mix new failed "))
        assertLeavesAMixProjectWithNoModule()
    }

    fun testACancelAsTheNewFilesAreReadInTheHostsOwnFolderGetsNoModule() {
        hostHoldsTheLocation()
        val started = CompletableFuture<ProgressIndicator>()
        environment { started.complete(ProgressManager.getInstance().progressIndicator) }
        whenFilesAreRead(location, testRootDisposable) { cancelMixNew(started.get()) }

        pageOnMisesEnvironment().createAndWait()

        assertTrue("nothing was cancelled", started.get().isCanceled)
        assertEmpty(notices.said + notices.inProject)
        assertLeavesAMixProjectWithNoModule()
    }

    fun testAnAttachedUmbrellasAppGetsItsModuleWithTheUmbrellasSdk() {
        attachUmbrellaOverFoo()

        assertEquals(mapOf("my_app" to LEG, "foo" to LEG), attachedSdks())
    }

    fun testAnAttachedUmbrellaWithAModuleOfItsOwnGivesItsAppThePick() {
        location.resolve(".idea").createDirectories().resolve("modules.xml").writeText(modulesXml("other.iml"))
        location.resolve("other.iml").writeText(moduleFile(JAVA_MODULE))
        // Long enough for an open project that isn't held back to make its modules first.
        project.messageBus.connect(testRootDisposable).subscribe(ModuleAttachListener.TOPIC, object : ModuleAttachListener {
            override fun afterAttach(module: Module, primaryModule: Module?, imlFile: Path, tasks: MutableList<suspend () -> Unit>) =
                settle(project)
        })

        attachUmbrellaOverFoo()

        assertEquals(mapOf("other" to LEG, "foo" to LEG), attachedSdks())
    }

    fun testAnAttachedUmbrellasAppWhoseModuleTheUserRemovedGetsNoneAgain() {
        project.service<SeenMixProjects>().seed(listOf(fooInApps()))

        attachUmbrellaOverFoo()

        assertEquals(mapOf("my_app" to LEG), attachedSdks())
    }

    fun testAnAppAttachedInAnUmbrellasAppsFolderGetsTheUmbrellasSdk() {
        val hubs = SdkFixtures.register(SdkFixtures.elixirSdk("hub's", tempDir.createVirtualDir().path), testRootDisposable)

        attachInHub { hub -> ElixirSdkAssignment.assign(hub, hubs) }

        assertEquals(mapOf("hub" to "hub's", "my_app" to "hub's"), attachedSdks())
    }

    fun testAnAppAttachedInAnUmbrellaWithNoSdkHasNoneEither() {
        attachInHub { hub -> ElixirSdkAssignment.copyRoot(hub, ElixirSdkAssignment.Entry.None) }

        assertEquals(mapOf("hub" to null, "my_app" to null), attachedSdks())
    }

    fun testAnAppAttachedInAnUmbrellaWhoseModuleIsNotElixirsGetsThePick() {
        attachInHub {}

        assertEquals(mapOf("hub" to "not Elixir's, with 1 content roots", "my_app" to LEG), attachedSdks())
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

    /** The new project's folder is in the open project's content, and the open project makes modules. */
    private fun hostHoldsTheLocation() {
        PsiTestUtil.addContentRoot(module, writtenFolder(location.parent.toFile()))
        startMakingModules(project, testRootDisposable)
    }

    private fun assertAttachesAsTheHostsScanAtOpenEnds() {
        endTheScanAtOpenAsTheProjectOpens(attached = true)

        page().createInTheHostsContent()

        assertEmpty(dialogs)
        assertEmpty(opened())
        settle(project)
        assertEquals(mapOf("my_app" to LEG), attachedSdks())
    }

    /**
     * The open project's scan at open, which Create overtook, ends and runs [ended] as the platform asks whether the new
     * project, in the open one's content, can be attached. It is if [attached], and opens in a new window otherwise.
     */
    private fun endTheScanAtOpenAsTheProjectOpens(attached: Boolean, ended: () -> Unit = {}) {
        PsiTestUtil.addContentRoot(module, writtenFolder(location.parent.toFile()))
        project.service<SeenMixProjects>().seed(emptyList())
        val scope = CoroutineScope(SupervisorJob())
        Disposer.register(testRootDisposable) { scope.cancel() }
        project.replaceService(CreatedMixProjects::class.java, CreatedMixProjects(project, scope), testRootDisposable)
        val asked = AtomicBoolean()
        val processor = object : ProjectAttachProcessor() {
            override fun isEnabled(project: Project?, projectDir: Path?, newProject: Project?): Boolean {
                if (projectDir == location.normalize() && asked.compareAndSet(false, true)) {
                    runBlocking { OpenScan().execute(this@CreationTest.project) }
                    ended()
                }
                return attached
            }

            @Suppress("UnstableApiUsage")
            override suspend fun attachToProjectAsync(
                project: Project,
                projectDir: Path,
                callback: ProjectOpenedCallback?,
                beforeOpen: (suspend (Project) -> Boolean)?,
            ): Boolean = PyCharmsAttach().attachToProjectAsync(project, projectDir, callback, beforeOpen)
        }
        if (attached) attaching(processor) else ExtensionTestUtil.maskExtensions(ProjectAttachProcessor.EP_NAME, listOf(processor), testRootDisposable)
    }

    /** [ShownPage.createAndWait]; the new project reads its `mix.exs` while only the open one has it, which the platform logs in tests. */
    private fun ShownPage.createInTheHostsContent() {
        expectErrors("#com.intellij.psi.impl.PsiDocumentManagerImpl", Regex("^Trying to get PSI for a file that is not included in the project model")) {
            createAndWait()
        }
    }

    private fun assertAttachesOnePickedModuleInTheHostsFolder(answered: ShownPage.() -> Unit) {
        hostHoldsTheLocation()
        attaching(object : ProjectAttachProcessor() {
            @Suppress("UnstableApiUsage")
            override suspend fun attachToProjectAsync(
                project: Project,
                projectDir: Path,
                callback: ProjectOpenedCallback?,
                beforeOpen: (suspend (Project) -> Boolean)?,
            ): Boolean {
                // Long enough for an open project that isn't held back to make its modules first.
                settle(project)
                return PyCharmsAttach().attachToProjectAsync(project, projectDir, callback, beforeOpen)
            }
        })
        val page = page()
        page.answered()

        page.createInTheHostsContent()

        assertEmpty(dialogs)
        assertEmpty(opened())
        settle(project)
        assertEquals(mapOf("my_app" to LEG), attachedSdks())
    }

    /**
     * Has [createProject] run Create in the open project's content, where another Mix project, `other`, is written as
     * `mix new` starts, and waits until the open project has made its modules, none of them before Create ended.
     */
    private fun createAsAnotherIsWritten(createProject: ShownPage.() -> Unit) {
        hostHoldsTheLocation()
        var madeMeanwhile: Set<String>? = null
        environment {
            val parent = location.parent
            for ((file, text) in mixProject("other")) parent.resolve(file).createParentDirectories().writeText(text)
            writtenFolder(parent.resolve("other").toFile())
            settle(project)
            madeMeanwhile = attachedSdks().keys
        }

        pageOnMisesEnvironment().createProject()

        assertEquals("made before Create ended", emptySet<String>(), madeMeanwhile)
        settle(project)
    }

    private fun assertLeavesAMixProjectWithNoModule() {
        settle(project)
        assertTrue("no mix.exs was left", location.resolve("mix.exs").exists())
        assertOpensNothing()
    }

    /** Attaches a new umbrella whose apps folder has `foo` already, and waits until the host's new Mix projects have their modules. */
    private fun attachUmbrellaOverFoo() {
        startMakingModules(project, testRootDisposable)
        attaching(PyCharmsAttach())
        fooInApps()
        val page = page()
        page.tick("--umbrella")

        page.createAndWait()

        assertEmpty(opened())
        settle(project)
    }

    /** Attaches a new project in the apps folder of `hub`, an umbrella the open project has a module of, with the facet and SDK [given] gives it. */
    private fun attachInHub(given: (Module) -> Unit) {
        val folder = mixUmbrella(tempDir.createVirtualDir(), "hub")
        val hub = moduleAt("hub", folder, JAVA_MODULE)
        WriteAction.run<Throwable> { given(hub) }
        location = VfsTestUtil.createDir(folder, "apps").toNioPath().resolve("my_app")
        attaching(PyCharmsAttach())

        page().createInTheHostsContent()

        assertEmpty(opened())
    }

    private fun fooInApps(): VirtualFile {
        val foo = location.resolve("apps/foo").createDirectories()
        foo.resolve("mix.exs").writeText(mixExs("foo"))
        return writtenFolder(foo.toFile())
    }

    private fun attachedSdks(): Map<String, String?> = sdks(project) - module.name

    private fun assertTrustsTheNewFolder(page: ShownPage) {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        untrusted(location) {
            page.createAndWait()
            assertEquals("the trust questions asked", 0, question.asked)
            assertTrue("the folder isn't trusted", TrustedProjects.isProjectTrusted(location))
            assertEquals(mapOf("my_app" to LEG), sdks(opened().single()))
        }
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

    private fun assertMixFoldersMarked(module: Module) {
        assertIsAnElixirModuleWithItsMixFoldersMarked(module)
        val roots = ModuleRootManager.getInstance(module)
        assertTrue("${roots.excludeRootUrls.toList()}", roots.excludeRootUrls.any { it.endsWith("/deps") })
    }

    private fun elixir(module: Module): String? = ElixirSdkLookup.resolve(module).sdk?.name

    private companion object {
        /** The name [LegSdk] gives the leg's Elixir SDK. */
        const val LEG = "leg"
    }
}

/** Attaches as the running platform's PyCharm does, with the first of its processors that takes the folder. */
private class PyCharmsAttach : ProjectAttachProcessor() {
    @Suppress("UnstableApiUsage")
    override suspend fun attachToProjectAsync(
        project: Project,
        projectDir: Path,
        callback: ProjectOpenedCallback?,
        beforeOpen: (suspend (Project) -> Boolean)?,
    ): Boolean = PROCESSORS.mapNotNull(::processor).first { it.isEnabled(project, projectDir, null) }
        .attachToProjectAsync(project, projectDir, callback, beforeOpen)

    private fun processor(name: String): ProjectAttachProcessor? = try {
        Class.forName("com.intellij.platform.$name").getConstructor().newInstance() as ProjectAttachProcessor
    } catch (_: ClassNotFoundException) {
        null
    }

    private companion object {
        /** In the order of `pycharm-core.xml`; 2026.1 has only the second. */
        val PROCESSORS = listOf("WorkspaceModelCacheAttachProcessor", "ModuleAttachProcessor", "ImportNewProjectAttachProcessor")
    }
}
