package org.elixir_lang.mix

import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.readOnPooledThread
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.runner.prepareMixRunConfiguration
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.package_manager.DepGatherer
import org.elixir_lang.package_manager.DepState
import org.elixir_lang.package_manager.DepsStatusResult
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.erlang_dependent.ElixirSdkSnapshot
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.PackageManager as RootPackageManager

/** The Elixir SDK the deps check of each Mix project runs under. */
class DepsCheckerSdkHeavyTest : HeavyTestCase() {
    private val sdkNameByRootUrl = ConcurrentHashMap<String, String>()

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        val fake = object : RootPackageManager {
            override val fileName: String = "mix.exs"

            override fun depGatherer(): DepGatherer = object : DepGatherer() {}

            override fun depsStatus(project: Project, packageVirtualFile: VirtualFile, snapshot: ElixirSdkSnapshot?): DepsStatusResult {
                sdkNameByRootUrl[packageVirtualFile.parent.url] = snapshot?.elixirSdkName ?: "none"
                return depsStatus(DepState.OK)
            }
        }
        ExtensionTestUtil.maskExtensions(
            ExtensionPointName.create<RootPackageManager>("org.elixir_lang.packageManager"),
            listOf(fake),
            testRootDisposable,
        )
    }

    fun testAnUmbrellaImportedOneModulePerAppIsCheckedUnderItsAppsSdk() {
        val umbrella = anUmbrellaImportedOneModulePerAppAfterAnotherModule()

        val service = project.service<DepsCheckerService>()
        MixSyncTestHelpers.runSuspendOnPooledThread { service.checkDepsStatus("test", full = true) }

        assertEquals(mapOf(umbrella.url to "apps_sdk"), sdkNameByRootUrl.toMap())
    }

    fun testAnUmbrellaImportedOneModulePerAppIsCheckedUnderItsElixirAppsSdkPastAnAppInAModuleThatIsNotAnElixirModule() {
        val apps = SdkFixtures.register(SdkFixtures.elixirSdk("apps_sdk", SdkFixtures.fakeHome("elixir/apps_sdk")), testRootDisposable)
        val other = SdkFixtures.register(SdkFixtures.elixirSdk("other_sdk", SdkFixtures.fakeHome("elixir/other_sdk")), testRootDisposable)
        val umbrellaDir = createTempDir("umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), mixExs("[apps_path: \"apps\"]"))
        for (app in listOf("alpha", "beta")) {
            FileUtil.writeToFile(File(umbrellaDir, "apps/$app/mix.exs"), mixExs("[app: :$app, version: \"0.1.0\"]"))
        }
        val umbrella = writtenFolder(umbrellaDir)
        // Named to come first.
        val plain = createModule("aaa_alpha")
        PsiTestUtil.addContentRoot(plain, umbrella.findFileByRelativePath("apps/alpha")!!)
        ModuleRootModificationUtil.setModuleSdk(plain, other)
        val beta = elixirModule("beta")
        PsiTestUtil.addContentRoot(beta, umbrella.findFileByRelativePath("apps/beta")!!)
        ModuleRootModificationUtil.setModuleSdk(beta, apps)

        checkDeps()

        assertEquals(mapOf(umbrella.url to "apps_sdk"), sdkNameByRootUrl.toMap())
    }

    fun testAMixProjectInAModuleThatIsNotAnElixirModuleGetsNoDepsCheck() {
        val other = SdkFixtures.register(SdkFixtures.elixirSdk("other_sdk", SdkFixtures.fakeHome("elixir/other_sdk")), testRootDisposable)
        val plainDir = createTempDir("plain")
        FileUtil.writeToFile(File(plainDir, "mix.exs"), mixExs("[app: :plain, version: \"0.1.0\"]"))
        val plain = createModule("plain")
        PsiTestUtil.addContentRoot(plain, writtenFolder(plainDir))
        ModuleRootModificationUtil.setModuleSdk(plain, other)

        checkDeps()

        assertEquals(emptyMap<String, String>(), sdkNameByRootUrl.toMap())
    }

    private fun checkDeps() {
        val service = project.service<DepsCheckerService>()
        MixSyncTestHelpers.runSuspendOnPooledThread { service.checkDepsStatus("test", full = true) }
    }

    fun testInstallingTheDepsOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(::createInstallMixDependenciesRunConfiguration)

    fun testTheDepsStatusOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(::createMixDepsStatusRunConfiguration)

    fun testTheDepsNoticesInstallForAnUmbrellaImportedOneModulePerAppRunsInIt() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(
            ::createInstallMixDependenciesRunConfiguration,
            otherIsAMixProject = true,
            hint = { it },
        )

    fun testTheDepsNoticesStatusForAnUmbrellaImportedOneModulePerAppRunsInIt() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(
            ::createMixDepsStatusRunConfiguration,
            otherIsAMixProject = true,
            hint = { it },
        )

    fun testInstallingTheDepsFromAFileOfAnUmbrellaAppImportedOneModulePerAppRunsInTheUmbrella() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(
            ::createInstallMixDependenciesRunConfiguration,
            otherIsAMixProject = true,
            hint = { it.findFileByRelativePath("apps/alpha/mix.exs") },
        )

    fun testInstallingTheDepsFromTheMixExsOfAnUmbrellaImportedOneModulePerAppRunsInIt() =
        aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(
            ::createInstallMixDependenciesRunConfiguration,
            otherIsAMixProject = true,
            hint = { it.findChild("mix.exs") },
        )

    /**
     * The run a deps action starts, given [hint] of the umbrella: none, as for the action from no open file; the
     * umbrella, as the deps notice for it gives; or a file in it, as the action from that open file gives.
     */
    private fun aDepsRunOfAnUmbrellaImportedOneModulePerAppRunsUnderAnAppsModule(
        createSettings: (Project, VirtualFile) -> RunnerAndConfigurationSettings?,
        otherIsAMixProject: Boolean = false,
        hint: (VirtualFile) -> VirtualFile? = { null },
    ) {
        val umbrella = anUmbrellaImportedOneModulePerAppAfterAnotherModule(otherIsAMixProject)

        val preparation = readOnPooledThread { prepareMixRunConfiguration(project, hint(umbrella), createSettings) }
        val configuration = (preparation.settings ?: error("no run: $preparation")).configuration as Configuration

        assertTrue("runs in ${configuration.workingDirectory}", FileUtil.pathsEqual(umbrella.path, configuration.workingDirectory))
        val moduleName = configuration.configurationModule.module?.name
        assertTrue("runs under $moduleName", moduleName in setOf("alpha", "beta"))
    }

    /**
     * An umbrella whose apps `alpha` and `beta` are each an Elixir module on `apps_sdk`, after an Elixir module on
     * `other_sdk`, which holds a Mix project of its own only where [otherIsAMixProject].
     */
    private fun anUmbrellaImportedOneModulePerAppAfterAnotherModule(otherIsAMixProject: Boolean = false): VirtualFile {
        val apps = SdkFixtures.register(SdkFixtures.elixirSdk("apps_sdk", SdkFixtures.fakeHome("elixir/apps_sdk")), testRootDisposable)
        val other = SdkFixtures.register(SdkFixtures.elixirSdk("other_sdk", SdkFixtures.fakeHome("elixir/other_sdk")), testRootDisposable)
        val otherModule = elixirModule("aaa_other")
        ModuleRootModificationUtil.setModuleSdk(otherModule, other)
        val otherDir = createTempDir("other")
        if (otherIsAMixProject) FileUtil.writeToFile(File(otherDir, "mix.exs"), mixExs("[app: :other, version: \"0.1.0\"]"))
        PsiTestUtil.addContentRoot(otherModule, writtenFolder(otherDir))
        val umbrellaDir = createTempDir("umbrella")
        FileUtil.writeToFile(File(umbrellaDir, "mix.exs"), mixExs("[apps_path: \"apps\"]"))
        for (app in listOf("alpha", "beta")) {
            FileUtil.writeToFile(File(umbrellaDir, "apps/$app/mix.exs"), mixExs("[app: :$app, version: \"0.1.0\"]"))
        }
        val umbrella = writtenFolder(umbrellaDir)
        for (app in listOf("alpha", "beta")) {
            val appModule = elixirModule(app)
            PsiTestUtil.addContentRoot(appModule, umbrella.findFileByRelativePath("apps/$app")!!)
            ModuleRootModificationUtil.setModuleSdk(appModule, apps)
        }

        return umbrella
    }

    private fun mixExs(project: String) = "defmodule Fixture.MixProject do\n  use Mix.Project\n\n  def project, do: $project\nend\n"
}
