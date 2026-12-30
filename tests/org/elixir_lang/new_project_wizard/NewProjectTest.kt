package org.elixir_lang.new_project_wizard

import com.intellij.ide.projectWizard.NewProjectWizardTestCase
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.NewProjectWizardBaseStep
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.ide.wizard.RootNewProjectWizardStep
import com.intellij.ide.wizard.language.LanguageGeneratorNewProjectWizard
import com.intellij.notification.Notification
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ThrowableRunnable
import org.elixir_lang.NewProjectWizard
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.logs.UnexpectedLogs
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.sdk.SdkDetectionContext
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.listed
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.tool_manager.textOf
import java.nio.file.Files

/** File > New > Project with the Elixir generator, through the platform's own wizard and commit. */
class NewProjectTest : NewProjectWizardTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private val dialogs = mutableListOf<String>()
    private lateinit var notices: List<Notification>
    private lateinit var steps: List<Step>
    private val setUpProjects = mutableListOf<Project>()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        // The rows ask the tool managers about the location, and a real mise there answers from this machine's config.
        FakeToolManager().install(testRootDisposable)
        disableMixDepsCheck(testRootDisposable)
        TestDialogManager.setTestDialog({ dialogs += it; Messages.OK }, testRootDisposable)
        notices = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it }
        steps = recordedSteps()
    }

    override fun tearDown() = runAll(
        { SdkDetectionContext.clear() },
        { disposeUnopenedProjects() },
        { LegSdk.tearDown(module) },
        { table.restore() },
        { super.tearDown() },
    )

    @Throws(Throwable::class)
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        UnexpectedLogs.failOnUnexpectedLogs { super.runBare(testRunnable) }
    }

    /**
     * The platform's own also waits for every task the wizard's commit started. Before 2026.3 one cancelled while it was
     * still queued never counts as done (IJPL-244889), and the file watcher cancels its queued one at each change of roots.
     */
    override fun waitForConfiguration(project: Project) {
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    fun testAFailedMixNewOpensNoProject() {
        val failure = runCatching { create { mixNewModule = "String" } }.exceptionOrNull()

        assertEndsQuietly(failure)
        assertEquals(listOf("mix new failed"), mixNotices().map { it.title })
        assertTrue(mixNotices().single().content, "Module name String is already taken, please choose another name" in mixNotices().single().content)
        assertEmpty(dialogs)
        assertNoProjectOpened()
    }

    fun testACancelledMixNewOpensNoProject() {
        val ended = cancelsMix("mix new", testRootDisposable)

        val failure = runCatching { create {} }.exceptionOrNull()

        assertEndsQuietly(failure)
        ended()
        assertEmpty(mixNotices())
        assertEmpty(dialogs)
        assertNoProjectOpened()
    }

    fun testARefusedSdkOpensNoProject() {
        val unpaired = SdkFixtures.register(SdkFixtures.elixirSdk("New project Elixir", fakeHome("elixir/new-project")), testRootDisposable)
        val projectNotices = notifiedOn(project.messageBus, testRootDisposable) { it.content }
        val context = WizardContext(null, Disposer.newDisposable(testRootDisposable))
        val base = NewProjectWizardBaseStep(RootNewProjectWizardStep(context))
        val step = Step(base)
        val panel = panel {
            base.setupUI(this)
            step.setupUI(this)
        }
        base.path = FileUtil.createTempDirectory("newProject", null).path
        base.name = "extra"
        val row = step.rows.sdkRows.projectRow!!
        SdkFixtures.waitUntil("the row lists the SDK") { unpaired.name in row.listed }
        row.pick(unpaired.name)
        panel.apply()

        val failure = runCatching { step.setupProject(project) }.exceptionOrNull()

        assertInstanceOf(failure, ProcessCanceledException::class.java)
        assertEquals(
            listOf("Can't run 'mix new': Elixir SDK 'New project Elixir' has no Erlang SDK."),
            mixNotices().map(::textOf),
        )
        assertEmpty(projectNotices.filter { "mix new" in it })
        assertEmpty(dialogs)
    }

    fun testAnUmbrellaGetsItsRootsModuleOnly() {
        val made = create { mixNewUmbrella = true }

        val root = ModuleManager.getInstance(made).modules.single().let { ModuleRootManager.getInstance(it).contentRoots.single() }
        assertTrue("no apps folder", Files.isDirectory(root.toNioPath().resolve("apps")))
        assertFalse("a stray src folder", Files.exists(root.toNioPath().resolve("src")))
    }

    /** Creates a project on the leg's SDKs, with this plugin's step [answered]. */
    private fun create(answered: Step.() -> Unit): Project {
        LegSdk.setUp(module, testRootDisposable)

        return createProjectFromTemplate("Elixir") { steps.last().answered() }
    }

    /** This plugin's step of each wizard page made. */
    private fun recordedSteps(): List<Step> {
        val made = mutableListOf<Step>()
        val generator = NewProjectWizard()
        ExtensionTestUtil.maskExtensions(
            LanguageGeneratorNewProjectWizard.EP_NAME,
            listOf(object : LanguageGeneratorNewProjectWizard by generator {
                override fun createStep(parent: NewProjectWizardStep): NewProjectWizardStep {
                    val step = generator.createStep(parent).also { made += it as Step }
                    return object : NewProjectWizardStep by step {
                        override fun setupProject(project: Project) {
                            setUpProjects += project
                            step.setupProject(project)
                        }
                    }
                }
            }),
            testRootDisposable,
        )
        return made
    }

    /** The platform leaves the project it made when a step ends its commit with an exception. */
    private fun disposeUnopenedProjects() =
        setUpProjects.filterNot { it.isOpen }.forEach(PlatformTestUtil::forceCloseProjectWithoutSaving)

    private fun mixNotices(): List<Notification> = notices.filter { "mix new" in it.title || "mix new" in it.content }

    /** The wizard fixture wraps what its commit throws; the platform's own caller ends quietly on a cancellation. */
    private fun assertEndsQuietly(failure: Throwable?) {
        assertTrue("$failure", generateSequence(failure) { it.cause }.any { it is ProcessCanceledException })
    }

    private fun assertNoProjectOpened() = assertEquals(listOf(project), ProjectManager.getInstance().openProjects.toList())
}
