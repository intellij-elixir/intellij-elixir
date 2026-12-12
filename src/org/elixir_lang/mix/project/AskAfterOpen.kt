package org.elixir_lang.mix.project

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.namesAnElixirSdk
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
            // One naming an Elixir SDK in the table that can't run is told by its notice, not asked for again.
            SdkConditions.covers(it) && !SdkConditions.of(it).namesAnElixirSdk()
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
