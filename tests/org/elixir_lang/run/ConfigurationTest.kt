package org.elixir_lang.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.xdebugger.XDebugSession
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.debugger.Process
import org.elixir_lang.junit.logs.expectErrors
import org.elixir_lang.mix.Configuration
import org.elixir_lang.mix.configuration.Factory
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.sdk.condition.cantRunNotices
import org.elixir_lang.sdk.condition.paired
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.mockito.Mockito
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** The start of a run configuration with no module, whose working directory, new to the VFS, finds its module. */
class ConfigurationTest : PlatformTestCase() {
    private val refreshes = CopyOnWriteArrayList<Refresh>()

    override fun setUp() {
        super.setUp()
        val contentRoot = ModuleRootManager.getInstance(module).contentRoots.single()
        ApplicationManager.getApplication()
            .registerOrReplaceServiceInstance(WslCompatService::class.java, UnloadedDirectory(contentRoot), testRootDisposable)
    }

    fun testTheDebuggerRefreshesOutsideAReadAction() {
        ModuleRootModificationUtil.setModuleSdk(module, null)
        val configuration = configuration("Debugged")
        val stopped = CountDownLatch(1)
        val session = Mockito.mock(XDebugSession::class.java)
        Mockito.`when`(session.project).thenReturn(project)
        Mockito.`when`(session.runProfile).thenReturn(configuration)
        Mockito.`when`(session.stop()).then { stopped.countDown() }

        // With no Elixir SDK the first initializer fails once it has the module, so no node starts.
        val errors = expectErrors(Process::class.java, Regex("^Debugger initializer failed")) {
            Process(session, environment(configuration)).sessionInitialized()
            SdkFixtures.waitUntil("the session is stopped") { stopped.count == 0L }
        }

        assertEquals(1, errors.size)
        Mockito.verify(session).reportError(Mockito.endsWith("${module.name} has no Elixir SDK."))
        assertEquals(listOf(Refresh(onEdt = false, underReadLock = false)), refreshes)
    }

    fun testARunRefreshesOffTheEdt() {
        ModuleRootModificationUtil.setModuleSdk(module, paired("Cant start").first)

        assertThrows(ExecutionException::class.java) { run(configuration("Run")) }

        assertEquals(listOf(Refresh(onEdt = false, underReadLock = false)), refreshes)
    }

    fun testAFailedStartReportsWithNoRefresh() {
        ModuleRootModificationUtil.setModuleSdk(module, null)
        val notices = cantRunNotices(project.messageBus, testRootDisposable)

        assertThrows(SdkRefused::class.java) { run(configuration("Refused")) }

        assertEquals(
            listOf("Can't run 'Refused': ${module.name} has no Elixir SDK." to listOf("Choose Elixir SDK...")),
            notices(),
        )
        assertEquals(listOf(Refresh(onEdt = false, underReadLock = false)), refreshes)
    }

    private fun run(configuration: Configuration) {
        val environment = environment(configuration)
        configuration.getState(environment.executor, environment).execute(environment.executor, environment.runner)
    }

    private fun environment(configuration: Configuration): ExecutionEnvironment =
        ExecutionEnvironmentBuilder.create(project, DefaultRunExecutor.getRunExecutorInstance(), configuration).build()

    private fun configuration(name: String) = Configuration(name, project, Factory).apply {
        workingDirectory = FileUtil.createTempDirectory("configuration", null, true).path
    }

    private data class Refresh(val onEdt: Boolean, val underReadLock: Boolean)

    /** Finds [directory] at every path, once a refresh, which it records, has loaded it. */
    private inner class UnloadedDirectory(private val directory: VirtualFile) :
        WslCompatService by MockWslCompatService() {
        @Volatile
        private var loaded = false

        override fun findFileByPath(path: String, refresh: Boolean): VirtualFile? {
            if (refresh) {
                val application = ApplicationManager.getApplication()
                refreshes += Refresh(application.isDispatchThread, application.holdsReadLock())
                loaded = true
            }

            return directory.takeIf { loaded }
        }
    }
}
