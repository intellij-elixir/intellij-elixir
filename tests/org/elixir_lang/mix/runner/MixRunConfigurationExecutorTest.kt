package org.elixir_lang.mix.runner

import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.createInstallMixDependenciesRunConfiguration
import org.elixir_lang.mix.createMixDepsStatusRunConfiguration
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.condition.cantRunNotices
import java.io.File

/** The deps actions' run, for a Mix project whose module has no Elixir SDK. */
class MixRunConfigurationExecutorTest : HeavyTestCase() {
    fun testInstallDependenciesRunsAndSaysWhyItCantRun() =
        assertRunsAndSaysWhy("Install deps and compile", ::createInstallMixDependenciesRunConfiguration)

    fun testMixDepsRunsAndSaysWhyItCantRun() = assertRunsAndSaysWhy("Mix deps", ::createMixDepsStatusRunConfiguration)

    private fun assertRunsAndSaysWhy(name: String, createSettings: (Project, VirtualFile) -> RunnerAndConfigurationSettings?) {
        val hub = elixirModule("hub")
        val root = createTempDir("hub").let { folder ->
            File(folder, "mix.exs").writeText("defmodule Hub.MixProject do\nend\n")
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(folder)!!.also { PsiTestUtil.addContentRoot(hub, it) }
        }
        val refusals = cantRunNotices(project.messageBus, testRootDisposable)
        val calls = mutableListOf<String>()

        runSuspendOnPooledThread {
            runMixRunConfiguration(
                project = project,
                fileHint = root,
                createSettings = createSettings,
                listenerDisposableName = "test",
                onNoRoot = { calls += "no root" },
                onNoModule = { _, _ -> calls += "no module" },
                onProcessTerminated = { _, _ -> calls += "terminated" },
                onException = { _, message -> calls += "exception $message" },
            )
        }
        val expected = listOf("Can't run '$name': hub has no Elixir SDK." to listOf("Choose Elixir SDK..."))
        PlatformTestUtil.waitWithEventsDispatching({ "calls $calls, refusals ${refusals()}" }, { refusals() == expected }, HANG_LIMIT.inWholeSeconds.toInt())

        assertEquals(emptyList<String>(), calls)
    }
}
