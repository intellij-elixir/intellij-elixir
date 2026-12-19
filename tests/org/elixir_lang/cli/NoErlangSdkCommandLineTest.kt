package org.elixir_lang.cli

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.Elixir
import org.elixir_lang.IEx
import org.elixir_lang.Mix
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.dialyzer.service.DialyzerServiceImpl
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.read
import org.elixir_lang.mix.runner.MixTaskRunner
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.sdk.condition.NoErlangSdk
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.sdk.condition.cantRunNotices
import org.elixir_lang.sdk.condition.click
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.elixirOn
import org.elixir_lang.sdk.condition.erlang
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.trust.ProcessStart
import java.nio.file.Path

/**
 * An Elixir SDK with no working Erlang SDK fails its command line, from any thread and with no lock of the caller's, with
 * [SdkRefused] and nothing posted; a feature the user started says why.
 */
class NoErlangSdkCommandLineTest : PlatformTestCase() {
    private lateinit var elixirSdk: Sdk
    private lateinit var dialog: ScriptedSdkDialog

    override fun setUp() {
        super.setUp()
        dialog = ScriptedSdkDialog(save = null).install(testRootDisposable)
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
        elixirSdk = SdkFixtures.register(
            SdkFixtures.elixirSdk("No Erlang Elixir", SdkFixtures.elixirHome("1.18.4")),
            testRootDisposable,
        )
    }

    fun testMix() = assertRefused(unpaired) { Mix.commandLine(emptyMap(), workingDirectory(), elixirSdk, project = project) }

    fun testElixir() = assertRefused(unpaired) { Elixir.commandLine(emptyMap(), workingDirectory(), elixirSdk, project = project) }

    fun testIEx() = assertRefused(unpaired) { IEx.commandLine(emptyMap(), workingDirectory(), elixirSdk, emptyList(), project) }

    fun testAMixRunConfiguration() {
        ModuleRootModificationUtil.setModuleSdk(module, elixirSdk)
        val configuration = mixConfiguration("No Erlang")

        assertRefused(unpaired) { configuration.commandLine() }
    }

    fun testAMixRunConfigurationWithNoElixirSdkSaysWhy() {
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals(
            listOf("Can't run 'No SDK': ${module.name} has no Elixir SDK." to listOf("Choose Elixir SDK...")),
            refusalsRunning(mixConfiguration("No SDK")),
        )
    }

    fun testAMixRunConfigurationWithItsElixirSdkHomeGoneSaysWhy() {
        val (elixir, _) = paired("Home gone")
        ModuleRootModificationUtil.setModuleSdk(module, elixir)
        deleteOnDisk(elixir.homePath!!)

        assertEquals(
            listOf("Can't run 'Home gone': ${module.name}'s Elixir SDK '${elixir.name}': its home doesn't exist." to listOf("Choose Elixir SDK...", "Edit SDK...")),
            refusalsRunning(mixConfiguration("Home gone")),
        )
    }

    /** A pair the conditions pass whose `bin/erl` is missing fails only to start, which the platform's error names. */
    fun testAMixRunWhoseErlangCantStartPostsNothing() {
        val (elixir, _) = paired("Cant start")
        ModuleRootModificationUtil.setModuleSdk(module, elixir)

        assertEquals("nothing posted", emptyList<String>(), postedRunning(mixConfiguration("Cant start")))
    }

    fun testADistilleryRunWhoseReleaseIsMissingPostsNothing() {
        val release = org.elixir_lang.distillery.Configuration("Release", project, org.elixir_lang.distillery.configuration.Factory).apply {
            configurationModule.module = module
            workingDirectory = workingDirectory()
            releaseCLIPath = "$workingDirectory/_build/prod/rel/app/bin/app"
        }

        assertEquals("nothing posted", emptyList<String>(), postedRunning(release))
    }

    /** The import, which has no project, can still open the page of an Elixir SDK whose home is gone. */
    fun testTheImportsMixTasksWithTheElixirSdkHomeGoneOfferItsPage() {
        val (elixir, _) = paired("Home gone")
        deleteOnDisk(elixir.homePath!!)
        val posted = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it }

        val workingDirectory = workingDirectory()
        onPooledThread { MixTaskRunner.runImportTasks(null, workingDirectory, elixir, ProcessStart.InFolder(Path.of(workingDirectory))) }

