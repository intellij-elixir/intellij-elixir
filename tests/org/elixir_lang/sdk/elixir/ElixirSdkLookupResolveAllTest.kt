package org.elixir_lang.sdk.elixir

import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.elixirHome

/** Which Elixir SDKs [ElixirSdkLookup.resolveAll] says a project uses. */
class ElixirSdkLookupResolveAllTest : HeavyTestCase() {
    /** A file in no module resolves to the project SDK, so the project uses it even when every module names its own. */
    fun testTheProjectSdkIsUsedWhenEveryModuleNamesItsOwn() {
        val projectSdk = SdkFixtures.register(SdkFixtures.elixirSdk("Project Elixir", elixirHome("1.20.5")), testRootDisposable)
        val moduleSdk = SdkFixtures.register(SdkFixtures.elixirSdk("Module Elixir", elixirHome("1.20.5")), testRootDisposable)
        SdkFixtures.makeProjectSdk(project, projectSdk)
        assertEquals("precondition: the project's only module", listOf(module), ModuleManager.getInstance(project).modules.toList())
        ModuleRootModificationUtil.setModuleSdk(module, moduleSdk)

        assertEquals(setOf(moduleSdk, projectSdk), read { ElixirSdkLookup.resolveAll(project) })
    }
}
