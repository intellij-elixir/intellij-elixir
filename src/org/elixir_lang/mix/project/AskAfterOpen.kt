package org.elixir_lang.mix.project

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.sdk.condition.ElixirSdkNotFound
import org.elixir_lang.sdk.condition.NoElixirSdk
import org.elixir_lang.sdk.condition.NoErlangSdk
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import java.util.concurrent.Callable

/**
 * Once [project] is smart and no modal dialog is up, asks the chooser once for the Elixir modules that have no Elixir
 * SDK, or name one that isn't in the table. Cancel writes nothing and leaves the editor banner to ask.
 */
internal fun askAfterOpen(project: Project) {
    // Reading a module's condition reads its SDK homes, so it is read off the EDT.
    ReadAction.nonBlocking(Callable {
        ModuleManager.getInstance(project).modules.filter {
            ProgressManager.checkCanceled()
            SdkConditions.covers(it) && hasNoElixirSdk(it)
        }
    })
        .inSmartMode(project)
        .finishOnUiThread(ModalityState.nonModal()) { modules ->
            if (modules.isNotEmpty()) {
                SdkChoice.getInstance().ask(project, modules)
            }
        }
        .submit(AppExecutorUtil.getAppExecutorService())
}

/** An Elixir SDK in the table that can't run is told by its notice, not asked for again. */
private fun hasNoElixirSdk(module: Module): Boolean =
    when ((SdkConditions.of(module) as? SdkCondition.Refused)?.refusal) {
        is NoElixirSdk, is ElixirSdkNotFound -> true
        is ElixirSdkHomeGone, is NoErlangSdk, null -> false
    }
