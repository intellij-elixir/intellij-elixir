package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures

class ElixirSdkMutationTest : PlatformTestCase() {
    @RequiresEdt
    fun testPairingAnErlangSdkWithNoHomeWhereNoneIsStoredMovesNoHome() {
        val homeless = register(SdkFixtures.erlangSdk("Mutation homeless Erlang", ""))
        val elixirSdk = register(SdkFixtures.elixirSdk("Mutation homeless Elixir", "/fake/elixir/mutation-homeless"))
        SdkFixtures.commitPairing(elixirSdk, "Mutation legacy Erlang")

        val rehomed = WriteAction.compute<Boolean, Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, homeless) }

        assertFalse("no home stored before or after is no move", rehomed)
    }

    @RequiresEdt
    fun testPairingAnErlangSdkWithAHomeWhereNoneIsStoredMovesTheHome() {
        val erlangSdk = register(SdkFixtures.erlangSdk("Mutation homed Erlang", "/fake/erlang/mutation-homed"))
        val elixirSdk = register(SdkFixtures.elixirSdk("Mutation homed Elixir", "/fake/elixir/mutation-homed"))
        SdkFixtures.commitPairing(elixirSdk, "Mutation legacy Erlang")

        val rehomed = WriteAction.compute<Boolean, Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, erlangSdk) }

        assertTrue(rehomed)
    }

    private fun register(sdk: Sdk): Sdk = SdkFixtures.register(sdk, testRootDisposable)
}
