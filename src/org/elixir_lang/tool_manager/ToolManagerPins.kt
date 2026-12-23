package org.elixir_lang.tool_manager

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elixir_lang.sdk.SdkRegistrar
import org.elixir_lang.sdk.choice.saveSdkTable
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import java.awt.Component

private val LOG = logger<ToolManagerPins>()

/** The Elixir SDK a tool manager's pins make. */
internal sealed interface PinsModel {
    data class Found(val sdk: Sdk) : PinsModel

    /** The install has several Elixir SDKs, and no Erlang is pinned to tell them apart. */
    data class Several(val sdks: List<Sdk>) : PinsModel

    /** The user cancelled the new Elixir SDK's page. */
    data object Cancelled : PinsModel

    /** The pinned Erlang or the Elixir SDK failed to register. */
    data object Failed : PinsModel

    /** A pin isn't installed, or the pins name no Elixir. */
    data object NotInstalled : PinsModel
}

/** What a tool manager's pins would make, decided before anything is registered. */
internal sealed interface PinsPlan {
    /** [tool] is pinned at [version], which isn't installed, so no SDK matches the pins. */
    data class NotInstalled(val tool: PinnedTool, val version: String) : PinsPlan

    /** The Elixir install, paired with the pinned [erlang]. */
    data class Paired(val erlang: ToolEntry) : PinsPlan

    /** The install's one Elixir SDK, with no Erlang pinned. */
    data class OnInstall(val sdk: Sdk) : PinsPlan

    /** The install's Elixir SDKs, which no Erlang pin tells apart. */
    data class Several(val sdks: List<Sdk>) : PinsPlan

    /** The install has no Elixir SDK, and no Erlang is pinned to pair one with. */
    data object NeedsErlang : PinsPlan
}

internal enum class PinnedTool { ELIXIR, ERLANG }

internal object ToolManagerPins {
    /**
     * The Elixir SDK [pins] make, as [plan] decides. The SDK already on the Elixir install with the pinned Erlang's
     * pairing is reused, and no SDK is paired again. A new one with no Erlang pinned is paired on its own page, opened over
     * [parent]. Every SDK it answers is in `jdk.table.xml` before it answers.
     */
    @RequiresBackgroundThread
    suspend fun model(project: Project, pins: ToolManagerVersions, parent: Component): PinsModel {
        val model = find(project, pins, parent)
        if (model is PinsModel.Found || model is PinsModel.Several) withContext(Dispatchers.IO) { saveSdkTable() }
        return model
    }

    /** What [model] does with [pins], registering nothing; null when they name no Elixir. */
    @RequiresBackgroundThread
    suspend fun plan(pins: ToolManagerVersions): PinsPlan? {
        val elixir = pins.elixir ?: return null
        return pins.notInstalled ?: pins.erlang?.let(PinsPlan::Paired) ?: unpaired(elixir.installPath)
    }

    @RequiresBackgroundThread
    private suspend fun unpaired(elixirInstallPath: String): PinsPlan {
        val onInstall = SdkRegistrar.elixirSdksOnInstall(elixirInstallPath)
        return when (onInstall.size) {
            0 -> PinsPlan.NeedsErlang
            1 -> PinsPlan.OnInstall(onInstall.single())
            else -> PinsPlan.Several(onInstall)
        }
    }

    @RequiresBackgroundThread
    private suspend fun find(project: Project, pins: ToolManagerVersions, parent: Component): PinsModel {
        val elixirHome = pins.elixir?.installPath ?: return PinsModel.NotInstalled
        val erlangSdk = when (val plan = plan(pins)) {
            null, is PinsPlan.NotInstalled -> return PinsModel.NotInstalled
            is PinsPlan.OnInstall -> return PinsModel.Found(plan.sdk)
            is PinsPlan.Several -> return PinsModel.Several(plan.sdks)
            is PinsPlan.Paired -> SdkRegistrar.registerOrUpdateErlangSdk(plan.erlang.installPath) ?: return PinsModel.Failed
            PinsPlan.NeedsErlang -> return pairedOnItsPage(project, elixirHome, parent)
        }
        val elixirSdk = SdkRegistrar.registerOrUpdateElixirSdk(homePath = elixirHome, erlangSdk = erlangSdk)
        LOG.debug("Elixir SDK for '$elixirHome' with '${erlangSdk.name}': ${elixirSdk?.name}")
        return elixirSdk?.let(PinsModel::Found) ?: PinsModel.Failed
    }

    @RequiresBackgroundThread
    private suspend fun pairedOnItsPage(project: Project, elixirHome: String, parent: Component): PinsModel {
        val sdk = SdkRegistrar.unpairedElixirSdk(elixirHome) ?: return PinsModel.Failed
        // The page adds the SDK in a write action, which `Dispatchers.UI` refuses.
        @Suppress("ObsoleteDispatchersEdt")
        val saved = withContext(Dispatchers.EDT) {
            // Only now, as an SDK of its name may have been added while this waited for a dialog to close.
            WriteAction.run<Throwable> { SdkRegistrar.nameUnpaired(sdk) }
            SdkPageInDialog.getInstance().editInSdkDialog(project, sdk, parent, made = true)
        }
        return if (saved) PinsModel.Found(sdk) else PinsModel.Cancelled
    }
}
