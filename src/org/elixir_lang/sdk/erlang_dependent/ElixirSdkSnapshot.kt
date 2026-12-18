package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.system.OS
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.sdk.wsl.effectiveOS
import org.elixir_lang.util.ReadActions

/**
 * An Elixir SDK and the Erlang SDK it resolves to, read in one read action so that every field is from the same SDK
 * commit. [refusal] is why it can't run, if it can't; with none, both homes are there.
 */
data class ElixirSdkSnapshot(
    val elixirSdkName: String,
    val elixirHome: String?,
    val elixirVersion: String?,
    val erlangHome: String?,
    val refusal: SdkRefusal? = null,
) {
    val os: OS get() = effectiveOS(elixirHome)

    fun elixirHomeOrThrow(): String = homeOrThrow(elixirHome, "Elixir")

    fun erlangHomeOrThrow(): String = homeOrThrow(erlangHome, "Erlang")

    private fun homeOrThrow(home: String?, language: String): String {
        refusal?.let { throw SdkRefused(it) }
        return checkNotNull(home) { "$elixirSdkName runs with no $language home" }
    }

    companion object {
        /** Under a lock the fill does nothing, and an unread home's version is null. */
        fun of(elixirSdk: Sdk): ElixirSdkSnapshot {
            while (true) {
                val home = elixirSdk.homePath
                home?.let { SdkVersionsFiller.fillIfUnreadBlocking(it) }

                // The SDK may have been given another home, not read yet, during the fill.
                val snapshot = read(elixirSdk)
                if (snapshot.elixirHome == home) return snapshot
            }
        }

        private fun read(elixirSdk: Sdk): ElixirSdkSnapshot =
            ReadActions.compute {
                val condition = SdkConditions.of(elixirSdk)
                ElixirSdkSnapshot(
                    elixirSdk.name,
                    elixirSdk.homePath,
                    SdkVersionsStore.getInstance().elixirVersions(elixirSdk.homePath)?.elixirVersion,
                    (condition as? Runs)?.erlang?.homePath,
                    (condition as? Refused)?.refusal,
                )
            }
    }
}
