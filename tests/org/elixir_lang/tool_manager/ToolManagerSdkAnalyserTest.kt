package org.elixir_lang.tool_manager

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.analysed
import org.elixir_lang.trust.untrusted
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    fun testAnUndecidedAnalysisListsEveryManagersPinsAndFillsNothingElse() {
        val (first, second) = twoManagers()
        appOnAnotherElixir()
        val pins = listOf(first, second).map { it.success(ToolEntry("1.19.0", SdkFixtures.fakeHome("${it.name}/elixir"), true), null) }
        first.answer = { pins[0] }
        second.answer = { pins[1] }

        assertEquals(onlyPins(ToolManagerUse.Undecided, pins), analysed(project).copy(folders = emptyMap()))
    }

    fun testAFirstManagersRefusalKeepsTheSecondsPins() {
        val (first, second) = twoManagers()
        appOnAnotherElixir()
        val refusal = ToolManagerResult.Error(first.name, "is not trusted.")
        val pins = second.success(ToolEntry("1.19.0", SdkFixtures.fakeHome("second/elixir"), true), null)
        first.answer = { refusal }
        second.answer = { pins }

        assertEquals(onlyPins(ToolManagerUse.Undecided, listOf(refusal, pins)), analysed(project).copy(folders = emptyMap()))
    }

    fun testChoosingNoToolManagerPublishesAnEmptyAnalysis() {
        val (first, second) = twoManagers()
        appOnAnotherElixir()
        ToolManagerSettings.adopt(project, ToolManagerOptIns(first.name, environment = false, enabled = false))

        assertEquals(onlyPins(ToolManagerUse.None, emptyList()), analysed(project).copy(folders = emptyMap()))
        assertEquals(emptyList<Path>(), first.asked + second.asked)
    }

    fun testAnUntrustedProjectPublishesAnEmptyAnalysis() {
        val (first, second) = twoManagers()
        appOnAnotherElixir()

        untrusted(project) { assertEquals(onlyPins(ToolManagerUse.Untrusted, emptyList()), analysed(project).copy(folders = emptyMap())) }
        assertEquals(emptyList<Path>(), first.asked + second.asked)
    }

    fun testAnAnalysisBeforeTheNextScanKeepsTheLastScansUse() {
        val (first) = twoManagers()
        appOnAnotherElixir()
        assertEquals(ToolManagerUse.Undecided, analysed(project).use)
        val uses = CopyOnWriteArrayList<ToolManagerUse>()
        project.messageBus.connect(testRootDisposable)
            .subscribe(ToolManagerSdkAnalyser.ANALYSIS_TOPIC, ToolManagerAnalysisListener { uses += it.use })
        val release = CountDownLatch(1)
        first.answer = { null.also { release.await(10, TimeUnit.SECONDS) } }

        ToolManagerSettings.adopt(project, ToolManagerOptIns(first.name, environment = false))
        SdkFixtures.register(SdkFixtures.elixirSdk("Analysed again", SdkFixtures.elixirHome("1.18.4")), testRootDisposable)
        SdkFixtures.waitUntil("an analysis before the scan ends") { uses.isNotEmpty() }
        assertEquals(setOf(ToolManagerUse.Undecided), uses.toSet())
        release.countDown()

        SdkFixtures.waitUntil("the next scan's use") { uses.last() == ToolManagerUse.Chosen(first) }
    }

    private fun twoManagers(): List<FakeToolManager> =
        listOf(FakeToolManager("first"), FakeToolManager("second")).also { FakeToolManager.install(testRootDisposable, *it.toTypedArray()) }

    /** The module "app", with a folder, on an Elixir SDK no tool manager pins. */
    private fun appOnAnotherElixir() {
        val module = elixirModule("app")
        PsiTestUtil.addContentRoot(module, tempDir.createVirtualDir())
        val sdk = SdkFixtures.elixirSdk("Analysed", SdkFixtures.elixirHome("1.18.4"))
        ModuleRootModificationUtil.setModuleSdk(module, SdkFixtures.register(sdk, testRootDisposable))
    }

    /** The analysis of "app" that lists [pins] under [use], and compares and offers nothing. */
    private fun onlyPins(use: ToolManagerUse, pins: List<ToolManagerResult>) =
        ToolManagerAnalysisResult(use, mapOf("app" to pins), emptyMap(), emptyList(), emptyMap(), emptyMap(), emptyList())

    private fun configured(analyser: ToolManagerSdkAnalyser): List<String?>? =
        analyser.latestAnalysisResult?.sdkVersionTables?.get("app")?.rows?.filter { it.label == "Elixir" }?.map { it.configuredVersion }
}
