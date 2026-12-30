package org.elixir_lang.new_project_wizard

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import java.nio.file.Path
import java.util.concurrent.TimeoutException
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Runs `mix new`, and says why it made nothing. */
internal object MixNew {
    sealed interface Outcome {
        data object Made : Outcome

        data class Failed(val reason: String) : Outcome

        data object Cancelled : Outcome
    }

    fun run(
        location: Path,
        commandLine: GeneralCommandLine,
        @Suppress("unused") indicator: ProgressIndicator,
        timeout: Duration = 30.seconds,
    ): Outcome {
        if (location.resolve(MIX_EXS).exists()) return Outcome.Failed("$location already has a Mix project")

        location.createDirectories()
        val handler = CapturingProcessHandler(commandLine)
        handler.processInput.close()
        val output = handler.runProcess(timeout.inWholeMilliseconds.toInt())

        return when {
            output.isCancelled -> Outcome.Cancelled
            output.isTimeout -> throw TimeoutException()
            output.exitCode != 0 -> Outcome.Failed(output.stderr.replace(Regex("\u001B\\[[;\\d]*m"), "").trim())
            else -> Outcome.Made
        }
    }

    fun say(outcome: Outcome) {
        if (outcome is Outcome.Failed) Notification("Elixir", "mix new failed", outcome.reason, NotificationType.ERROR).notify(null)
    }

    fun sayRefused(project: Project?, refusal: SdkRefusal) = SdkRefusals.report(project, "mix new", listOf(refusal))
}
