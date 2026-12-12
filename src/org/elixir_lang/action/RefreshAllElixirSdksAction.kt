package org.elixir_lang.action

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.readAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.condition.otpMismatch
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.staticIsValidDependency

class RefreshAllElixirSdksAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return

        tellingAFailure(project) { refreshAllElixirSdkPaths(project) }
    }

    private fun refreshAllElixirSdkPaths(project: com.intellij.openapi.project.Project) {
        // Find all configured SDKs in the IDE
        val allElixirSdks = ProjectJdkTable.getInstance().getSdksOfType(ElixirSdkType.instance)
        val allErlangSdks = ProjectJdkTable.getInstance().allJdks.filter(::staticIsValidDependency)

        val totalElixirSdks = allElixirSdks.size
        val totalErlangSdks = allErlangSdks.size
        val totalSdks = totalElixirSdks + totalErlangSdks

        if (totalSdks == 0) {
            Notifier.sdkRefreshWarning(project, "No Elixir or Erlang SDKs are configured in the IDE.")
            return
        }

        val (refreshed, otpMismatches) =
            runWithModalProgressBlocking(ModalTaskOwner.project(project), "Refreshing All SDK Paths") {
                refreshAgain(allErlangSdks, allElixirSdks) to readAction {
                    allElixirSdks.sortedWith(byName { it.name }).mapNotNull { elixirSdk ->
                        SdkConditions.of(elixirSdk).otpMismatch?.let { "'${it.elixirSdk}': ${it.sentence}" }
                    }
                }
            }

        // Show success notification with counts
        Notifier.sdkRefreshSuccess(project, refreshed.elixir, totalElixirSdks, refreshed.erlang, totalErlangSdks)

        // Show separate OTP mismatch notification if any were found
        if (otpMismatches.isNotEmpty()) {
            val mismatchMessage = buildString {
                append("OTP version mismatches detected. Configure in Project Structure to fix:\n")
                otpMismatches.forEach { append("  • $it\n") }
            }
            Notifier.sdkRefreshWarning(project, mismatchMessage)
        }
    }

    override fun isDumbAware(): Boolean = true
}