        val report = synchronized(posted) { posted.single() }
        assertEquals("Can't run 'mix local.hex': Elixir SDK '${elixir.name}': its home doesn't exist.", StringUtil.unescapeXmlEntities(report.content))
        assertEquals(listOf("Edit SDK..."), report.actions.map { it.templateText })
        click(report, "Edit SDK...", project = null)
        assertEquals(listOf(ScriptedSdkDialog.Opened(elixir.name, made = false)), dialog.opened)
    }

    /** A report naming a module's gone home and an SDK's read alone opens the page of the SDK its line names. */
    fun testARunReportsEditSdkOpensThePageOfTheSdkItsLineNames() {
        val named = paired("A named").first
        val alone = paired("B alone").first

        val report = capturedNotifications(project) {
            SdkRefusals.report(
                project,
                "mix test",
                listOf(
                    ElixirSdkHomeGone(null, alone.name, alone.homePath, null),
                    ElixirSdkHomeGone(module.name, named.name, named.homePath, null),
                ),
            )
        }.single()

        click(report, "Edit SDK...", project)
        assertEquals(listOf(ScriptedSdkDialog.Opened(named.name, made = false)), dialog.opened)
    }

    /** A report kept after the SDK it names is renamed opens that SDK's page under its new name. */
    fun testARunReportsChooseErlangSdkFollowsTheSdksRename() {
        val report = capturedNotifications(project) { SdkRefusals.report(project, "mix test", listOf(unpaired)) }.single()

        try {
            SdkFixtures.renameInTable(elixirSdk.name, "Renamed Elixir")
            click(report, "Choose Erlang SDK...", project)

            assertEquals(listOf(ScriptedSdkDialog.Opened("Renamed Elixir", made = false)), dialog.opened)
        } finally {
            SdkFixtures.clearRenames()
        }
    }

    /** The import, which has no project, says why its first task can't run, and runs no other. */
    fun testTheImportsMixTasks() {
        val notices = cantRunNotices(ApplicationManager.getApplication().messageBus, testRootDisposable)

        val workingDirectory = workingDirectory()
        onPooledThread { MixTaskRunner.runImportTasks(null, workingDirectory, elixirSdk, ProcessStart.InFolder(Path.of(workingDirectory))) }

        assertEquals(
            listOf("Can't run 'mix local.hex': Elixir SDK 'No Erlang Elixir' has no Erlang SDK." to listOf("Choose Erlang SDK...")),
            notices(),
        )
    }

    fun testElixirWithANullHomeThrowsSdkRefused() {
        val homeless = elixirOn("No home", null, erlang("Erlang", SdkFixtures.erlangHome("27", "27.3.4")))

        assertRefused(ElixirSdkHomeGone(null, "No home", null, null)) {
            Elixir.commandLine(emptyMap(), workingDirectory(), homeless, project = project)
        }
    }

    fun testDialyzer() = assertRefused(unpaired) { DialyzerServiceImpl().commandLine(workingDirectory(), elixirSdk, project) }

    /** A release runs on its own runtime, so its debugger still leaves out the code of an Elixir SDK that can't run. */
    fun testADebuggedReleaseListsTheCodePathsOfItsElixirSdkThatCantRun() {
        val ebin = LocalFileSystem.getInstance().refreshAndFindFileByPath("${elixirSdk.homePath}/lib/elixir/ebin")!!
        SdkFixtures.commit(elixirSdk) { addRoot(ebin, OrderRootType.CLASSES) }
        ModuleRootModificationUtil.setModuleSdk(module, elixirSdk)

        assertEquals(Result.success(listOf(ebin.path)), releaseSdkPaths())
    }

    /** The debugger stops a release with no Elixir SDK with the message of the failure, which says why. */
    fun testADebuggedReleaseWithNoElixirSdkSaysWhy() {
        ModuleRootModificationUtil.setModuleSdk(module, null)

        val message = releaseSdkPaths().exceptionOrNull()?.message.orEmpty()

        assertTrue("\"$message\" says why", message.endsWith("${module.name} has no Elixir SDK."))
    }

    /** The refusal of [elixirSdk], which has no Erlang SDK. */
    private val unpaired: SdkRefusal get() = NoErlangSdk(elixirSdk.name, NoErlangSdk.Reason.Unpaired)

    /** [build] fails with [SdkRefused] for [expected], and posts nothing, to the project or with none. */
    private fun assertRefused(expected: SdkRefusal, build: () -> Any) {
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }
        val appTitles = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it.title }

        val failure = onPooledThread { runCatching(build).exceptionOrNull() }

        assertEquals(expected, (failure as? SdkRefused)?.refusal)
        assertEquals("nothing posted", emptyList<String>(), synchronized(titles) { titles.toList() } + synchronized(appTitles) { appTitles.toList() })
    }

    /** The code paths a Distillery release of [module] gives its debugger, or why it can't. */
    private fun releaseSdkPaths(): Result<List<String>> {
        val release = org.elixir_lang.distillery.Configuration("Release", project, org.elixir_lang.distillery.configuration.Factory).apply {
            configurationModule.module = module
        }

        return onPooledThread { runCatching { read(release::sdkPaths) } }
    }

    private fun mixConfiguration(name: String) =
        org.elixir_lang.mix.Configuration(name, project, org.elixir_lang.mix.configuration.Factory).apply {
            configurationModule.module = module
            workingDirectory = workingDirectory()
        }

    /** Runs [configuration], which [SdkRefused] stops, and returns the "Can't run" notices posted on the project bus, with their links. */
    private fun refusalsRunning(configuration: org.elixir_lang.mix.Configuration): List<Pair<String, List<String>>> {
        val refusals = cantRunNotices(project.messageBus, testRootDisposable)
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(project, executor, configuration).build()

        assertThrows(SdkRefused::class.java) { configuration.getState(executor, environment).execute(executor, environment.runner) }

        return refusals()
    }

    /** Runs [configuration], whose program doesn't start, and returns the titles posted on the project bus. */
    private fun postedRunning(configuration: RunConfiguration): List<String> {
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(project, executor, configuration).build()

        return capturedNotifications(project) {
            assertThrows(ExecutionException::class.java) { configuration.getState(executor, environment)!!.execute(executor, environment.runner) }
        }.map { it.title }
    }

    private fun workingDirectory(): String = FileUtil.createTempDirectory("no-erlang", null, true).path
}
