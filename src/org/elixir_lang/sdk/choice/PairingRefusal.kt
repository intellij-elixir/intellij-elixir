package org.elixir_lang.sdk.choice

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.util.NlsContexts
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResolver
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResult
import org.elixir_lang.sdk.erlang_dependent.MissingErlangSdkReason
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.sdk.wsl.wslCompat

/** Whether an Elixir SDK works: Mix needs the Erlang SDK it is paired with, and both homes. */
internal sealed interface Pairing {
    data class Works(val erlang: Sdk) : Pairing
}

/** Why a pick of an Elixir SDK is refused, with the chooser's [message] for it. */
internal sealed interface PairingRefusal : Pairing {
    val message: @NlsContexts.DialogMessage String

    /** No Erlang SDK chosen, one that isn't Erlang's, or one with no home path. */
    data object ErlangUnpaired : PairingRefusal {
        override val message: String get() = ERLANG_NOT_CONFIGURED
    }

    /** The Erlang SDK [erlang] it names isn't in the table. */
    data class ErlangNotFound(val erlang: String) : PairingRefusal {
        override val message: String get() = ERLANG_NOT_CONFIGURED
    }

    /** [erlang]'s [home] isn't there, or is in the WSL [distribution], which isn't installed. */
    data class ErlangHomeGone(val erlang: String, val home: String?, val distribution: String?) : PairingRefusal {
        override val message: String get() = homeMessage("Internal Erlang SDK", erlang, home, distribution)
    }

    /** The Elixir SDK [elixir]'s own [home] isn't there, or is in the WSL [distribution], which isn't installed. */
    data class ElixirHomeGone(val elixir: String, val home: String?, val distribution: String?) : PairingRefusal {
        override val message: String get() = homeMessage("Elixir SDK", elixir, home, distribution)
    }
}

private const val ERLANG_NOT_CONFIGURED = "Internal Erlang SDK is not configured. Set it before picking this Elixir SDK."

private fun homeMessage(label: String, name: String, home: String?, distribution: String?): String =
    if (distribution != null) {
        "$label ($name) home directory ($home) is in a WSL distribution that is not installed."
    } else {
        "$label ($name) home directory ($home) does not exist. Did you uninstall it?"
    }

/**
 * Whether the Elixir SDK [sdk] works, the Erlang SDK's home checked before its own, its Erlang SDK looked up in
 * [sdkModel] first when there is one. Kept apart from [pickRefusal], whose no-SDK text is the Java plugin's, so the
 * chooser reaches no Java class on the small IDEs.
 */
internal fun pairing(sdk: Sdk, sdkModel: SdkModel? = null): Pairing {
    val erlang = when (val result = ErlangSdkResolver.getInstance().resolveErlangSdkResult(sdk, sdkModel)) {
        is ErlangSdkResult.Success -> result.sdk
        is ErlangSdkResult.Missing ->
            return if (result.reason == MissingErlangSdkReason.NOT_FOUND) {
                PairingRefusal.ErlangNotFound(result.erlangSdkName.orEmpty())
            } else {
                PairingRefusal.ErlangUnpaired
            }
    }
    val erlangHome = home(erlang)
    if (!isThere(erlangHome)) return PairingRefusal.ErlangHomeGone(erlang.name, erlangHome, unreachableDistribution(erlangHome))
    val elixirHome = home(sdk)
    if (!isThere(elixirHome)) return PairingRefusal.ElixirHomeGone(sdk.name, elixirHome, unreachableDistribution(elixirHome))

    return Pairing.Works(erlang)
}

/** The homes [pairing] can read for the Elixir SDK [sdk], as [installationKey]s, so a change on disk at one can be followed. */
internal fun pairingHomes(sdk: Sdk, sdkModel: SdkModel?): Set<String> =
    setOfNotNull(
        installationKey(sdk.homePath),
        installationKey(ErlangSdkResolver.getInstance().resolveErlangSdk(sdk, sdkModel)?.homePath),
    )

/** Why a pick of the Elixir SDK [sdk] is refused, or null when it is taken, with [sdkModel] as [pairing] reads it. */
internal fun pairingRefusal(sdk: Sdk, sdkModel: SdkModel? = null): PairingRefusal? = pairing(sdk, sdkModel) as? PairingRefusal

// A blank path finds the file system's root.
private fun home(sdk: Sdk): String? = sdk.homePath?.takeUnless(String::isBlank)

private fun isThere(home: String?): Boolean = home != null && wslCompat.findFileByPath(home) != null

/** The WSL distribution [home] is in when that distribution isn't installed, else null. */
private fun unreachableDistribution(home: String?): String? =
    home?.takeUnless(wslCompat::isReachable)?.let { wslCompat.getDistributionByWindowsUncPath(it)?.msId }
