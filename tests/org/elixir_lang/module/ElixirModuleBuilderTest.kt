package org.elixir_lang.module

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.assertBuildsUnder
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.choice.picking

class ElixirModuleBuilderTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testTheModuleSdkCommitSetsIsTheTablesInstance() {
        val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Builder Elixir", fakeHome("elixir/builder")), testRootDisposable)
        val sdksModel = ProjectSdksModel().apply { reset(project) }
        val copy: Sdk = sdksModel.findSdk(sdk.name)!!
        val directory = FileUtil.createTempDirectory("builder", null).path
        val builder = ElixirModuleBuilder().apply {
            name = "built"
            moduleFilePath = "$directory/built.iml"
            contentEntryPath = directory
            plannedSdks = picking(copy)
        }

        val module = builder.commit(project).single()
        sdksModel.disposeUIResources()

        assertSame(sdk, ModuleRootManager.getInstance(module).sdk)
    }

    /** `mix new` has written the app's `mix.exs` by the time the module is made. */
    fun testANewAppInAnUmbrellasAppsBuildsInTheUmbrellasFolder() {
        val hub = tempDir.createVirtualDir()
        VfsTestUtil.createFile(hub, "mix.exs", UMBRELLA_MIX_EXS)
        val app = VfsTestUtil.createDir(hub, "apps/built")
        VfsTestUtil.createFile(app, "mix.exs", mixExs("built"))
        val builder = ElixirModuleBuilder().apply {
            name = "built"
            moduleFilePath = "${app.path}/built.iml"
            contentEntryPath = app.path
            ownsBeams = true
        }

        val module = builder.commit(project).single()

        assertBuildsUnder(CompilerModuleExtension.getInstance(module)!!, hub, "built")
    }
}
