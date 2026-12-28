package org.elixir_lang.sdk.condition

import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.sdk.elixir.otpMismatchSentence

/** Whether a module, a file or an Elixir SDK can run Mix: [Runs], or [Refused] with the reason. */
sealed interface SdkCondition {
    data class Runs(val elixir: Sdk, val erlang: Sdk, val warnings: List<SdkWarning>) : SdkCondition

    data class Refused(val refusal: SdkRefusal) : SdkCondition
}

/** The OTP mismatch a condition that [SdkCondition.Runs] warns of, or null with none. */
val SdkCondition.otpMismatch: OtpMismatch?
    get() = (this as? SdkCondition.Runs)?.warnings?.firstNotNullOfOrNull { it as? OtpMismatch }

/** Whether this condition's module names an Elixir SDK on this machine, its home there or not. */
fun SdkCondition.namesAnElixirSdk(): Boolean =
    when (this) {
        is SdkCondition.Runs -> true
        is SdkCondition.Refused -> when (refusal) {
            is NoElixirSdk, is ElixirSdkNotFound -> false
            is ElixirSdkHomeGone, is NoErlangSdk -> true
        }
    }

/**
 * Why there is no working Elixir SDK, with its one sentence for the banner and a refused run. Each holds names, not a
 * `Module` or `Sdk`, so an answer kept by the service outlives neither.
 */
sealed interface SdkRefusal {
    val sentence: String
}

data class NoElixirSdk(val module: String) : SdkRefusal {
    override val sentence: String get() = "$module has no Elixir SDK."
}

/** [module] names the Elixir SDK [name], which isn't on this machine. */
data class ElixirSdkNotFound(val module: String, val name: String) : SdkRefusal {
    override val sentence: String get() = "$module's Elixir SDK '$name' doesn't exist."
}

/**
 * The Elixir SDK [sdk]'s [home] is gone: deleted, null, or in the WSL [distribution], which isn't installed. [module] is
 * null when read through the SDK alone.
 */
data class ElixirSdkHomeGone(val module: String?, val sdk: String, val home: String?, val distribution: String?) :
    SdkRefusal {
    override val sentence: String
        get() = "${module?.let { "$it's " }.orEmpty()}Elixir SDK '$sdk': its home doesn't exist."
}

/** The Elixir SDK [elixirSdk] has no working Erlang SDK, for [reason]. */
data class NoErlangSdk(val elixirSdk: String, val reason: Reason) : SdkRefusal {
    sealed interface Reason {
        /** None chosen, one that isn't an Erlang SDK, or one with no home path. */
        data object Unpaired : Reason

        /** The Erlang SDK [erlang] it names isn't on this machine. */
        data class NotFound(val erlang: String) : Reason

        /** [erlang]'s [home] is gone: deleted, or in the WSL [distribution], which isn't installed. */
        data class FilesGone(val erlang: String, val home: String?, val distribution: String?) : Reason
    }

    override val sentence: String
        get() = when (reason) {
            is Reason.FilesGone -> "Elixir SDK '$elixirSdk': its Erlang SDK '${reason.erlang}' has no files."
            Reason.Unpaired, is Reason.NotFound -> "Elixir SDK '$elixirSdk' has no Erlang SDK."
        }
}

/** The umbrella app [app] uses [appSdk] while its umbrella [root] uses [rootSdk], though Mix builds both with one Elixir. */
data class UmbrellaSplit(val app: String, val appSdk: String, val root: String, val rootSdk: String) {
    val sentence: String get() = "$app uses $appSdk; its umbrella $root uses $rootSdk."
}

/** Each of these apps' names, to its root's. */
internal val List<UmbrellaSplit>.roots: Map<String, String> get() = associate { it.app to it.root }

/** Something that doesn't stop a run but may make it fail, with its one sentence. */
sealed interface SdkWarning {
    val sentence: String
}

/** [elixirSdk], Elixir [elixirVersion], was built for Erlang/OTP [elixirOtpMajor] but its Erlang SDK is [erlangVersion]. */
data class OtpMismatch(
    val elixirSdk: String,
    val elixirVersion: String,
    val elixirOtpMajor: String,
    val erlangVersion: String,
) : SdkWarning {
    override val sentence: String
        get() = otpMismatchSentence(elixirVersion, elixirOtpMajor, erlangVersion)
}
