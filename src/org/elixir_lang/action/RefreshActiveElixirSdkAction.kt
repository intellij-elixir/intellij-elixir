package org.elixir_lang.action

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.readAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.Elixir
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.util.ReadActions
import java.util.concurrent.CancellationException

private val LOG = logger<RefreshActiveElixirSdkAction>()

class RefreshActiveElixirSdkAction : AnAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val elixirSdks = ReadActions.compute { ElixirSdkLookup.resolveAll(project) }
        refreshElixirSdks(project, elixirSdks)
    }

    override fun isDumbAware(): Boolean = true
}

/**
 * Reads [elixirSdks]' and their Erlang SDKs' versions again and sets their paths up again from their homes, under
 * modal progress, then tells how many it refreshed.
 */
@RequiresEdt
internal fun refreshElixirSdks(project: Project, elixirSdks: Set<Sdk>) {
    try {
        if (elixirSdks.isEmpty()) {
            Notifier.sdkRefreshWarning(project, "No active Elixir or Erlang SDKs found in this project.")
            return
        }

        val (erlangSdkCount, refreshedElixirCount, refreshedErlangCount) =
            runWithModalProgressBlocking(ModalTaskOwner.project(project), "Refreshing Active SDK Paths") {
                val erlangSdks = readAction {
                    elixirSdks.mapNotNullTo(mutableSetOf()) {
                        ProgressManager.checkCanceled()
                        Elixir.elixirSdkToErlangSdk(it)
                    }
                }
                readVersionsAgain(erlangSdks + elixirSdks)

                // Erlang first: an Elixir SDK's class roots copy its Erlang SDK's.
                val refreshedErlangs = setUpPathsAgain(erlangSdks) { (it.sdkType as ErlangSdkType).setupSdkPaths(it) }
                Triple(erlangSdks.size, setUpPathsAgain(elixirSdks, ElixirSdkType.instance::setupSdkPaths), refreshedErlangs)
            }

        Notifier.sdkRefreshSuccess(project, refreshedElixirCount, elixirSdks.size, refreshedErlangCount, erlangSdkCount)
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        LOG.warn("Failed to refresh SDK paths (RefreshActiveElixirSdkAction)", ex)
        Notifier.sdkRefreshError(project, ex.message ?: "Unknown error")
    }
}

/**
 * Reads each of [sdks]' homes' versions again, rather than only if unread: refreshing is the user saying an installation
 * changed.
 */
internal suspend fun readVersionsAgain(sdks: Collection<Sdk>) {
    for (homePath in sdks.mapNotNull { it.homePath }.distinct()) {
        SdkVersionsFiller.fill(homePath)
    }
}

/**
 * How many of [sdks] [setUp] sets up again. `setupSdkPaths` clears an SDK's paths, sets them up again and commits them
 * itself; one SDK failing leaves the others to refresh, and a cancellation stops them all.
 */
internal fun setUpPathsAgain(sdks: Collection<Sdk>, setUp: (Sdk) -> Unit): Int =
    sdks.count { sdk ->
        try {
            setUp(sdk)
            true
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            false
        }
    }
