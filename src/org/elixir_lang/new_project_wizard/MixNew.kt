package org.elixir_lang.new_project_wizard

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.ui.IoErrorText
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.mixMessage
import org.elixir_lang.run.ElixirCapturingProcessHandler
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Runs `mix new`, and says why it made nothing. */
internal object MixNew {
    sealed interface Outcome {
        data object Made : Outcome

        /** [reason] is plain text. */
        data class Failed(val reason: String) : Outcome {
            /** The process, or its command line, couldn't be made. */
            constructor(e: ExecutionException) : this(e.message ?: e.toString())
        }

        data object Cancelled : Outcome
    }

    /**
     * Runs [commandLine], a `mix new`, in [location], which may already exist, and loads what it made into the VFS.
     * Nothing at [location] is deleted, whatever the outcome.
     */
    fun run(
        location: Path,
        commandLine: GeneralCommandLine,
        indicator: ProgressIndicator,
        timeout: Duration = 30.seconds,
    ): Outcome {
        ThreadingAssertions.assertBackgroundThread()
        if (location.resolve(MIX_EXS).exists()) return Outcome.Failed("$location already has a Mix project")

        return try {
            location.createDirectories()
            val handler = ElixirCapturingProcessHandler(commandLine)
            // `mix new` asks before it overwrites a file, and keeps the file when there is no answer to read.
            handler.processInput.close()
            val output = handler.runProcessWithProgressIndicator(indicator, timeout.inWholeMilliseconds.toInt())

            val outcome = when {
                output.isCancelled -> Outcome.Cancelled
                output.isTimeout -> Outcome.Failed("mix new didn't finish in ${timeout.inWholeSeconds} seconds.")
                output.exitCode != 0 -> Outcome.Failed(output.mixMessage() ?: "mix new exited with code ${output.exitCode}.")
                else -> Outcome.Made
            }
            if (outcome == Outcome.Made) refresh(location)

            if (indicator.isCanceled) Outcome.Cancelled else outcome
        } catch (e: ExecutionException) {
            Outcome.Failed(e)
        } catch (e: IOException) {
            Outcome.Failed(IoErrorText.message(e))
        }
    }

    /** Says why [outcome] made nothing, if the user doesn't know. */
    fun say(outcome: Outcome) {
        if (outcome !is Outcome.Failed) return

        @Suppress("DialogTitleCapitalization")
        val title = "mix new failed"
        sayInDialogOr(title, outcome.reason) {
            Notification("Elixir", title, HtmlChunk.text(outcome.reason).toString(), NotificationType.ERROR).notify(null)
        }
    }

    /** Says that `mix new` can't run for [refusal], in [project], or in the application's notifications when there is none yet. */
    fun sayRefused(project: Project?, refusal: SdkRefusal) =
        sayInDialogOr(SdkRefusals.title("mix new"), refusal.sentence) {
            SdkRefusals.report(project, "mix new", listOf(refusal))
        }

    /** The welcome window shows no notification, so with no project open a dialog says it. */
    private fun sayInDialogOr(title: String, message: String, notify: () -> Unit) {
        if (ProjectManager.getInstance().openProjects.isEmpty()) {
            Messages.showErrorDialog(HtmlChunk.html().addText(message).toString(), title)
        } else {
            notify()
        }
    }

    /**
     * `mix new` wrote the whole project from an external process, so none of it is in the VFS. The folder-mark scans that
     * run once the module is configured use `findChild`, which answers from the cached child list rather than going to
     * disk, and would otherwise never see this project's `mix.exs`.
     *
     * Not cancellable: a Cancel pressed while it runs would end it with an exception, where [run] answers.
     */
    private fun refresh(location: Path) = ProgressManager.getInstance().executeNonCancelableSection {
        VfsUtil.markDirtyAndRefresh(false, true, true, location.toFile())
    }
}
