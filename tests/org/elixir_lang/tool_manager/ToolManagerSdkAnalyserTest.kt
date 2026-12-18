package org.elixir_lang.tool_manager

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.choice.FakeToolManager
import java.io.File

class ToolManagerSdkAnalyserTest : HeavyTestCase() {
    private val mise = FakeToolManager()

    fun testARowShowsAVersionReadAfterItsAnalysis() {
        mise.install(testRootDisposable)
        mise.answer = { mise.success(ToolEntry("1.19.0", SdkFixtures.fakeHome("mise/elixir"), true), null) }
        val home = SdkFixtures.elixirHome("1.18.4")
        val module = elixirModule("app")
        PsiTestUtil.addContentRoot(module, tempDir.createVirtualDir())
        ModuleRootModificationUtil.setModuleSdk(module, SdkFixtures.register(SdkFixtures.elixirSdk("Analysed", home), testRootDisposable))
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        val analyser = ToolManagerSdkAnalyser.getInstance(project)
        ToolManagerSdkCheckerService.getInstance(project)
        SdkFixtures.waitUntil("the analysis shows the home's version") { configured(analyser) == listOf("1.18.4") }

        // Upgraded in place, and read again.
        SdkFixtures.writeElixirApp(File(home), "1.18.5")
        runSuspendOnPooledThread(60_000) { SdkVersionsFiller.fill(home) }

        SdkFixtures.waitUntil("the row shows the version read") { configured(analyser) == listOf("1.18.5") }
    }

    private fun configured(analyser: ToolManagerSdkAnalyser): List<String?>? =
        analyser.latestAnalysisResult?.sdkVersionTables?.get("app")?.rows?.filter { it.label == "Elixir" }?.map { it.configuredVersion }
}
