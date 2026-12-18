package org.elixir_lang.mix

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.workspaceModel.ide.JpsProjectLoadingManager
import kotlinx.coroutines.cancel
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.package_manager.DepState
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.HeldJpsLoad
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.util.ElixirCoroutineService
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The deps check of a project opened afresh, whose folders the SDK conditions scan has not yet published. */
class DepsCheckerServiceHeavyTest : HeavyTestCase() {
    private val checkedRootUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        maskMixPackageManager(testRootDisposable) { rootUrl ->
            checkedRootUrls.add(rootUrl)
            depsStatus(DepState.OK)
        }
    }

    /**
     * A deps change heard before the first scan, as at open, is checked once that scan publishes the folders it is read
     * against.
     */
    fun testADepsChangeBeforeTheFirstScanIsCheckedOnceItPublishes() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            "defmodule Solo.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :solo, deps_path: \"vendor\"]\nend\n",
        )
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(elixirModule("solo"), solo)
        val jps = beforeTheFirstScan()
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true

        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(solo, "vendor/jason") }
        jps.release()
        rescan()

        SdkFixtures.waitUntil("the change heard before the first scan is checked") { solo.url in checkedRootUrls }
    }

    /** A deps change heard before the first scan asks for no check once the deps check is turned off before it publishes. */
    fun testADepsChangeBeforeTheFirstScanIsNotCheckedOnceTheDepsCheckIsOff() {
        val soloDir = createTempDir("solo")
        FileUtil.writeToFile(
            File(soloDir, "mix.exs"),
            "defmodule Solo.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :solo, deps_path: \"vendor\"]\nend\n",
        )
        val solo = writtenFolder(soloDir)
        PsiTestUtil.addContentRoot(elixirModule("solo"), solo)
        val jps = beforeTheFirstScan()
        val service = project.service<DepsCheckerService>()
        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = true
        WriteAction.runAndWait<Throwable> { VfsUtil.createDirectoryIfMissing(solo, "vendor/jason") }

        ElixirExperimentalSettings.instance.state.enableMixDepsCheck = false
        jps.release()
        rescan()

        assertEquals(emptySet<String>(), service.pendingRootUrls)
        assertFalse("no check is asked for", service.cachedOnlyMode)
    }

    /**
     * The project as at open: the project's own deps check and conditions have published by now, so, once those have
     * nothing left to publish, new ones stand in for them, whose first scan waits for the JPS load returned.
     */
    private fun beforeTheFirstScan(): HeldJpsLoad {
        rescan()
        val jps = HeldJpsLoad()
        project.registerOrReplaceServiceInstance(JpsProjectLoadingManager::class.java, jps, testRootDisposable)
        val scope = project.service<ElixirCoroutineService>().supervisedChildScope("DepsCheckerServiceHeavyTest")
        Disposer.register(testRootDisposable) { scope.cancel() }
        project.registerOrReplaceServiceInstance(DepsCheckerService::class.java, DepsCheckerService(project, scope), testRootDisposable)
        project.registerOrReplaceServiceInstance(ProjectSdkConditions::class.java, ProjectSdkConditions(project, scope), testRootDisposable)
        return jps
    }
}
