package org.elixir_lang.expander

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.Type as SdkRoots

/**
 * The leg's Erlang and Elixir as [Module]'s SDK, with the Elixir SDK's code paths and the Erlang SDK's `lib/<app>/ebin`
 * as its class roots, as the plugin's own setup gives them ([org.elixir_lang.sdk.elixir.ElixirErlangClasspath]): the
 * fixture Erlang SDK has no roots of its own to expand.
 */
internal object LegSdk {
    const val ERLANG = "leg Erlang"

    fun setUp(module: Module, disposable: Disposable): Sdk {
        val elixir = register(disposable)
        ModuleRootModificationUtil.setModuleSdk(module, elixir)
        IndexingTestUtil.waitUntilIndexesAreReady(module.project)

        return elixir
    }

    /** The two SDKs, on no module yet. */
    fun register(disposable: Disposable): Sdk {
        val erlangHome = LegManifest.environment("ERLANG_SDK_HOME")
        val elixirHome = LegManifest.environment("ELIXIR_LANG_ELIXIR_PATH")
        val erlang = SdkFixtures.register(SdkFixtures.erlangSdk(ERLANG, erlangHome), disposable)
        val elixir = SdkFixtures.register(SdkFixtures.elixirSdk("leg", elixirHome), disposable)
        WriteAction.runAndWait<Throwable> {
            elixir.sdkModificator.apply {
                SdkRoots.addCodePaths(this)
                SdkRoots.eachEbinRoot(erlangHome) { addRoot(it, OrderRootType.CLASSES) }
                commitChanges()
            }
        }
        SdkFixtures.commit(elixir, SdkAdditionalData(erlang, elixir))
        SdkVersionsFiller.fillIfUnreadBlocking(listOf(erlangHome, elixirHome))
        SdkFixtures.waitUntil("the store reads the leg's homes", 30_000) {
            SdkVersionsStore.getInstance().elixirVersions(elixirHome) != null &&
                SdkVersionsStore.getInstance().otpRelease(erlangHome) != null
        }

        return elixir
    }

    /** [setUp], with [tearDown] when [disposable] is disposed. */
    fun heldUntil(module: Module, disposable: Disposable): Sdk =
        setUp(module, disposable).also { Disposer.register(disposable) { tearDown(module) } }

    fun tearDown(module: Module) {
        ModuleRootModificationUtil.setModuleSdk(module, null)
        SdkVersionsStore.getInstance().clearForTests()
    }
}
