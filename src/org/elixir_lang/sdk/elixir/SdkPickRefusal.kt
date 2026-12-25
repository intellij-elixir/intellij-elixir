package org.elixir_lang.sdk.elixir

import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.sdk.condition.ElixirSdkNotFound
import org.elixir_lang.sdk.condition.NoElixirSdk
import org.elixir_lang.sdk.condition.NoErlangSdk
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData

/** Why a settings dialog refuses to apply a module's Elixir SDK pick, as the sentence it shows; null where it doesn't. */
internal object SdkPickRefusal {
    /** Why [sdk], with [sdkModel] the dialog's SDKs, can't be picked: it doesn't work ([SdkConditions.of]). */
    @RequiresReadLock
    @RequiresBackgroundThread
    fun ofBroken(sdk: Sdk, sdkModel: SdkModel): String? =
        (SdkConditions.of(sdk, sdkModel) as? SdkCondition.Refused)?.let { "SDK '${sdk.name}' is invalid. ${reason(it.refusal)}" }

    /** Why [app], an app of the umbrella [root], can't have its entry of [entries] while [root] has its own. */
    @RequiresReadLock
    fun ofSplit(app: Module, root: Module, entries: (Module) -> ElixirSdkAssignment.Entry, name: (Module) -> String): String? =
        ElixirSdkAssignment.splitFrom(app, root, entries)?.let {
            "${name(app)} is an app of the umbrella ${name(root)}, which builds with one Elixir SDK. Change it on ${name(root)}."
        }

    private fun reason(refusal: SdkRefusal): String = when (refusal) {
        is NoErlangSdk -> when (val reason = refusal.reason) {
            Reason.Unpaired, is Reason.NotFound -> SdkAdditionalData.ERLANG_SDK_NOT_CHOSEN
            is Reason.FilesGone -> "Its Erlang SDK '${reason.erlang}' has no files."
        }
        is ElixirSdkHomeGone -> "Its home doesn't exist."
        is NoElixirSdk, is ElixirSdkNotFound -> error("$refusal is no SDK's own")
    }
}
