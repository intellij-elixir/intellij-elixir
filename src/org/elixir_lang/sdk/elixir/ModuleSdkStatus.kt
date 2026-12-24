package org.elixir_lang.sdk.elixir

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.sdk.condition.ElixirSdkNotFound
import org.elixir_lang.sdk.condition.NoElixirSdk
import org.elixir_lang.sdk.condition.NoErlangSdk
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.util.ReadActions

/**
 * How the status-bar widget ([org.elixir_lang.status_bar_widget.ElixirEditorBasedSdkWidget]) and the Settings -> Elixir
 * per-module SDK page ([org.elixir_lang.facet.Configurable]) present an [SdkCondition].
 */
sealed interface ModuleSdkStatus {
    /** With no [refusal], none is picked on the settings page. */
    data class NoSdk(val refusal: SdkRefusal?) : ModuleSdkStatus
    data class HomeGone(val refusal: ElixirSdkHomeGone) : ModuleSdkStatus
    data class MissingErlang(val elixirSdk: String) : ModuleSdkStatus
    data class Ready(val elixirSdk: Sdk, val erlangSdk: Sdk) : ModuleSdkStatus

    companion object {
        fun of(condition: SdkCondition): ModuleSdkStatus =
            when (condition) {
                is SdkCondition.Runs -> Ready(condition.elixir, condition.erlang)
                is SdkCondition.Refused -> when (val refusal = condition.refusal) {
                    is NoElixirSdk, is ElixirSdkNotFound -> NoSdk(refusal)
                    is NoErlangSdk -> MissingErlang(refusal.elixirSdk)
                    is ElixirSdkHomeGone -> HomeGone(refusal)
                }
            }

        /** @param sdkModel the settings dialog's model, where there is one: see [SdkConditions.of]. */
        fun of(elixirSdk: Sdk?, sdkModel: SdkModel? = null): ModuleSdkStatus =
            if (elixirSdk == null) NoSdk(null) else of(ReadActions.compute { SdkConditions.of(elixirSdk, sdkModel) })
    }
}

/**
 * HTML summary of the SDK status (usable in tooltips and [com.intellij.ui.components.JBLabel]s).
 */
fun ModuleSdkStatus.summaryHtml(moduleName: String? = null): String {
    val moduleSuffix = moduleName?.let { " (module '$it')" } ?: ""
    return when (this) {
        is ModuleSdkStatus.NoSdk ->
            refusal?.sentence ?: "No Elixir SDK configured"
        is ModuleSdkStatus.HomeGone ->
            refusal.sentence
        is ModuleSdkStatus.MissingErlang ->
            "Elixir SDK: $elixirSdk - Missing Erlang SDK$moduleSuffix"
        is ModuleSdkStatus.Ready -> buildString {
            append("Elixir: <b>${elixirSdk.name}</b>")
            append("<br>Erlang: <b>${erlangSdk.name}</b>")
            if (moduleName != null) append("<br>Module: <b>$moduleName</b>")
        }
    }
}
